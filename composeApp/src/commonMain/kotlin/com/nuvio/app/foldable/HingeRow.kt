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
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * Ends this layout before a vertical hinge that crosses it, [gap] clear of the hinge's start edge. Reports
 * constraints.maxWidth when bounded (no oscillation, r004 CR #1). No-op without a vertical hinge.
 */
@Composable
fun Modifier.endBeforeVerticalHinge(gap: Dp = 16.dp, halfOpenedOnly: Boolean = false): Modifier {
    if (!hasVerticalHinge()) return this
    val hinge = rememberHingeSpan(halfOpenedOnly)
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
 * A LazyRow whose cards rest with a gap on a vertical hinge, [HingeClearance] clear on each side. Null without one.
 *
 * The gap is the hinge plus that clearance on each side (or [baseSpacing] if wider), and the card width is chosen so
 * the gap is centred on the hinge at scroll 0 (see [hingeAlignedPitch]). Flings snap to a card start, and the end
 * padding makes the scroll range a whole number of card pitches, so the row stays aligned wherever it rests.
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
            val clearSpacing = (span.end - span.first + 2 * HingeClearance.toPx()).roundToInt()
            hingeAlignedPitch(
                distance = hingeCentre - contentPadding.roundToPx(),
                baseWidth = baseCardWidth.toPx(),
                spacing = maxOf(baseSpacing.roundToPx(), clearSpacing),
            )
        }
    }

    /** Goes on the LazyRow: records its x and width. Only x: the row moves vertically on every frame of a page scroll. */
    val rowModifier: Modifier = hinge.sharedRowModifier.onSizeChanged { rowWidth = it.width }

    /** Goes on each card: sets the hinge-aligned width. */
    val cardModifier: Modifier = Modifier.layout { measurable, constraints ->
        val width = pitch.value?.cardWidth
        val placeable = measurable.measure(
            if (width == null) constraints else constraints.copy(minWidth = width, maxWidth = width),
        )
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }

    /** The gap between cards. It changes once, when the row is first placed. */
    val spacing: Dp by derivedStateOf { pitch.value?.spacing?.let { with(density) { it.toDp() } } ?: baseSpacing }

    /**
     * The row's content padding for [itemCount] cards: the row's padding on both sides, plus the pitch's start shift,
     * plus at the end what makes the scroll range a whole number of pitches. Like [spacing], it changes once, when
     * the row is first placed.
     */
    fun contentPaddingFor(itemCount: Int): PaddingValues = with(density) {
        val pitch = pitch.value ?: return PaddingValues(horizontal = contentPadding)
        val start = contentPadding.roundToPx() + pitch.startShift
        val step = pitch.cardWidth + pitch.spacing
        val overflow = start + contentPadding.roundToPx() + itemCount * step - pitch.spacing - rowWidth
        val extra = if (overflow <= 0) 0 else (step - overflow % step) % step
        PaddingValues(start = start.toDp(), end = contentPadding + extra.toDp())
    }
}

/** A card width, gap and start shift in whole px. */
internal data class RowPitch(val cardWidth: Int, val spacing: Int, val startShift: Int)

/**
 * The pitch that centres a [spacing] px gap after some card n on [distance] px from the content start. The card
 * width takes all the slack: of the card counts that fit, the one whose width is closest to [baseWidth] wins. Layout
 * works in whole px, so the remainder (at most n / 2 px) moves the row's start. Null when no width is within
 * [MaxWidthChange] of [baseWidth].
 */
internal fun hingeAlignedPitch(distance: Float, baseWidth: Float, spacing: Int): RowPitch? {
    val estimate = ((distance + spacing / 2f) / (baseWidth + spacing)).roundToInt()
    return (estimate - 1..estimate + 1)
        .filter { it >= 1 }
        .mapNotNull { n ->
            val width = ((distance - (n - 0.5f) * spacing) / n).roundToInt()
            val shift = (distance - n * width - (n - 0.5f) * spacing).roundToInt()
            RowPitch(width, spacing, shift).takeIf { abs(width / baseWidth - 1) <= MaxWidthChange }
        }
        .minByOrNull { abs(ln(it.cardWidth / baseWidth)) }
}

/** The clear space a hinge row keeps on each side of the hinge, so the crease never touches a card. */
internal val HingeClearance = 12.dp

private const val MaxWidthChange = 0.3f
