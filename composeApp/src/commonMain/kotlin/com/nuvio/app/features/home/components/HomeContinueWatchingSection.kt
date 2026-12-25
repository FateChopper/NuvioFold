package com.nuvio.app.features.home.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import com.nuvio.app.features.shuffle.ShuffleBadge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.DisintegratingContainer
import com.nuvio.app.core.ui.DisintegrationRequest
import com.nuvio.app.core.ui.NuvioCardDepthSurface
import com.nuvio.app.core.ui.NuvioProgressBar
import com.nuvio.app.core.ui.nuvioCardDepth
import com.nuvio.app.core.ui.NuvioShelfSection
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.PosterLandscapeAspectRatio
import com.nuvio.app.core.ui.PosterCardStyleUiState
import com.nuvio.app.core.ui.ScopedDisintegrationTracker
import com.nuvio.app.core.ui.landscapePosterHeightForWidth
import com.nuvio.app.core.ui.landscapePosterWidth
import com.nuvio.app.core.ui.posterCardClickable
import com.nuvio.app.core.ui.rememberPosterLiftSource
import com.nuvio.app.core.ui.rememberPosterCardStyleUiState
import com.nuvio.app.features.cloud.CloudLibraryContentType
import com.nuvio.app.features.cloud.cloudLibraryDisplayArtworkUrl
import com.nuvio.app.features.tracking.WatchProgressSource
import com.nuvio.app.features.watchprogress.ContinueWatchingItem
import com.nuvio.app.features.watchprogress.ContinueWatchingSectionStyle
import com.nuvio.app.features.watchprogress.WatchProgressCompletionPercentThreshold
import com.nuvio.app.features.watchprogress.continueWatchingItemKey
import com.nuvio.app.features.watchprogress.CurrentDateProvider
import com.nuvio.app.features.watchprogress.computeAirDateBadgeText
import com.nuvio.app.features.watchprogress.computePremiereBadgeText
import com.nuvio.app.foldable.motion.pressScale
import kotlin.math.roundToInt
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import com.nuvio.app.core.i18n.localizedEpisodeTitle

private val ContinueWatchingStatusBadgeShape = RoundedCornerShape(4.dp)
private val ContinueWatchingNewEpisodeBadgeColor = Color(0xFF1D4ED8)
internal val ContinueWatchingNewSeasonBadgeColor = Color(0xFFB45309)
internal val ContinueWatchingPremiereBadgeColor = Color(0xFF7C3AED)
private const val ContinueWatchingLandscapeCardScale = 1.2f
internal val HomeContinueWatchingSectionBottomPadding = 12.dp

internal fun continueWatchingLandscapeCardWidth(basePosterWidthDp: Int): Dp =
    (landscapePosterWidth(basePosterWidthDp).value * ContinueWatchingLandscapeCardScale).dp

internal fun continueWatchingLandscapeCardHeight(basePosterWidthDp: Int): Dp =
    landscapePosterHeightForWidth(continueWatchingLandscapeCardWidth(basePosterWidthDp))

internal fun continueWatchingSectionHeightEstimate(
    style: ContinueWatchingSectionStyle,
    layout: ContinueWatchingLayout,
    basePosterWidthDp: Int,
): Dp {
    val headerHeight = NuvioTokens.Space.s40
    val headerToRowGap = NuvioTokens.Space.s8 + NuvioTokens.Space.s2
    val rowHeight = when (style) {
        ContinueWatchingSectionStyle.Card -> continueWatchingLandscapeCardHeight(basePosterWidthDp)
        ContinueWatchingSectionStyle.Wide -> layout.wideCardHeight
        ContinueWatchingSectionStyle.Poster -> layout.posterCardHeight + layout.posterTitleBlockHeight
    }
    return headerHeight + headerToRowGap + rowHeight + HomeContinueWatchingSectionBottomPadding
}

internal fun continueWatchingHeroViewportReserveHeight(
    style: ContinueWatchingSectionStyle,
    layout: ContinueWatchingLayout,
    basePosterWidthDp: Int,
): Dp {
    val bottomNavigationClearance = when (style) {
        ContinueWatchingSectionStyle.Card,
        ContinueWatchingSectionStyle.Wide -> NuvioTokens.Space.s24
        ContinueWatchingSectionStyle.Poster -> 0.dp
    }
    return continueWatchingSectionHeightEstimate(
        style = style,
        layout = layout,
        basePosterWidthDp = basePosterWidthDp,
    ) + bottomNavigationClearance
}

private fun foldTimecode(position: Long, duration: Long): String? {
    // Only show a precise clock when the provider supplied a real offset.
    if (position < 1000L || (duration > 0L && position >= duration)) return null
    val seconds = position / 1000L
    val hours = seconds / 3600L
    if (hours > 99L) return null
    val minutes = seconds / 60L % 60L
    val tail = (seconds % 60L).toString().padStart(2, '0')
    return if (hours == 0L) "$minutes:$tail"
        else "$hours:${minutes.toString().padStart(2, '0')}:$tail"
}

private data class FoldResume(val fraction: Float, val minutesLeft: Long?)

private fun foldResume(
    nextUp: Boolean, position: Long, duration: Long, fraction: Float, resumeFraction: Float?,
): FoldResume {
    if (nextUp) return FoldResume(0f, null)
    val point = when {
        duration > 0L && position > 0L -> position.coerceAtMost(duration)
        else -> null
    }
    val played = when {
        point != null -> point.toDouble() / duration
        resumeFraction != null && resumeFraction.isFinite() && resumeFraction > 0f -> resumeFraction.toDouble()
        fraction.isFinite() -> fraction.toDouble()
        else -> 0.0
    }.coerceIn(0.0, 1.0)
    if (duration <= 0L || played <= 0.0) return FoldResume(played.toFloat(), null)
    val elapsed = point ?: kotlin.math.round(duration * played).toLong().coerceIn(0L, duration)
    val left = duration - elapsed
    // Round up partial minutes and avoid overflow at Long.MAX_VALUE.
    return FoldResume(played.toFloat(), if (left == 0L) 0L else 1L + (left - 1L) / 60_000L)
}

