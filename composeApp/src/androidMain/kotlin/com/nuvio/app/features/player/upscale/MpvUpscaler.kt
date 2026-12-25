package com.nuvio.app.features.player.upscale

import android.content.Context
import android.os.SystemClock
import android.util.Log
import java.io.IOException

private const val TAG = "MpvUpscaler"

/** The parts of libmpv the upscaler uses. Calls come from the libmpv thread. */
internal interface MpvProperties {
    fun get(name: String): String?
    fun set(name: String, value: String)
}

/** Keeps libmpv's shader list right for the current video and window. Unlike ExoPlayer, libmpv can switch at any time. */
internal class MpvUpscaler(
    private val request: UpscaleRequest,
    private val hardwareDecodingEnabled: Boolean,
    private val modelPath: (UpscaleModel) -> String,
    private val needsRest: () -> Boolean,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    constructor(context: Context, mode: UpscaleMode, anime: Boolean, device: UpscaleDevice, hardwareDecodingEnabled: Boolean) :
        this(
            UpscaleRequest(mode, anime, 0, 0, device), hardwareDecodingEnabled,
            { it.file(context).path }, context::needsRestFromUpscaling,
        )

    @Volatile
    var choice: UpscaleChoice? = null
        private set
    private var tooSlow = emptySet<UpscaleModel>()
    private var resting = false
    private var copiesFrames = false
    private var droppedSoFar = 0
    private val droppedFrames = DroppedFrameWatch()

    /** Call about once a second. */
    fun update(mpv: MpvProperties) {
        val video = video(mpv) ?: return
        val width = mpv.int("osd-width")
        val height = mpv.int("osd-height")
        if (width <= 0 || height <= 0) return
        watchDroppedFrames(mpv)
        resting = resting || needsRest()
        val next = if (resting) {
            UpscaleChoice.Resting
        } else {
            request.copy(outputWidth = width, outputHeight = height, tooSlow = tooSlow).choose(video)
        }
        if (next == choice) return
        val path = try {
            (next as? UpscaleChoice.Use)?.model?.let(modelPath)
        } catch (error: IOException) {
            Log.w(TAG, "Could not unpack the model", error)
            return
        }
        copyFrames(mpv, path != null)
        mpv.set("glsl-shaders", path.orEmpty())
        droppedFrames.reset()
        choice = next
    }

    /** Android's direct decoder output reaches mpv as finished RGB, which brightness models can't hook into. */
    private fun copyFrames(mpv: MpvProperties, copy: Boolean) {
        if (!hardwareDecodingEnabled || copy == copiesFrames) return
        if (copy && mpv.get("hwdec-current") != "mediacodec") return
        mpv.set("hwdec", if (copy) "mediacodec-copy" else "auto")
        copiesFrames = copy
    }

    private fun watchDroppedFrames(mpv: MpvProperties) {
        val dropped = mpv.int("frame-drop-count")
        // The count starts over with every file.
        val added = (dropped - droppedSoFar).coerceAtLeast(0)
        droppedSoFar = dropped
        val slow = (choice as? UpscaleChoice.Use)?.model ?: return
        if (added > 0 && droppedFrames.onDropped(added, clock())) tooSlow = tooSlow + slow
    }

    private fun video(mpv: MpvProperties): UpscaleVideo? {
        val width = mpv.int("video-params/w")
        val height = mpv.int("video-params/h")
        if (width <= 0 || height <= 0) return null
        return UpscaleVideo(
            width = width,
            height = height,
            frameRate = mpv.get("container-fps")?.toFloatOrNull() ?: 0f,
            hdr = mpv.get("video-params/gamma") in setOf("pq", "hlg"),
        )
    }

    private fun MpvProperties.int(name: String): Int = get(name)?.toIntOrNull() ?: 0
}
