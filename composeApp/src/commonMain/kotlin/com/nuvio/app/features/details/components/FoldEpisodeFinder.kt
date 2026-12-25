// SPDX-License-Identifier: GPL-3.0-only
package com.nuvio.app.features.details.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.nuvio.app.core.i18n.localizedEpisodeTitle
import com.nuvio.app.core.i18n.localizedSeasonEpisodeCode
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.watching.application.WatchingState
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import com.nuvio.app.features.watchprogress.buildPlaybackVideoId
import com.nuvio.app.foldable.foldPane
import com.nuvio.app.foldable.glass.FoldDialogGlass
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

private data class FinderRow(
    val index: Int,
    val season: Int,
    val video: MetaVideo,
    val watched: Boolean,
    val words: String,
)

private val finderCode = Regex("""(?:s(\d+)\s*e|(\d+)x)(\d+)""")
private val finderWords = Regex("""\s+""")

// Search across seasons, including specials. The old list and its scroll position
// remain untouched. A bare episode number must not also match 10, 11, 12, etc.
private fun findEpisodes(rows: List<FinderRow>, input: String, unwatched: Boolean, reverse: Boolean): List<FinderRow> {
    val query = input.trim().lowercase()
    val code = finderCode.matchEntire(query)?.groupValues
    val season = code?.let { it[1].ifEmpty { it[2] }.toIntOrNull() }
    val number = (code?.get(3) ?: query.removePrefix("e")).toIntOrNull()
    val terms = if (query.isEmpty()) emptyList() else query.split(finderWords)
    val hits = rows.filter { row ->
        (!unwatched || !row.watched) && when {
            code != null -> season == row.season && number != null && number == row.video.episode
            number != null -> number == row.video.episode
            else -> terms.all { it in row.words }
        }
    }
    return if (reverse) hits.asReversed() else hits
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FoldEpisodeFinder(
    meta: MetaDetails,
    seasons: List<Int>,
    grouped: Map<Int, List<MetaVideo>>,
    progressByVideoId: Map<String, WatchProgressEntry>,
    watchedKeys: Set<String>,
    onPlay: ((MetaVideo) -> Unit)?,
    onActions: ((MetaVideo) -> Unit)?,
) {
    if (onPlay == null || meta.videos.size < 2) return
    var open by rememberSaveable(meta.id) { mutableStateOf(false) }
    IconButton(onClick = { open = true }) {
        Icon(Icons.Rounded.Search, stringResource(Res.string.fold_find_episodes), Modifier.size(26.dp), MaterialTheme.colorScheme.onBackground)
    }
    if (!open) return

    // Allocate and normalize searchable text only while the finder is visible.
    val rows = remember(meta.id, meta.type, seasons, grouped, progressByVideoId, watchedKeys) {
        buildList<FinderRow> {
            for (season in seasons) for (video in grouped[season].orEmpty()) {
                val id = buildPlaybackVideoId(
                    parentMetaId = meta.id,
                    seasonNumber = video.season,
                    episodeNumber = video.episode,
                    fallbackVideoId = video.id,
                )
                val watched = progressByVideoId[id]?.isEffectivelyCompleted == true ||
                    WatchingState.isEpisodeWatched(watchedKeys, meta.type, meta.id, video)
                add(FinderRow(size, season, video, watched, (video.title + " " + video.overview.orEmpty()).lowercase()))
            }
        }
    }
    var query by rememberSaveable(meta.id) { mutableStateOf("") }
    var unwatched by rememberSaveable(meta.id) { mutableStateOf(false) }
    var reverse by rememberSaveable(meta.id) { mutableStateOf(false) }
    val matches = remember(rows, query, unwatched, reverse) { findEpisodes(rows, query, unwatched, reverse) }
    val list = rememberLazyListState()
    LaunchedEffect(query, unwatched, reverse) { list.scrollToItem(0) }
    Dialog(
        onDismissRequest = { open = false },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(12.dp), contentAlignment = Alignment.Center) {
            FoldDialogGlass(Modifier.foldPane().widthIn(max = 600.dp).fillMaxWidth().heightIn(max = 650.dp)) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(Res.string.fold_find_episodes),
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.weight(1f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Text(matches.size.toString(), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        IconButton(onClick = { open = false }) {
                            Icon(Icons.Rounded.Close, contentDescription = stringResource(Res.string.action_close))
                        }
                    }
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it.take(150) },
                        singleLine = true,
                        placeholder = { Text(stringResource(Res.string.fold_finder_hint), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        trailingIcon = {
                            if (query.isNotEmpty()) IconButton(onClick = { query = "" }) {
                                Icon(Icons.Rounded.Close, contentDescription = stringResource(Res.string.compose_search_clear))
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = unwatched,
                            onClick = { unwatched = !unwatched },
                            label = { Text(stringResource(Res.string.library_watched_filter_unwatched)) },
                        )
                        FilterChip(
                            selected = reverse,
                            onClick = { reverse = !reverse },
                            label = { Text(stringResource(Res.string.fold_reverse_order)) },
                        )
                    }
                    if (matches.isEmpty()) {
                        Text(stringResource(Res.string.compose_search_empty_no_results_title), modifier = Modifier.padding(vertical = 18.dp))
                    } else {
                        LazyColumn(state = list, modifier = Modifier.weight(1f, fill = false)) {
                            items(items = matches, key = { it.index }) { row ->
                                val video = row.video
                                val code = localizedSeasonEpisodeCode(row.season, video.episode).orEmpty()
                                val watched = stringResource(Res.string.episodes_cd_watched)
                                Column(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                        .combinedClickable(
                                            onClick = { open = false; onPlay(video) },
                                            onLongClick = onActions?.let { action -> { open = false; action(video) } },
                                        )
                                        .padding(vertical = 10.dp, horizontal = 8.dp),
                                ) {
                                    Text(
                                        if (row.watched) "$code  ·  $watched" else code,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    Text(
                                        localizedEpisodeTitle(video.title, video.episode) ?: video.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
