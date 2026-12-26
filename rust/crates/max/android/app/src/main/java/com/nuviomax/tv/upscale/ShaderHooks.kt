package com.nuviomax.tv.upscale

/** One pass of an mpv user shader: the `//!` header lines and the GLSL under them. */
internal class ShaderHook(
    val hook: String,
    val binds: List<String>,
    /** The texture this pass writes, or null when it replaces the hooked image. */
    val save: String?,
    private val width: String,
    private val height: String,
    val body: String,
) {
    /** The output size, given the size of every texture made so far. */
    fun outputSize(sizes: Map<String, TextureSize>): TextureSize =
        TextureSize(evaluate(width, sizes), evaluate(height, sizes))

    /** Sizes are written in reverse Polish notation, such as `LUMA.w 2 *`. */
    private fun evaluate(expression: String, sizes: Map<String, TextureSize>): Int {
        val stack = ArrayDeque<Float>()
        expression.split(' ').filter(String::isNotBlank).forEach { token ->
            when (token) {
                "*" -> stack.addLast(stack.removeLast() * stack.removeLast())
                "/" -> stack.removeLast().let { divisor -> stack.addLast(stack.removeLast() / divisor) }
                else -> stack.addLast(token.toFloatOrNull() ?: textureSide(token, sizes))
            }
        }
        return stack.single().toInt()
    }

    private fun textureSide(token: String, sizes: Map<String, TextureSize>): Float {
        val size = sizes.getValue(token.substringBeforeLast('.'))
        return (if (token.endsWith(".w")) size.width else size.height).toFloat()
    }
}

internal data class TextureSize(val width: Int, val height: Int)

internal fun parseShaderHooks(text: String): List<ShaderHook> {
    val hooks = mutableListOf<ShaderHook>()
    var header = mutableListOf<Pair<String, String>>()
    val body = StringBuilder()
    fun finish() {
        if (header.isNotEmpty()) hooks += shaderHook(header, body.toString())
        header = mutableListOf()
        body.clear()
    }
    text.lineSequence().forEach { line ->
        if (line.startsWith("//!")) {
            if (body.isNotEmpty()) finish()
            val directive = line.removePrefix("//!")
            header += directive.substringBefore(' ') to directive.substringAfter(' ', "").trim()
        } else if (header.isNotEmpty()) {
            body.appendLine(line)
        }
    }
    finish()
    return hooks
}

private fun shaderHook(header: List<Pair<String, String>>, body: String): ShaderHook {
    val values = header.toMap()
    // The finished picture is the one that the models work on.
    val hook = values.getValue("HOOK").replace("OUTPUT", "MAIN")
    fun String.named() = replace("HOOKED", hook)
    return ShaderHook(
        hook = hook,
        binds = header.filter { it.first == "BIND" }.map { it.second.named() },
        save = values["SAVE"]?.takeIf { it != hook },
        width = values["WIDTH"]?.named() ?: "$hook.w",
        height = values["HEIGHT"]?.named() ?: "$hook.h",
        body = body.named(),
    )
}
