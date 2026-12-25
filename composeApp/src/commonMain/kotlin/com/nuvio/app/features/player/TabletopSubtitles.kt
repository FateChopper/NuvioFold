// SPDX-License-Identifier: GPL-3.0-only
package com.nuvio.app.features.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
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

/**
 * [controls] places the controls below the hinge by itself; [belowHinge] is only the caption inset and the fade, for
 * a parent that already lays the controls out in the lower half (the Alpha 8 port's animated TabletopPostureSplit).
 */
internal data class TabletopLayout(val band: CaptionBand?, val controls: Modifier, val belowHinge: Modifier)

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
    val belowHinge = Modifier.padding(top = inset).graphicsLayer { alpha = opacity.value }
    return TabletopLayout(band, controls, belowHinge)
}

internal fun foldCaptionScale(expanded: Boolean, large: Boolean): Float = when {
    !expanded -> 1f
    large -> 1.8f
    else -> 1.35f
}

/**
 * The below-hinge band's one text scale, applied once to the user's font size: Alpha's band scale (its "Text size"
 * only grows the expanded band) times our "Size on this screen" [userScale]. Nothing else in the band path scales the
 * text again; [foldCaptionFit] may only shrink it to fit the band. Exo's SubtitleView and mpv's native renderer draw no
 * text cues while the band is up (their cues come here), so their own size multiplier cannot stack on top.
 */
internal fun foldCaptionTextScale(expanded: Boolean, large: Boolean, userScale: Float): Float =
    foldCaptionScale(expanded, large) * userScale

internal fun foldCaptionFit(available: Int, measured: Int): Float =
    (available.coerceAtLeast(0).toFloat() / measured.coerceAtLeast(1)).coerceAtMost(1f)

// The panel has already excluded system insets. Align the center of the
// measured text block, lifting long translations just enough to keep every line.
internal fun foldCaptionTop(available: Int, drawn: Float, low: Boolean): Int {
    val anchor = if (low) 0.70f else 0.50f
    val room = (available - drawn).coerceAtLeast(0f)
    return (available * anchor - drawn / 2f).coerceIn(0f, room).toInt()
}

/**
 * Alpha's below-hinge caption band when [LocalCaptionBand] is set; otherwise the normal overlay. Both honour the user's
 * "Size on this screen" multiplier for the current window ([subtitleClassScale]); [scale] is the engine's PiP scale.
 */
@Composable
internal fun FoldSubtitleOverlay(
    cues: StyledSubtitleCues,
    style: SubtitleStyleState,
    scale: Float = 1f,
    inPip: Boolean = false,
) {
    val band = LocalCaptionBand.current
    if (band == null || inPip) {
        FoldStyledSubtitleOverlay(cues, style, scale = scale, inPip = inPip)
        return
    }
    val userScale = subtitleClassScale(inPip)
    if (cues.isEmpty) return
    val lines = remember(cues) { cues.blocks.map { it.text }.joinLines() }
    // Only expanded tabletop text observes these device preferences.
    val large = band.expanded && com.nuvio.app.FoldOptions.largeCaptions
    val low = band.expanded && com.nuvio.app.FoldOptions.lowCaptions
    val bandScale = foldCaptionTextScale(band.expanded, large, userScale)
    Layout(
        content = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                cues.pictures.forEach { picture ->
                    Image(picture.image, null, Modifier.fillMaxWidth(picture.width.coerceIn(0.1f, 1f)), contentScale = ContentScale.FillWidth)
                }
                if (lines.isNotEmpty()) StyledSubtitleText(lines, style, scale = bandScale)
            }
        },
        modifier = Modifier.fillMaxWidth().padding(top = band.top).height(band.height)
            .clipToBounds().background(Color.Black)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(
                if (band.expanded) WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom
                else WindowInsetsSides.Horizontal
            )).padding(horizontal = 14.dp, vertical = 4.dp),
    ) { children, constraints ->
        val row = children.single().measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
        val factor = foldCaptionFit(constraints.maxHeight, row.height)
        layout(constraints.maxWidth, constraints.maxHeight) {
            row.placeWithLayer(
                x = ((constraints.maxWidth - row.width * factor) / 2f).toInt(),
                y = foldCaptionTop(constraints.maxHeight, row.height * factor, low),
            ) {
                transformOrigin = TransformOrigin(0f, 0f)
                scaleX = factor
                scaleY = factor
            }
        }
    }
}
