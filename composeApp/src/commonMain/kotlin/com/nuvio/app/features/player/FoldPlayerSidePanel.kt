package com.nuvio.app.features.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import com.nuvio.app.foldable.glass.FoldGlassTier
import com.nuvio.app.foldable.glass.FoldOnGlass
import com.nuvio.app.foldable.glass.rememberFoldGlassPolicyTier
import com.nuvio.app.foldable.hinge.FoldBend
import com.nuvio.app.foldable.hinge.LocalFoldBend
import com.nuvio.app.foldable.hinge.rememberFoldBend
import com.nuvio.app.foldable.player.foldPlayerLit
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.nuvio.app.core.ui.FoldPosture
import com.nuvio.app.core.ui.LocalFold
import com.nuvio.app.core.ui.LocalFoldPosture
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import coil3.compose.AsyncImage
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.components.DetailMetaInfo
import com.nuvio.app.features.livetv.LiveTvPlayerChannels
import com.nuvio.app.foldable.HingeClearance
import com.nuvio.app.foldable.HingeSpan
import com.nuvio.app.foldable.end
import com.nuvio.app.foldable.motion.FoldMotion

/**
 * Splits the player at a half-opened vertical hinge (book posture): [playerModifier] confines the player to the
 * wider side (the right one on a tie) and [SidePane] fills the other. Outside book posture the player fills its
 * layout and the side pane is empty. As the hinge bends the player is resized and the
 * pane slides in from its side, both as far as [FoldBend] has got.
 *
 * Only [SidePane] reads the posture, and the bend is read only while laying out, so folding relayouts the player without
 * recomposing or recreating it.
 */
@Stable
internal class BookPostureSplit {
    private val upright = mutableStateOf<FoldPosture?>(null)
    private val hinge = HingeSpan(upright, halfOpenedOnly = false)
    private var bend by mutableStateOf<FoldBend?>(null)

    // 0 = flat (the player fills the screen), 1 = book.
    private val progress get() = bend?.amount ?: 0f

    /** Goes on the player's root layout, which fills the screen. */
    val playerModifier: Modifier = hinge.modifier.layout { measurable, constraints ->
        val width = constraints.maxWidth
        val side = sides(width)
        val placeable = if (side == null) {
            measurable.measure(constraints)
        } else {
            val playerWidth = lerp(width, side.playerWidth, progress)
            measurable.measure(constraints.copy(minWidth = playerWidth, maxWidth = playerWidth))
        }
        layout(width, placeable.height) { placeable.place(side?.let { lerp(0, it.playerX, progress) } ?: 0, 0) }
    }

    /** The side of the hinge the player leaves free, while in book posture. Fills the screen, like the player. */
    @Composable
    fun SidePane(content: @Composable () -> Unit) {
        val posture = LocalFoldPosture.current?.takeIf { it.orientation == FoldPosture.Orientation.Vertical }
        val current = LocalFoldBend.current ?: rememberFoldBend(posture?.isHalfOpened)
        SideEffect {
            upright.value = posture
            bend = current
        }
        if (posture == null || !(posture.isHalfOpened || current.begun)) return
        Layout(content, Modifier.fillMaxSize()) { measurables, constraints ->
            val side = sides(constraints.maxWidth)
            val placeables = side?.let { measurables.map { it.measure(Constraints.fixed(side.panelWidth, constraints.maxHeight)) } }
            layout(constraints.maxWidth, constraints.maxHeight) {
                if (side == null || placeables == null) return@layout
                // Just past its outer edge at 0, in place at 1.
                val hiddenX = if (side.panelX == 0) -side.panelWidth else constraints.maxWidth
                placeables.forEach { it.place(lerp(hiddenX, side.panelX, progress), 0) }
            }
        }
    }

    /**
     * Holds the player's modals in [modifier] (the screen when flat, the pane below a tabletop hinge). In book posture
     * they move over the side pane, [HingeClearance] clear of the hinge. When bent, an [open] modal gets an opaque
     * backdrop, so neither the side pane nor the fold controls read through it.
     */
    @Composable
    fun ModalPane(modifier: Modifier, open: Boolean, content: @Composable () -> Unit) {
        val folded = LocalFold.current != null || bookPostureOrNull() != null
        Box(modifier) {
            AnimatedVisibility(
                visible = open && folded,
                modifier = sidePaneBackdrop,
                enter = fadeIn(FoldMotion.fade()),
                exit = fadeOut(FoldMotion.fade()),
            ) {
                Box(Modifier.fillMaxSize().foldPlayerLit())
            }
            Box(sidePaneContent.fillMaxSize()) { content() }
        }
    }

    private val sidePaneBackdrop = sidePane(hingeGap = 0.dp)
    private val sidePaneContent = sidePane(hingeGap = HingeClearance)

