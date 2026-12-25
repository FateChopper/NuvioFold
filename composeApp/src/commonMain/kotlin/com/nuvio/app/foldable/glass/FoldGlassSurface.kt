package com.nuvio.app.foldable.glass

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState

/** Glass behind [content], clipped to [style]'s corner radius: rememberFoldGlassTier(requested, hazeState != null), then FoldGlassLayer. */
@Composable
internal fun FoldGlassSurface(
    style: FoldGlassStyle,
    hazeState: HazeState?,
    modifier: Modifier = Modifier,
    requested: FoldGlassTier = FoldGlassTier.Liquid,
    pill: FoldGlassPill? = null,
    content: @Composable BoxScope.() -> Unit = {},
) {
    val tier = rememberFoldGlassTier(requested, hasBackdrop = hazeState != null)
    val shape = RoundedCornerShape(style.cornerRadius)
    val shadow = if (style.shadowAlpha > 0f) {
        Modifier.dropShadow(
            shape,
            Shadow(style.shadowRadius, Color.Black, offset = DpOffset(0.dp, style.shadowRadius / 4), alpha = style.shadowAlpha),
        )
    } else {
        Modifier
    }
    // Every tier fills the same box, so switching Liquid ↔ Solid never moves the content.
    Box(modifier.then(shadow).clip(shape)) {
        FoldGlassLayer(tier, style, hazeState, Modifier.matchParentSize(), pill)
        content()
    }
}

/**
 * A still panel: tint and rim, no blur of its own, clipped to [style]'s corners. [alpha] is the tint's; less than the
 * default is only for panels over something already dark enough for text (a known ambience).
 */
internal fun Modifier.foldGlassPanel(
    style: FoldGlassStyle,
    solid: Boolean,
    alpha: Float = FoldGlassTokens.FallbackAlpha,
    pill: FoldGlassPill? = null,
): Modifier = clip(RoundedCornerShape(style.cornerRadius))
    .foldGlassTint(style, if (solid) FoldGlassTier.Solid else FoldGlassTier.Tinted, pill, alpha)
