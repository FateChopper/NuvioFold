package com.nuvio.app.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.app.foldable.glass.FoldRatingChip
import coil3.request.crossfade
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.home_view_all
import nuvio.composeapp.generated.resources.poster_logo_content_description
import org.jetbrains.compose.resources.stringResource

enum class NuvioPosterShape {
    Poster,
    Square,
    Landscape,
}

/** The default gap between a shelf's cards (Alpha 7's 12 dp). */
val NuvioShelfItemSpacing = 12.dp

@Composable
fun <T> NuvioShelfSection(
    title: String,
    entries: List<T>,
    modifier: Modifier = Modifier,
    headerHorizontalPadding: Dp = 0.dp,
    rowContentPadding: PaddingValues = PaddingValues(0.dp),
    rowModifier: Modifier = Modifier,
    itemSpacing: Dp = NuvioShelfItemSpacing,
    onViewAllClick: (() -> Unit)? = null,
    key: ((T) -> Any)? = null,
    animatePlacement: Boolean = false,
    state: LazyListState = rememberLazyListState(),
    flingBehavior: FlingBehavior? = null,
    itemContent: @Composable (T) -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    ScreenActivityEffect(state) { active ->
        if (!active) state.stopScroll()
    }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(tokens.spacing.controlGap + NuvioTokens.Space.s2),
    ) {
        if (title.isNotBlank()) {
            NuvioShelfSectionHeader(
                title = title,
                modifier = Modifier.padding(horizontal = headerHorizontalPadding),
                onViewAllClick = onViewAllClick,
            )
        }
        androidx.compose.runtime.CompositionLocalProvider(LocalFoldShelf provides state) {
            LazyRow(
                modifier = rowModifier.nuvioHorizontalScrollBleed(LocalVerticalBarPadding.current),
                state = state,
                flingBehavior = flingBehavior ?: ScrollableDefaults.flingBehavior(),
                contentPadding = rowContentPadding.withVerticalBar(),
                horizontalArrangement = Arrangement.spacedBy(itemSpacing),
            ) {
                if (key != null) {
                    items(
                        items = entries.withDuplicateSafeLazyKeys(key),
                        key = { entry -> entry.lazyKey },
                    ) { keyedEntry ->
                        if (animatePlacement) {
                            Box(modifier = Modifier.animateItem()) { itemContent(keyedEntry.value) }
                        } else {
                            itemContent(keyedEntry.value)
                        }
                    }
                } else {
                    items(entries) { entry ->
                        if (animatePlacement) {
                            Box(modifier = Modifier.animateItem()) { itemContent(entry) }
                        } else {
                            itemContent(entry)
                        }
                    }
                }
            }
        }
    }
}

internal val LocalFoldFeed = androidx.compose.runtime.staticCompositionLocalOf<LazyListState?> { null }
private val LocalFoldShelf = androidx.compose.runtime.staticCompositionLocalOf<LazyListState?> { null }

@Composable
private fun foldShelfImage(url: String, fallback: String? = null): Any {
    val context = coil3.compose.LocalPlatformContext.current
    val feed = LocalFoldFeed.current
    val row = LocalFoldShelf.current
    return remember(url, fallback, context) {
        // Sample once per image. Scroll transitions must never invalidate
        // existing cards or restart an in-flight download or decode.
        val moving = feed != null && androidx.compose.runtime.snapshots.Snapshot.withoutReadObservation {
            feed.isScrollInProgress || row?.isScrollInProgress == true
        }
        val backup = fallback?.takeIf { it.isNotBlank() && it != url }
        if (!moving && backup == null) return@remember url
        val request = coil3.request.ImageRequest.Builder(context).data(url)
        if (moving) request.crossfade(false)
        if (backup != null) {
            request.memoryCacheKeyExtras(
                mapOf(com.nuvio.app.core.poster.CustomPosterFallbackInterceptor.FALLBACK_URL_KEY to backup)
            )
        }
        request.build()
    }
}

