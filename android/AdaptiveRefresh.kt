// SPDX-License-Identifier: GPL-3.0-only
package com.nuvio.app

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.Display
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
        if (!enabled || saving) clearHint()
        interaction()
    }

    fun focusChanged(focused: Boolean) {
        if (focused && resumed) {
            refreshDisplay()
            interaction()
        } else {
            effects.stop()
            clearHint()
        }
    }

    fun startPlayer() {
        players++
        updateSettings()
        clearHint()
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
        if (!resumed || !enabled || saving || players != 0 || rate == 0f) return
        val now = SystemClock.uptimeMillis()
        if (requested > 0f) {
            expires = now + IDLE_MS
            return
        }
        if (!activity.hasWindowFocus() || activity.isInPictureInPictureMode) return
        val window = activity.window
        val attrs = window.attributes
        if (attrs.preferredDisplayModeId != 0 || attrs.preferredRefreshRate != 0f) return
        requested = rate
        expires = now + IDLE_MS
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
        if (active) interaction()
    }

    override fun onDisplayAdded(id: Int) = refreshDisplay()
    override fun onDisplayRemoved(id: Int) = refreshDisplay()
    override fun onDisplayChanged(id: Int) = refreshDisplay()

    private companion object {
        const val IDLE_MS = 1400L
    }
}
