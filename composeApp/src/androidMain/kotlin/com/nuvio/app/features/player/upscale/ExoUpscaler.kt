package com.nuvio.app.features.player.upscale

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

/**
 * Decides whether ExoPlayer upscales one title, and with which model.
 *
 * ExoPlayer only accepts video effects before it opens a decoder, and the video's format is known
 * after that. So a player without effects opens the title first, and [request] changing asks for a
 * new player. Titles that don't benefit keep the direct path to the screen.
 */
internal class ExoUpscaler(
    private val mode: UpscaleMode,
    private val anime: Boolean,
    private val needsRest: () -> Boolean,
    device: UpscaleDevice? = null,
) {
    var device by mutableStateOf(device)
        private set

    /** Non-null when the player must be built with [effect]. */
    var request by mutableStateOf<UpscaleRequest?>(null)
        private set

    /** Shown in Stream info. Also written from the player's GL thread. */
    @Volatile
    var choice: UpscaleChoice? = null
        private set
    private var frameRate = 0f
    private var gaveUp = false
    private val droppedFrames = DroppedFrameWatch()

    suspend fun measureDevice(context: Context) {
        device = UpscaleSpeedTest.device(context)
    }

    /** Returns true when the player must be rebuilt to upscale one of the selected [videos]. */
    fun onVideoSelected(videos: List<UpscaleVideo>, outputWidth: Int, outputHeight: Int): Boolean {
        val device = device ?: return false
        if (request != null || gaveUp || videos.isEmpty() || outputWidth <= 0 || outputHeight <= 0) return false
        if (needsRest()) {
            choice = UpscaleChoice.Resting
            return false
        }
        val candidate = UpscaleRequest(mode, anime, outputWidth, outputHeight, device)
        val choices = videos.map(candidate::choose)
        choice = choices.firstOrNull { it is UpscaleChoice.Use } ?: choices.first()
        if (choice !is UpscaleChoice.Use) return false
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

    /** Call now and then during playback. Returns true when the player must be rebuilt without upscaling. */
    fun stopIfRestNeeded(): Boolean {
        if (!needsRest()) return false
        return stop(UpscaleChoice.Resting)
    }

    /** The GPU failed while upscaling. Returns true when the player must be rebuilt without it. */
    fun giveUp(): Boolean = stop(UpscaleChoice.TooSlow)

    private fun stop(reason: UpscaleChoice): Boolean {
        if (request == null) return false
        gaveUp = true
        choice = reason
        request = null
        return true
    }

    /** Returns true when the player must be rebuilt with a lighter model, or without one. */
    fun onDroppedFrames(count: Int): Boolean {
        val request = request ?: return false
        val slow = (choice as? UpscaleChoice.Use)?.model ?: return false
        if (!droppedFrames.onDropped(count, SystemClock.elapsedRealtime())) return false
        val lighter = request.copy(tooSlow = request.tooSlow + slow)
        val hasLighter = UpscaleModel.entries.any { it !in lighter.tooSlow && it.bytesPerPixel < slow.bytesPerPixel }
        gaveUp = !hasLighter
        if (gaveUp) choice = UpscaleChoice.TooSlow
        this.request = lighter.takeIf { hasLighter }
        return true
    }
}

/** Null when upscaling is off, or [supported] is false, or this surface isn't the main player. */
@Composable
internal fun rememberExoUpscaler(sourceKey: Any, supported: Boolean): ExoUpscaler? {
    val content = LocalUpscaleContent.current
    val context = LocalContext.current.applicationContext
    val upscaler = remember(sourceKey) {
        val mode = UpscaleSettings.mode
        if (content == null || mode == UpscaleMode.Off || !supported) null else ExoUpscaler(mode, content.anime, context::needsRestFromUpscaling)
    }
    LaunchedEffect(upscaler) { upscaler?.measureDevice(context) }
    return upscaler
}
