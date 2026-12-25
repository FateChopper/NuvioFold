package com.nuvio.app.foldable

import android.view.Display
import kotlin.math.abs

private const val MaxPixels = 3840 * 2160
private const val RateTolerance = 0.5f
private const val ShapeTolerance = 0.02f

/**
 * The mode with the most pixels, up to 4K, among the fastest of [modes], if it is sharper than [current]. Null keeps the
 * resolution there is: it is the best already, or a sharper one would cost refresh rate.
 */
internal fun sharpestMode(current: Display.Mode, modes: Array<Display.Mode>): Display.Mode? {
    val fastest = modes.maxOfOrNull { it.refreshRate } ?: return null
    return modes
        .filter { it.refreshRate >= fastest - RateTolerance && it.pixels in current.pixels + 1..MaxPixels && it.sameShapeAs(current) }
        .maxByOrNull { it.pixels }
}

private fun Display.Mode.sameShapeAs(other: Display.Mode) =
    abs(physicalWidth.toFloat() / physicalHeight / (other.physicalWidth.toFloat() / other.physicalHeight) - 1) < ShapeTolerance

private val Display.Mode.pixels get() = physicalWidth * physicalHeight
