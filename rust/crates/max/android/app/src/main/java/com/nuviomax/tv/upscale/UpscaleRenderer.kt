package com.nuviomax.tv.upscale

import android.opengl.GLES20
import android.opengl.GLES30

internal class UpscaleGlException(message: String) : Exception(message)

/**
 * Runs a model's [steps] on the current GL context. Every call must come from the thread that owns
 * the context. The caller's framebuffer receives the result.
 */
internal class UpscaleRenderer(private val plan: UpscaleSteps) {
    private val programs = IntArray(plan.steps.size)
    private val textures = IntArray(plan.slotSizes.size)
    private val framebuffer = IntArray(1)

    init {
        try {
            requireSupport()
            plan.steps.forEachIndexed { index, step -> programs[index] = linkProgram(step) }
            createTextures()
            GLES20.glGenFramebuffers(1, framebuffer, 0)
            checkGl("setup")
        } catch (error: UpscaleGlException) {
            release()
            throw error
        }
    }

    private fun requireSupport() = requireHalfFloatTargets(needed = plan.slotSizes.isNotEmpty())

    private fun createTextures() {
        GLES20.glGenTextures(textures.size, textures, 0)
        plan.slotSizes.forEachIndexed { index, size ->
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[index])
            GLES30.glTexStorage2D(GLES20.GL_TEXTURE_2D, 1, GLES30.GL_RGBA16F, size.width, size.height)
            for (filter in intArrayOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER)) {
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, filter, GLES20.GL_LINEAR)
            }
            for (wrap in intArrayOf(GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_TEXTURE_WRAP_T)) {
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, wrap, GLES20.GL_CLAMP_TO_EDGE)
            }
        }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
    }

    fun draw(frameTexture: Int) {
        val target = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, target, 0)
        val blend = GLES20.glIsEnabled(GLES20.GL_BLEND)
        GLES20.glDisable(GLES20.GL_BLEND)
        plan.steps.forEachIndexed { index, step ->
            GLES20.glUseProgram(programs[index])
            step.inputs.entries.forEachIndexed { unit, (name, slot) ->
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, if (slot == UpscaleStep.FRAME_SLOT) frameTexture else textures[slot])
                GLES20.glUniform1i(GLES20.glGetUniformLocation(programs[index], name), unit)
            }
            drawStep(step, target[0])
        }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, target[0])
        if (blend) GLES20.glEnable(GLES20.GL_BLEND)
        checkGl("draw")
    }

    private fun drawStep(step: UpscaleStep, target: Int) {
        if (step.slot == UpscaleStep.OUTPUT_SLOT) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, target)
        } else {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, framebuffer[0])
            GLES20.glFramebufferTexture2D(
                GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, textures[step.slot], 0,
            )
        }
        GLES20.glViewport(0, 0, step.size.width, step.size.height)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 3)
    }

    fun release() {
        programs.forEach { if (it != 0) GLES20.glDeleteProgram(it) }
        GLES20.glDeleteTextures(textures.size, textures, 0)
        GLES20.glDeleteFramebuffers(1, framebuffer, 0)
    }
}

/** Throws where the GPU can't draw into the textures a network or a motion search keeps its numbers in. */
internal fun requireHalfFloatTargets(needed: Boolean) {
    val version = IntArray(2)
    GLES20.glGetIntegerv(GLES30.GL_MAJOR_VERSION, version, 0)
    GLES20.glGetIntegerv(GLES30.GL_MINOR_VERSION, version, 1)
    // GLES 2 contexts reject both queries, which leaves the version at zero.
    while (GLES20.glGetError() != GLES20.GL_NO_ERROR) Unit
    val level = version[0] * 10 + version[1]
    if (level < 30) throw UpscaleGlException("OpenGL ES 3 is missing")
    if (!needed) return
    val extensions = GLES20.glGetString(GLES20.GL_EXTENSIONS).orEmpty()
    val halfFloatTargets = level >= 32 ||
        "GL_EXT_color_buffer_half_float" in extensions || "GL_EXT_color_buffer_float" in extensions
    if (!halfFloatTargets) throw UpscaleGlException("No half-float render targets")
}

private fun linkProgram(step: UpscaleStep): Int = linkFullFrameProgram(step.source)

/** A program that draws [fragment] over the whole target. */
internal fun linkFullFrameProgram(fragment: String): Int {
    val shaders = listOf(
        compileShader(GLES20.GL_VERTEX_SHADER, UPSCALE_VERTEX_SOURCE),
        compileShader(GLES20.GL_FRAGMENT_SHADER, fragment),
    )
    val program = GLES20.glCreateProgram()
    shaders.forEach { GLES20.glAttachShader(program, it) }
    GLES20.glLinkProgram(program)
    shaders.forEach(GLES20::glDeleteShader)
    val linked = IntArray(1)
    GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linked, 0)
    if (linked[0] == GLES20.GL_TRUE) return program
    val log = GLES20.glGetProgramInfoLog(program)
    GLES20.glDeleteProgram(program)
    throw UpscaleGlException("Link failed: $log")
}

private fun compileShader(type: Int, source: String): Int {
    val shader = GLES20.glCreateShader(type)
    GLES20.glShaderSource(shader, source)
    GLES20.glCompileShader(shader)
    val compiled = IntArray(1)
    GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
    if (compiled[0] == GLES20.GL_TRUE) return shader
    val log = GLES20.glGetShaderInfoLog(shader)
    GLES20.glDeleteShader(shader)
    throw UpscaleGlException("Compile failed: $log")
}

internal fun checkGl(stage: String) {
    val error = GLES20.glGetError()
    if (error != GLES20.GL_NO_ERROR) throw UpscaleGlException("GL error 0x${error.toString(16)} in $stage")
}