private val FoldInk = Color(0xFF080D14)
private val FoldMint = Color(0xFF85F5D3)

@Composable
private fun FoldClock(time: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.clip(RoundedCornerShape(50))
            .background(FoldInk.copy(alpha = 0.86f))
            .padding(start = 5.dp, end = 8.dp, top = 3.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Icon(androidx.compose.material.icons.Icons.Rounded.PlayArrow, null,
            modifier = Modifier.size(15.dp), tint = FoldMint)
        Text(text = time, color = Color.White, fontSize = 12.sp, lineHeight = 15.sp,
            fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun FoldTimeline(progress: Float, modifier: Modifier, height: Dp,
    trackColor: Color, ink: Color = FoldMint) {
    // Paint all three parts in one draw, without a layer per segment.
    androidx.compose.foundation.Canvas(modifier.height(maxOf(height, 6.dp))) {
        val r = minOf(size.height / 2f, size.width / 2f)
        if (r > 0f) {
            val rtl = layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl
            val start = if (rtl) size.width - r else r
            val end = size.width - start
            val y = size.height / 2f
            val marker = Offset(start + (end - start) * progress.coerceIn(0f, 1f), y)
            val cap = androidx.compose.ui.graphics.StrokeCap.Round
            drawLine(trackColor, Offset(start,y), Offset(end,y), r, cap)
            drawLine(ink, Offset(start,y), marker, r, cap)
            drawCircle(ink, r, marker)
        }
    }
}

private fun ContinueWatchingItem.foldResumeInfo() = foldResume(
    isNextUp, resumePositionMs, durationMs, progressFraction, resumeProgressFraction,
)

@Composable
private fun FoldResume.label(): String {
    val minutes = minutesLeft ?: return stringResource(
        Res.string.home_continue_watching_watched,
        "${continueWatchingProgressPercent(fraction)}%",
    )
    return when {
        minutes == 0L -> stringResource(Res.string.episodes_cd_watched)
        minutes >= 60L -> stringResource(Res.string.home_continue_watching_hours_minutes_left, minutes / 60L, minutes % 60L)
        else -> stringResource(Res.string.home_continue_watching_minutes_left, minutes)
    }
}

@Composable
private fun foldEpisodeLabel(code: String, started: Boolean): String =
    if (started) stringResource(Res.string.action_resume_episode, code) else code

private fun continueWatchingProgressPercent(progressFraction: Float): Int =
    (progressFraction * 100f).roundToInt().coerceIn(1, 99)

@Composable
private fun localizedContinueWatchingMetaLine(item: ContinueWatchingItem): String =
    when {
        item.seasonNumber != null && item.episodeNumber != null ->
            stringResource(Res.string.compose_player_episode_code_full, item.seasonNumber, item.episodeNumber)
        item.isCloudLibraryItem() ->
            stringResource(Res.string.library_source_cloud)
        else ->
            stringResource(Res.string.media_movie)
    }

private fun ContinueWatchingItem.isCloudLibraryItem(): Boolean =
    parentMetaType.equals(CloudLibraryContentType, ignoreCase = true)

private fun ContinueWatchingItem.continueWatchingArtworkUrl(
    useEpisodeThumbnails: Boolean,
): String? = when {
    isNextUp && useEpisodeThumbnails -> firstNonBlank(
        episodeThumbnail,
        poster,
        background,
        imageUrl,
    )
    isNextUp -> firstNonBlank(
        poster,
        background,
        episodeThumbnail,
        imageUrl,
    )
    useEpisodeThumbnails -> firstNonBlank(
        episodeThumbnail,
        poster,
        background,
        imageUrl,
    )
    else -> firstNonBlank(
        poster,
        background,
        episodeThumbnail,
        imageUrl,
    )
}

private fun ContinueWatchingItem.continueWatchingPosterArtworkUrl(
    useEpisodeThumbnails: Boolean,
): String? {
    if (seasonNumber == null || episodeNumber == null) {
        return continueWatchingArtworkUrl(useEpisodeThumbnails)
    }

    val normalizedEpisodeThumbnail = episodeThumbnail?.trim()?.takeIf { it.isNotBlank() }
    val nonEpisodeImageUrl = imageUrl
        ?.trim()
        ?.takeIf { it.isNotBlank() && it != normalizedEpisodeThumbnail }

    return firstNonBlank(
        poster,
        background,
        nonEpisodeImageUrl,
        if (useEpisodeThumbnails) episodeThumbnail else null,
        imageUrl,
    )
}

private fun ContinueWatchingItem.continueWatchingCardArtworkUrl(
    useEpisodeThumbnails: Boolean,
    preferBackdropForNextUp: Boolean,
): String? = when {
    isNextUp && preferBackdropForNextUp -> firstNonBlank(
        background,
        poster,
        episodeThumbnail,
        imageUrl,
    )
    isNextUp && useEpisodeThumbnails -> firstNonBlank(
        episodeThumbnail,
        background,
        poster,
        imageUrl,
    )
    isNextUp -> firstNonBlank(
        background,
        poster,
        episodeThumbnail,
        imageUrl,
    )
    useEpisodeThumbnails -> firstNonBlank(
        episodeThumbnail,
        background,
        poster,
        imageUrl,
    )
    else -> firstNonBlank(
        background,
        poster,
        episodeThumbnail,
        imageUrl,
    )
}

private fun firstNonBlank(vararg values: String?): String? =
    values.firstOrNull { value -> !value.isNullOrBlank() }?.trim()

private fun ContinueWatchingItem.fallbackUrlForArtwork(artworkUrl: String?): String? {
    if (artworkUrl.isNullOrBlank()) return null
    val trimmed = artworkUrl.trim()
    if (trimmed == poster?.trim() && !rawPosterUrl.isNullOrBlank() && rawPosterUrl != poster) return rawPosterUrl
    if (trimmed == background?.trim() && !rawBackgroundUrl.isNullOrBlank() && rawBackgroundUrl != background) return rawBackgroundUrl
    return null
}

@Composable
private fun continuewatchingImageModel(
    imageUrl: String?,
    fallbackUrl: String?,
): Any? {
    val platformContext = coil3.compose.LocalPlatformContext.current
    return remember(imageUrl, fallbackUrl, platformContext) {
        if (imageUrl.isNullOrBlank()) return@remember imageUrl
        if (!fallbackUrl.isNullOrBlank() && fallbackUrl != imageUrl) {
            coil3.request.ImageRequest.Builder(platformContext)
                .data(imageUrl)
                .memoryCacheKeyExtras(
                    mapOf(com.nuvio.app.core.poster.CustomPosterFallbackInterceptor.FALLBACK_URL_KEY to fallbackUrl)
                )
                .build()
        } else {
            imageUrl
        }
    }
}

internal fun ContinueWatchingItem.shouldBlurContinueWatchingArtwork(
    blurUnwatchedEpisodes: Boolean,
    useEpisodeThumbnails: Boolean,
    artworkUrl: String?,
): Boolean {
    if (!blurUnwatchedEpisodes || !useEpisodeThumbnails || isWatched) return false
    val thumbnail = episodeThumbnail?.trim()?.takeIf { it.isNotBlank() } ?: return false
    if (listOf(background, poster).any { it?.trim() == thumbnail }) return false
    val artwork = artworkUrl?.trim()?.takeIf { it.isNotBlank() } ?: return false
    val isUnwatched = isNextUp || progressFraction < WatchProgressCompletionPercentThreshold / 100f
    return isUnwatched && artwork == thumbnail
}

@Composable
internal fun HomeContinueWatchingSection(
    items: List<ContinueWatchingItem>,
    style: ContinueWatchingSectionStyle,
    dataSourceKey: WatchProgressSource,
    useEpisodeThumbnails: Boolean = true,
    blurNextUp: Boolean = false,
    modifier: Modifier = Modifier,
    title: String? = null,
    sectionPadding: Dp? = null,
    layout: ContinueWatchingLayout? = null,
    listState: LazyListState = rememberLazyListState(),
    onItemClick: ((ContinueWatchingItem) -> Unit)? = null,
    onItemLongPress: ((ContinueWatchingItem) -> Unit)? = null,
    disintegrationRequest: DisintegrationRequest<String>? = null,
) {
    if (items.isEmpty()) return

    if (sectionPadding != null && layout != null) {
        HomeContinueWatchingSectionContent(
            items = items,
            dataSourceKey = dataSourceKey,
            style = style,
            useEpisodeThumbnails = useEpisodeThumbnails,
            blurNextUp = blurNextUp,
            modifier = modifier.fillMaxWidth(),
            title = title,
            sectionPadding = sectionPadding,
            layout = layout,
            listState = listState,
            onItemClick = onItemClick,
            onItemLongPress = onItemLongPress,
            disintegrationRequest = disintegrationRequest,
        )
    } else {
        BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
            HomeContinueWatchingSectionContent(
                items = items,
                dataSourceKey = dataSourceKey,
                style = style,
                useEpisodeThumbnails = useEpisodeThumbnails,
                blurNextUp = blurNextUp,
                modifier = Modifier.fillMaxWidth(),
                title = title,
                sectionPadding = homeSectionHorizontalPaddingForWidth(maxWidth.value),
                layout = rememberContinueWatchingLayout(maxWidth.value, rememberPosterCardStyleUiState()),
                listState = listState,
                onItemClick = onItemClick,
                onItemLongPress = onItemLongPress,
                disintegrationRequest = disintegrationRequest,
            )
        }
    }
}

@Composable
private fun HomeContinueWatchingSectionContent(
    items: List<ContinueWatchingItem>,
    dataSourceKey: WatchProgressSource,
    style: ContinueWatchingSectionStyle,
    useEpisodeThumbnails: Boolean,
    blurNextUp: Boolean,
    modifier: Modifier,
    title: String?,
    sectionPadding: Dp,
    layout: ContinueWatchingLayout,
    listState: LazyListState,
    onItemClick: ((ContinueWatchingItem) -> Unit)?,
    onItemLongPress: ((ContinueWatchingItem) -> Unit)?,
    disintegrationRequest: DisintegrationRequest<String>?,
) {
    key(dataSourceKey) {
        val disintegration = remember {
            ScopedDisintegrationTracker<WatchProgressSource, String, ContinueWatchingItem>(
                itemKey = ::continueWatchingItemKey,
            )
        }
        val displayEntries = disintegration.sync(dataSourceKey, items, disintegrationRequest)

        NuvioShelfSection(
            title = title ?: stringResource(Res.string.compose_settings_page_continue_watching),
            entries = displayEntries,
            modifier = modifier,
            headerHorizontalPadding = sectionPadding,
            rowContentPadding = PaddingValues(horizontal = sectionPadding),
            itemSpacing = layout.itemGap,
            key = { entry -> entry.key },
            animatePlacement = true,
            state = listState,
        ) { entry ->
            val item = entry.item
            val onClick = if (entry.exiting) null else onItemClick?.let { { it(item) } }
            val onLongClick = if (entry.exiting) null else onItemLongPress?.let { { it(item) } }
            DisintegratingContainer(
                disintegrating = entry.exiting,
                onDisintegrated = { disintegration.onDisintegrated(entry.key) },
            ) {
                when (style) {
                    ContinueWatchingSectionStyle.Card -> ContinueWatchingCard(
                        item = item,
                        useEpisodeThumbnails = useEpisodeThumbnails,
                        blurNextUp = blurNextUp,
                        onClick = onClick,
                        onLongClick = onLongClick,
                    )
                    ContinueWatchingSectionStyle.Wide -> ContinueWatchingWideCard(
                        item = item,
                        layout = layout,
                        useEpisodeThumbnails = useEpisodeThumbnails,
                        blurNextUp = blurNextUp,
                        onClick = onClick,
                        onLongClick = onLongClick,
                    )
                    ContinueWatchingSectionStyle.Poster -> ContinueWatchingPosterCard(
                        item = item,
                        layout = layout,
                        useEpisodeThumbnails = useEpisodeThumbnails,
                        blurNextUp = blurNextUp,
                        onClick = onClick,
                        onLongClick = onLongClick,
                    )
                }
            }
        }
    }
}

@Composable
fun ContinueWatchingStylePreview(
    style: ContinueWatchingSectionStyle,
    modifier: Modifier = Modifier,
    isSelected: Boolean = false,
) {
    val backgroundColor = if (isSelected) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
    } else {
        MaterialTheme.colorScheme.surface
    }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(backgroundColor)
            .padding(horizontal = 12.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        when (style) {
            ContinueWatchingSectionStyle.Card -> CardStylePreview()
            ContinueWatchingSectionStyle.Wide -> WideCardPreview()
            ContinueWatchingSectionStyle.Poster -> PosterCardPreview()
        }
    }
}

@Composable
private fun CardStylePreview() {
    Box(
        modifier = Modifier
            .width(100.dp)
            .height(56.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to Color.Transparent,
                            0.60f to MaterialTheme.colorScheme.background.copy(alpha = 0.45f),
                            1.0f to MaterialTheme.colorScheme.background.copy(alpha = 0.90f),
                        ),
                    ),
                ),
        )
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(5.dp)
                .width(26.dp)
                .height(9.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(MaterialTheme.colorScheme.background.copy(alpha = 0.80f)),
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(7.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Box(
                modifier = Modifier
                    .width(28.dp)
                    .height(5.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color.White.copy(alpha = 0.55f)),
            )
            Box(
                modifier = Modifier
                    .width(58.dp)
                    .height(7.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color.White.copy(alpha = 0.75f)),
            )
        }
        NuvioProgressBar(
            progress = 0.55f,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(horizontal = 5.dp, vertical = 3.dp)
                .fillMaxWidth(),
            height = 3.dp,
            trackColor = Color.Black.copy(alpha = 0.30f),
        )
    }
}

