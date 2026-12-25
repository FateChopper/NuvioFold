package com.nuvio.app.features.livetv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.Chip
import com.nuvio.app.core.ui.LocalPosterSources
import com.nuvio.app.core.ui.NuvioProgressBar
import com.nuvio.app.core.ui.PosterLiftSource
import com.nuvio.app.core.ui.anchor
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.posterLiftSource
import com.nuvio.app.core.ui.rememberPosterLiftSource
import com.nuvio.app.features.watchprogress.WatchProgressClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.live_tv_add_favourite
import nuvio.composeapp.generated.resources.live_tv_all
import nuvio.composeapp.generated.resources.live_tv_favourites
import nuvio.composeapp.generated.resources.live_tv_live
import nuvio.composeapp.generated.resources.live_tv_next
import nuvio.composeapp.generated.resources.live_tv_no_favourites
import nuvio.composeapp.generated.resources.live_tv_no_match
import nuvio.composeapp.generated.resources.live_tv_remove_favourite
import org.jetbrains.compose.resources.stringResource

/** The time, once a minute: what is on now changes no faster than that. */
@Composable
internal fun rememberLiveTvNow(): Long {
    var now by remember { mutableLongStateOf(WatchProgressClock.nowEpochMs()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = WatchProgressClock.nowEpochMs()
            delay(MinuteMs - now % MinuteMs)
        }
    }
    return now
}

/**
 * The channels to list. Kept while other parts of [state] change, and a search through tens of thousands of names runs
 * off the main thread, with the last result on screen until it is done.
 */
@Composable
internal fun rememberShownChannels(state: LiveTvUiState, query: String = ""): List<LiveTvChannel> {
    val favourites = state.library.favourites.takeIf { state.filter == LiveTvFilter.Favourites }
    val filtered = remember(state.channels, state.filter, favourites) { state.shown() }
    if (query.isBlank()) return filtered
    var found by remember(filtered) { mutableStateOf(filtered) }
    LaunchedEffect(filtered, query) { found = withContext(Dispatchers.Default) { filtered.named(query) } }
    return found
}

/** All, favourites and the playlist's groups. */
@Composable
internal fun LiveTvFilters(state: LiveTvUiState, contentPadding: PaddingValues, modifier: Modifier = Modifier) {
    val selected = state.filter
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = (selected as? LiveTvFilter.Group)?.let { state.groups.indexOf(it.name) + 2 }?.coerceAtLeast(0) ?: 0,
    )
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        state = listState,
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item { Chip(stringResource(Res.string.live_tv_all), selected == LiveTvFilter.All, { LiveTvRepository.show(LiveTvFilter.All) }) }
        item {
            Chip(
                label = stringResource(Res.string.live_tv_favourites),
                selected = selected == LiveTvFilter.Favourites,
                onClick = { LiveTvRepository.show(LiveTvFilter.Favourites) },
            )
        }
        items(state.groups) { group ->
            Chip(group, selected == LiveTvFilter.Group(group), { LiveTvRepository.show(LiveTvFilter.Group(group)) })
        }
    }
}

/** Why the list is empty. */
@Composable
internal fun LiveTvEmptyText(state: LiveTvUiState, modifier: Modifier = Modifier) {
    val noFavourites = state.filter == LiveTvFilter.Favourites && state.favourites.isEmpty()
    Text(
        text = stringResource(if (noFavourites) Res.string.live_tv_no_favourites else Res.string.live_tv_no_match),
        modifier = modifier.padding(vertical = 24.dp),
        color = MaterialTheme.nuvio.colors.textSecondary,
        style = MaterialTheme.typography.bodyLarge,
    )
}

/** The channel list inside the player: beside the video in book posture, below it in tabletop, over it when flat. */
@Composable
internal fun LiveTvPlayerChannels(playingId: String?, modifier: Modifier = Modifier, contentPadding: Dp = 16.dp) {
    val state by LiveTvRepository.state.collectAsStateWithLifecycle()
    val switchTo = LocalLiveTvSwitch.current
    val channels = rememberShownChannels(state)
    val listState = rememberLazyListState()
    val now = rememberLiveTvNow()
    val clock = rememberLiveTvClock()
    LaunchedEffect(Unit) { LiveTvRepository.open() }
    LaunchedEffect(state.filter, channels.isEmpty()) {
        listState.scrollToItem((channels.indexOfFirst { it.id == playingId } - 1).coerceAtLeast(0))
    }
    Column(modifier) {
        LiveTvFilters(state, PaddingValues(horizontal = contentPadding), Modifier.padding(vertical = 12.dp))
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = contentPadding, end = contentPadding, bottom = contentPadding),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (channels.isEmpty()) item { LiveTvEmptyText(state) }
            items(channels, key = { it.id }) { channel ->
                LiveTvChannelRow(
                    channel = channel,
                    guide = state.guide,
                    favourite = channel.id in state.favourites,
                    nowMs = now,
                    clock = clock,
                    playing = channel.id == playingId,
                    onClick = { if (channel.id != playingId) switchTo(channel) },
                )
            }
        }
    }
}

