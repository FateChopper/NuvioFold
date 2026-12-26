package com.nuviomax.tv.upscale

/** The video frame as the player hands it over. Every other texture belongs to the upscaler. */
internal const val FRAME_TEXTURE = "FRAME"

/** One GL draw. [inputs] and [slot] index a small set of reused textures. */
internal class UpscaleStep(
    /** The fragment shader, in GLSL ES. */
    val source: String,
    /** The sampler's name to the texture slot it reads, or [FRAME_SLOT]. */
    val inputs: Map<String, Int>,
    /** The texture written, or [OUTPUT_SLOT] for the frame handed back to the player. */
    val slot: Int,
    val size: TextureSize,
) {
    companion object {
        const val FRAME_SLOT = -1
        const val OUTPUT_SLOT = -2
    }
}

internal class UpscaleSteps(
    val steps: List<UpscaleStep>,
    val slotSizes: List<TextureSize>,
    val outputSize: TextureSize,
)

/** AMD's FSR 1 after the models: [upscale] fills [target], and [sharpen] brings out detail. Either can be left out. */
internal class FsrSteps(val target: TextureSize, val upscale: ShaderHook?, val sharpen: ShaderHook?)

/** One model alone, which doubles the frame. */
internal fun buildUpscaleSteps(hooks: List<ShaderHook>, frameSize: TextureSize): UpscaleSteps =
    buildUpscaleSteps(listOf(hooks), frameSize, fsr = null)

/**
 * Turns mpv shaders into GLSL ES steps for frames of [frameSize]: the [models], which each double the picture again, and
 * then [fsr].
 *
 * GL textures hold the frame bottom row first, but the models learned from images stored top row
 * first, so the first step flips the frame and the last one flips it back. Models that work on
 * brightness alone get it from a step of its own; another adds the detail they found to the colors.
 */
internal fun buildUpscaleSteps(models: List<List<ShaderHook>>, frameSize: TextureSize, fsr: FsrSteps?): UpscaleSteps =
    UpscalePasses(frameSize).apply {
        models.forEach(::model)
        fsr?.let(::fsr)
    }.finish()

/** Collects the passes. [MAIN] and [LUMA] are the picture as it is so far, and either can be behind the other. */
private class UpscalePasses(frameSize: TextureSize) {
    private val passes = mutableListOf<Pass>()
    private val sizes = mutableMapOf<String, TextureSize>()
    private var size = frameSize
    private var luma = false
    private var main = false
    /** Where the colors are: the player's frame until there is a [MAIN]. */
    private val colors get() = if (MAIN in sizes) MAIN else FRAME_TEXTURE
    private var sharpened: Pass? = null

    fun model(hooks: List<ShaderHook>) {
        val hooked = hooks.first().hook
        require(hooks.all { it.hook == hooked }) { "One model hooks several textures" }
        when (hooked) {
            LUMA -> needLuma()
            MAIN -> needMain()
            else -> throw IllegalArgumentException("Unsupported hook $hooked")
        }
        val doubled = TextureSize(size.width * 2, size.height * 2)
        // What the passes before the last read stays the size it was, as in mpv.
        hooks.forEach { hook -> add(hook.glslEs(), hook.binds, hook.save ?: hooked, hook.outputSize(sizes)) }
        check(sizes.getValue(hooked) == doubled) { "The model must double the frame" }
        size = doubled
        luma = hooked == LUMA
        main = hooked == MAIN
    }

    fun fsr(fsr: FsrSteps) {
        needMain()
        if (fsr.upscale != null && fsr.target.width > size.width * SAME_SIZE) {
            add(fsr.upscale.glslEs(), listOf(MAIN), MAIN, fsr.target)
            size = fsr.target
        }
        sharpened = fsr.sharpen?.let { Pass(it.glslEs(flipped = true), it.binds, null, size) }
    }

    fun finish(): UpscaleSteps {
        passes += sharpened
            ?: if (main) Pass(flipSource(MAIN), listOf(MAIN), null, size)
            else Pass(mergeSource(colors, last = true), listOf(colors, LUMA), null, size)
        return assignSlots(passes, size)
    }

    private fun needLuma() {
        if (!luma) add(lumaSource(colors), listOf(colors), LUMA, size)
        luma = true
    }

    private fun needMain() {
        when {
            main -> return
            luma -> add(mergeSource(colors, last = false), listOf(colors, LUMA), MAIN, size)
            else -> add(flipSource(FRAME_TEXTURE), listOf(FRAME_TEXTURE), MAIN, size)
        }
        main = true
    }

    private fun add(source: String, inputs: List<String>, output: String, size: TextureSize) {
        passes += Pass(source, inputs, output, size)
        sizes[output] = size
    }

    private companion object {
        const val SAME_SIZE = 1.01f
    }
}

/** Passes frames through unchanged. */
internal fun copySteps(frameSize: TextureSize): UpscaleSteps = UpscaleSteps(
    steps = listOf(
        UpscaleStep(COPY_SOURCE, mapOf(FRAME_TEXTURE to UpscaleStep.FRAME_SLOT), UpscaleStep.OUTPUT_SLOT, frameSize),
    ),
    slotSizes = emptyList(),
    outputSize = frameSize,
)

private const val MAIN = "MAIN"
private const val LUMA = "LUMA"