@Composable
fun NuvioPosterCard(
    title: String,
    imageUrl: String?,
    modifier: Modifier = Modifier,
    fallbackImageUrl: String? = null,
    shape: NuvioPosterShape = NuvioPosterShape.Poster,
    detailLine: String? = null,
    showTitleBelow: Boolean = true,
    bottomLeftLogoUrl: String? = null,
    bottomLeftText: String? = null,
    isWatched: Boolean = false,
    isInLibrary: Boolean = false,
    rating: String? = null,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
) {
    val posterCardStyle = rememberPosterCardStyleUiState()
    val tokens = MaterialTheme.nuvio
    val cardWidth = shape.cardWidth(basePosterWidthDp = posterCardStyle.widthDp)
    val cardShape = remember(posterCardStyle.cornerRadiusDp) { RoundedCornerShape(posterCardStyle.cornerRadiusDp.dp) }
    val catalogLogoOverlaySize = catalogLogoOverlaySize(
        basePosterWidthDp = posterCardStyle.widthDp,
        shape = shape,
    )
    val shouldShowTitleBelow = showTitleBelow && !posterCardStyle.hidesLabelUnder(shape)
    val liftSource = rememberPosterLiftSource(imageUrl, posterCardStyle.cornerRadiusDp.dp)

    Column(
        modifier = modifier.width(cardWidth),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(shape.aspectRatio)
                .clip(cardShape)
                .background(tokens.colors.surface)
                .nuvioCardDepth(
                    shape = cardShape,
                    surface = NuvioCardDepthSurface.Posters,
                )
                .posterCardClickable(
                    onClick = onClick,
                    onLongClick = onLongClick,
                    source = liftSource,
                ),
            contentAlignment = Alignment.Center,
        ) {
            val failed = remember(imageUrl, fallbackImageUrl) { androidx.compose.runtime.mutableStateOf(false) }
            if (!imageUrl.isNullOrBlank() && !failed.value) {
                AsyncImage(
                    model = foldShelfImage(imageUrl, fallbackImageUrl),
                    onSuccess = { liftSource.artLoaded = true },
                    onError = { failed.value = true },
                    contentDescription = title,
                    modifier = Modifier.matchParentSize(),
                    contentScale = ContentScale.Crop,
                )
            } else {
                FoldMissingArtwork(title)
            }

            if (!failed.value && !imageUrl.isNullOrBlank() && (!bottomLeftLogoUrl.isNullOrBlank() || !bottomLeftText.isNullOrBlank())) {
                // Gradient scrim for readability — matching NuvioTV Modern Home style
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .drawWithCache {
                            val gradient = Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0.0f to Color.Transparent,
                                    0.46f to Color.Transparent,
                                    1.0f to Color.Black.copy(alpha = 0.90f)
                                )
                            )
                            onDrawBehind { drawRect(gradient) }
                        }
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(horizontal = NuvioTokens.Space.s10, vertical = NuvioTokens.Space.s10),
                ) {
                    if (!bottomLeftLogoUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = foldShelfImage(bottomLeftLogoUrl),
                            contentDescription = stringResource(Res.string.poster_logo_content_description, title),
                            modifier = Modifier
                                .width(catalogLogoOverlaySize.width)
                                .height(catalogLogoOverlaySize.height),
                            contentScale = ContentScale.Fit,
                            alignment = Alignment.CenterStart,
                        )
                    } else {
                        Text(
                            text = bottomLeftText.orEmpty(),
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = catalogLogoOverlaySize.textMaxWidth),
                        )
                    }
                }
            }

            NuvioPosterWatchedOverlay(isWatched = isWatched, isInLibrary = isInLibrary)
            if (rating != null) {
                val badged = isWatched || isInLibrary
                FoldRatingChip(rating, Modifier.align(if (badged) Alignment.TopStart else Alignment.TopEnd))
            }
        }
        if (shouldShowTitleBelow) FoldPosterCaption(title, detailLine)
    }
}

