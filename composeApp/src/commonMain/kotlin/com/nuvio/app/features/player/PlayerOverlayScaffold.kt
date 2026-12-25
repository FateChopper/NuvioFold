package com.nuvio.app.features.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.ui.unit.dp
import com.nuvio.app.foldable.glass.FoldGlassTier
import com.nuvio.app.foldable.glass.FoldOnGlass
import com.nuvio.app.foldable.glass.FoldSheetGlass
import com.nuvio.app.foldable.glass.rememberFoldGlassPolicyTier
import com.nuvio.app.foldable.motion.FoldMotion
import com.nuvio.app.foldable.motion.recedeWithBack
import com.nuvio.app.foldable.motion.rememberBackSwipe

/** On a player much taller than this, a panel keeps to this much of it, so the picture stays in view. */
private val PanelMaxHeight = 420.dp

/** A panel over the player. [atTop] on a large screen, for one whose choices show in the lower half of the picture. */
@Composable
internal fun PlayerOverlayScaffold(
    visible: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    overlayTint: Color = Color.Black.copy(alpha = 0.34f),
    contentPadding: PaddingValues = PaddingValues(),
    atTop: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val backSwipe = rememberBackSwipe(enabled = visible, onBack = onDismiss)

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(FoldMotion.fade()),
        exit = fadeOut(FoldMotion.fade()),
        modifier = modifier,
    ) {
        val interactionSource = remember { MutableInteractionSource() }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(overlayTint)
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onDismiss,
                ),
        ) {
            val height = if (maxHeight >= PanelMaxHeight * 1.7f) PanelMaxHeight else maxHeight
            Box(Modifier.align(if (atTop) Alignment.TopCenter else Alignment.BottomCenter).fillMaxWidth().height(height).recedeWithBack(backSwipe)) {
                // The glass lies under the content rather than around it, so the content keeps its place.
                FoldSheetGlass(hazeState = null, modifier = Modifier.matchParentSize().padding(8.dp), cornerRadius = 28.dp) { }
                FoldOnGlass(enabled = rememberFoldGlassPolicyTier() != FoldGlassTier.Solid, wells = true) {
                    Box(Modifier.fillMaxSize().padding(contentPadding), content = content)
                }
            }
        }
    }
}
