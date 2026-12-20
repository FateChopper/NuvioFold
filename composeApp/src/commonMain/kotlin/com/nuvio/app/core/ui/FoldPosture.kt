package com.nuvio.app.core.ui

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.DpRect

/** A physical fold or hinge, with [hinge] in Dp relative to the composition root. */
data class FoldPosture(
    val state: State,
    val orientation: Orientation,
    val hinge: DpRect,
    val isSeparating: Boolean,
    val isOccluding: Boolean,
) {
    enum class State { Flat, HalfOpened }
    enum class Orientation { Horizontal, Vertical }

    val isHalfOpened: Boolean get() = state == State.HalfOpened

    /** Tabletop posture as the upstream [Fold] contract: half-opened with a horizontal hinge. */
    fun toFold(): Fold? =
        if (isHalfOpened && orientation == Orientation.Horizontal) Fold(hinge.top, hinge.bottom) else null
}

/**
 * Provided on Android only; iOS supplies [LocalFold] directly.
 * Null when the window has no folding feature (not a foldable, or folded onto the cover screen).
 */
val LocalFoldPosture = compositionLocalOf<FoldPosture?> { null }
