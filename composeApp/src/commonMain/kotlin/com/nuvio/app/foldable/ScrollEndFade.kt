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
): Modifier = fadeEnd({ orientation }) { state.canScrollForward }

/** The end fade of [fadeScrollEnd] for a lazy list: fades the last [ScrollEndFadeLength] while more items follow. */
internal fun Modifier.fadeLazyListEnd(state: LazyListState): Modifier = fadeEnd(
    // A list never changes its axis; not observing `layoutInfo` keeps scrolling from rebuilding the fade.
    orientation = { Snapshot.withoutReadObservation { state.layoutInfo.orientation } },
    canScrollForward = { state.canScrollForward },
)

/** [orientation] is read when the fade is built, [canScrollForward] in the layer and draw phases. */
private fun Modifier.fadeEnd(
    orientation: () -> Orientation,
    canScrollForward: () -> Boolean,
): Modifier = testTag(ScrollEndFadeTag)
    .graphicsLayer {
        compositingStrategy = if (canScrollForward()) CompositingStrategy.Offscreen else CompositingStrategy.Auto
    }
    .drawWithCache {
        val horizontal = orientation() == Orientation.Horizontal
        val extent = if (horizontal) size.width else size.height
        val length = ScrollEndFadeLength.toPx().coerceAtMost(extent)
        // The faded band runs from `start` (opaque) to `start + length` (transparent) along the scroll axis.
        val reversed = horizontal && layoutDirection == LayoutDirection.Rtl
        val start = if (reversed) 0f else extent - length
        val colors = if (reversed) listOf(Color.Transparent, Color.Black) else listOf(Color.Black, Color.Transparent)
        val fade = if (horizontal) {
            Brush.horizontalGradient(colors, startX = start, endX = start + length)
        } else {
            Brush.verticalGradient(colors, startY = start, endY = start + length)
        }
        val topLeft = if (horizontal) Offset(start, 0f) else Offset(0f, start)
        val bandSize = if (horizontal) Size(length, size.height) else Size(size.width, length)
        onDrawWithContent {
            drawContent()
            if (canScrollForward()) drawRect(fade, topLeft = topLeft, size = bandSize, blendMode = BlendMode.DstIn)
        }
    }

/** [verticalScroll] with a bottom [fadeScrollEnd], for panel columns that a short pane cuts. */
@Composable
internal fun Modifier.fadingVerticalScroll(state: ScrollState = rememberScrollState()): Modifier =
    fadeScrollEnd(state, Orientation.Vertical).verticalScroll(state)
