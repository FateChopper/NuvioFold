package com.nuvio.app.foldable.details

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.LocalPosterCardStyle
import com.nuvio.app.core.ui.PosterCardStyleUiState
import com.nuvio.app.core.ui.rememberPosterCardStyleUiState
import com.nuvio.app.foldable.MiniPlayerSession
import com.nuvio.app.foldable.glass.FoldGlassBackdropHost
import com.nuvio.app.foldable.glass.FoldGlassTier
import com.nuvio.app.foldable.glass.FoldOnGlass
import com.nuvio.app.foldable.glass.LocalFoldSolidGlass
import com.nuvio.app.foldable.glass.rememberFoldGlassPolicyTier
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource

private const val PosterWidth = 124
private const val CardCorner = 20

/**
 * A title page's own style: text bright enough for the art's light behind it, larger corners and plain glass controls. While
 * the mini player floats over the page, the page is recorded as the backdrop of its glass.
 */
@Composable
internal fun FoldDetailPage(content: @Composable () -> Unit) {
    val solid = rememberFoldGlassPolicyTier() == FoldGlassTier.Solid
    val miniPlayer by MiniPlayerSession.item.collectAsStateWithLifecycle()
    val backdrop = remember { HazeState() }
    val recorded = miniPlayer != null && !solid
    if (recorded) FoldGlassBackdropHost(backdrop)
    CompositionLocalProvider(
        LocalFoldSolidGlass provides solid,
        LocalPosterCardStyle provides rememberPosterCardStyleUiState().forDetailShelves(),
    ) {
        FoldOnGlass(enabled = true) {
            Box(if (recorded) Modifier.fillMaxSize().hazeSource(backdrop) else Modifier.fillMaxSize()) { content() }
        }
    }
}

/** Whatever the user has chosen in Settings wins. */
private fun PosterCardStyleUiState.forDetailShelves(): PosterCardStyleUiState {
    val width = if (widthChosen) widthDp else PosterWidth
    return copy(
        widthDp = width,
        heightDp = width * 3 / 2,
        cornerRadiusDp = if (cornerRadiusChosen) cornerRadiusDp else CardCorner,
        hideLabelsEnabled = hidesHomeLabels,
    )
}
