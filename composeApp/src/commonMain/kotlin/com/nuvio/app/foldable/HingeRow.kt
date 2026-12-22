package com.nuvio.app.foldable

import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Ends this layout before a vertical hinge that crosses it, [gap] clear of the hinge's start edge. Reports
 * constraints.maxWidth when bounded (no oscillation, r004 CR #1). No-op without a vertical hinge.
 */
@Composable
fun Modifier.endBeforeVerticalHinge(gap: Dp = 16.dp): Modifier {
    if (!hasVerticalHinge()) return this
    val hinge = rememberHingeSpan()
    return then(hinge.modifier).layout { measurable, constraints ->
        val width = constraints.maxWidth
        val span = if (constraints.hasBoundedWidth) with(hinge) { verticalIn(width) } else null
        if (span == null) {
            val placeable = measurable.measure(constraints)
            return@layout layout(placeable.width, placeable.height) { placeable.place(0, 0) }
        }
        val startSide = if (layoutDirection == LayoutDirection.Ltr) span.first else width - span.end
        val maxWidth = (startSide - gap.roundToPx()).coerceIn(0, width)
        val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = maxWidth))
        layout(width, placeable.height) { placeable.placeRelative(0, 0) }
    }
}

/**
 * A LazyRow whose cards rest with a gap on a vertical hinge. Null without one.
 *
 * The card width and, if that is not enough, the gap are chosen so a gap is centred on the hinge at scroll 0 (see
 * [hingeAlignedPitch]), flings snap to a card start, and the end padding makes the scroll range a whole number of
 * card pitches, so the row stays aligned wherever it rests.
 */
@Composable
fun rememberHingeAlignedRow(
    state: LazyListState,
    baseCardWidth: Dp,
    baseSpacing: Dp,
    contentPadding: Dp,
): HingeAlignedRow? {
    if (!hasVerticalHinge()) return null
    val hinge = rememberHingeSpan()
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val snap = rememberSnapFlingBehavior(state, SnapPosition.Start)
    return remember(hinge, snap, baseCardWidth, baseSpacing, contentPadding, density, layoutDirection) {
        HingeAlignedRow(hinge, snap, baseCardWidth, baseSpacing, contentPadding, density, layoutDirection)
    }
}

@Stable
class HingeAlignedRow internal constructor(
    hinge: HingeSpan,
    /** Snaps flings to a card start, so a row that starts hinge-aligned stays so. */
    val flingBehavior: FlingBehavior,
    baseCardWidth: Dp,
    baseSpacing: Dp,
    private val contentPadding: Dp,
    private val density: Density,
    layoutDirection: LayoutDirection,
) {
    private var rowWidth by mutableIntStateOf(0)

    private val pitch: State<RowPitch?> = derivedStateOf {
        with(density) {
            val span = with(hinge) { verticalIn(rowWidth) } ?: return@derivedStateOf null
            val hingeCentre = if (layoutDirection == LayoutDirection.Ltr) {
                (span.first + span.end) / 2f
            } else {
                rowWidth - (span.first + span.end) / 2f
            }
            hingeAlignedPitch(
                distance = hingeCentre - contentPadding.roundToPx(),
                baseWidth = baseCardWidth.toPx(),
                minSpacing = maxOf(baseSpacing.toPx(), span.end - span.first + 2 * HingeClearance.toPx()),
            )
        }
    }

    /** Goes on the LazyRow: records its position and width. */
    val rowModifier: Modifier = hinge.modifier.onSizeChanged { rowWidth = it.width }

    /** Goes on each card: sets the hinge-aligned width. */
    val cardModifier: Modifier = Modifier.layout { measurable, constraints ->
        val width = pitch.value?.cardWidth?.roundToInt()
        val placeable = measurable.measure(
            if (width == null) constraints else constraints.copy(minWidth = width, maxWidth = width),
        )
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }

    /** The gap between cards. It changes once, when the row is first placed. */
    val spacing: Dp by derivedStateOf { pitch.value?.spacing?.let { with(density) { it.toDp() } } ?: baseSpacing }

    /**
     * The row's content padding for [itemCount] cards: the row's padding on both sides, plus at the end what makes
     * the scroll range a whole number of pitches. Like [spacing], it changes once, when the row is first placed.
     */
    fun contentPaddingFor(itemCount: Int): PaddingValues = with(density) {
        val cardWidth = pitch.value?.cardWidth?.roundToInt() ?: return PaddingValues(horizontal = contentPadding)
        val step = cardWidth + spacing.roundToPx()
        val overflow = 2 * contentPadding.roundToPx() + itemCount * step - (step - cardWidth) - rowWidth
        val extra = if (overflow <= 0) 0 else (step - overflow % step) % step
        PaddingValues(start = contentPadding, end = contentPadding + extra.toDp())
    }
}

/** A card width and gap in px. */
internal data class RowPitch(val cardWidth: Float, val spacing: Float)

/**
 * The pitch that centres the gap after some card on [distance] px from the content start. The gap is at least
 * [minSpacing] and at most [MaxSpacingFactor] times that. The card width stays within ±10 % of [baseWidth], or ±20 %
 * where no ±10 % pitch exists; of the pitches that fit, the widest card wins (fewer, larger cards per side), then the
 * narrowest gap. Null when none fits.
 */
internal fun hingeAlignedPitch(distance: Float, baseWidth: Float, minSpacing: Float): RowPitch? =
    hingeAlignedPitch(distance, baseWidth, minSpacing, MaxWidthChange)
        ?: hingeAlignedPitch(distance, baseWidth, minSpacing, FallbackMaxWidthChange)

private fun hingeAlignedPitch(distance: Float, baseWidth: Float, minSpacing: Float, maxWidthChange: Float): RowPitch? {
    val cardsBeforeHinge = ((distance + minSpacing / 2) / (baseWidth + minSpacing)).roundToInt()
    return (cardsBeforeHinge - 1..cardsBeforeHinge + 1)
        .filter { it >= 1 }
        .mapNotNull { n ->
            // The gap after card n is centred on distance when n·width + (n - ½)·spacing = distance. Whole-px widths
            // keep it centred once layout rounds them.
            val width = floor(((distance - (n - 0.5f) * minSpacing) / n).coerceAtMost(baseWidth * (1 + maxWidthChange)))
            val spacing = (distance - n * width) / (n - 0.5f)
            RowPitch(width, spacing).takeIf {
                width >= baseWidth * (1 - maxWidthChange) && spacing in minSpacing..minSpacing * MaxSpacingFactor
            }
        }
        .minWithOrNull(compareByDescending<RowPitch> { it.cardWidth }.thenBy { it.spacing })
}

/** The clear space a hinge row keeps on each side of the hinge, so the crease never touches a card. */
internal val HingeClearance = 10.dp

private const val MaxWidthChange = 0.1f
private const val FallbackMaxWidthChange = 0.2f
private const val MaxSpacingFactor = 2f
