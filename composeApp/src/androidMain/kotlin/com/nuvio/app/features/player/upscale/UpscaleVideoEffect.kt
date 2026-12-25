package com.nuvio.app.features.player.upscale

import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram

private const val TAG = "VideoUpscaler"

/**
 * Upscales ExoPlayer's SDR video. [modelFor] is asked again whenever the video's size changes, as
 * adaptive streams do, and returns null for sizes to leave alone.
 */
@OptIn(UnstableApi::class)
internal class UpscaleVideoEffect(private val modelFor: (width: Int, height: Int) -> UpscaleModel?) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        UpscaleShaderProgram(context, useHdr) { width, height -> if (useHdr) null else modelFor(width, height) }
}

@OptIn(UnstableApi::class)
private class UpscaleShaderProgram(
    private val context: Context,
    useHdr: Boolean,
    private val modelFor: (width: Int, height: Int) -> UpscaleModel?,
) : BaseGlShaderProgram(/* useHighPrecisionColorComponents = */ useHdr, /* texturePoolCapacity = */ 1) {
    private var renderer: UpscaleRenderer? = null

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        renderer?.release()
        renderer = null
        val size = TextureSize(inputWidth, inputHeight)
        val plan = modelFor(inputWidth, inputHeight)?.let { model ->
            val steps = model.steps(context, size)
            // A GPU that rejects the model still plays the video, only without upscaling.
            runCatching { UpscaleRenderer(steps) }
                .onSuccess { renderer = it }
                .onFailure { Log.w(TAG, "${model.label} failed on this GPU", it) }
                .getOrNull()?.let { steps }
        } ?: copySteps(size).also { steps ->
            renderer = try {
                UpscaleRenderer(steps)
            } catch (error: UpscaleGlException) {
                throw VideoFrameProcessingException(error)
            }
        }
        return Size(plan.outputSize.width, plan.outputSize.height)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            checkNotNull(renderer).draw(inputTexId)
        } catch (error: UpscaleGlException) {
            throw VideoFrameProcessingException(error, presentationTimeUs)
        }
    }

    override fun release() {
        super.release()
        renderer?.release()
        renderer = null
        try {
            GlUtil.checkGlError()
        } catch (error: GlUtil.GlException) {
            throw VideoFrameProcessingException(error)
        }
    }
}
