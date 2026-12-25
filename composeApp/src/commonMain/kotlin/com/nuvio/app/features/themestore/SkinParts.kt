package com.nuvio.app.features.themestore

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.FoldMissingArtwork
import com.nuvio.app.core.ui.LocalPosterCardStyle
import com.nuvio.app.core.ui.PosterCardStyleUiState
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.core.ui.posterCardClickable
import com.nuvio.app.core.ui.rememberPosterCardStyleUiState
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.components.HomeCatalogRowSection
import com.nuvio.app.features.home.components.HomeCollectionRowSection
import com.nuvio.app.features.home.components.shouldBlurContinueWatchingArtwork
import com.nuvio.app.features.watchprogress.ContinueWatchingItem
import com.nuvio.app.features.watchprogress.continueWatchingItemKey
import com.nuvio.app.foldable.motion.pressScale
import kotlinx.coroutines.delay
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.home_view_details
import nuvio.composeapp.generated.resources.poster_logo_content_description
import org.jetbrains.compose.resources.stringResource

/** True inside a picture of a skin, which has no system bars of its own. */
internal val LocalSkinPreview = staticCompositionLocalOf { false }

@Composable
internal fun skinInsets(insets: WindowInsets): WindowInsets = if (LocalSkinPreview.current) WindowInsets(0) else insets

/** The page margin of the skins' Homes. */
internal fun skinMargin(width: Dp): Dp = if (width < 600.dp) 16.dp else 28.dp

/** The status bar and a top bar the page draws under. */
@Composable
internal fun skinTopInset(): Dp = skinInsets(WindowInsets.statusBars).asPaddingValues().calculateTopPadding() + LocalSkinTopBar.current

/** Artwork that falls back to [backup] and then to the [title] itself. */
@Composable
internal fun SkinArt(
    url: String?,
    title: String,
    modifier: Modifier = Modifier,
    backup: String? = null,
    alignment: Alignment = Alignment.Center,
    describe: Boolean = true,
) {
    var failed by remember(url, backup) { mutableStateOf(0) }
    val source = listOf(url, backup).filter { !it.isNullOrBlank() }.distinct().getOrNull(failed)
    Box(modifier) {
        if (source == null) {
            FoldMissingArtwork(title)
        } else {
            AsyncImage(
                model = source,
                contentDescription = title.takeIf { describe },
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                alignment = alignment,
                onError = { failed++ },
            )
        }
    }
}

/** The title as its own artwork where there is any, otherwise in [style]. */
@Composable
internal fun SkinTitleArt(item: MetaPreview, style: TextStyle, modifier: Modifier = Modifier, height: Dp = 72.dp, center: Boolean = false, color: Color = Color.White) {
    var failed by remember(item.logo) { mutableStateOf(false) }
    if (!item.logo.isNullOrBlank() && !failed) {
        AsyncImage(
            model = item.logo,
            contentDescription = stringResource(Res.string.poster_logo_content_description, item.name),
            modifier = modifier.widthIn(max = 320.dp).fillMaxWidth().height(height),
            contentScale = ContentScale.Fit,
            alignment = if (center) Alignment.BottomCenter else Alignment.BottomStart,
            onError = { failed = true },
        )
    } else {
        Text(
            item.name,
            modifier,
            color = color,
            style = style,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = if (center) androidx.compose.ui.text.style.TextAlign.Center else null,
        )
    }
}

/** A shade that grows downwards, for white text over any art. */
internal fun Modifier.skinScrim(color: Color, from: Float = 0.35f): Modifier =
    background(Brush.verticalGradient(from to color.copy(alpha = 0f), (from + 1f) / 2f to color.copy(alpha = 0.72f), 1f to color))

