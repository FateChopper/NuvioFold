package com.nuviomax.tv.motion

import android.opengl.GLES20
import android.opengl.GLES30
import com.nuviomax.tv.upscale.UpscaleGlException
import com.nuviomax.tv.upscale.checkGl
import com.nuviomax.tv.upscale.linkFullFrameProgram
import com.nuviomax.tv.upscale.requireHalfFloatTargets

/**
 * Draws the pictures between two frames of [width] by [height] with [shaders]. Every call must come from the thread
 * that owns the GL context.
 */
internal class MotionRenderer(private val width: Int, private val height: Int, private val shaders: MotionShaders) {
    private class Texture(val id: Int, val width: Int, val height: Int)

    /** One frame and its small grey versions, large to small. */
    private inner class Frame {
        val picture = texture(width, height, GLES30.GL_RGBA8)
        val grey = List(Levels) { level -> texture(width shr (2 + level), height shr (2 + level), GLES30.GL_RGBA8) }
    }

    private val made = mutableListOf<Int>()
    private val programs = HashMap<String, Int>()
    private val framebuffer = IntArray(1)
    private var before: Frame
    private var after: Frame
    private val shifts: List<Pair<Texture, Texture>>
    private val through: Pair<Texture, Texture>
    private val whole: Texture
    private var frames = 0
    private var searched = false

    init {
        try {
            requireHalfFloatTargets(needed = true)
            GLES20.glGenFramebuffers(1, framebuffer, 0)
            before = Frame()
            after = Frame()
            shifts = before.grey.map { shiftTexture(it) to shiftTexture(it) }
            through = shiftTexture(before.grey[0]) to shiftTexture(before.grey[0])
            whole = texture(1, 1, GLES30.GL_RGBA16F)
            for (source in shaders.all) programs[source] = linkFullFrameProgram(source)
            checkGl("motion setup")
        } catch (error: UpscaleGlException) {
            release()
            throw error
        }
    }

    /** Whether there are two frames to draw between. */
    val ready: Boolean get() = frames >= 2

    /** Takes the next frame of the film; it is copied, so [texture] is free again afterwards. */
    fun add(texture: Int) = keepingTarget {
        val oldest = before
        before = after
        after = oldest
        draw(shaders.half, after.picture, "GREY" to texture)
        draw(shaders.grey, after.grey[0], "FRAME" to after.picture.id)
        for (level in 1 until Levels) draw(shaders.half, after.grey[level], "GREY" to after.grey[level - 1].id)
        frames++
        searched = false
    }

    /** Forgets the frames, as after a jump in the film. */
    fun forget() {
        frames = 0
    }

    /** Draws the newest frame as it came. */
    fun drawNewest(target: Int) = keepingTarget { draw(shaders.half, target, width, height, 0f, "GREY" to after.picture.id) }

    /** Draws the picture at [time] between the two newest frames, from 0 to 1. */
    fun drawBetween(target: Int, time: Float) = keepingTarget {
        if (!searched) search()
        searched = true
        val grey = arrayOf("BEFORE" to before.grey[0].id, "AFTER" to after.grey[0].id)
        draw(shaders.through, through.first, *grey, "GUESS" to shifts[0].second.id, time = time)
        draw(shaders.settle, through.second, "GUESS" to through.first.id)
        draw(
            shaders.between, target, width, height, time,
            "BEFORE" to before.picture.id, "AFTER" to after.picture.id, "GUESS" to through.second.id, "WHOLE" to whole.id,
        )
    }

    private fun search() {
        var guess: Texture? = null
        for (level in Levels - 1 downTo 0) {
            val (raw, settled) = shifts[level]
            val pair = arrayOf("BEFORE" to before.grey[level].id, "AFTER" to after.grey[level].id)
            val coarser = guess
            if (coarser == null) {
                draw(shaders.coarse, settled, *pair)
            } else {
                draw(shaders.finer, raw, *pair, "GUESS" to coarser.id)
                draw(shaders.settle, settled, "GUESS" to raw.id)
            }
            guess = settled
        }
        draw(shaders.whole, whole, "GUESS" to shifts[0].second.id)
    }

    private inline fun keepingTarget(block: () -> Unit) {
        val target = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, target, 0)
        val blend = GLES20.glIsEnabled(GLES20.GL_BLEND)
        GLES20.glDisable(GLES20.GL_BLEND)
        block()
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, target[0])
        if (blend) GLES20.glEnable(GLES20.GL_BLEND)
        checkGl("motion")
    }

    private fun draw(source: String, into: Texture, vararg inputs: Pair<String, Int>, time: Float = 0f) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, framebuffer[0])
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, into.id, 0)
        draw(source, framebuffer[0], into.width, into.height, time, *inputs)
    }

    private fun draw(source: String, target: Int, width: Int, height: Int, time: Float, vararg inputs: Pair<String, Int>) {
        val program = programs.getValue(source)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, target)
        GLES20.glViewport(0, 0, width, height)
        GLES20.glUseProgram(program)
        inputs.forEachIndexed { unit, (name, id) ->
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(program, name), unit)
        }
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "TIME"), time)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 3)
    }

    private fun shiftTexture(like: Texture) = texture(like.width, like.height, GLES30.GL_RGBA16F)

    private fun texture(width: Int, height: Int, format: Int): Texture {
        val id = IntArray(1)
        GLES20.glGenTextures(1, id, 0)
        made += id[0]
        val safeWidth = width.coerceAtLeast(1)
        val safeHeight = height.coerceAtLeast(1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id[0])
        GLES30.glTexStorage2D(GLES20.GL_TEXTURE_2D, 1, format, safeWidth, safeHeight)
        for (filter in intArrayOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER)) {
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, filter, GLES20.GL_LINEAR)
        }
        for (wrap in intArrayOf(GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_TEXTURE_WRAP_T)) {
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, wrap, GLES20.GL_CLAMP_TO_EDGE)
        }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        return Texture(id[0], safeWidth, safeHeight)
    }

    fun release() {
        programs.values.forEach(GLES20::glDeleteProgram)
        GLES20.glDeleteTextures(made.size, made.toIntArray(), 0)
        GLES20.glDeleteFramebuffers(1, framebuffer, 0)
    }

    private companion object {
        const val Levels = 4
    }
}
