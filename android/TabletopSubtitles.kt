// SPDX-License-Identifier: GPL-3.0-only
package com.nuvio.app.features.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal data class CaptionBand(val top: Dp, val height: Dp, val expanded: Boolean)
internal val LocalCaptionBand = compositionLocalOf<CaptionBand?> { null }

// Use a stable layout between cues, including gaps with no text.
internal fun captionHeightDp(available: Float, expanded: Boolean = false): Float = when {
    available < 190f -> 0f
    expanded -> available
    else -> (available * 0.24f).coerceIn(68f, 116f)
}

internal fun captionCanExpand(
    controlsVisible: Boolean, locked: Boolean, panelOpen: Boolean, scrubbing: Boolean,
): Boolean = !controlsVisible && !locked && !panelOpen && !scrubbing

internal fun dimTarget(captions: Boolean, dimmed: Boolean): Float = when {
    !dimmed -> 1f
    captions -> 0f
    else -> 0.02f
}

internal fun expandAfterFade(below: Boolean, dimmed: Boolean, faded: Boolean) =
    below && dimmed && faded

internal fun captionInset(strip: Float, expanded: Boolean) = if (expanded) 0f else strip

internal data class TabletopLayout(val band: CaptionBand?, val controls: Modifier)

@Composable
internal fun rememberTabletopLayout(
    top: Dp, available: Dp, subtitles: Boolean, dimmed: Boolean,
): TabletopLayout {
    val below = subtitles && captionHeightDp(available.value) > 0f
    // The very same fade drives opacity and placement. No second timer can fire after wake.
    val opacity = animateFloatAsState(
        targetValue = dimTarget(below, dimmed),
        animationSpec = tween(durationMillis = if (dimmed) 700 else 150),
        label = "foldControlsAlpha",
    )
    val faded by remember(opacity) { derivedStateOf { opacity.value == 0f } }
    val expanded = expandAfterFade(below, dimmed, faded)
    val band = if (below) CaptionBand(top, captionHeightDp(available.value, expanded).dp, expanded) else null
    // Fully transparent controls still own the entire lower pane for the first wake tap.
    val inset = captionInset(band?.height?.value ?: 0f, expanded).dp
    val controls = Modifier.fillMaxSize().padding(top = top + inset).graphicsLayer { alpha = opacity.value }
    return TabletopLayout(band, controls)
}

@Composable
internal fun FoldSubtitleOverlay(cues: StyledSubtitleCues, style: SubtitleStyleState) {
    val band = LocalCaptionBand.current
    if (band == null) {
        StyledSubtitleOverlay(cues, style)
        return
    }
    if (cues.isEmpty) return
    val lines = remember(cues) { cues.blocks.map { it.text }.joinLines() }
    // Retain line breaks, spans and the user's font. Fit very long cues to the pane.
    Layout(
        content = { StyledSubtitleText(lines, style, scale = if (band.expanded) 1.35f else 1f) },
        modifier = Modifier.fillMaxWidth().padding(top = band.top).height(band.height)
            .clipToBounds().background(Color.Black)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(
                if (band.expanded) WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom
                else WindowInsetsSides.Horizontal
            )).padding(horizontal = 14.dp, vertical = 4.dp),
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