    /** Moves a full-screen layer over the side pane, [hingeGap] clear of the hinge, along with [progress]. */
    private fun sidePane(hingeGap: Dp): Modifier = Modifier.layout { measurable, constraints ->
        val width = constraints.maxWidth
        val side = sides(width)
        val placeable = if (side == null) {
            measurable.measure(constraints)
        } else {
            val paneWidth = lerp(width, side.panelWidth - hingeGap.roundToPx(), progress)
            measurable.measure(constraints.copy(minWidth = paneWidth, maxWidth = paneWidth))
        }
        // A pane right of the hinge starts after the gap; a pane left of it ends before the gap.
        val paneX = side?.let { if (it.panelX == 0) 0 else it.panelX + hingeGap.roundToPx() } ?: 0
        layout(width, placeable.height) { placeable.place(lerp(0, paneX, progress), 0) }
    }

    /** Where the player and the panel go in a [width] px wide screen, or null if no book hinge crosses it. */
    private fun Density.sides(width: Int): Sides? {
        val span = with(hinge) { verticalIn(width) } ?: return null
        return if (width - span.end >= span.first) Sides(playerX = span.end, playerWidth = width - span.end, panelX = 0, panelWidth = span.first)
        else Sides(playerX = 0, playerWidth = span.first, panelX = span.end, panelWidth = width - span.end)
    }

    private class Sides(val playerX: Int, val playerWidth: Int, val panelX: Int, val panelWidth: Int)
}

@Composable
@ReadOnlyComposable
internal fun bookPostureOrNull(): FoldPosture? =
    LocalFoldPosture.current?.takeIf { it.isHalfOpened && it.orientation == FoldPosture.Orientation.Vertical }

/** The book-posture side panel: the episode list for a series, what the movie is about otherwise. */
@Composable
internal fun PlayerScreenRuntime.BookPostureSidePanel() = PlayerSidePane {
    val modifier = Modifier.fillMaxSize()
    if (isLiveTv) {
        LiveTvPlayerChannels(playingId = activeVideoId, modifier = modifier.statusBarsPadding())
    } else if (isSeries) {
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
        // Until the details load, the title is all there is to show.
        if (meta != null) {
            PlayerMovieDetails(meta = meta, modifier = modifier)
        } else {
            PlayerMovieInfo(title = title, facts = null, synopsis = null, modifier = modifier)
        }
    }
}

/** The pane beside the video, lit by the title's art. */
@Composable
internal fun PlayerSidePane(content: @Composable () -> Unit) = Box(Modifier.fillMaxSize().foldPlayerLit()) {
    FoldOnGlass(enabled = rememberFoldGlassPolicyTier() != FoldGlassTier.Solid, wells = true, content = content)
}

@Composable
internal fun PlayerMovieInfo(title: String, facts: String?, synopsis: String?, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.nuvio.colors
    Column(modifier.verticalScroll(rememberScrollState()).padding(24.dp)) {
        Text(text = title, color = colors.textPrimary, style = movieTitleStyle())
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

/**
 * The movie beside the video once its details are loaded: artwork under the title, genres, then the details page's
 * facts row (with the rating chip) and synopsis.
 */
@Composable
internal fun PlayerMovieDetails(meta: MetaDetails, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.nuvio.colors
    BoxWithConstraints(modifier) {
        val artworkHeight = maxHeight * MovieArtworkHeightFraction
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Box(
                modifier = Modifier.fillMaxWidth().height(artworkHeight),
                contentAlignment = Alignment.BottomStart,
            ) {
                AsyncImage(
                    model = meta.background ?: meta.poster,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize().fadeOutBelow(),
                )
                Text(
                    text = meta.name,
                    color = colors.textPrimary,
                    style = movieTitleStyle(),
                    modifier = Modifier.padding(horizontal = 24.dp),
                )
            }
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (meta.genres.isNotEmpty()) {
                    Text(
                        text = meta.genres.joinToString(" · "),
                        color = colors.textSecondary,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
                DetailMetaInfo(meta = meta)
            }
        }
    }
}

/** The details page's title face, sized for the pane. */
@Composable
private fun movieTitleStyle(): TextStyle {
    val typography = MaterialTheme.typography
    return remember(typography) {
        typography.displayLarge.copy(
            fontSize = NuvioTokens.Type.displaySm,
            lineHeight = NuvioTokens.LineHeight.displaySm,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = NuvioTokens.LetterSpacing.none,
        )
    }
}

/** Fades the artwork's lower half into the pane, so the title over it stays legible. */
private fun Modifier.fadeOutBelow(): Modifier = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
    val fade = Brush.verticalGradient(listOf(Color.Black, Color.Transparent), startY = size.height / 2)
    onDrawWithContent {
        drawContent()
        drawRect(fade, blendMode = BlendMode.DstIn)
    }
}

/** The artwork takes this share of the pane, so a tall book-posture pane is not left mostly empty. */
private const val MovieArtworkHeightFraction = 0.45f
