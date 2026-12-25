package com.nuvio.app.features.home.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import com.nuvio.app.core.ui.FoldPosterCaption
import com.nuvio.app.core.ui.FoldMissingArtwork
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.core.format.formatReleaseDateForDisplay
import com.nuvio.app.core.ui.NuvioCardDepthSurface
import com.nuvio.app.core.ui.NuvioPosterWatchedOverlay
import com.nuvio.app.features.library.LocalLibraryMembershipLookup
import com.nuvio.app.core.ui.SkeletonPoster
import com.nuvio.app.core.ui.nuvioCardDepth
import com.nuvio.app.core.ui.posterCardClickable
import com.nuvio.app.core.ui.rememberPosterLiftSource
import com.nuvio.app.core.ui.rememberPosterCardStyleUiState
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.PosterShape
import com.nuvio.app.features.watching.application.WatchingState
import com.nuvio.app.foldable.FoldGridRow
import com.nuvio.app.foldable.FoldGridState

internal fun foldPosterColumns(
    windowDp: Float, posterDp: Int, fontScale: Float, labelsVisible: Boolean,
): Int {
    // All three grids have 16 dp outer margins and 12 dp between tiles.
    // A compact phone keeps three columns if its labels still fit.
    val budget = (windowDp - 32f + 12f).coerceAtLeast(0f)
    val extra = if (labelsVisible) (fontScale - 1f).coerceIn(0f, 1f) * 64f else 0f
    val compact = (budget / (92f + extra + 12f)).toInt().coerceIn(1, 3)
    val desired = posterDp.coerceIn(104, 140) + extra
    return (budget / (desired + 12f)).toInt().coerceIn(compact, 10)
}

@Composable
internal fun foldPosterGridColumns(
    width: Dp,
    style: com.nuvio.app.core.ui.PosterCardStyleUiState = rememberPosterCardStyleUiState(),
): Int {
    val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale
    val normal = foldPosterColumns(width.value, style.widthDp, scale, !style.hideLabelsEnabled)
    return if (com.nuvio.app.FoldOptions.roomy) (normal * 3 / 4).coerceAtLeast(1) else normal
}

@Composable
internal fun PosterGridRow(
    items: List<MetaPreview>,
    columns: Int,
    gridState: FoldGridState,
    modifier: Modifier = Modifier,
    watchedKeys: Set<String> = emptySet(),
    fullyWatchedSeriesKeys: Set<String> = emptySet(),
    onPosterClick: ((MetaPreview) -> Unit)? = null,
    onPosterLongClick: ((MetaPreview) -> Unit)? = null,
) {
    val posterCardStyle = rememberPosterCardStyleUiState()

    FoldGridRow(
        columns = columns,
        spacing = 12.dp,
        state = gridState,
        modifier = modifier.fillMaxWidth(),
    ) { cellModifier ->
        items.forEach { item ->
            PosterGridTile(
                item = item,
                cornerRadiusDp = posterCardStyle.cornerRadiusDp,
                hideLabels = posterCardStyle.hideLabelsEnabled,
                modifier = cellModifier,
                isWatched = WatchingState.isPosterWatched(
                    watchedKeys = watchedKeys,
                    item = item,
                    fullyWatchedSeriesKeys = fullyWatchedSeriesKeys,
                ),
                onClick = onPosterClick?.let { { it(item) } },
                onLongClick = onPosterLongClick?.let { { it(item) } },
            )
        }
        repeat(columns - items.size) {
            Spacer(modifier = cellModifier)
        }
    }
}

@Composable
internal fun PosterGridSkeletonRow(
    columns: Int,
    gridState: FoldGridState,
    modifier: Modifier = Modifier,
) {
    val posterCardStyle = rememberPosterCardStyleUiState()

    FoldGridRow(
        columns = columns,
        spacing = 12.dp,
        state = gridState,
        modifier = modifier.fillMaxWidth(),
    ) { cellModifier ->
        repeat(columns) {
            SkeletonPoster(
                modifier = cellModifier,
                cornerRadius = posterCardStyle.cornerRadiusDp.dp,
                showLabels = !posterCardStyle.hideLabelsEnabled,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PosterGridTile(
    item: MetaPreview,
    cornerRadiusDp: Int,
    hideLabels: Boolean,
    modifier: Modifier = Modifier,
    isWatched: Boolean = false,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
) {
    val shape = remember(cornerRadiusDp) { RoundedCornerShape(cornerRadiusDp.dp) }
    val liftSource = rememberPosterLiftSource(item.poster, cornerRadiusDp.dp)
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(item.posterShape.posterGridAspectRatio())
                .clip(shape)
                .background(MaterialTheme.colorScheme.surface)
                .nuvioCardDepth(
                    shape = shape,
                    surface = NuvioCardDepthSurface.Posters,
                )
                .posterCardClickable(
                    onClick = onClick,
                    onLongClick = onLongClick,
                    source = liftSource,
                ),
        ) {
            val failed = remember(item.poster, item.rawPosterUrl) { androidx.compose.runtime.mutableStateOf(false) }
            if (!item.poster.isNullOrBlank() && !failed.value) {
                val platformContext = coil3.compose.LocalPlatformContext.current
                val hasFallback = !item.rawPosterUrl.isNullOrBlank() && item.rawPosterUrl != item.poster
                val imageModel = remember(item.poster, item.rawPosterUrl, platformContext) {
                    if (hasFallback) {
                        coil3.request.ImageRequest.Builder(platformContext)
                            .data(item.poster)
                            .memoryCacheKeyExtras(
                                mapOf(com.nuvio.app.core.poster.CustomPosterFallbackInterceptor.FALLBACK_URL_KEY to item.rawPosterUrl!!)
                            )
                            .build()
                    } else {
                        item.poster
                    }
                }
                AsyncImage(
                    model = imageModel,
                    onSuccess = { liftSource.artLoaded = true },
                    onError = { failed.value = true },
                    contentDescription = item.name,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            } else {
                FoldMissingArtwork(item.name)
            }
            NuvioPosterWatchedOverlay(
                isWatched = isWatched,
                isInLibrary = LocalLibraryMembershipLookup.current.contains(item.id, item.type),
            )
        }
        if (!hideLabels) {
            FoldPosterCaption(item.name, item.releaseInfo?.let { formatReleaseDateForDisplay(it) })
        }
    }
}

private fun PosterShape.posterGridAspectRatio(): Float =
    when (this) {
        PosterShape.Poster -> 0.68f
        PosterShape.Square -> 1f
        PosterShape.Landscape -> 1.78f
    }
