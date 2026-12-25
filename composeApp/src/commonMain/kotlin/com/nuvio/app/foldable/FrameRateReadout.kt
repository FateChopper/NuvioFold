package com.nuvio.app.foldable

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable

/** The display's current refresh rate and the frames drawn and late since the readout opened. */
@Immutable
internal data class FrameRateSample(val refreshHz: Float, val frames: Int, val late: Int)

/** Counts frames: a frame is late when it took longer than its deadline (one refresh period). */
internal class LateFrameCounter {
    var frames = 0
        private set
    var late = 0
        private set

    fun frame(durationNs: Long, deadlineNs: Long) {
        frames++
        if (durationNs > deadlineNs) late++
    }
}

/**
 * Measures while composed, updating about twice a second; null where the platform can't measure. Nothing is logged or
 * kept after it leaves composition.
 */
@Composable
internal expect fun rememberFrameRateSample(): FrameRateSample?