// Reserve two title lines so horizontal scrolling never moves the release
// line when a longer title enters the viewport. Respect scaled system fonts.
@Composable
internal fun FoldPosterCaption(title: String, detail: String?) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            minLines = 2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (!detail.isNullOrBlank()) {
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun FoldMissingArtwork(title: String) {
    val colors = MaterialTheme.colorScheme
    // Keep the fallback recognisable when a title moves between shelves.
    val accent = when (title.hashCode().and(3)) {
        0 -> colors.secondary
        1 -> colors.tertiary
        else -> colors.primary
    }
    Box(
        // Speak the title once, as the artwork would (screen readers and tests find a poster by its title).
        modifier = Modifier.fillMaxSize().clearAndSetSemantics { contentDescription = title }.drawWithCache {
            val wash = Brush.linearGradient(
                listOf(accent.copy(alpha = 0.28f), colors.surfaceContainerHigh, colors.surface),
            )
            onDrawBehind { drawRect(wash) }
        }.padding(10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = colors.onSurface,
            textAlign = TextAlign.Center,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun NuvioShelfSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    onViewAllClick: (() -> Unit)? = null,
) {
    val viewAll = stringResource(Res.string.home_view_all)
    Row(
        modifier = modifier.fillMaxWidth()
            .heightIn(min = 48.dp)
            .then(if (onViewAllClick == null) Modifier else Modifier.clickable(
                role = androidx.compose.ui.semantics.Role.Button,
                onClickLabel = viewAll,
                onClick = onViewAllClick,
            ))
            .semantics { heading() },
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = foldShelfTitle(title),
            modifier = Modifier.weight(1f, fill = false),
            style = MaterialTheme.typography.titleLarge.copy(fontSize = 24.sp, lineHeight = 28.sp, letterSpacing = (-0.01).em),
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.nuvio.colors.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (onViewAllClick != null) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.nuvio.colors.textPrimary.copy(alpha = ShelfKindAlpha),
                modifier = Modifier.size(28.dp),
            )
        }
    }
}

private const val ShelfKindAlpha = 0.84f

/** A shelf's name in bold and, where the title has one ("Popular - Movies"), its kind beside it in a lighter voice. */
@Composable
private fun foldShelfTitle(title: String): AnnotatedString {
    val kind = title.substringAfterLast(" - ", "")
    if (kind.isBlank()) return AnnotatedString(title)
    val color = MaterialTheme.nuvio.colors.textPrimary.copy(alpha = ShelfKindAlpha)
    return buildAnnotatedString {
        append(title.substringBeforeLast(" - ").trimEnd())
        withStyle(SpanStyle(color = color, fontWeight = FontWeight.Normal)) { append(" $kind") }
    }
}

private val NuvioPosterShape.aspectRatio: Float
    get() = when (this) {
        NuvioPosterShape.Poster -> 0.675f
        NuvioPosterShape.Square -> 1f
        NuvioPosterShape.Landscape -> PosterLandscapeAspectRatio
    }

private data class CatalogLogoOverlaySize(
    val width: Dp,
    val height: Dp,
    val textMaxWidth: Dp,
)

private fun catalogLogoOverlaySize(
    basePosterWidthDp: Int,
    shape: NuvioPosterShape,
): CatalogLogoOverlaySize =
    if (shape == NuvioPosterShape.Landscape) {
        when {
            basePosterWidthDp <= 108 -> CatalogLogoOverlaySize(width = 92.dp, height = 24.dp, textMaxWidth = 120.dp)
            basePosterWidthDp <= 120 -> CatalogLogoOverlaySize(width = 104.dp, height = 28.dp, textMaxWidth = 132.dp)
            basePosterWidthDp <= 132 -> CatalogLogoOverlaySize(width = 116.dp, height = 30.dp, textMaxWidth = 144.dp)
            else -> CatalogLogoOverlaySize(width = 128.dp, height = 34.dp, textMaxWidth = 156.dp)
        }
    } else {
        when {
            basePosterWidthDp <= 108 -> CatalogLogoOverlaySize(width = 72.dp, height = 18.dp, textMaxWidth = 92.dp)
            basePosterWidthDp <= 120 -> CatalogLogoOverlaySize(width = 80.dp, height = 20.dp, textMaxWidth = 104.dp)
            basePosterWidthDp <= 132 -> CatalogLogoOverlaySize(width = 88.dp, height = 22.dp, textMaxWidth = 112.dp)
            else -> CatalogLogoOverlaySize(width = 96.dp, height = 24.dp, textMaxWidth = 124.dp)
        }
    }

private fun NuvioPosterShape.cardWidth(basePosterWidthDp: Int): Dp =
    when (this) {
        NuvioPosterShape.Poster -> basePosterWidthDp.dp
        NuvioPosterShape.Square -> basePosterWidthDp.dp
        NuvioPosterShape.Landscape -> landscapePosterWidth(basePosterWidthDp)
    }
