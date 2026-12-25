package com.nuvio.app.features.player.upscale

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

/**
 * Turns a model's mpv [hooks] into GLSL ES steps for frames of [frameSize].
 *
 * GL textures hold the frame bottom row first, but the models learned from images stored top row
 * first, so the first step flips the frame and the last one flips it back. Models that work on
 * brightness alone get it from the first step; the last adds the detail they found to the colors.
 */
internal fun buildUpscaleSteps(hooks: List<ShaderHook>, frameSize: TextureSize): UpscaleSteps {
    val hooked = hooks.first().hook
    val lumaOnly = hooked == "LUMA"
    require(lumaOnly || hooked == "MAIN") { "Unsupported hook $hooked" }
    val outputSize = frameSize.let { TextureSize(it.width * 2, it.height * 2) }

    val passes = buildList {
        add(Pass(if (lumaOnly) LUMA_SOURCE else FLIP_SOURCE, listOf(FRAME_TEXTURE), hooked, frameSize))
        val sizes = mutableMapOf(hooked to frameSize)
        hooks.forEach { hook ->
            val size = hook.outputSize(sizes)
            val name = hook.save ?: RESULT_TEXTURE
            sizes[name] = size
            add(Pass(hook.glslEs(), hook.binds, name, size))
        }
        check(sizes.getValue(RESULT_TEXTURE) == outputSize) { "The model must double the frame" }
        if (lumaOnly) {
            add(Pass(MERGE_SOURCE, listOf(FRAME_TEXTURE, RESULT_TEXTURE), null, outputSize))
        } else {
            add(Pass(FLIP_SOURCE.replace(FRAME_TEXTURE, RESULT_TEXTURE), listOf(RESULT_TEXTURE), null, outputSize))
        }
    }
    return assignSlots(passes, outputSize)
}

/** Passes frames through unchanged. */
internal fun copySteps(frameSize: TextureSize): UpscaleSteps = UpscaleSteps(
    steps = listOf(
        UpscaleStep(COPY_SOURCE, mapOf(FRAME_TEXTURE to UpscaleStep.FRAME_SLOT), UpscaleStep.OUTPUT_SLOT, frameSize),
    ),
    slotSizes = emptyList(),
    outputSize = frameSize,
)

private const val RESULT_TEXTURE = "RESULT"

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
        pass.inputs.filter { name -> name != FRAME_TEXTURE && passes.drop(index + 1).none { name in it.inputs } }
            .forEach { free += slots.getValue(it) }
        pass.output?.let { slots[it] = slot }
        UpscaleStep(pass.source, inputs, slot, pass.size)
    }
    return UpscaleSteps(steps, slotSizes, outputSize)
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

private const val FLIP_SOURCE = FRAGMENT_HEADER + """precision mediump float;
uniform mediump sampler2D $FRAME_TEXTURE;
void main() {
    fragColor = vec4(textureLod($FRAME_TEXTURE, vec2(vPos.x, 1.0 - vPos.y), 0.0).rgb, 1.0);
}
"""

private const val COPY_SOURCE = FRAGMENT_HEADER + """precision mediump float;
uniform mediump sampler2D $FRAME_TEXTURE;
void main() {
    fragColor = textureLod($FRAME_TEXTURE, vPos, 0.0);
}
"""

private const val BT709_LUMA = "const vec3 LUMA_WEIGHTS = vec3(0.2126, 0.7152, 0.0722);"

private const val LUMA_SOURCE = FRAGMENT_HEADER + """precision mediump float;
uniform mediump sampler2D $FRAME_TEXTURE;
$BT709_LUMA
void main() {
    vec3 color = textureLod($FRAME_TEXTURE, vec2(vPos.x, 1.0 - vPos.y), 0.0).rgb;
    fragColor = vec4(dot(color, LUMA_WEIGHTS), 0.0, 0.0, 1.0);
}
"""

private const val MERGE_SOURCE = FRAGMENT_HEADER + """precision mediump float;
uniform mediump sampler2D $FRAME_TEXTURE;
uniform mediump sampler2D $RESULT_TEXTURE;
$BT709_LUMA
void main() {
    vec3 color = textureLod($FRAME_TEXTURE, vPos, 0.0).rgb;
    float luma = textureLod($RESULT_TEXTURE, vec2(vPos.x, 1.0 - vPos.y), 0.0).x;
    fragColor = vec4(color + (luma - dot(color, LUMA_WEIGHTS)), 1.0);
}
"""

/** The pass as a GLSL ES shader, with the texture helpers that mpv would define for it. */
private fun ShaderHook.glslEs(): String = buildString {
    append(FRAGMENT_HEADER)
    // The networks are fine with half floats, which phone GPUs run about twice as fast. Passes
    // that compute positions are not.
    appendLine(if ("_pos" in body) "precision highp float;" else "precision mediump float;")
    appendLine("precision highp int;")
    binds.forEach { name ->
        appendLine("uniform mediump sampler2D $name;")
        appendLine("#define ${name}_raw $name")
        appendLine("#define ${name}_mul 1.0")
        appendLine("#define ${name}_pos vPos")
        appendLine("#define ${name}_size vec2(textureSize($name, 0))")
        appendLine("#define ${name}_pt (1.0 / ${name}_size)")
        appendLine("#define ${name}_tex(pos) textureLod($name, pos, 0.0)")
        appendLine("#define ${name}_texOff(offset) textureLod($name, vPos + vec2(offset) / highp_size($name), 0.0)")
    }
    appendLine(HIGHP_SIZE)
    append(body)
    appendLine("void main() { fragColor = hook(); }")
}

private const val HIGHP_SIZE = "highp vec2 highp_size(mediump sampler2D image) { return vec2(textureSize(image, 0)); }"