private class Pass(
    val source: String,
    val inputs: List<String>,
    /** Null for the frame handed back to the player. */
    val output: String?,
    val size: TextureSize,
)

/** Reuses a texture as soon as nothing later reads it, so a deep model needs only a few. */
private fun assignSlots(passes: List<Pass>, outputSize: TextureSize): UpscaleSteps {
    val slotSizes = mutableListOf<TextureSize>()
    val free = mutableListOf<Int>()
    val slots = mutableMapOf(FRAME_TEXTURE to UpscaleStep.FRAME_SLOT)
    val steps = passes.mapIndexed { index, pass ->
        val inputs = pass.inputs.associateWith(slots::getValue)
        val slot = when {
            pass.output == null -> UpscaleStep.OUTPUT_SLOT
            else -> free.firstOrNull { slotSizes[it] == pass.size }?.also(free::remove)
                ?: slotSizes.size.also { slotSizes += pass.size }
        }
        pass.inputs.filter { name -> name != FRAME_TEXTURE && !passes.reads(name, after = index) }
            .forEach { free += slots.getValue(it) }
        pass.output?.let { slots[it] = slot }
        UpscaleStep(pass.source, inputs, slot, pass.size)
    }
    return UpscaleSteps(steps, slotSizes, outputSize)
}

/** Whether a later pass reads what [name] holds [after] this pass has read it. */
private fun List<Pass>.reads(name: String, after: Int): Boolean {
    if (this[after].output == name) return false
    val replaced = (after + 1 until size).firstOrNull { this[it].output == name } ?: lastIndex
    return (after + 1..replaced).any { name in this[it].inputs }
}

/** Draws one triangle over the whole target. `vPos` is 0 at the first row and column. */
internal const val UPSCALE_VERTEX_SOURCE = """#version 300 es
out highp vec2 vPos;
void main() {
    vPos = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
    gl_Position = vec4(vPos * 2.0 - 1.0, 0.0, 1.0);
}
"""

private const val FRAGMENT_HEADER = """#version 300 es
in highp vec2 vPos;
out mediump vec4 fragColor;
"""

private fun flipSource(image: String) = FRAGMENT_HEADER + """precision mediump float;
uniform mediump sampler2D $image;
void main() {
    fragColor = vec4(textureLod($image, vec2(vPos.x, 1.0 - vPos.y), 0.0).rgb, 1.0);
}
"""

private const val COPY_SOURCE = FRAGMENT_HEADER + """precision mediump float;
uniform mediump sampler2D $FRAME_TEXTURE;
void main() {
    fragColor = textureLod($FRAME_TEXTURE, vPos, 0.0);
}
"""

private const val BT709_LUMA = "const vec3 LUMA_WEIGHTS = vec3(0.2126, 0.7152, 0.0722);"

/** Where to read [image] for a target whose first row is on top, unless it is the [last]. */
private fun position(image: String, last: Boolean = false) =
    if ((image == FRAME_TEXTURE) != last) "vec2(vPos.x, 1.0 - vPos.y)" else "vPos"

private fun lumaSource(colors: String) = FRAGMENT_HEADER + """precision mediump float;
uniform mediump sampler2D $colors;
$BT709_LUMA
void main() {
    vec3 color = textureLod($colors, ${position(colors)}, 0.0).rgb;
    fragColor = vec4(dot(color, LUMA_WEIGHTS), 0.0, 0.0, 1.0);
}
"""

private fun mergeSource(colors: String, last: Boolean) = FRAGMENT_HEADER + """precision mediump float;
uniform mediump sampler2D $colors;
uniform mediump sampler2D $LUMA;
$BT709_LUMA
void main() {
    vec3 color = textureLod($colors, ${position(colors, last)}, 0.0).rgb;
    float luma = textureLod($LUMA, ${position(LUMA, last)}, 0.0).x;
    fragColor = vec4(color + (luma - dot(color, LUMA_WEIGHTS)), 1.0);
}
"""

/** The pass as a GLSL ES shader, with the texture helpers that mpv would define for it. [flipped] writes the bottom row first. */
private fun ShaderHook.glslEs(flipped: Boolean = false): String = buildString {
    append(FRAGMENT_HEADER)
    // The networks are fine with half floats, which phone GPUs run about twice as fast. Passes
    // that compute positions are not.
    appendLine(if ("_pos" in body) "precision highp float;" else "precision mediump float;")
    appendLine("precision highp int;")
    appendLine("#define POSITION ${if (flipped) "vec2(vPos.x, 1.0 - vPos.y)" else "vPos"}")
    binds.forEach { name ->
        appendLine("uniform mediump sampler2D $name;")
        appendLine("#define ${name}_raw $name")
        appendLine("#define ${name}_mul 1.0")
        appendLine("#define ${name}_pos POSITION")
        appendLine("#define ${name}_size vec2(textureSize($name, 0))")
        appendLine("#define ${name}_pt (1.0 / ${name}_size)")
        appendLine("#define ${name}_tex(pos) textureLod($name, pos, 0.0)")
        appendLine("#define ${name}_texOff(offset) textureLod($name, POSITION + vec2(offset) / highp_size($name), 0.0)")
    }
    appendLine(HIGHP_SIZE)
    append(body)
    appendLine("void main() { fragColor = hook(); }")
}

private const val HIGHP_SIZE = "highp vec2 highp_size(mediump sampler2D image) { return vec2(textureSize(image, 0)); }"
