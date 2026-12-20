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
import androidx.compose.ui.unit.Dp
import com.nuvio.app.core.ui.LocalOnBackdrop
import com.nuvio.app.core.ui.NuvioTokens

/** Share of the width the details hero pane takes when no vertical hinge splits the window. */
internal const val DetailsHeroPaneFraction = 0.45f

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
            val scrim = MaterialTheme.colorScheme.background.copy(alpha = NuvioTokens.Opacity.strong)
            HingeSplit(
                start = { Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { hero() } },
                end = { Box(Modifier.fillMaxSize().background(scrim)) { sections() } },
                fallbackStartWidth = fallbackStartWidth,
            )
        }
    }
}
