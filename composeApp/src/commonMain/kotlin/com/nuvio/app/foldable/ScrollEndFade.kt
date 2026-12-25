package com.nuvio.app.foldable

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

internal const val ScrollEndFadeTag = "scroll-end-fade"
internal val ScrollEndFadeLength = 32.dp

/**
 * Fades the last [ScrollEndFadeLength] of a scrolling viewport while more content lies past its end, so an item cut
 * at the edge reads as "scroll for more". The end is the layout-direction end for [Orientation.Horizontal] and the
 * bottom for [Orientation.Vertical]. Apply it before `horizontalScroll(state)` / `verticalScroll(state)`.
 *
 * The fade masks the content's alpha ([BlendMode.DstIn]), so it works over any background. [state] is read only in
 * the layer and draw phases, and the offscreen layer exists only while the fade is drawn.
 */
internal fun Modifier.fadeScrollEnd(
    state: ScrollState,
    orientation: Orientation = Orientation.Horizontal,
): Modifier = fadeEnd(orientation = { orientation }, canScrollForward = { state.canScrollForward })

/** The end fade of [fadeScrollEnd] for a lazy list: fades the last [ScrollEndFadeLength] while more items follow. */
internal fun Modifier.fadeLazyListEnd(state: LazyListState): Modifier = fadeEnd(
    // A list never changes its axis; not observing `layoutInfo` keeps scrolling from rebuilding the fade.
    orientation = { Snapshot.withoutReadObservation { state.layoutInfo.orientation } },
    canScrollForward = { state.canScrollForward },
)

/**
 * [fadeLazyListEnd] plus a short start fade: while the list is scrolled away from its start, its first
 * [ScrollStartFadeLength] fades in, so a row cut under the rail title reads as scrolled away rather than as a hard
 * edge (r019 n3). The start band is shorter than the end's, so a title line just above stays crisp.
 */
internal fun Modifier.fadeLazyListEdges(state: LazyListState): Modifier = fadeEnd(
    orientation = { Snapshot.withoutReadObservation { state.layoutInfo.orientation } },
    canScrollForward = { state.canScrollForward },
    canScrollBackward = { state.canScrollBackward },
)

internal val ScrollStartFadeLength = 12.dp

/**
 * [orientation] is read when the fade is built, [canScrollForward] and [canScrollBackward] in the layer and draw
 * phases. The end band is [ScrollEndFadeLength] long, the start band [ScrollStartFadeLength].
 */
private fun Modifier.fadeEnd(
    orientation: () -> Orientation,
    canScrollForward: () -> Boolean,
    canScrollBackward: () -> Boolean = { false },
): Modifier = testTag(ScrollEndFadeTag)
    .graphicsLayer {
        val fading = canScrollForward() || canScrollBackward()
        compositingStrategy = if (fading) CompositingStrategy.Offscreen else CompositingStrategy.Auto
    }
    .drawWithCache {
        val horizontal = orientation() == Orientation.Horizontal
        val reversed = horizontal && layoutDirection == LayoutDirection.Rtl
        val extent = if (horizontal) size.width else size.height
        val endLength = ScrollEndFadeLength.toPx().coerceAtMost(extent)
        val startLength = ScrollStartFadeLength.toPx().coerceAtMost(extent)
        // Each band runs from `from` to `from + length` along the axis, in drawing coordinates (left/top first).
        fun band(from: Float, length: Float, opaqueFirst: Boolean): FadeBand {
            val opaque = listOf(Color.Black, Color.Transparent)
            val colors = if (opaqueFirst) opaque else opaque.reversed()
            val brush = if (horizontal) {
                Brush.horizontalGradient(colors, startX = from, endX = from + length)
            } else {
                Brush.verticalGradient(colors, startY = from, endY = from + length)
            }
            val topLeft = if (horizontal) Offset(from, 0f) else Offset(0f, from)
            val bandSize = if (horizontal) Size(length, size.height) else Size(size.width, length)
            return FadeBand(brush, topLeft, bandSize)
        }
        val end = if (reversed) {
            band(0f, endLength, opaqueFirst = false)
        } else {
            band(extent - endLength, endLength, opaqueFirst = true)
        }
        val start = if (reversed) {
            band(extent - startLength, startLength, opaqueFirst = true)
        } else {
            band(0f, startLength, opaqueFirst = false)
        }
        onDrawWithContent {
            drawContent()
            if (canScrollForward()) drawRect(end.brush, end.topLeft, end.size, blendMode = BlendMode.DstIn)
            if (canScrollBackward()) drawRect(start.brush, start.topLeft, start.size, blendMode = BlendMode.DstIn)
        }
    }

private class FadeBand(val brush: Brush, val topLeft: Offset, val size: Size)

/** [verticalScroll] with a bottom [fadeScrollEnd], for panel columns that a short pane cuts. */
@Composable
internal fun Modifier.fadingVerticalScroll(state: ScrollState = rememberScrollState()): Modifier =
    fadeScrollEnd(state, Orientation.Vertical).verticalScroll(state)
