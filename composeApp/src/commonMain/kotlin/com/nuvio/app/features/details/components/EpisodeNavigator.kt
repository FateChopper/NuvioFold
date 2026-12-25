package com.nuvio.app.features.details.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.watching.application.WatchingState
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import com.nuvio.app.features.watchprogress.buildPlaybackVideoId
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.fold_details_unwatched_first
import org.jetbrains.compose.resources.stringResource

internal enum class EpisodeOrder { Default, UnwatchedFirst }

/** This season's episodes in [order]; unwatched-first keeps the original order within each group. */
internal fun List<MetaVideo>.inOrder(order: EpisodeOrder, isWatched: (MetaVideo) -> Boolean): List<MetaVideo> =
    when (order) {
        EpisodeOrder.Default -> this
        EpisodeOrder.UnwatchedFirst -> sortedBy(isWatched)
    }

internal fun MetaVideo.isWatched(
    metaType: String,
    metaId: String,
    progressByVideoId: Map<String, WatchProgressEntry>,
    watchedKeys: Set<String>,
): Boolean {
    val videoId = buildPlaybackVideoId(
        parentMetaId = metaId,
        seasonNumber = season,
        episodeNumber = episode,
        fallbackVideoId = id,
    )
    return progressByVideoId[videoId]?.isEffectivelyCompleted == true ||
        WatchingState.isEpisodeWatched(watchedKeys = watchedKeys, metaType = metaType, metaId = metaId, episode = this)
}

/** Puts a season's unwatched episodes first, or back in order. */
@Composable
internal fun EpisodeNavigatorBar(
    order: EpisodeOrder,
    onOrderChange: (EpisodeOrder) -> Unit,
    modifier: Modifier = Modifier,
) {
    val unwatchedFirst = order == EpisodeOrder.UnwatchedFirst
    val ink = if (unwatchedFirst) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = modifier
            .height(NuvioTokens.Space.s48)
            .clip(CircleShape)
            .selectable(selected = unwatchedFirst) {
                onOrderChange(if (unwatchedFirst) EpisodeOrder.Default else EpisodeOrder.UnwatchedFirst)
            }
            .padding(horizontal = NuvioTokens.Space.s12),
        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s6),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (unwatchedFirst) Icon(Icons.Rounded.Check, contentDescription = null, Modifier.size(NuvioTokens.Icon.sm), ink)
        Text(
            stringResource(Res.string.fold_details_unwatched_first),
            color = ink,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
        )
    }
}
