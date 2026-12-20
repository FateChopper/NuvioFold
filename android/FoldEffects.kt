// SPDX-License-Identifier: GPL-3.0-only
package com.nuvio.app

import android.app.Activity
import android.os.Build
import android.os.Handler
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.Window

/** Use the existing opaque navigation style if browsing keeps missing frame deadlines. */
internal class FoldEffects(private val activity: Activity, private val handler: Handler) {
    private val policy = EffectsPolicy()
    private var observing = false
    private var eligible = false
    private var touching = false
    private var lastInput = 0L
    private var pausedAt = -1L
    private var reduced = false
    private var fallbackNs = 16_666_667L

    private val idle = object : Runnable {
        override fun run() {
            if (!observing) return
            val now = SystemClock.uptimeMillis()
            if (touching || now - lastInput < 1400L) {
                handler.postDelayed(this, (lastInput + 1400L - now).coerceAtLeast(250L))
                return
            }
            if (policy.canApply(now, lastInput, touching)) {
                reduced = true
                FoldOptions.reduced = true
            }
            stop()
        }
    }

    private val listener = Window.OnFrameMetricsAvailableListener { _, frame, _ ->
        if (observing && !policy.pending && frame.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 0L) {
            val budget = if (Build.VERSION.SDK_INT >= 31) frame.getMetric(FrameMetrics.DEADLINE) else 0L
            policy.sample(SystemClock.uptimeMillis(), frame.getMetric(FrameMetrics.TOTAL_DURATION),
                if (budget > 0L) budget else fallbackNs)
        }
    }

    fun configure(active: Boolean, automatic: Boolean, saving: Boolean) {
        if (!automatic) reduced = false
        eligible = active && automatic && !saving && !reduced
        FoldOptions.reduced = automatic && (saving || reduced)
        if (!eligible) stop()
    }

    fun rate(hz: Float) {
        fallbackNs = (1_000_000_000.0 / hz.coerceIn(24f, 240f)).toLong()
    }

    fun interaction() {
        if (!eligible || reduced) return
        lastInput = SystemClock.uptimeMillis()
        if (observing || !activity.hasWindowFocus() || activity.isInPictureInPictureMode ||
            !activity.window.decorView.isHardwareAccelerated) return
        // Some OEM windows cannot attach an observer until the first draw.
        try {
            activity.window.addOnFrameMetricsAvailableListener(listener, handler)
        } catch (_: IllegalStateException) {
            return
        }
        observing = true
        handler.postDelayed(idle, 1400L)
    }

    fun touch(active: Boolean) { touching = active }

    fun resume() {
        if (pausedAt >= 0L && SystemClock.uptimeMillis() - pausedAt > 60_000L) reduced = false
    }

    fun pause() {
        pausedAt = SystemClock.uptimeMillis()
        eligible = false
        stop()
    }

    fun stop() {
        touching = false
        if (observing) {
            observing = false
            handler.removeCallbacks(idle)
            activity.window.removeOnFrameMetricsAvailableListener(listener)
        }
        policy.clear()
    }
}
