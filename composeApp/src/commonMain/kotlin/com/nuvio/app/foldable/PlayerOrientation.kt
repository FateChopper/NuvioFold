package com.nuvio.app.foldable

/** What the player asks of the activity's orientation. */
internal enum class PlayerOrientationLock { Landscape, Sensor, None }

/** Large screens since Android 16 (sw ≥ 600 dp, target SDK 36) ignore orientation requests, so none is made there. */
private const val LargeScreenMinWidthDp = 600

/**
 * The player's orientation request: none in multi-window or on a large screen, follow the sensor when half-opened
 * (so a tabletop or book hold keeps its hinge axis), landscape otherwise.
 */
internal fun playerOrientationLock(
    smallestScreenWidthDp: Int,
    inMultiWindow: Boolean,
    halfOpened: Boolean,
): PlayerOrientationLock = when {
    inMultiWindow || smallestScreenWidthDp >= LargeScreenMinWidthDp -> PlayerOrientationLock.None
    halfOpened -> PlayerOrientationLock.Sensor
    else -> PlayerOrientationLock.Landscape
}
