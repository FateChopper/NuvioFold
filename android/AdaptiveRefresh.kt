// SPDX-License-Identifier: GPL-3.0-only
package com.nuvio.app

import android.animation.ValueAnimator
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.Display
import android.view.ViewTreeObserver
import androidx.core.content.ContextCompat

// Only request refresh rates supported at the current pixel dimensions. Do not
// request a resolution change or set a minimum rate that could interfere with video.
internal fun browsingRate(
    width: Int, height: Int, modes: Array<Display.Mode>, renderRates: FloatArray? = null,
): Float {
    var candidate = 0f
    var ceiling = 0f
    for (mode in modes) {
        if (mode.physicalWidth != width || mode.physicalHeight != height) continue
        val rate = mode.refreshRate
        if (rate.isFinite() && rate > ceiling) ceiling = rate
        if (rate > 60.5f && rate <= 120.1f && rate > candidate) candidate = rate
    }
    // Android 16 ARR panels may offer 120 Hz without a discrete 120 Hz mode.
    // Never infer that rate from a higher mode or a different resolution.
    if (renderRates != null) for (rate in renderRates) {
        if (rate > 60.5f && rate <= 120.1f && rate <= ceiling && rate > candidate) candidate = rate
    }
    return candidate
}

/** Main-thread-only, activity-local hint. Compose continues to use its VSYNC clock. */
internal class AdaptiveRefresh(private val activity: Activity) : DisplayManager.DisplayListener {
    private val handler = Handler(Looper.getMainLooper())
    private val effects = FoldEffects(activity, handler)
    private val power = activity.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val displays = activity.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
    private val prefs = activity.getSharedPreferences("fold_motion", Context.MODE_PRIVATE)
    private var resumed = false
    private var enabled = false
    private var saving = false
    private var players = 0
    private var rate = 0f
    private var displayId = Display.INVALID_DISPLAY
    private var requested = 0f
    private var expires = 0L
    private var drawing: ViewTreeObserver? = null
    private var lastDraw = -1L
    private var streak = 0
    private var queued = false
    private val animate = Runnable {
        queued = false
        if (drawing != null && SystemClock.uptimeMillis() - lastDraw <= TAIL_MS) {
            request(TAIL_MS)
        }
    }

    // Observe real traversals. Never schedule frames or start a polling loop.
    // A pair at 48 Hz or faster catches short automatic transitions one frame
    // earlier. Require three draws at lower cadences to ignore isolated work.
    private val motion = ViewTreeObserver.OnPreDrawListener {
        val now = SystemClock.uptimeMillis()
        val gap = now - lastDraw
        if (lastDraw < 0L || gap > FRAME_GAP_MS) streak = 0
        if (lastDraw != now && streak < 3) streak++
        lastDraw = now
        if (streak == 3 || (streak == 2 && gap in 1L..FAST_PAIR_MS)) {
            if (requested > 0f) {
                // Animator duration scale can change while the window stays
                // focused. Let the existing expiry drop the vote in that case.
                if (allowsMotion()) expires = maxOf(expires, now + TAIL_MS)
            } else if (!queued && allowsMotion()) {
                // Do not mutate window layout parameters during traversal.
                queued = true
                handler.post(animate)
            }
        }
        true
    }
    private val expire = object : Runnable {
        override fun run() {
            if (SystemClock.uptimeMillis() >= expires) clearHint()
            else handler.postAtTime(this, expires)
        }
    }

