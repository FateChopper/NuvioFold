package com.nuviomax.tv.upscale

import android.content.Context
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Tracks

/**
 * Decides whether one title is upscaled, and with which model. The rules are in
 * `docs/upscaling.md`.
 *
 * ExoPlayer only accepts video effects before it opens a decoder, and the video's format is known
 * after that. So a player without effects opens the title first, and the functions that return true
 * ask for a new player. Titles that don't benefit keep the direct path to the screen.
 */
internal class Upscaler(private val mode: UpscaleMode, private val anime: Boolean, private val needsRest: () -> Boolean) {
    /** Set once the speed test is done. */
    var device: UpscaleDevice? = null
    private var request: UpscaleRequest? = null

    /** Also written from the player's GL thread. */
    @Volatile
    private var choice: UpscaleChoice? = null
    private var frameRate = 0f
    private var gaveUp = false
    private val droppedFrames = DroppedFrameWatch()

    /** True when a new player should start with [effect]. */
    val on: Boolean get() = request != null

    fun onTracks(tracks: Tracks, screenWidth: Int, screenHeight: Int): Boolean {
        val device = device ?: return false
        val videos = tracks.selectedVideos()
        if (on || gaveUp || videos.isEmpty() || mode == UpscaleMode.Off || needsRest()) return false
        val candidate = UpscaleRequest(mode, anime, screenWidth, screenHeight, device)
        if (videos.none { candidate.choose(it) is UpscaleChoice.Use }) return false
        frameRate = videos.maxOf { it.frameRate }
        request = candidate
        return true
    }

    fun effect(): UpscaleVideoEffect? {
        val request = request ?: return null
        return UpscaleVideoEffect { width, height ->
            val choice = request.choose(UpscaleVideo(width, height, frameRate, hdr = false))
            this.choice = choice
            (choice as? UpscaleChoice.Use)?.model
        }
    }

    /** Call now and then. */
    fun onTick(): Boolean = needsRest() && giveUp()

    /** Call when the player fails, because the title may still play without upscaling. */
    fun giveUp(): Boolean {
        if (!on) return false
        gaveUp = true
        request = null
        return true
    }

    fun onDroppedFrames(count: Int): Boolean {
        val request = request ?: return false
        val slow = (choice as? UpscaleChoice.Use)?.model ?: return false
        if (!droppedFrames.onDropped(count, SystemClock.elapsedRealtime())) return false
        val lighter = request.copy(tooSlow = request.tooSlow + slow)
        val hasLighter = UpscaleModel.entries.any { it !in lighter.tooSlow && it.bytesPerPixel < slow.bytesPerPixel }
        gaveUp = !hasLighter
        this.request = lighter.takeIf { hasLighter }
        return true
    }
}

private fun Tracks.selectedVideos(): List<UpscaleVideo> =
    groups.filter { it.type == C.TRACK_TYPE_VIDEO }.flatMap { group ->
        (0 until group.length).filter(group::isTrackSelected).map { index ->
            val format = group.getTrackFormat(index)
            UpscaleVideo(format.width, format.height, format.frameRate.coerceAtLeast(0f), format.isHdr())
        }
    }

private val DolbyVisionCodecs = listOf("dvhe", "dvh1", "dvav", "dva1", "dav1")

private fun Format.isHdr(): Boolean =
    sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION ||
        DolbyVisionCodecs.any { it in codecs.orEmpty().lowercase() } ||
        colorInfo?.colorTransfer in listOf(C.COLOR_TRANSFER_ST2084, C.COLOR_TRANSFER_HLG)

/** One of the app's assets, as GLSL ES steps for frames of [frameSize]. */
internal fun UpscaleModel.steps(context: Context, frameSize: TextureSize): UpscaleSteps =
    buildUpscaleSteps(parseShaderHooks(context.assets.open(fileName).bufferedReader().use { it.readText() }), frameSize)
