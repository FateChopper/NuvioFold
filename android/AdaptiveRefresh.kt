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
internal fun browsingRate(width: Int, height: Int, modes: Array<Display.Mode>): Float {
    var candidate = 0f
    for (mode in modes) {
        if (mode.physicalWidth != width || mode.physicalHeight != height) continue
        val rate = mode.refreshRate
        if (rate > 60.5f && rate <= 120.1f && rate > candidate) candidate = rate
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
    // Three adjacent draws catch automatic transitions and long flings without
    // treating a clock tick, single image load or our own window write as motion.
    private val motion = ViewTreeObserver.OnPreDrawListener {
        val now = SystemClock.uptimeMillis()
        if (lastDraw < 0L || now - lastDraw > FRAME_GAP_MS) streak = 0
        if (lastDraw != now && streak < 3) streak++
        lastDraw = now
        if (streak == 3) {
            if (requested > 0f) {
                expires = maxOf(expires, now + TAIL_MS)
            } else if (!queued) {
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
        refreshDisplay()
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
            refreshDisplay()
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
            refreshDisplay()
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
        if (!resumed || !enabled || saving || players != 0 || rate == 0f) return
        val now = SystemClock.uptimeMillis()
        if (requested > 0f) {
            expires = maxOf(expires, now + duration)
            return
        }
        if (!activity.hasWindowFocus() || !allowsMotion()) return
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

    fun refreshDisplay() {
        if (!resumed) return
        val display = activity.window.decorView.display?.takeIf { it.isValid }
        effects.rate(display?.refreshRate ?: 60f)
        val current = display?.mode
        val next = if (display != null && current != null) {
            browsingRate(current.physicalWidth, current.physicalHeight, display.supportedModes)
        } else 0f
        val nextId = display?.displayId ?: Display.INVALID_DISPLAY
        if (next == rate && nextId == displayId) return
        val active = requested != 0f
        clearHint()
        rate = next
        displayId = nextId
        syncMotion()
        if (active) interaction()
    }

    override fun onDisplayAdded(id: Int) = refreshDisplay()
    override fun onDisplayRemoved(id: Int) = refreshDisplay()
    override fun onDisplayChanged(id: Int) = refreshDisplay()

    private companion object {
        const val IDLE_MS = 1400L
        const val FRAME_GAP_MS = 42L
        const val TAIL_MS = 320L
    }
}
