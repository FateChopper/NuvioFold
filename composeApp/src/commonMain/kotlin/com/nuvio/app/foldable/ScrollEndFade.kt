package com.nuvio.app.foldable

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.Density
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
): Modifier = testTag(ScrollEndFadeTag)
    .graphicsLayer {
        compositingStrategy = if (state.canScrollForward) CompositingStrategy.Offscreen else CompositingStrategy.Auto
    }
    .drawWithCache {
        val horizontal = orientation == Orientation.Horizontal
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
            if (state.canScrollForward) drawRect(fade, topLeft = topLeft, size = bandSize, blendMode = BlendMode.DstIn)
        }
    }

/** [verticalScroll] with a bottom [fadeScrollEnd], for panel columns that a short pane cuts. */
@Composable
internal fun Modifier.fadingVerticalScroll(state: ScrollState = rememberScrollState()): Modifier =
    fadeScrollEnd(state, Orientation.Vertical).verticalScroll(state)

/**
 * Start offsets for items of [widths] px, [spacing] px apart, in a row of [viewport] px that scrolls with
 * [fadeScrollEnd]. When the row overflows, the item that would cross the start of the fade band at rest starts at
 * the band instead, so each item at rest is either whole before the band or fading out inside it.
 */
internal fun Density.scrollEndFadeItemStarts(widths: List<Int>, spacing: Int, viewport: Int): List<Int> {
    val overflows = widths.sum() + spacing * (widths.size - 1) > viewport
    val bandStart = viewport - ScrollEndFadeLength.roundToPx()
    var x = 0
    return widths.mapIndexed { index, width ->
        if (overflows && index > 0 && x < bandStart && x + width > bandStart) x = bandStart
        x.also { x += width + spacing }
    }
}
