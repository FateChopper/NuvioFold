package com.nuvio.app.features.livetv

import com.nuvio.app.foldable.glass.foldPanel
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.LocalFold
import com.nuvio.app.core.ui.NuvioInputField
import com.nuvio.app.core.ui.NuvioLoadingIndicator
import com.nuvio.app.core.ui.NuvioPrimaryButton
import com.nuvio.app.core.ui.NuvioScreen
import com.nuvio.app.core.ui.NuvioScreenHeader
import com.nuvio.app.core.ui.ScreenActivityEffect
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.foldable.FoldGridState
import com.nuvio.app.foldable.HingeClearance
import com.nuvio.app.foldable.HingeStack
import com.nuvio.app.foldable.end
import com.nuvio.app.foldable.hinge.KeepRowInColumns
import com.nuvio.app.foldable.hinge.rememberMovable
import com.nuvio.app.foldable.rememberFoldGridState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.compose_search_clear
import nuvio.composeapp.generated.resources.live_tv_manage
import nuvio.composeapp.generated.resources.live_tv_search
import nuvio.composeapp.generated.resources.live_tv_title
import org.jetbrains.compose.resources.stringResource

/**
 * The Live TV tab: the channels of the user's own playlists. Two columns on the inner screen, clear of
 * the hinge; in tabletop the channel watched last stands above it and the list lies below.
 */
@Composable
internal fun LiveTvScreen(
    onChannelClick: (LiveTvChannel) -> Unit,
    onPlaylistsClick: () -> Unit,
    modifier: Modifier = Modifier,
    scrollToTopRequests: Flow<Unit> = emptyFlow(),
) {
    val state by LiveTvRepository.state.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var openedId by rememberSaveable { mutableStateOf<String?>(null) }
    val open = { channel: LiveTvChannel ->
        openedId = channel.id
        onChannelClick(channel)
    }
    val shown = rememberShownChannels(state, query)
    val listState = rememberLazyListState()
    val now = rememberLiveTvNow()
    val clock = rememberLiveTvClock()
    ScreenActivityEffect(state.profileId) { active -> if (active) LiveTvRepository.open() }
    ScreenActivityEffect(scrollToTopRequests) { active ->
        if (active) scrollToTopRequests.collect { listState.animateScrollToItem(0) }
    }
    BoxWithConstraints(modifier) {
        val twoColumns = maxWidth >= 600.dp
        val grid = rememberFoldGridState(maxWidth, fallbackColumns = 2)
        val perRow = if (twoColumns) 2 else 1
        val tabletop = LocalFold.current != null
        KeepRowInColumns(listState, columns = perRow, header = if (tabletop) 1 else 2)
        val header = @Composable {
            NuvioScreenHeader(title = stringResource(Res.string.live_tv_title)) {
                IconButton(modifier = Modifier.foldPanel(), onClick = onPlaylistsClick) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.PlaylistPlay,
                        contentDescription = stringResource(Res.string.live_tv_manage),
                        tint = MaterialTheme.nuvio.colors.textPrimary,
                    )
                }
            }
        }
        val channels = rememberMovable {
            NuvioScreen(modifier = Modifier.fillMaxSize(), topPadding = 16.dp.takeIf { tabletop }, listState = listState) {
                if (!tabletop) stickyHeader(key = "header") { header() }
                when {
                    state.channels.isNotEmpty() -> {
                        item(key = "search") {
                            Column {
                                NuvioInputField(
                                    value = query,
                                    onValueChange = { query = it },
                                    placeholder = stringResource(Res.string.live_tv_search),
                                    trailingContent = if (query.isEmpty()) null else {
                                        {
                                            IconButton(onClick = { query = "" }) {
                                                Icon(Icons.Rounded.Clear, stringResource(Res.string.compose_search_clear))
                                            }
                                        }
                                    },
                                )
                                LiveTvFilters(state, PaddingValues(0.dp), Modifier.padding(top = 12.dp))
                            }
                        }
                        if (shown.isEmpty()) item(key = "empty") { LiveTvEmptyText(state) }
                        items((shown.size + perRow - 1) / perRow, key = { shown[it * perRow].id }) { row ->
                            val cells = @Composable {
                                for (index in row * perRow until minOf((row + 1) * perRow, shown.size)) {
                                    val channel = shown[index]
                                    LiveTvChannelRow(channel, state.guide, channel.id in state.favourites, now, clock, onClick = { open(channel) })
                                }
                            }
                            if (twoColumns) TwoColumns(grid, cells) else cells()
                        }
                    }
                    state.busy.isNotEmpty() || state.problems.isEmpty() -> item(key = "loading") {
                        Column(Modifier.fillMaxWidth().padding(48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            NuvioLoadingIndicator(color = MaterialTheme.nuvio.colors.accent)
                        }
                    }
                    else -> item(key = "problem") {
                        Column {
                            Text(
                                text = stringResource(state.problems.values.first().message()),
                                modifier = Modifier.padding(vertical = 24.dp),
                                color = MaterialTheme.nuvio.colors.textSecondary,
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            NuvioPrimaryButton(text = stringResource(Res.string.live_tv_manage), onClick = onPlaylistsClick)
                        }
                    }
                }
            }
        }
        if (tabletop) {
            val featured = remember(state.channels, state.library.favourites, openedId) {
                state.channels.firstOrNull { it.id == openedId }
                    ?: state.channels.firstOrNull { it.id in state.favourites }
                    ?: state.channels.firstOrNull()
            }
            HingeStack(
                modifier = Modifier.fillMaxSize(),
                top = {
                    Column(Modifier.fillMaxSize().padding(horizontal = MaterialTheme.nuvio.spacing.screenHorizontal).statusBarsPadding().padding(top = 8.dp)) {
                        header()
                        featured?.let { LiveTvFeatured(it, state, now, clock, onWatch = { open(it) }, Modifier.weight(1f)) }
                    }
                },
                bottom = channels,
            )
        } else {
            channels()
        }
    }
}

/** One or two equally tall cells, split at the hinge when one crosses the row and in the middle otherwise. */
@Composable
private fun TwoColumns(grid: FoldGridState, content: @Composable () -> Unit) {
    Layout(content = content, modifier = Modifier.fillMaxWidth().then(grid.rowModifier)) { measurables, constraints ->
        val width = constraints.maxWidth
        val hinge = with(grid) { hingeIn(width) }
        val gap = HingeClearance.roundToPx()
        val left = hinge?.let { it.first - gap } ?: ((width - gap) / 2)
        val right = hinge?.let { it.end + gap } ?: (left + gap)
        // A row is read start to end, so in RTL its first cell is the one right of the hinge.
        val ltr = layoutDirection == androidx.compose.ui.unit.LayoutDirection.Ltr
        val cells = if (ltr) listOf(0 to left, right to width - right) else listOf(right to width - right, 0 to left)
        val height = measurables.mapIndexed { index, cell -> cell.minIntrinsicHeight(cells[index].second) }.maxOrNull() ?: 0
        val placeables = measurables.mapIndexed { index, cell ->
            cell.measure(androidx.compose.ui.unit.Constraints.fixed(cells[index].second, constraints.constrainHeight(height)))
        }
        layout(width, placeables.maxOfOrNull { it.height } ?: 0) {
            placeables.forEachIndexed { index, placeable -> placeable.place(cells[index].first, 0) }
        }
    }
}
