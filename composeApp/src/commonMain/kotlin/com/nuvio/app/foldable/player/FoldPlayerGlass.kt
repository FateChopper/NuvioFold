package com.nuvio.app.foldable.player

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import com.nuvio.app.foldable.glass.FoldGlassPill
import com.nuvio.app.foldable.glass.FoldGlassStyle
import com.nuvio.app.foldable.glass.FoldGlassTier
import com.nuvio.app.foldable.glass.FoldGlassTokens
import com.nuvio.app.foldable.glass.foldGlassPanel
import com.nuvio.app.foldable.glass.rememberFoldGlassPolicyTier
import com.nuvio.app.foldable.motion.pressScale

/**
 * The player's glass: tint and rim, never a sample of what is behind it. Video keeps its own surface, with HDR, protected
 * content and its frame rate, so the panels over it are only tinted, dark enough for white text on a white frame.
 */
@Immutable
internal data class FoldPlayerGlass(val style: FoldGlassStyle, val alpha: Float, val solid: Boolean)

@Composable
internal fun foldGlassOverVideo(): FoldPlayerGlass = glass(FoldGlassTokens.E4, FoldGlassTokens.FallbackAlpha)

/** Over the title's own light ([foldPlayerLit]), which is already blurred and dark enough for text. */
@Composable
internal fun foldGlassOverLight(): FoldPlayerGlass = glass(FoldGlassTokens.Button, FoldGlassTokens.Button.alphaFloor)

@Composable
private fun glass(style: FoldGlassStyle, alpha: Float): FoldPlayerGlass {
    val solid = rememberFoldGlassPolicyTier() == FoldGlassTier.Solid
    return remember(style, alpha, solid) { FoldPlayerGlass(style, alpha, solid) }
}

internal fun Modifier.foldPlayerGlass(glass: FoldPlayerGlass, corner: Dp = glass.style.cornerRadius, pill: FoldGlassPill? = null): Modifier =
    foldGlassPanel(glass.style.copy(cornerRadius = corner), glass.solid, glass.alpha, pill)

/** A round button of [glass]. */
@Composable
internal fun FoldPlayerButton(
    painter: Painter,
    label: String,
    glass: FoldPlayerGlass,
    size: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = Color.White,
) = FoldPlayerButton(glass, size, onClick, modifier) { Icon(painter, label, Modifier.size(size / 2), tint) }

@Composable
internal fun FoldPlayerButton(
    glass: FoldPlayerGlass,
    size: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val press = remember { MutableInteractionSource() }
    Box(
        modifier.pressScale(press).size(size).foldPlayerGlass(glass).clip(CircleShape)
            .clickable(press, LocalIndication.current, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}
