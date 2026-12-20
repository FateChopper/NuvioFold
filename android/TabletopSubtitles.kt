// SPDX-License-Identifier: GPL-3.0-only
package com.nuvio.app.features.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal data class CaptionBand(val top: Dp, val height: Dp)
internal val LocalCaptionBand = compositionLocalOf<CaptionBand?> { null }

// Reserve a steady strip above the controls. Never resize video when a cue arrives.
internal fun captionHeightDp(available: Float): Float =
    if (available < 190f) 0f else (available * 0.24f).coerceIn(68f, 116f)

@Composable
internal fun FoldSubtitleOverlay(cues: StyledSubtitleCues, style: SubtitleStyleState) {
    val band = LocalCaptionBand.current
    if (band == null) {
        StyledSubtitleOverlay(cues, style)
        return
    }
    if (cues.isEmpty) return
    val lines = remember(cues) { cues.blocks.map { it.text }.joinLines() }
    // Retain line breaks, spans and the selected font. Scale only when the full
    // block is taller than the space available, including system font scaling.
    Layout(
        content = { StyledSubtitleText(lines, style) },
        modifier = Modifier.fillMaxWidth().padding(top = band.top).height(band.height)
            .clipToBounds().background(Color.Black).padding(horizontal = 14.dp, vertical = 4.dp),
    ) { children, constraints ->
        val row = children.single().measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
        val factor = (constraints.maxHeight.toFloat() / row.height.coerceAtLeast(1)).coerceAtMost(1f)
        layout(constraints.maxWidth, constraints.maxHeight) {
            row.placeWithLayer(
                x = ((constraints.maxWidth - row.width * factor) / 2f).toInt(),
                y = ((constraints.maxHeight - row.height * factor) / 2f).toInt(),
            ) {
                transformOrigin = TransformOrigin(0f, 0f)
                scaleX = factor
                scaleY = factor
            }
        }
    }
}