/** One channel: its logo and name, what is on with how far it got, and what follows. */
@Composable
internal fun LiveTvChannelRow(
    channel: LiveTvChannel,
    guide: LiveTvGuide,
    favourite: Boolean,
    nowMs: Long,
    clock: (Long) -> String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    playing: Boolean = false,
) {
    val tokens = MaterialTheme.nuvio
    val shape = RoundedCornerShape(16.dp)
    val logo = rememberLogoSource(channel, LogoRadius)
    val on = remember(guide, channel, nowMs) { guide.nowOn(channel, nowMs) }
    val next = remember(guide, channel, nowMs) { guide.nextOn(channel, nowMs) }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(tokens.colors.surfaceCard)
            .then(if (playing) Modifier.border(2.dp, tokens.colors.accent, shape) else Modifier)
            .clickable(onClick = openingFrom(logo, onClick))
            .semantics { selected = playing }
            .padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChannelLogo(channel, Modifier.posterLiftSource(logo).size(width = 72.dp, height = 48.dp).clip(RoundedCornerShape(LogoRadius)))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = channel.name,
                color = tokens.colors.textPrimary,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (on != null) {
                Text(
                    text = on.title,
                    color = tokens.colors.textSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                NuvioProgressBar(progress = on.progress(nowMs), modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp), height = 3.dp)
            }
            if (next != null) {
                Text(
                    text = stringResource(Res.string.live_tv_next, clock(next.startMs), next.title),
                    color = tokens.colors.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else if (on == null && channel.group.isNotBlank()) {
                Text(
                    text = channel.group,
                    color = tokens.colors.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        IconButton(onClick = { LiveTvRepository.toggleFavourite(channel.id) }) {
            Icon(
                imageVector = if (favourite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                contentDescription = stringResource(
                    if (favourite) Res.string.live_tv_remove_favourite else Res.string.live_tv_add_favourite,
                    channel.name,
                ),
                tint = if (favourite) tokens.colors.accent else tokens.colors.textSecondary,
            )
        }
    }
}

/** The logo of [channel] as what its player grows out of. Not as artwork, which would be cropped to fill the window. */
@Composable
internal fun rememberLogoSource(channel: LiveTvChannel, cornerRadius: Dp): PosterLiftSource =
    rememberPosterLiftSource(key = channel.id, cornerRadius = cornerRadius, artwork = null)

/** [open], from where [logo] is. */
@Composable
internal fun openingFrom(logo: PosterLiftSource, open: () -> Unit): () -> Unit {
    val sources = LocalPosterSources.current
    return {
        logo.anchor()?.let { sources?.tapped(it) }
        open()
    }
}

@Composable
internal fun ChannelLogo(
    channel: LiveTvChannel,
    modifier: Modifier = Modifier,
    initials: TextStyle = MaterialTheme.typography.titleMedium,
) {
    val tokens = MaterialTheme.nuvio
    var loaded by remember(channel.logoUrl) { mutableStateOf(false) }
    Box(
        modifier = modifier.background(tokens.colors.surfaceElevated),
        contentAlignment = Alignment.Center,
    ) {
        if (!loaded) {
            Text(
                text = initialsOf(channel.name),
                color = tokens.colors.textSecondary,
                style = initials,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
        if (channel.logoUrl != null) {
            AsyncImage(
                model = channel.logoUrl,
                contentDescription = null,
                onSuccess = { loaded = true },
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxHeight().fillMaxWidth().padding(6.dp),
            )
        }
    }
}

/** "BBC One HD" is "BO". */
internal fun initialsOf(name: String): String =
    name.split(' ', '-', '.', '_').mapNotNull { word -> word.firstOrNull(Char::isLetterOrDigit) }.take(2).joinToString("").uppercase()

/** What the player shows for a live channel where a film shows its time. */
@Composable
internal fun LiveTvBadge(modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(8.dp).background(LiveRed, CircleShape))
        Text(
            text = stringResource(Res.string.live_tv_live),
            color = Color.White,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
        )
    }
}

private val LiveRed = Color(0xFFFF4D4D)
private val LogoRadius = 10.dp
private const val MinuteMs = 60_000L
