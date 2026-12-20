package com.nuvio.app.features.player

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.nuvio.app.core.format.extractReleaseYearForDisplay
import com.nuvio.app.core.ui.FoldPosture
import com.nuvio.app.core.ui.LocalFoldPosture
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.details.formatRuntimeForDisplay
import com.nuvio.app.foldable.HingeSpan
import com.nuvio.app.foldable.end

/**
 * Splits the player at a half-opened vertical hinge (book posture): [playerModifier] confines the player to the
 * wider side (the right one on a tie) and [SidePane] fills the other. Outside book posture the player fills its
 * layout and the side pane is empty. Entering or leaving book posture resizes the player and slides the pane in or
 * out from its side, with [PostureProgress].
 *
 * Only [SidePane] reads the posture, and the transition is read only while laying out, so a posture change
 * relayouts the player without recomposing or recreating it.
 */
@Stable
internal class BookPostureSplit {
    // The last book posture: kept after leaving it, so the pane can slide out along the same hinge.
    private val bookPosture = mutableStateOf<FoldPosture?>(null)
    private val hinge = HingeSpan(bookPosture, halfOpenedOnly = true)

    // 0 = flat (the player fills the screen), 1 = book.
    private val progress = PostureProgress()
    private val paneShown = derivedStateOf { progress.value > 0f }

    /** Goes on the player's root layout, which fills the screen. */
    val playerModifier: Modifier = hinge.modifier.layout { measurable, constraints ->
        val width = constraints.maxWidth
        val side = sides(width)
        val placeable = if (side == null) {
            measurable.measure(constraints)
        } else {
            val playerWidth = lerp(width, side.playerWidth, progress.value)
            measurable.measure(constraints.copy(minWidth = playerWidth, maxWidth = playerWidth))
        }
        layout(width, placeable.height) { placeable.place(side?.let { lerp(0, it.playerX, progress.value) } ?: 0, 0) }
    }

    /** The side of the hinge the player leaves free, while in book posture. Fills the screen, like the player. */
    @Composable
    fun SidePane(content: @Composable () -> Unit) {
        val book = LocalFoldPosture.current?.takeIf { it.isHalfOpened && it.orientation == FoldPosture.Orientation.Vertical }
        SideEffect { if (book != null) bookPosture.value = book }
        progress.Follow(target = if (book != null) 1f else 0f)
        if (book == null && !paneShown.value) return
        Layout(content, Modifier.fillMaxSize()) { measurables, constraints ->
            val side = sides(constraints.maxWidth)
            val placeables = side?.let { measurables.map { it.measure(Constraints.fixed(side.panelWidth, constraints.maxHeight)) } }
            layout(constraints.maxWidth, constraints.maxHeight) {
                if (side == null || placeables == null) return@layout
                // Just past its outer edge at 0, in place at 1.
                val hiddenX = if (side.panelX == 0) -side.panelWidth else constraints.maxWidth
                placeables.forEach { it.place(lerp(hiddenX, side.panelX, progress.value), 0) }
            }
        }
    }

    /** Where the player and the panel go in a [width] px wide screen, or null if no book hinge crosses it. */
    private fun Density.sides(width: Int): Sides? {
        val span = with(hinge) { verticalIn(width) } ?: return null
        return if (width - span.end >= span.first) Sides(playerX = span.end, playerWidth = width - span.end, panelX = 0, panelWidth = span.first)
        else Sides(playerX = 0, playerWidth = span.first, panelX = span.end, panelWidth = width - span.end)
    }

    private class Sides(val playerX: Int, val playerWidth: Int, val panelX: Int, val panelWidth: Int)
}

/**
 * How far a posture transition has got, from 0 to 1. [Follow] animates it to a new target over 300 ms (scaled by the
 * system animation setting), resuming from where it is if interrupted. The first target is taken as is: it is where
 * the player starts, not a change to animate. Read [value] only while laying out.
 */
@Stable
internal class PostureProgress {
    var value by mutableFloatStateOf(0f)
        private set
    private var settled = false

    @Composable
    fun Follow(target: Float) {
        SideEffect {
            if (!settled) {
                value = target
                settled = true
            }
        }
        LaunchedEffect(target) {
            if (value != target) {
                animate(value, target, animationSpec = tween(PostureTransitionMillis, easing = FastOutSlowInEasing)) { v, _ ->
                    value = v
                }
            }
        }
    }
}

private const val PostureTransitionMillis = 300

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
