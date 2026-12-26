package com.nuviomax.tv.motion

import android.os.SystemClock
import android.view.Display
import androidx.annotation.OptIn
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import com.nuviomax.tv.upscale.DroppedFrameWatch
import com.nuviomax.tv.upscale.selectedVideos

/**
 * Decides whether pictures are filled in for one title, up to [wanted] a second. As with `Upscaler`, a player without
 * effects opens the title first, and the functions that return true ask for a new player.
 *
 * It steps down by itself: `MotionVideoEffect` measures what the GPU manages, and dropped frames halve the pictures.
 */
@OptIn(UnstableApi::class)
internal class Motion(@Volatile var wanted: Int, private val needsRest: () -> Boolean) {
    /** What the TV shows a second now. */
    @Volatile
    var screen = 60f

    /** What it will show in the [mode] for this. */
    private var fastest = 60f

    @Volatile
    var speed = 1f

    /** How many pictures a second there really are, 0 when none are filled in. */
    @Volatile
    var filled = 0f
        private set

    /** The part of the rate that is still asked for after frames were dropped. */
    @Volatile
    private var share = 1f
    private var gaveUp = false
    private val droppedFrames = DroppedFrameWatch()

    /** True when a new player should start with [effect]. */
    var on = false
        private set

    private val rate get() = motionRate(screen, wanted) * share

    fun onTracks(tracks: Tracks, display: Display): Boolean {
        fastest = mode(display).refreshRate
        val videos = tracks.selectedVideos()
        if (gaveUp || videos.isEmpty()) return false
        val fits = videos.all {
            !it.hdr && it.width > 0 && it.width.toLong() * it.height <= MOST_PIXELS && filled(it.frameRate) > it.frameRate
        }
        // Another version was picked that is too large or HDR.
        if (on) return !fits && giveUp()
        on = fits && !needsRest()
        return on
    }

    fun effect(): MotionVideoEffect? = if (on) MotionVideoEffect({ rate }, { speed }, { filled = it }) else null

    /** What the upscaler has to keep up with. */
    fun filled(film: Float): Float = (motionRate(fastest, wanted) * share).takeIf { !gaveUp && it >= film * LEAST_GAIN } ?: film

    /** Of the TV's modes with the same size, the slowest that shows them all, or the quickest there is. */
    fun mode(display: Display): Display.Mode {
        val now = display.mode
        val same = display.supportedModes.filter { it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight }
        return same.filter { it.refreshRate > wanted - 1 }.minByOrNull { it.refreshRate } ?: same.maxByOrNull { it.refreshRate } ?: now
    }

    /** Call now and then. */
    fun onTick(): Boolean = on && needsRest() && giveUp()

    /** Call when the player fails, because the title may still play without this. */
    fun giveUp(): Boolean {
        gaveUp = true
        filled = 0f
        return on.also { on = false }
    }

    /** Fewer pictures, then none, then a player without this. */
    fun onDroppedFrames(count: Int): Boolean {
        // Faster playback leaves frames out by itself.
        if (!on || speed != 1f || !droppedFrames.onDropped(count, SystemClock.elapsedRealtime())) return false
        if (filled <= 0f) return giveUp()
        share = if (rate / 2 >= LEAST_RATE) share / 2 else 0f
        return false
    }

    private companion object {
        const val MOST_PIXELS = 1920L * 1200

        /** Fewer pictures than this are no smoother than a film. */
        const val LEAST_RATE = 29f
    }
}
