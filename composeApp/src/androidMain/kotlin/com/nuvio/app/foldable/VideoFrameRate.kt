package com.nuvio.app.foldable

import android.os.Build
import android.view.Surface

/**
 * The video's own frame rate, voted on one output surface (API 30+): the display may switch to a rate that shows it
 * evenly, but only where that switch is seamless. A rate of 0 withdraws the vote. Use from one thread (main).
 */
internal class VideoFrameRateVote(
    private val setFrameRate: (surface: Surface, fps: Float, compatibility: Int, strategy: Int) -> Unit = ::setSurfaceFrameRate,
) {
    private var surface: Surface? = null
    private var fps = 0f

    /** A new output surface; the current rate, if any, is voted on it. */
    fun attach(surface: Surface) {
        this.surface = surface
        if (fps > 0f) vote(surface, fps)
    }

    /** Before the surface is released: its vote goes with it. */
    fun detach() {
        surface = null
    }

    /** The video's frames per second; 0, NaN or a negative value clears the vote. */
    fun videoFps(value: Float) {
        val next = if (value.isFinite() && value > 0f) value else 0f
        if (next == fps) return
        fps = next
        surface?.let { vote(it, next) }
    }

    private fun vote(surface: Surface, fps: Float) {
        if (Build.VERSION.SDK_INT < 30) return
        runCatching {
            setFrameRate(surface, fps, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE, Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS)
        }
    }
}

private fun setSurfaceFrameRate(surface: Surface, fps: Float, compatibility: Int, strategy: Int) {
    when {
        Build.VERSION.SDK_INT >= 31 -> surface.setFrameRate(fps, compatibility, strategy)
        // API 30's two-argument call is documented to switch only when seamless.
        // API 30 has no strategy argument; API 31 documents this call as its ONLY_IF_SEAMLESS default.
        Build.VERSION.SDK_INT == 30 -> surface.setFrameRate(fps, compatibility)
    }
}
