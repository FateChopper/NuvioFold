package com.nuvio.app.foldable

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import com.nuvio.app.core.ui.FoldPosture
import com.nuvio.app.core.ui.LocalFoldPosture
import kotlin.math.roundToInt

/**
 * Where the window's hinge crosses one layout, in that layout's own px. The posture and the layout's position are
 * snapshot state, so a layout that queries them while measuring is relaid out when either changes, without
 * recomposing.
 */
@Stable
class HingeSpan internal constructor(
    private val posture: State<FoldPosture?>,
    private val halfOpenedOnly: Boolean,
) {
    // Separate, so a layout that only moves vertically (a row in a scrolling list) does not relayout vertical queries.
    private var rootX by mutableFloatStateOf(Float.NaN)
    private var rootY by mutableFloatStateOf(Float.NaN)

    /** Records the root position of the layout it is applied to. Apply once, to the layout that calls the queries below. */
    val modifier: Modifier = Modifier.onPlaced {
        val position = it.positionInRoot()
        rootX = position.x
        rootY = position.y
    }

    /** Records the x only, so every row of a shared grid can carry it: rows differ in y but not in x. */
    val sharedRowModifier: Modifier = Modifier.onPlaced { rootX = it.positionInRoot().x }

    /**
     * Px range [left, right) of a vertical hinge inside this layout (physical left = 0), or null if none crosses
     * (0, width) or the position is not known yet. Call from measure/layout or a derivedStateOf, never from
     * composition. A zero-width crease gives an empty range whose [first] is the crease and [end] equals it.
     */
    fun Density.verticalIn(width: Int): IntRange? {
        val hinge = hinge(FoldPosture.Orientation.Vertical) ?: return null
        return crossing(hinge.left, hinge.right, rootX, width)
    }

    /**
     * Same as [verticalIn], but a layout as wide as the window ([windowWidth] px) is taken to start at x = 0 until
     * it is first placed, so it can split at the hinge on its first frame.
     */
    fun Density.verticalIn(width: Int, windowWidth: Int): IntRange? {
        val hinge = hinge(FoldPosture.Orientation.Vertical) ?: return null
        val origin = if (rootX.isNaN() && width == windowWidth) 0f else rootX
        return crossing(hinge.left, hinge.right, origin, width)
    }

    /** Same for a horizontal hinge: px range [top, bottom) inside (0, height). */
    fun Density.horizontalIn(height: Int): IntRange? {
        val hinge = hinge(FoldPosture.Orientation.Horizontal) ?: return null
        return crossing(hinge.top, hinge.bottom, rootY, height)
    }

    private fun hinge(orientation: FoldPosture.Orientation) = posture.value
        ?.takeIf { it.orientation == orientation && (it.isHalfOpened || !halfOpenedOnly) }
        ?.hinge

    private fun Density.crossing(from: Dp, to: Dp, origin: Float, size: Int): IntRange? {
        if (origin.isNaN()) return null
        val start = (from.toPx() - origin).roundToInt()
        val end = (to.toPx() - origin).roundToInt()
        return if (start > 0 && end < size) start until end else null
    }
}

/** The exclusive end of a [HingeSpan] range: the hinge's right (or bottom) edge. */
internal val IntRange.end: Int get() = last + 1

/** [halfOpenedOnly] = true ignores flat creases (book/tabletop only). */
@Composable
fun rememberHingeSpan(halfOpenedOnly: Boolean = false): HingeSpan {
    val posture = rememberUpdatedState(LocalFoldPosture.current)
    return remember(halfOpenedOnly) { HingeSpan(posture, halfOpenedOnly) }
}
