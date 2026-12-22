package com.nuvio.app.features.home.components

import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.LocalFoldPosture
import com.nuvio.app.foldable.hasVerticalHinge
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Narrows the layout it is applied to so that it ends [gap] before a vertical hinge crossing it, keeping its
 * reported width; the content stays at the start edge. Without a vertical hinge it changes nothing.
 */
@Composable
internal fun Modifier.endBeforeVerticalHinge(gap: Dp = 16.dp): Modifier {
    val tracker = rememberHingeTracker() ?: return this
    return then(tracker.modifier).layout { measurable, constraints ->
        val hingeStart = tracker.hingeFromStart(this, layoutDirection)?.first
        val maxWidth = hingeStart?.let { (it - gap.toPx()).roundToInt().coerceIn(0, constraints.maxWidth) }
            ?: constraints.maxWidth
        val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = maxWidth))
        layout(maxOf(placeable.width, constraints.minWidth), placeable.height) { placeable.placeRelative(0, 0) }
    }
}

/**
 * A home row whose cards rest with a gap on a vertical hinge: the card width (within ±10 %) and, if that is not
 * enough, the gap are chosen so a gap is centred on the hinge at scroll 0, and flings snap to a card start, which
 * keeps it there. Null without a vertical hinge.
 */
@Composable
internal fun rememberHingeAlignedRow(
    state: LazyListState,
    baseCardWidth: Dp,
    baseSpacing: Dp,
    contentPadding: Dp,
): HingeAlignedRow? {
    val tracker = rememberHingeTracker() ?: return null
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val snap = rememberSnapFlingBehavior(state, SnapPosition.Start)
    return remember(tracker, state, snap, baseCardWidth, baseSpacing, contentPadding, density, layoutDirection) {
        val pitch = derivedStateOf {
            tracker.hingeFromStart(density, layoutDirection)?.let { (start, end) ->
                with(density) {
                    hingeAlignedPitch(
                        distance = (start + end) / 2 - contentPadding.toPx(),
                        baseWidth = baseCardWidth.toPx(),
                        baseSpacing = baseSpacing.toPx(),
                    )
                }
            }
        }
        val snapOnFling = object : NestedScrollConnection {
            override suspend fun onPreFling(available: Velocity): Velocity {
                if (pitch.value == null) return Velocity.Zero
                // Scrollable reverses horizontal drags in LTR: a fling to the left scrolls forward.
                val velocity = if (layoutDirection == LayoutDirection.Ltr) -available.x else available.x
                state.scroll { with(snap) { performFling(velocity) } }
                return available
            }
        }
        HingeAlignedRow(
            rowModifier = tracker.modifier.nestedScroll(snapOnFling),
            cardModifier = Modifier.layout { measurable, constraints ->
                val width = pitch.value?.cardWidth?.roundToInt()
                val placeable = measurable.measure(
                    if (width == null) constraints else constraints.copy(minWidth = width, maxWidth = width),
                )
                layout(placeable.width, placeable.height) { placeable.place(0, 0) }
            },
            spacing = derivedStateOf { pitch.value?.spacing?.let { with(density) { it.toDp() } } ?: baseSpacing },
        )
    }
}

@Stable
internal class HingeAlignedRow(
    /** Goes on the LazyRow: records its position and snaps flings. */
    val rowModifier: Modifier,
    /** Goes on each card: sets the hinge-aligned width. */
    val cardModifier: Modifier,
    spacing: State<Dp>,
) {
    /** The gap between cards. It changes once, when the row is first placed. */
    val spacing: Dp by spacing
}

/** A card width and gap in px. */
internal data class RowPitch(val cardWidth: Float, val spacing: Float)

/**
 * The pitch that centres the gap after some card on [distance] px from the content start, with the card width
 * within ±10 % of [baseWidth] and the gap as close to [baseSpacing] as that allows (never narrower, at most
 * [MaxSpacingFactor] times wider). Null when no such pitch exists.
 */
internal fun hingeAlignedPitch(distance: Float, baseWidth: Float, baseSpacing: Float): RowPitch? {
    val cardsBeforeHinge = ((distance + baseSpacing / 2) / (baseWidth + baseSpacing)).roundToInt()
    return (cardsBeforeHinge - 1..cardsBeforeHinge + 1)
        .filter { it >= 1 }
        .mapNotNull { n ->
            // The gap after card n is centred on distance when n·width + (n - ½)·spacing = distance.
            val width = ((distance - (n - 0.5f) * baseSpacing) / n).coerceAtMost(baseWidth * (1 + MaxWidthChange))
            val spacing = (distance - n * width) / (n - 0.5f)
            RowPitch(width, spacing).takeIf {
                width >= baseWidth * (1 - MaxWidthChange) && spacing in baseSpacing..baseSpacing * MaxSpacingFactor
            }
        }
        .minWithOrNull(compareBy<RowPitch> { it.spacing }.thenBy { abs(it.cardWidth - baseWidth) })
}

/** Where a vertical hinge crosses the layout [modifier] is applied to. Stand-in for HingeSpan, due in r005. */
@Stable
private class HingeTracker(private val hinge: DpRect) {
    private var rootLeft by mutableFloatStateOf(Float.NaN)
    private var rootRight by mutableFloatStateOf(Float.NaN)

    val modifier: Modifier = Modifier.onPlaced {
        val left = it.positionInRoot().x
        rootLeft = left
        rootRight = left + it.size.width
    }

    /** The hinge's start and end edges in px from this layout's start edge, or null if it misses the layout. */
    fun hingeFromStart(density: Density, layoutDirection: LayoutDirection): Pair<Float, Float>? {
        val left = with(density) { hinge.left.toPx() }
        val right = with(density) { hinge.right.toPx() }
        if (rootLeft.isNaN() || left <= rootLeft || right >= rootRight) return null
        return if (layoutDirection == LayoutDirection.Ltr) {
            left - rootLeft to right - rootLeft
        } else {
            rootRight - right to rootRight - left
        }
    }
}

@Composable
private fun rememberHingeTracker(): HingeTracker? {
    if (!hasVerticalHinge()) return null
    val hinge = LocalFoldPosture.current?.hinge ?: return null
    return remember(hinge) { HingeTracker(hinge) }
}

private const val MaxWidthChange = 0.1f
private const val MaxSpacingFactor = 2.5f