    private val preferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "boost" || key == "automatic" || key == "solid" || key == null) updateSettings()
    }
    private val powerListener = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = updateSettings()
    }

    fun resume() {
        if (resumed) return
        resumed = true
        effects.resume()
        prefs.registerOnSharedPreferenceChangeListener(preferenceListener)
        ContextCompat.registerReceiver(
            activity, powerListener, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        displays.registerDisplayListener(this, handler)
        refreshDisplay(primeTransition = false)
        updateSettings()
    }

    fun pause() {
        if (!resumed) return
        resumed = false
        FoldOptions.animationRate = 0f
        stopMotion()
        effects.pause()
        clearHint()
        prefs.unregisterOnSharedPreferenceChangeListener(preferenceListener)
        activity.unregisterReceiver(powerListener)
        displays.unregisterDisplayListener(this)
    }

    private fun updateSettings() {
        enabled = prefs.getBoolean("boost", true)
        saving = power.isPowerSaveMode
        effects.configure(resumed && players == 0,
            prefs.getBoolean("automatic", true) && !prefs.getBoolean("solid", false), saving)
        syncMotion()
        interaction()
    }

    private fun allowsMotion() = resumed && enabled && !saving && rate > 0f &&
        !activity.isInPictureInPictureMode &&
        (Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled())

    private fun syncMotion() {
        val allowed = allowsMotion()
        // The player can own a separate focused dialog. Its modifier checks the
        // dialog's own window focus and never requests a rate for the video.
        FoldOptions.animationRate = if (allowed && players > 0) rate else 0f
        if (!allowed || players != 0 || !activity.hasWindowFocus()) {
            stopMotion()
            clearHint()
            return
        }
        val observer = activity.window.decorView.viewTreeObserver
        if (drawing === observer && observer.isAlive) return
        stopMotion()
        if (observer.isAlive) {
            observer.addOnPreDrawListener(motion)
            drawing = observer
        }
    }

    private fun stopMotion() {
        drawing?.takeIf { it.isAlive }?.removeOnPreDrawListener(motion)
        drawing = null
        if (queued) handler.removeCallbacks(animate)
        queued = false
        lastDraw = -1L
        streak = 0
    }

    fun focusChanged(focused: Boolean) {
        if (focused && resumed) {
            refreshDisplay(primeTransition = false)
            updateSettings()
        } else {
            if (activity.isInPictureInPictureMode) FoldOptions.animationRate = 0f
            stopMotion()
            effects.stop()
            clearHint()
        }
    }

    fun startPlayer() {
        players++
        updateSettings()
    }

    fun pictureInPictureChanged(entered: Boolean) {
        if (entered) {
            FoldOptions.animationRate = 0f
            focusChanged(false)
        } else if (resumed) {
            refreshDisplay(primeTransition = false)
            updateSettings()
        }
    }

    fun finishPlayer() {
        if (players > 0) players--
        if (players == 0 && resumed) updateSettings()
    }

    // On the touch path only extend a deadline. No handler churn, display-mode
    // scans, preference reads or window updates for each animation frame.
    fun touch(pressed: Boolean) {
        effects.touch(pressed)
        interaction()
    }

    fun interaction() {
        if (resumed && players == 0) effects.interaction()
        request(IDLE_MS)
    }

    private fun request(duration: Long) {
        if (players != 0 || !allowsMotion()) return
        val now = SystemClock.uptimeMillis()
        if (requested > 0f) {
            expires = maxOf(expires, now + duration)
            return
        }
        if (!activity.hasWindowFocus()) return
        val window = activity.window
        val attrs = window.attributes
        if (attrs.preferredDisplayModeId != 0 || attrs.preferredRefreshRate != 0f) return
        requested = rate
        expires = now + duration
        attrs.preferredRefreshRate = requested
        window.attributes = attrs
        handler.postAtTime(expire, expires)
    }

    private fun clearHint() {
        if (requested == 0f) return
        handler.removeCallbacks(expire)
        val window = activity.window
        val attrs = window.attributes
        // A newer preference may belong to the video player.
        if (attrs.preferredRefreshRate == requested) {
            attrs.preferredRefreshRate = 0f
            window.attributes = attrs
        }
        requested = 0f
    }

    fun refreshDisplay(primeTransition: Boolean = true) {
        if (!resumed) return
        val display = activity.window.decorView.display?.takeIf { it.isValid }
        effects.rate(display?.refreshRate ?: 60f)
        val current = display?.mode
        val next = if (display != null && current != null) {
            val renderRates = if (Build.VERSION.SDK_INT >= 36 && display.hasArrSupport()) {
                display.supportedRefreshRates
            } else null
            browsingRate(current.physicalWidth, current.physicalHeight, display.supportedModes, renderRates)
        } else 0f
        val nextId = display?.displayId ?: Display.INVALID_DISPLAY
        if (next == rate && nextId == displayId) return
        // On fold/unfold the display can temporarily detach or expose only
        // 60 Hz. Prime the replacement screen before its first transition,
        // even when there was no active vote left on the previous display.
        val remaining = if (requested > 0f) expires - SystemClock.uptimeMillis() else 0L
        val prime = requested != 0f || nextId != displayId || rate == 0f
        clearHint()
        rate = next
        displayId = nextId
        syncMotion()
        if (primeTransition && prime && next > 0f) request(maxOf(TAIL_MS, remaining))
    }

    override fun onDisplayAdded(id: Int) = refreshDisplay()
    override fun onDisplayRemoved(id: Int) = refreshDisplay()
    override fun onDisplayChanged(id: Int) = refreshDisplay()

    private companion object {
        const val IDLE_MS = 1400L
        const val FAST_PAIR_MS = 21L
        const val FRAME_GAP_MS = 42L
        const val TAIL_MS = 320L
    }
}
