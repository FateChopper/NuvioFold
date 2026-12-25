package com.nuvio.app.foldable.home

import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.LocalPosterCardStyle
import com.nuvio.app.core.ui.LocalVerticalBarPadding
import com.nuvio.app.core.ui.PosterCardStyleUiState
import com.nuvio.app.foldable.glass.FoldGlassTokens

private const val LargePosterWidth = 178
private const val SmallPosterWidth = 140
private const val PosterCorner = 20

/**
 * The poster style of Home's shelves in a [width] x [height] window: larger, rounder and without the title under art that
 * already shows it. Whatever the user has chosen in Settings wins.
 */
internal fun PosterCardStyleUiState.forHomeShelves(width: Dp, height: Dp): PosterCardStyleUiState {
    val automaticWidth = if (width >= 600.dp && height >= 600.dp) LargePosterWidth else SmallPosterWidth
    val shelfWidth = if (widthChosen) widthDp else automaticWidth
    return copy(
        widthDp = shelfWidth,
        heightDp = shelfWidth * 3 / 2,
        cornerRadiusDp = if (cornerRadiusChosen) cornerRadiusDp else PosterCorner,
        hideLabelsEnabled = hidesHomeLabels,
    )
}

/** Home's page margin in a window [width] wide; beside a dock at the start, the dock's own gap makes up the rest. */
@Composable
internal fun foldHomeMargin(width: Dp): Dp {
    val bar = LocalVerticalBarPadding.current
    val direction = LocalLayoutDirection.current
    // The bar's padding moves while the dock changes sides; only which side it is on matters here.
    val atStart by remember(bar, direction) { derivedStateOf { bar.calculateStartPadding(direction) > bar.calculateEndPadding(direction) } }
    return when {
        width < 600.dp -> 20.dp
        atStart -> 24.dp
        else -> 32.dp
    }
}

/** Shows [content] with [style] posters, and secondary text bright enough for the ambient image behind it. */
@Composable
internal fun FoldHomeShelfStyle(style: PosterCardStyleUiState, content: @Composable () -> Unit) {
    val secondary = Color.White.copy(alpha = FoldGlassTokens.SecondaryContentAlpha)
    CompositionLocalProvider(LocalPosterCardStyle provides style) {
        MaterialTheme(colorScheme = MaterialTheme.colorScheme.copy(onSurfaceVariant = secondary), content = content)
    }
}