@Composable
private fun WideCardPreview() {
    Row(
        modifier = Modifier
            .width(100.dp)
            .height(60.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f)),
    ) {
        Box(
            modifier = Modifier
                .width(40.dp)
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
        )
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .weight(1f)
                .padding(4.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.7f)
                    .height(8.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.20f)),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.5f)
                    .height(6.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f)),
            )
            NuvioProgressBar(
                progress = 0.6f,
                modifier = Modifier.fillMaxWidth(),
                height = 4.dp,
                trackColor = MaterialTheme.colorScheme.surfaceTint.copy(alpha = 0.16f),
            )
        }
    }
}

@Composable
private fun PosterCardPreview() {
    Column(
        modifier = Modifier
            .width(60.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(90.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 6.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 4.dp, vertical = 4.dp),
            ) {
                NuvioProgressBar(
                    progress = 0.45f,
                    modifier = Modifier.width(40.dp),
                    height = 4.dp,
                    trackColor = MaterialTheme.colorScheme.surfaceTint.copy(alpha = 0.16f),
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.85f)
                        .height(7.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f)),
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.55f)
                        .height(6.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)),
                )
            }
            Box(
                modifier = Modifier
                    .padding(start = 6.dp, top = 1.dp)
                    .width(16.dp)
                    .height(7.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)),
            )
        }
    }
}

