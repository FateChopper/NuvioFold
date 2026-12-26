package com.nuviomax.tv.motion

import android.content.Context
import android.opengl.GLES20
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.GlObjectsProvider
import androidx.media3.common.GlTextureInfo
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import com.nuviomax.tv.upscale.UpscaleGlException
import java.util.concurrent.Executor

private const val TAG = "SmoothMotion"

/** Fills in pictures between the frames of ExoPlayer's video. Both numbers are read for every frame. */
@OptIn(UnstableApi::class)
internal class MotionVideoEffect(
    /** Pictures a second for the viewer. 0 leaves the film as it is. */
    private val rate: () -> Float,
    private val speed: () -> Float,
    /** Told how many there really are, on the player's GL thread. */
    private val onFilled: (Float) -> Unit,
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        MotionShaderProgram(context, if (useHdr) { { 0f } } else rate, speed, useHdr, onFilled)
}

@OptIn(UnstableApi::class)
private class MotionShaderProgram(
    private val context: Context,
    private val rate: () -> Float,
    private val speed: () -> Float,
    private val precise: Boolean,
    private val onFilled: (Float) -> Unit,
) : GlShaderProgram {
    private var input = object : GlShaderProgram.InputListener {} as GlShaderProgram.InputListener
    private var output = object : GlShaderProgram.OutputListener {} as GlShaderProgram.OutputListener
    private var errors = GlShaderProgram.ErrorListener { }
    private var errorExecutor = Executor(Runnable::run)

    private var renderer: MotionRenderer? = null
    private var cost = MotionCost(0f, 0f)
    private var width = 0
    private var height = 0
    private val free = ArrayDeque<GlTextureInfo>()
    private val used = mutableListOf<GlTextureInfo>()

    /** Those that still need a free texture. The next frame is only asked for after them. */
    private val waiting = ArrayDeque<MotionPicture>()
    private var lastUs = NO_TIME
    private var asked = false
    private var ends = false

    override fun setInputListener(inputListener: GlShaderProgram.InputListener) {
        input = inputListener
        asked = false
        goOn()
    }

    override fun setOutputListener(outputListener: GlShaderProgram.OutputListener) {
        output = outputListener
    }

    override fun setErrorListener(executor: Executor, errorListener: GlShaderProgram.ErrorListener) {
        errorExecutor = executor
        errors = errorListener
    }

    override fun queueInputFrame(glObjectsProvider: GlObjectsProvider, inputTexture: GlTextureInfo, presentationTimeUs: Long) {
        asked = false
        guarded(presentationTimeUs) {
            if (inputTexture.width != width || inputTexture.height != height) configure(glObjectsProvider, inputTexture)
            val renderer = checkNotNull(renderer)
            renderer.add(inputTexture.texId)
            input.onInputFrameProcessed(inputTexture)
            waiting += if (renderer.ready && lastUs != NO_TIME) between(lastUs, presentationTimeUs) else listOf(MotionPicture(presentationTimeUs, 1f))
            lastUs = presentationTimeUs
        }
        goOn()
    }

    private fun between(lastUs: Long, nowUs: Long): List<MotionPicture> {
        val pace = speed()
        val film = 1_000_000f * pace / (nowUs - lastUs).coerceAtLeast(1)
        val now = cost.affordable(rate(), film)
        return motionPictures(lastUs, nowUs, now, pace).also { onFilled(if (it.size == 1 && it[0].between == 1f) 0f else now) }
    }

    /** Draws what waits as long as there is room, then asks for the next frame. */
    private fun goOn() {
        while (waiting.isNotEmpty() && free.isNotEmpty()) {
            val picture = waiting.removeFirst()
            guarded(picture.timeUs) {
                val texture = free.removeFirst()
                used += texture
                val renderer = checkNotNull(renderer)
                if (picture.between > 0.98f) renderer.drawNewest(texture.fboId) else renderer.drawBetween(texture.fboId, picture.between)
                output.onOutputFrameAvailable(texture, picture.timeUs)
            }
        }
        if (waiting.isNotEmpty()) return
        if (ends) {
            ends = false
            output.onCurrentOutputStreamEnded()
        }
        if (asked) return
        asked = true
        input.onReadyToAcceptInputFrame()
    }

    private inline fun guarded(timeUs: Long, block: () -> Unit) {
        val error = try {
            return block()
        } catch (error: UpscaleGlException) {
            error
        } catch (error: GlUtil.GlException) {
            error
        }
        errorExecutor.execute { errors.onError(VideoFrameProcessingException(error, timeUs)) }
    }

    private fun configure(provider: GlObjectsProvider, frame: GlTextureInfo) {
        renderer?.release()
        renderer = null
        (free + used).forEach { it.release() }
        free.clear()
        used.clear()
        waiting.clear()
        width = frame.width
        height = frame.height
        lastUs = NO_TIME
        val shaders = context.assets.open("motion.glsl").bufferedReader().use { MotionShaders.parse(it.readText()) }
        val drawer = MotionRenderer(width, height, shaders)
        renderer = drawer
        // The player hands pictures to the screen about every 10 ms, and by then the next ones have to be there.
        repeat(if (rate() > 100f) 8 else 5) {
            free += provider.createBuffersForTexture(GlUtil.createTexture(width, height, /* useHighPrecisionColorComponents = */ precise), width, height)
        }
        cost = measure(drawer, frame.texId, free.first().fboId)
        Log.i(TAG, "$width × $height takes $cost ms")
    }

    /** The first rounds also wake the GPU up and finish its programs, so the best one counts. */
    private fun measure(renderer: MotionRenderer, frame: Int, target: Int): MotionCost {
        fun milliseconds(block: () -> Unit): Float {
            val start = System.nanoTime()
            block()
            GLES20.glFinish()
            return (System.nanoTime() - start) / 1e6f
        }
        val rounds = List(4) {
            val search = milliseconds {
                renderer.add(frame)
                renderer.add(frame)
                renderer.drawBetween(target, 0.4f)
            }
            search to milliseconds { repeat(2) { renderer.drawBetween(target, 0.6f) } } / 2
        }
        renderer.forget()
        val picture = rounds.minOf { it.second }
        return MotionCost(search = (rounds.minOf { it.first } - picture).coerceAtLeast(0f), picture)
    }

    override fun releaseOutputFrame(outputTexture: GlTextureInfo) {
        if (!used.remove(outputTexture)) return
        free += outputTexture
        goOn()
    }

    override fun signalEndOfCurrentInputStream() {
        ends = true
        if (waiting.isEmpty()) {
            ends = false
            output.onCurrentOutputStreamEnded()
        }
    }

    override fun flush() {
        free += used
        used.clear()
        waiting.clear()
        ends = false
        renderer?.forget()
        lastUs = NO_TIME
        input.onFlush()
        asked = false
        goOn()
    }

    override fun release() {
        renderer?.release()
        renderer = null
        try {
            (free + used).forEach { it.release() }
            free.clear()
            used.clear()
            GlUtil.checkGlError()
        } catch (error: GlUtil.GlException) {
            throw VideoFrameProcessingException(error)
        }
    }

    private companion object {
        const val NO_TIME = Long.MIN_VALUE
    }
}