@Composable
internal fun SkinButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    fill: Color = MaterialTheme.colorScheme.primary,
    ink: Color = MaterialTheme.colorScheme.onPrimary,
    shape: Shape = RoundedCornerShape(LocalSkin.current.skin.buttonCorner),
) {
    val press = remember { MutableInteractionSource() }
    Row(
        modifier.pressScale(press).heightIn(min = 48.dp).clip(shape).background(fill)
            .clickable(press, LocalIndication.current, role = Role.Button, onClick = onClick).padding(horizontal = 20.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(20.dp), ink)
        Text(label, color = ink, style = MaterialTheme.typography.labelLarge.copy(fontSize = 16.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** "View details" for [item], the same on every billboard. */
@Composable
internal fun SkinDetailsButton(
    item: MetaPreview,
    state: SkinHomeState,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    fill: Color = MaterialTheme.colorScheme.primary,
    ink: Color = MaterialTheme.colorScheme.onPrimary,
) {
    val open = state.onTitle ?: return
    SkinButton(stringResource(Res.string.home_view_details), { open(item) }, modifier, icon, fill, ink)
}

/** "Popular - Movies" with its kind quieter. */
internal fun shelfTitle(title: String, soft: Color): AnnotatedString {
    val kind = title.substringAfterLast(" - ", "")
    if (kind.isBlank()) return AnnotatedString(title)
    return buildAnnotatedString {
        append(title.substringBeforeLast(" - ").trimEnd())
        withStyle(SpanStyle(color = soft, fontWeight = FontWeight.Normal)) { append("  $kind") }
    }
}

/** A row's heading. [action] names what a tap opens; without [onClick] it is only a heading. */
@Composable
internal fun SkinHeading(title: String, modifier: Modifier = Modifier, size: Int = 20, action: String? = null, onClick: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().heightIn(min = 44.dp).then(if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClickLabel = action, onClick = onClick)),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            shelfTitle(title, colors.onSurfaceVariant),
            Modifier.weight(1f, fill = false).semantics { heading() },
            color = colors.onBackground,
            style = MaterialTheme.typography.titleLarge.copy(fontSize = size.sp, lineHeight = (size + 5).sp, fontWeight = FontWeight.Bold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (onClick != null && action != null) {
            Text(action, color = colors.primary, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
    }
}

/** The user's poster settings, with a skin's own size and shape where the user has not chosen. */
@Composable
internal fun rememberSkinPosters(width: Dp, landscape: Boolean = false): PosterCardStyleUiState {
    val style = rememberPosterCardStyleUiState()
    return remember(style, width, landscape) {
        style.copy(
            widthDp = if (style.widthChosen) style.widthDp else width.value.toInt(),
            catalogLandscapeModeEnabled = landscape || style.catalogLandscapeModeEnabled,
            hideLabelsEnabled = if (style.labelsChosen) style.hideLabelsEnabled else true,
        )
    }
}

/** One of the user's rows as posters. The row is the app's own, so watched marks, ratings and long presses are too. */
@Composable
internal fun SkinShelfRow(shelf: SkinShelf, state: SkinHomeState, posters: PosterCardStyleUiState, margin: Dp, modifier: Modifier = Modifier) {
    CompositionLocalProvider(LocalPosterCardStyle provides posters) {
        when (shelf) {
            is SkinTitles -> HomeCatalogRowSection(
                section = remember(shelf) { shelf.section.copy(title = "") },
                entries = shelf.items,
                modifier = modifier,
                sectionPadding = margin,
                showRatings = state.showRatings,
                watchedKeys = state.watchedKeys,
                fullyWatchedSeriesKeys = state.fullyWatchedKeys,
                onPosterClick = state.onTitle,
                onPosterLongClick = state.onTitleMenu,
            )
            is SkinFolders -> HomeCollectionRowSection(
                collection = remember(shelf) { shelf.collection.copy(title = "") },
                modifier = modifier,
                sectionPadding = margin,
                animateGifs = state.animateGifs,
                onFolderClick = state.onFolder,
            )
        }
    }
}

/** What a tap on the heading of [shelf] opens, if there is more of it. */
internal fun SkinHomeState.openAll(shelf: SkinShelf): (() -> Unit)? =
    (shelf as? SkinTitles)?.takeIf { it.opensAll }?.let { titles -> onShelf?.let { open -> { open(titles.section) } } }

/** Started titles as wide cards with their progress, in the shape of the skin. */
@Composable
internal fun SkinResumeRow(items: List<ContinueWatchingItem>, state: SkinHomeState, margin: Dp, width: Dp, corner: Dp = LocalSkin.current.skin.posterCorner) {
    LazyRow(contentPadding = PaddingValues(horizontal = margin), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(items, key = { continueWatchingItemKey(it) + it.videoId }) { SkinResumeCard(it, state, Modifier.width(width), corner) }
    }
}

@Composable
internal fun SkinResumeCard(item: ContinueWatchingItem, state: SkinHomeState, modifier: Modifier, corner: Dp) {
    val colors = MaterialTheme.colorScheme
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SkinResumeArt(item, state, Modifier.fillMaxWidth().aspectRatio(16f / 9f), corner)
        Column {
            Text(item.title, color = colors.onBackground, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (item.subtitle.isNotBlank()) {
                Text(item.subtitle, color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun SkinResumeArt(item: ContinueWatchingItem, state: SkinHomeState, modifier: Modifier, corner: Dp) {
    val art = item.skinArt(wide = true)
    Box(
        modifier.clip(RoundedCornerShape(corner)).background(MaterialTheme.colorScheme.surfaceVariant).posterCardClickable(
            onClick = state.onResume?.let { { it(item) } },
            onLongClick = state.onResumeMenu?.let { { it(item) } },
            zoomImageUrl = art,
            zoomCornerRadius = corner,
        ),
    ) {
        val blurred = item.shouldBlurContinueWatchingArtwork(state.blurUnwatched, true, art)
        SkinArt(art, item.title, Modifier.fillMaxSize().then(if (blurred) Modifier.blur(18.dp) else Modifier))
        item.skinProgress()?.let { SkinProgress(it, Modifier.align(Alignment.BottomStart).fillMaxWidth()) }
    }
}

@Composable
internal fun SkinProgress(fraction: Float, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary) {
    Box(modifier.height(4.dp).background(Color.Black.copy(alpha = 0.55f))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(color))
    }
}

/** Where a pager is; a number instead of dots once there are too many to tell apart. */
@Composable
internal fun SkinDots(pager: PagerState, modifier: Modifier = Modifier, on: Color = MaterialTheme.colorScheme.primary, off: Color = MaterialTheme.colorScheme.outline) {
    val count = pager.pageCount
    if (count < 2) return
    if (count > 14) {
        Text("${pager.currentPage + 1} / $count", modifier, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
        return
    }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(count) { page ->
            val current = page == pager.currentPage
            Box(Modifier.size(if (current) 9.dp else 7.dp).background(if (current) on else off, CircleShape))
        }
    }
}

/** The time of day, for the console skins. */
@Composable
internal fun SkinClock(style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    var time by remember { mutableStateOf(skinClockText()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(5_000)
            time = skinClockText()
        }
    }
    Text(time, modifier, color = color, style = style, maxLines = 1)
}

/** The room a page leaves at its end for the navigation. */
@Composable
internal fun skinBottomInset(): Dp = nuvioSafeBottomPadding(24.dp)

/** Continue watching and upcoming, each under its heading. */
internal fun LazyListScope.skinResume(state: SkinHomeState, margin: Dp, width: Dp, titles: Pair<String, String>, heading: @Composable (String) -> Unit) {
    for ((title, items) in listOf(titles.first to state.resume, titles.second to state.upcoming)) {
        if (items.isEmpty()) continue
        item(key = "resume_$title", contentType = "resume") {
            Column {
                heading(title)
                SkinResumeRow(items, state, margin, width)
            }
        }
    }
}
