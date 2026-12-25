package com.nuvio.app.features.player.upscale

import android.content.Context
import android.os.Build
import android.os.PowerManager

/**
 * True while battery saver is on or the device is hot enough to slow itself down. Upscaling that
 * stops for this stays off until the next video, so it doesn't switch back and forth.
 */
internal fun Context.needsRestFromUpscaling(): Boolean {
    val power = getSystemService(PowerManager::class.java) ?: return false
    val hot = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
        power.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
    return hot || power.isPowerSaveMode
}
