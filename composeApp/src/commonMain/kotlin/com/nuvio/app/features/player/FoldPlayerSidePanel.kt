package com.nuvio.app.features.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.format.extractReleaseYearForDisplay
import com.nuvio.app.core.ui.FoldPosture
import com.nuvio.app.core.ui.LocalFoldPosture
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.details.formatRuntimeForDisplay
import kotlin.math.roundToInt

/**
 * Splits the player at a half-opened vertical hinge (book posture): [playerModifier] confines the player to the
 * wider side (the right one on a tie) and [SidePane] fills the other. Outside book posture the player fills its
 * layout and the side pane is empty.
 *
 * Only [SidePane] reads the posture, so a posture change relayouts the player without recomposing or recreating it.
 */
@Stable
internal class BookPostureSplit {
    private var hinge by mutableStateOf<DpRect?>(null)
    // Read only during measure, so moving the player relayouts it without recomposing.
    private var rootX by mutableFloatStateOf(0f)

    /** Goes on the player's root layout, which fills the screen. */
    val playerModifier: Modifier = Modifier
        .onPlaced { rootX = it.positionInRoot().x }
        .layout { measurable, constraints ->
            val side = sides(constraints.maxWidth)
            val placeable = measurable.measure(
                if (side == null) constraints else constraints.copy(minWidth = side.playerWidth, maxWidth = side.playerWidth),
            )
            layout(constraints.maxWidth, placeable.height) { placeable.place(side?.playerX ?: 0, 0) }
        }

    /** The side of the hinge the player leaves free, while in book posture. Fills the screen, like the player. */
    @Composable
    fun SidePane(content: @Composable () -> Unit) {
        val bookHinge = LocalFoldPosture.current
            ?.takeIf { it.isHalfOpened && it.orientation == FoldPosture.Orientation.Vertical }
            ?.hinge
        SideEffect { hinge = bookHinge }
        if (bookHinge == null) return
        Layout(content, Modifier.fillMaxSize()) { measurables, constraints ->
            val side = sides(constraints.maxWidth)
            val placeables = side?.let { measurables.map { it.measure(Constraints.fixed(side.panelWidth, constraints.maxHeight)) } }
            layout(constraints.maxWidth, constraints.maxHeight) { placeables?.forEach { it.place(side.panelX, 0) } }
        }
    }

    /** Where the player and the panel go in a [width] px wide screen, or null if no book hinge crosses it. */
    private fun Density.sides(width: Int): Sides? {
        val hinge = hinge ?: return null
        val left = (hinge.left.toPx() - rootX).roundToInt()
        val right = (hinge.right.toPx() - rootX).roundToInt()
        if (left <= 0 || right >= width) return null
        return if (width - right >= left) Sides(playerX = right, playerWidth = width - right, panelX = 0, panelWidth = left)
        else Sides(playerX = 0, playerWidth = left, panelX = right, panelWidth = width - right)
    }

    private class Sides(val playerX: Int, val playerWidth: Int, val panelX: Int, val panelWidth: Int)
}

/** The book-posture side panel: the episode list for a series, what the movie is about otherwise. */
@Composable
internal fun PlayerScreenRuntime.BookPostureSidePanel() {
    val modifier = Modifier.fillMaxSize().background(MaterialTheme.nuvio.colors.surfaceElevated)
    if (isSeries) {
        PlayerEpisodesPanelBody(
            episodes = playerMetaVideos,
            parentMetaType = parentMetaType,
            parentMetaId = parentMetaId,
            currentSeason = activeSeasonNumber,
            currentEpisode = activeEpisodeNumber,
            progressByVideoId = watchProgressUiState.byVideoIdForContent(parentMetaId),
            watchedKeys = watchedUiState.watchedKeys,
            blurUnwatchedEpisodes = metaScreenSettingsUiState.blurUnwatchedEpisodes,
            episodeStreamsState = episodeStreamsPanelState.copy(streamsUiState = episodeStreamsRepoState),
            onSeasonSelected = {},
            onEpisodeSelected = ::selectPanelEpisode,
            onEpisodeStreamFilterSelected = PlayerStreamsRepository::selectEpisodeStreamsFilter,
            onEpisodeStreamSelected = { stream, episode -> switchToEpisodeStream(stream, episode) },
            onBackToEpisodes = ::backToPanelEpisodes,
            onReloadEpisodeStreams = ::reloadPanelEpisodeStreams,
            onDismiss = null,
            modifier = modifier,
        )
    } else {
        val meta = playerMeta
        PlayerMovieInfo(
            title = meta?.name ?: title,
            facts = listOfNotNull(
                meta?.releaseInfo?.let(::extractReleaseYearForDisplay)?.toString(),
                formatRuntimeForDisplay(meta?.runtime),
            ).joinToString(" · ").ifEmpty { null },
            synopsis = meta?.description?.takeIf { it.isNotBlank() },
            modifier = modifier,
        )
    }
}

@Composable
internal fun PlayerMovieInfo(title: String, facts: String?, synopsis: String?, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.nuvio.colors
    Column(modifier.verticalScroll(rememberScrollState()).padding(24.dp)) {
        Text(text = title, color = colors.textPrimary, style = MaterialTheme.typography.headlineSmall)
        if (facts != null) {
            Spacer(Modifier.height(8.dp))
            Text(text = facts, color = colors.textSecondary, style = MaterialTheme.typography.labelLarge)
        }
        if (synopsis != null) {
            Spacer(Modifier.height(16.dp))
            Text(text = synopsis, color = colors.textSecondary, style = MaterialTheme.typography.bodyLarge)
        }
    }
}
