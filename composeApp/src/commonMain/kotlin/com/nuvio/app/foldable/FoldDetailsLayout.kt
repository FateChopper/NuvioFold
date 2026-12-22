package com.nuvio.app.foldable

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.LocalOnBackdrop
import com.nuvio.app.core.ui.NuvioTokens

/** Share of the width the details hero pane takes when no vertical hinge splits the window. */
internal const val DetailsHeroPaneFraction = 0.45f

/**
 * Whether the details hero gets a pane of its own: when a vertical hinge splits the window, or the window is
 * Expanded. Narrower windows keep a single column, with the hero as its first item.
 */
@Composable
internal fun detailsHeroHasOwnPane(width: Dp): Boolean =
    hasVerticalHinge() || FoldWidthClass.of(width) == FoldWidthClass.Expanded

/**
 * The details screen body over its backdrop. With a [hero], the hero stays in the start pane and [sections] scroll
 * on their own in the end pane, split at a vertical hinge (or at [fallbackStartWidth]); without one, [sections]
 * fill the screen. [onBackdrop] tells both panes whether they draw over artwork.
 */
@Composable
internal fun FoldDetailsLayout(
    onBackdrop: Boolean,
    hero: (@Composable () -> Unit)?,
    fallbackStartWidth: Dp,
    sections: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalOnBackdrop provides onBackdrop) {
        if (hero == null) {
            sections()
        } else {
            val scrim = sectionsScrimColor()
            HingeSplit(
                start = { Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { hero() } },
                end = { Box(Modifier.fillMaxSize().background(scrim)) { sections() } },
                fallbackStartWidth = fallbackStartWidth,
            )
        }
    }
}

/**
 * The end pane's scrim for a single column: fades in below [top] (px, read at draw time so scrolling never
 * recomposes), so sections that scroll up over the backdrop stay legible.
 */
@Composable
internal fun DetailsSectionsScrim(top: () -> Float, modifier: Modifier = Modifier) {
    val scrim = sectionsScrimColor()
    Box(
        modifier
            .fillMaxSize()
            .graphicsLayer { translationY = top() }
            .drawWithCache {
                val fade = Brush.verticalGradient(listOf(Color.Transparent, scrim), endY = ScrimFade.toPx())
                onDrawBehind { drawRect(fade) }
            },
    )
}

@Composable
private fun sectionsScrimColor() = MaterialTheme.colorScheme.background.copy(alpha = NuvioTokens.Opacity.strong)

private val ScrimFade = 96.dp