private data class ContinueWatchingLandscapeCardMetrics(
    val width: Dp,
    val cornerRadius: Dp,
    val contentPadding: Dp,
    val textGap: Dp,
    val badgeInset: Dp,
    val badgeHorizontalPadding: Dp,
    val badgeVerticalPadding: Dp,
    val progressHorizontalPadding: Dp,
    val progressBottomPadding: Dp,
    val progressHeight: Dp,
    val titleTextSize: TextUnit,
    val metaTextSize: TextUnit,
    val badgeTextSize: TextUnit,
)

private fun continueWatchingLandscapeCardMetrics(
    basePosterWidthDp: Int,
    cornerRadiusDp: Int,
): ContinueWatchingLandscapeCardMetrics {
    val width = continueWatchingLandscapeCardWidth(basePosterWidthDp)
    return when {
        basePosterWidthDp <= 108 -> ContinueWatchingLandscapeCardMetrics(
            width = width,
            cornerRadius = cornerRadiusDp.dp,
            contentPadding = 8.dp,
            textGap = 1.dp,
            badgeInset = 6.dp,
            badgeHorizontalPadding = 6.dp,
            badgeVerticalPadding = 2.dp,
            progressHorizontalPadding = 8.dp,
            progressBottomPadding = 3.dp,
            progressHeight = 3.dp,
            titleTextSize = 12.sp,
            metaTextSize = 9.sp,
            badgeTextSize = 8.sp,
        )
        basePosterWidthDp <= 120 -> ContinueWatchingLandscapeCardMetrics(
            width = width,
            cornerRadius = cornerRadiusDp.dp,
            contentPadding = 9.dp,
            textGap = 1.dp,
            badgeInset = 6.dp,
            badgeHorizontalPadding = 7.dp,
            badgeVerticalPadding = 3.dp,
            progressHorizontalPadding = 8.dp,
            progressBottomPadding = 3.dp,
            progressHeight = 3.dp,
            titleTextSize = 13.sp,
            metaTextSize = 10.sp,
            badgeTextSize = 9.sp,
        )
        else -> ContinueWatchingLandscapeCardMetrics(
            width = width,
            cornerRadius = cornerRadiusDp.dp,
            contentPadding = 10.dp,
            textGap = 2.dp,
            badgeInset = 7.dp,
            badgeHorizontalPadding = 7.dp,
            badgeVerticalPadding = 3.dp,
            progressHorizontalPadding = 9.dp,
            progressBottomPadding = 4.dp,
            progressHeight = 3.dp,
            titleTextSize = 14.sp,
            metaTextSize = 10.sp,
            badgeTextSize = 10.sp,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ContinueWatchingCard(
    item: ContinueWatchingItem,
    useEpisodeThumbnails: Boolean,
    blurNextUp: Boolean,
    onClick: (() -> Unit)?,
    onLongClick: (() -> Unit)?,
) {
    val resume = item.foldResumeInfo()
    val clock = if (resume.fraction > 0f)
        remember(item.resumePositionMs, item.durationMs) { foldTimecode(item.resumePositionMs, item.durationMs) }
        else null
    val largeText = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.1f
    val posterCardStyle = rememberPosterCardStyleUiState()
    val cardMetrics = remember(posterCardStyle.widthDp, posterCardStyle.cornerRadiusDp) {
        continueWatchingLandscapeCardMetrics(
            basePosterWidthDp = posterCardStyle.widthDp,
            cornerRadiusDp = posterCardStyle.cornerRadiusDp,
        )
    }
    val todayIsoDate = CurrentDateProvider.todayIsoDate()
    val airDateText = if (item.isPremiere) {
        computePremiereBadgeText(item.released, todayIsoDate)
    } else if (resume.fraction <= 0f && item.seasonNumber != null && item.episodeNumber != null) {
        computeAirDateBadgeText(item.released, todayIsoDate)
    } else {
        null
    }
    val preferBackdropForNextUp = item.isNextUp && airDateText != null && !item.isReleaseAlert
    val imageUrl = item.continueWatchingCardArtworkUrl(
        useEpisodeThumbnails = useEpisodeThumbnails,
        preferBackdropForNextUp = preferBackdropForNextUp,
    )
    val shouldBlurArtwork = item.shouldBlurContinueWatchingArtwork(
        blurUnwatchedEpisodes = blurNextUp,
        useEpisodeThumbnails = useEpisodeThumbnails,
        artworkUrl = imageUrl,
    )
    val episodeCode = if (item.seasonNumber != null && item.episodeNumber != null) {
        stringResource(Res.string.streams_episode_badge, item.seasonNumber, item.episodeNumber)
    } else {
        null
    }
    val episodeTitle = localizedEpisodeTitle(item.episodeTitle, item.episodeNumber) ?: airDateText
    val badgeText = continueWatchingCardBadgeText(item = item, airDateText = airDateText, resume = resume)
    val badgeBackground = continueWatchingBadgeBackground(item)

    Box(
        modifier = Modifier
            .width(cardMetrics.width)
            .aspectRatio(PosterLandscapeAspectRatio)
            .clip(RoundedCornerShape(cardMetrics.cornerRadius))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .nuvioCardDepth(
                shape = RoundedCornerShape(cardMetrics.cornerRadius),
                surface = NuvioCardDepthSurface.ContinueWatching,
            )
            .posterCardClickable(
                onClick = onClick,
                onLongClick = onLongClick,
                source = rememberPosterLiftSource(
                    key = imageUrl,
                    cornerRadius = cardMetrics.cornerRadius,
                    artwork = imageUrl.takeUnless { shouldBlurArtwork },
                ),
            ),
    ) {
        if (imageUrl != null) {
            val cwFallbackUrl = item.fallbackUrlForArtwork(imageUrl)
            val cwImageModel = continuewatchingImageModel(
                imageUrl = cloudLibraryDisplayArtworkUrl(imageUrl),
                fallbackUrl = cwFallbackUrl,
            )
            AsyncImage(
                model = cwImageModel,
                contentDescription = item.title,
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (shouldBlurArtwork) Modifier.blur(18.dp) else Modifier),
                contentScale = ContentScale.Crop,
            )
        }
        Spacer(Modifier.fillMaxSize().drawWithCache {
            val shade = Brush.verticalGradient(
                0f to Color.Transparent,
                0.32f to FoldInk.copy(alpha = 0.12f),
                0.70f to FoldInk.copy(alpha = 0.82f),
                1f to FoldInk,
            )
            onDrawBehind { drawRect(shade) }
        })
        val showClock = !item.shufflePlayback && !largeText && cardMetrics.width >= 215.dp
        if (clock != null && showClock) {
            FoldClock(clock, Modifier.align(Alignment.TopStart).padding(cardMetrics.badgeInset))
        }
        if (item.shufflePlayback) ShuffleBadge(Modifier.align(Alignment.TopStart).padding(8.dp))
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(cardMetrics.contentPadding),
            verticalArrangement = Arrangement.spacedBy(cardMetrics.textGap),
        ) {
            if (episodeCode != null) {
                Text(
                    text = foldEpisodeLabel(episodeCode, resume.fraction > 0f && !largeText),
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontSize = cardMetrics.metaTextSize,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontSize = cardMetrics.titleTextSize,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (episodeTitle != null && !largeText) {
                Text(
                    text = episodeTitle,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = cardMetrics.metaTextSize,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = Color.White.copy(alpha = 0.72f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .fillMaxWidth(if ((clock != null && showClock) || item.shufflePlayback) 0.52f else 1f)
                .wrapContentWidth(Alignment.End)
                .padding(cardMetrics.badgeInset)
                .clip(ContinueWatchingStatusBadgeShape)
                .background(if (resume.fraction > 0f) FoldInk.copy(alpha = 0.86f) else badgeBackground)
                .padding(
                    horizontal = cardMetrics.badgeHorizontalPadding,
                    vertical = cardMetrics.badgeVerticalPadding,
                ),
        ) {
            Text(
                text = badgeText,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = maxOf(11f, cardMetrics.badgeTextSize.value).sp,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = Color.White,
                maxLines = 1,
            )
        }
        if (resume.fraction > 0f) {
            FoldTimeline(
                progress = resume.fraction,
                modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth()
                    .padding(horizontal = cardMetrics.progressHorizontalPadding, vertical = 1.dp),
                height = cardMetrics.progressHeight,
                trackColor = Color.White.copy(alpha = 0.30f),
            )
        }
    }
}

@Composable
private fun continueWatchingCardBadgeText(
    item: ContinueWatchingItem,
    airDateText: String?,
    resume: FoldResume,
): String {
    if (resume.fraction > 0f) return resume.label()

    return when {
        item.isPremiere -> airDateText ?: stringResource(Res.string.cw_premiere)
        item.isReleaseAlert && item.isNewSeasonRelease -> stringResource(Res.string.cw_new_season)
        item.isReleaseAlert -> stringResource(Res.string.cw_new_episode)
        airDateText != null -> airDateText
        else -> stringResource(Res.string.home_continue_watching_up_next)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ContinueWatchingWideCard(
    item: ContinueWatchingItem,
    layout: ContinueWatchingLayout,
    useEpisodeThumbnails: Boolean,
    blurNextUp: Boolean,
    onClick: (() -> Unit)?,
    onLongClick: (() -> Unit)?,
) {
    val resume = item.foldResumeInfo()
    val clock = if (resume.fraction > 0f)
        remember(item.resumePositionMs, item.durationMs) { foldTimecode(item.resumePositionMs, item.durationMs) }
        else null
    val largeText = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.1f
    val cornerRadius = rememberPosterCardStyleUiState().cornerRadiusDp.dp
    val press = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .width(layout.wideCardWidth)
            .height(layout.wideCardHeight)
            .pressScale(press)
            .clip(RoundedCornerShape(cornerRadius))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f))
            .border(
                width = 1.5.dp,
                color = Color.White.copy(alpha = 0.15f),
                shape = RoundedCornerShape(cornerRadius),
            )
            .combinedClickable(
                interactionSource = press,
                indication = LocalIndication.current,
                enabled = onClick != null || onLongClick != null,
                onClick = { onClick?.invoke() },
                onLongClick = onLongClick,
            ),
    ) {
        val artworkUrl = item.continueWatchingArtworkUrl(useEpisodeThumbnails)
        val shouldBlurArtwork = item.shouldBlurContinueWatchingArtwork(
            blurUnwatchedEpisodes = blurNextUp,
            useEpisodeThumbnails = useEpisodeThumbnails,
            artworkUrl = artworkUrl,
        )
        ArtworkPanel(
            imageUrl = artworkUrl,
            width = layout.widePosterStripWidth,
            blurred = shouldBlurArtwork,
            fallbackUrl = item.fallbackUrlForArtwork(artworkUrl),
            contentScale = if (item.isCloudLibraryItem()) ContentScale.Fit else ContentScale.Crop,
            modifier = Modifier.fillMaxHeight(),
        )
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .weight(1f)
                .padding(horizontal = layout.wideContentPadding,
                    vertical = if (largeText) 5.dp else layout.wideContentPadding),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            val isCompact = layout.wideCardWidth < 350.dp
            val wideMetaLine = localizedContinueWatchingMetaLine(item)
            val episodeTitle = localizedEpisodeTitle(item.episodeTitle, item.episodeNumber)
            Column(verticalArrangement = Arrangement.spacedBy(if (isCompact || largeText) 2.dp else 4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    Text(
                        text = item.title,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = layout.wideTitleSize, lineHeight = layout.wideTitleSize * 1.2f,
                            fontWeight = FontWeight.Bold,
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (item.shufflePlayback) ShuffleBadge()
                    if (resume.fraction <= 0f && item.seasonNumber != null && item.episodeNumber != null) {
                        val todayIsoDate = CurrentDateProvider.todayIsoDate()
                        val badgeText = when {
                            item.isPremiere -> {
                                computePremiereBadgeText(item.released, todayIsoDate)
                                    ?: stringResource(Res.string.cw_premiere)
                            }
                            item.isReleaseAlert -> {
                                if (item.isNewSeasonRelease) stringResource(Res.string.cw_new_season)
                                else stringResource(Res.string.cw_new_episode)
                            }
                            else -> {
                                computeAirDateBadgeText(item.released, todayIsoDate)
                                    ?: stringResource(Res.string.home_continue_watching_up_next)
                            }
                        }
                        UpNextBadge(item = item, text = badgeText, compact = isCompact, textSize = layout.wideBadgeTextSize)
                    }
                }
                Text(
                    text = foldEpisodeLabel(
                        wideMetaLine,
                        resume.fraction > 0f && item.seasonNumber != null && item.episodeNumber != null && !largeText,
                    ),
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = layout.wideMetaSize, lineHeight = layout.wideMetaSize * 1.2f,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (episodeTitle != null && !largeText && (!isCompact || resume.fraction <= 0f)) {
                    Text(
                        text = episodeTitle,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = layout.wideMetaSize, lineHeight = layout.wideMetaSize * 1.2f,
                            fontWeight = FontWeight.Medium,
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (resume.fraction > 0f) {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = resume.label(),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = if (layout.progressLabelSize.value < 12f) 12.sp else layout.progressLabelSize,
                                fontWeight = FontWeight.SemiBold,
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (resume.minutesLeft != null && resume.minutesLeft > 0L && !largeText && (clock != null || !isCompact)) {
                            Text(
                                text = clock ?: "${continueWatchingProgressPercent(resume.fraction)}%",
                                modifier = Modifier.padding(start = 6.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = if (layout.progressLabelSize.value < 12f) 12.sp else layout.progressLabelSize,
                                maxLines = 1,
                            )
                        }
                    }
                    FoldTimeline(
                        progress = resume.fraction,
                        modifier = Modifier.fillMaxWidth(),
                        height = layout.progressHeight,
                        trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f),
                        ink = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ContinueWatchingPosterCard(
    item: ContinueWatchingItem,
    layout: ContinueWatchingLayout,
    useEpisodeThumbnails: Boolean,
    blurNextUp: Boolean,
    onClick: (() -> Unit)?,
    onLongClick: (() -> Unit)?,
) {
    val resume = item.foldResumeInfo()
    val clock = if (resume.fraction > 0f)
        remember(item.resumePositionMs, item.durationMs) { foldTimecode(item.resumePositionMs, item.durationMs) }
        else null
    val cornerRadius = rememberPosterCardStyleUiState().cornerRadiusDp.dp
    val imageUrl = item.continueWatchingPosterArtworkUrl(useEpisodeThumbnails)
    val shouldBlurArtwork = item.shouldBlurContinueWatchingArtwork(
        blurUnwatchedEpisodes = blurNextUp,
        useEpisodeThumbnails = useEpisodeThumbnails,
        artworkUrl = imageUrl,
    )
    Column(
        modifier = Modifier.width(layout.posterCardWidth),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(layout.posterCardHeight)
                .clip(RoundedCornerShape(cornerRadius))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .nuvioCardDepth(
                    shape = RoundedCornerShape(cornerRadius),
                    surface = NuvioCardDepthSurface.ContinueWatching,
                )
                .posterCardClickable(
                    onClick = onClick,
                    onLongClick = onLongClick,
                    source = rememberPosterLiftSource(imageUrl, cornerRadius, artwork = imageUrl.takeUnless { shouldBlurArtwork }),
                ),
        ) {
            if (imageUrl != null) {
                val cwFallbackUrl = item.fallbackUrlForArtwork(imageUrl)
                val cwImageModel = continuewatchingImageModel(
                    imageUrl = cloudLibraryDisplayArtworkUrl(imageUrl),
                    fallbackUrl = cwFallbackUrl,
                )
                AsyncImage(
                    model = cwImageModel,
                    contentDescription = item.title,
                    modifier = Modifier
                        .fillMaxSize()
                        .then(if (shouldBlurArtwork) Modifier.blur(18.dp) else Modifier),
                    contentScale = if (item.isCloudLibraryItem()) ContentScale.Fit else ContentScale.Crop,
                )
            }
            if (item.shufflePlayback) ShuffleBadge(Modifier.align(Alignment.TopStart).padding(8.dp))
            if (resume.fraction <= 0f && item.seasonNumber != null && item.episodeNumber != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp),
                ) {
                    val todayIsoDate = CurrentDateProvider.todayIsoDate()
                    val badgeText = when {
                        item.isPremiere -> {
                            computePremiereBadgeText(item.released, todayIsoDate)
                                ?: stringResource(Res.string.cw_premiere)
                        }
                        item.isReleaseAlert -> {
                            if (item.isNewSeasonRelease) stringResource(Res.string.cw_new_season)
                            else stringResource(Res.string.cw_new_episode)
                        }
                        else -> {
                            computeAirDateBadgeText(item.released, todayIsoDate, short = true)
                                ?: stringResource(Res.string.home_continue_watching_up_next)
                        }
                    }
                    UpNextBadge(item = item, text = badgeText, compact = true, textSize = layout.posterBadgeTextSize)
                }
            }
            if (resume.fraction > 0f) {
                if (clock != null && !item.shufflePlayback && layout.posterCardWidth >= 112.dp &&
                    androidx.compose.ui.platform.LocalDensity.current.fontScale <= 1.2f) {
                    FoldClock(clock, Modifier.align(Alignment.TopEnd).padding(6.dp))
                }
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(6.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xED0F1219))
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (item.seasonNumber != null && item.episodeNumber != null) {
                        Text(
                            text = localizedContinueWatchingMetaLine(item),
                            color = Color.White.copy(alpha = 0.80f),
                            fontSize = if (layout.posterBadgeTextSize.value < 12f) 12.sp else layout.posterBadgeTextSize,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = resume.label(),
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = if (layout.progressLabelSize.value < 12f) 12.sp else layout.progressLabelSize,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    FoldTimeline(
                        progress = resume.fraction,
                        modifier = Modifier.fillMaxWidth(),
                        height = layout.progressHeight,
                        trackColor = Color.White.copy(alpha = 0.23f),
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top,
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(layout.posterTitleBlockHeight),
            ) {
                Text(
                    text = item.title,
                    modifier = Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = layout.posterTitleSize,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 18.sp,
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (resume.fraction <= 0f && item.seasonNumber != null && item.episodeNumber != null) {
                Text(
                    text = stringResource(
                        Res.string.streams_episode_badge,
                        item.seasonNumber,
                        item.episodeNumber,
                    ),
                    modifier = Modifier.padding(start = 6.dp),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = layout.posterMetaSize,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ArtworkPanel(
    imageUrl: String?,
    width: Dp,
    blurred: Boolean = false,
    fallbackUrl: String? = null,
    contentScale: ContentScale = ContentScale.Crop,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .width(width)
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        if (imageUrl != null) {
            val artworkModel = continuewatchingImageModel(
                imageUrl = cloudLibraryDisplayArtworkUrl(imageUrl),
                fallbackUrl = fallbackUrl,
            )
            AsyncImage(
                model = artworkModel,
                contentDescription = null,
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (blurred) Modifier.blur(18.dp) else Modifier),
                contentScale = contentScale,
            )
        }
    }
}

@Composable
private fun continueWatchingBadgeBackground(item: ContinueWatchingItem): Color = when {
    item.isPremiere -> ContinueWatchingPremiereBadgeColor
    item.isNewSeasonRelease -> ContinueWatchingNewSeasonBadgeColor
    item.isReleaseAlert -> ContinueWatchingNewEpisodeBadgeColor
    else -> MaterialTheme.colorScheme.background.copy(alpha = 0.80f)
}

@Composable
private fun UpNextBadge(
    item: ContinueWatchingItem,
    text: String,
    compact: Boolean,
    textSize: androidx.compose.ui.unit.TextUnit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(if (compact) 4.dp else 12.dp))
            .background(continueWatchingBadgeBackground(item))
            .padding(
                horizontal = if (compact) 6.dp else 8.dp,
                vertical = if (compact) 3.dp else 4.dp,
            ),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = textSize,
                fontWeight = FontWeight.Bold,
            ),
            color = Color.White,
            maxLines = 1,
        )
    }
}

internal data class ContinueWatchingLayout(
    val itemGap: Dp,
    val wideCardWidth: Dp,
    val wideCardHeight: Dp,
    val widePosterStripWidth: Dp,
    val wideContentPadding: Dp,
    val posterCardWidth: Dp,
    val posterCardHeight: Dp,
    val progressHeight: Dp,
    val wideTitleSize: androidx.compose.ui.unit.TextUnit,
    val wideMetaSize: androidx.compose.ui.unit.TextUnit,
    val posterTitleSize: androidx.compose.ui.unit.TextUnit,
    val posterTitleBlockHeight: Dp,
    val posterMetaSize: androidx.compose.ui.unit.TextUnit,
    val progressLabelSize: androidx.compose.ui.unit.TextUnit,
    val wideBadgeTextSize: androidx.compose.ui.unit.TextUnit,
    val posterBadgeTextSize: androidx.compose.ui.unit.TextUnit,
)

internal fun rememberContinueWatchingLayout(
    maxWidthDp: Float,
    posterCardStyle: PosterCardStyleUiState = PosterCardStyleUiState(),
): ContinueWatchingLayout {
    return when {
        maxWidthDp >= 1440f -> ContinueWatchingLayout(
            itemGap = 20.dp,
            wideCardWidth = 400.dp,
            wideCardHeight = 160.dp,
            widePosterStripWidth = 100.dp,
            wideContentPadding = 16.dp,
            posterCardWidth = posterCardStyle.widthDp.dp,
            posterCardHeight = posterCardStyle.heightDp.dp,
            progressHeight = 6.dp,
            wideTitleSize = 20.sp,
            wideMetaSize = 16.sp,
            posterTitleSize = 16.sp,
            posterTitleBlockHeight = 40.dp,
            posterMetaSize = 14.sp,
            progressLabelSize = 14.sp,
            wideBadgeTextSize = 14.sp,
            posterBadgeTextSize = 12.sp,
        )
        maxWidthDp >= 1024f -> ContinueWatchingLayout(
            itemGap = 18.dp,
            wideCardWidth = 350.dp,
            wideCardHeight = 140.dp,
            widePosterStripWidth = 90.dp,
            wideContentPadding = 14.dp,
            posterCardWidth = posterCardStyle.widthDp.dp,
            posterCardHeight = posterCardStyle.heightDp.dp,
            progressHeight = 5.dp,
            wideTitleSize = 18.sp,
            wideMetaSize = 15.sp,
            posterTitleSize = 15.sp,
            posterTitleBlockHeight = 40.dp,
            posterMetaSize = 13.sp,
            progressLabelSize = 13.sp,
            wideBadgeTextSize = 13.sp,
            posterBadgeTextSize = 10.sp,
        )
        maxWidthDp >= 768f -> ContinueWatchingLayout(
            itemGap = 16.dp,
            wideCardWidth = 320.dp,
            wideCardHeight = 130.dp,
            widePosterStripWidth = 85.dp,
            wideContentPadding = 12.dp,
            posterCardWidth = posterCardStyle.widthDp.dp,
            posterCardHeight = posterCardStyle.heightDp.dp,
            progressHeight = 4.dp,
            wideTitleSize = 17.sp,
            wideMetaSize = 14.sp,
            posterTitleSize = 14.sp,
            posterTitleBlockHeight = 38.dp,
            posterMetaSize = 12.sp,
            progressLabelSize = 12.sp,
            wideBadgeTextSize = 12.sp,
            posterBadgeTextSize = 10.sp,
        )
        else -> ContinueWatchingLayout(
            itemGap = 16.dp,
            wideCardWidth = 280.dp,
            wideCardHeight = 120.dp,
            widePosterStripWidth = 80.dp,
            wideContentPadding = 12.dp,
            posterCardWidth = posterCardStyle.widthDp.dp,
            posterCardHeight = posterCardStyle.heightDp.dp,
            progressHeight = 4.dp,
            wideTitleSize = 16.sp,
            wideMetaSize = 13.sp,
            posterTitleSize = 14.sp,
            posterTitleBlockHeight = 38.dp,
            posterMetaSize = 12.sp,
            progressLabelSize = 11.sp,
            wideBadgeTextSize = 12.sp,
            posterBadgeTextSize = 10.sp,
        )
    }
}
