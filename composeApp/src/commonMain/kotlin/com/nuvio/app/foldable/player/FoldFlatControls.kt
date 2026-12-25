package com.nuvio.app.foldable.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeContent
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.i18n.localizedEpisodeTitle
import com.nuvio.app.core.ui.nuvioTypeScale
import com.nuvio.app.features.player.ClearOfBookHinge
import com.nuvio.app.features.player.ParentalGuideOverlay
import com.nuvio.app.features.player.ParentalWarning
import com.nuvio.app.features.player.PlayerBadges
import com.nuvio.app.features.player.PlayerChapter
import com.nuvio.app.features.player.PlayerChapterTitle
import com.nuvio.app.features.player.PlayerControlAction
import com.nuvio.app.features.player.PlayerControlActions
import com.nuvio.app.features.player.PlayerLayoutMetrics
import com.nuvio.app.features.player.PlayerPlaybackSnapshot
import com.nuvio.app.features.player.ScrubTracking
import com.nuvio.app.features.player.playerTimelineBottomInsets
import com.nuvio.app.features.streams.StreamBadge
import com.nuvio.app.foldable.dock.FoldDockSide
import com.nuvio.app.foldable.dock.FoldDockThumbLine
import com.nuvio.app.foldable.motion.FoldMotion
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.compose_player_close
import nuvio.composeapp.generated.resources.compose_player_episode_code_full
import org.jetbrains.compose.resources.stringResource

private val EdgeInset = 20.dp
private val TopInset = 16.dp
private val TitleHeight = 56.dp
private val BadgesRoom = 32.dp
private val PlaySize = 88.dp
private val SmallPlaySize = 48.dp
private val ButtonGap = 36.dp
private val UprightGap = 20.dp
private val RevealShift = 12.dp

/** The bar of times and tools: two rows of 48 dp and its own inset. */
internal val FoldPlayerBarHeight = 100.dp

/** What plays, as the title pill and the tabletop's title say it. */
internal class FoldPlayerTitle(
    val title: String,
    private val season: Int?,
    private val episode: Int?,
    private val episodeTitle: String?,
    private val releaseInfo: String?,
) {
    val key: Any = listOf(title, season, episode, episodeTitle)

    @Composable
    fun detail(): String? {
        val code = if (season != null && episode != null) stringResource(Res.string.compose_player_episode_code_full, season, episode) else null
        val name = code?.let { localizedEpisodeTitle(episodeTitle, episode) }
        return listOfNotNull(code, name, releaseInfo).filter { it.isNotBlank() }.joinToString("  ").ifEmpty { null }
    }
}

/**
 * The controls over a flat player: the title pill and the lock on top, the transport in the middle and one bar of times and
 * tools. A player held in two hands moves the transport, the lock and the tools to the dock's side ([foldPlayerHand]).
 */
@Composable
internal fun FoldFlatControls(
    title: FoldPlayerTitle,
    badges: List<StreamBadge>,
    snapshot: PlayerPlaybackSnapshot,
    clock: FoldPlayerClock,
    chapters: List<PlayerChapter>,
    actions: List<PlayerControlAction>,
    transport: FoldTransportActions,
    scrub: ScrubTracking,
    shown: Boolean,
    modalOpen: Boolean,
    remaining: Boolean,
    onRemainingClick: () -> Unit,
    onInteraction: () -> Unit,
    onBack: () -> Unit,
    metrics: PlayerLayoutMetrics,
    horizontalSafePadding: Dp,
    parentalWarnings: List<ParentalWarning>,
    showParentalGuide: Boolean,
    onParentalGuideAnimationComplete: () -> Unit,
    modifier: Modifier = Modifier,
    toolbar: @Composable (extras: Boolean) -> Unit,
) = BoxWithConstraints(modifier.fillMaxSize()) {
    val glass = foldGlassOverVideo()
    val hand = foldPlayerHand(maxWidth, maxHeight)
    // The title and the transport make way for the seek preview while scrubbing, and for an open panel.
    val clear = !scrub.scrubbing && !modalOpen
    val edge = horizontalSafePadding + EdgeInset
    val top = WindowInsets.safeContent.asPaddingValues().calculateTopPadding() + TopInset
    val barTop = maxHeight - playerTimelineBottomInsets(metrics).asPaddingValues().calculateBottomPadding() - FoldPlayerBarHeight

    val free = barTop - 12.dp - (top + TitleHeight + 8.dp)
    // Too short a window for a row of its own: the transport shares the title's.
    val oneRow = free < SmallPlaySize
    val pillRoom = if (oneRow) maxWidth / 2 - edge - SmallPlaySize * 1.5f - ButtonGap else Dp.Infinity

    Box(Modifier.fillMaxWidth().height(120.dp).background(TopShade))
    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(180.dp).background(BottomShade))

    Reveal(shown, Modifier.align(Alignment.TopCenter), fromTop = true) {
        val pill = @Composable { slot: Modifier ->
            Box(slot.widthIn(max = pillRoom), if (hand == FoldDockSide.Left) Alignment.TopEnd else Alignment.TopStart) {
                Fading(clear) { TitlePill(title, badges, glass, onBack) }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(start = edge, end = edge, top = top),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (hand != FoldDockSide.Left) pill(Modifier.weight(1f))
            Box(Modifier.height(TitleHeight), Alignment.Center) { toolbar(!modalOpen) }
            if (hand == FoldDockSide.Left) pill(Modifier.weight(1f))
        }
    }

    ParentalGuideOverlay(
        warnings = parentalWarnings,
        isVisible = showParentalGuide,
        onAnimationComplete = onParentalGuideAnimationComplete,
        contentPadding = PaddingValues(
            start = metrics.horizontalPadding,
            end = metrics.horizontalPadding,
            bottom = metrics.verticalPadding,
            top = metrics.verticalPadding + if (shown) TitleHeight + if (badges.isEmpty()) 0.dp else BadgesRoom else 0.dp,
        ),
        modifier = Modifier.align(Alignment.TopStart).padding(horizontal = horizontalSafePadding),
    )

    if (hand == FoldDockSide.Bottom) {
        val play = minOf(PlaySize, free).coerceAtLeast(SmallPlaySize)
        val middle = if (oneRow) top + TitleHeight / 2 else barTop - 12.dp - free / 2
        Fading(shown && clear, Modifier.fillMaxWidth().offset(y = middle - play / 2)) {
            ClearOfBookHinge {
                FoldPlayerTransport(
                    snapshot.isPlaying, snapshot.isLoading, transport, glass, play,
                    gap = if (maxWidth < 480.dp || play < PlaySize) ButtonGap / 2 else ButtonGap,
                )
            }
        }
    } else {
        val column = PlaySize + PlaySize * FoldSkipShare * 2 + UprightGap * 2
        Fading(
            shown && clear,
            Modifier
                .align(if (hand == FoldDockSide.Right) Alignment.TopEnd else Alignment.TopStart)
                .padding(horizontal = edge)
                .offset(y = foldPlayerColumnTop(maxHeight, column, FoldDockThumbLine, top + TitleHeight + BadgesRoom, barTop)),
        ) {
            FoldPlayerTransport(snapshot.isPlaying, snapshot.isLoading, transport, glass, PlaySize, UprightGap, upright = true)
        }
    }

    Reveal(shown && !modalOpen, Modifier.align(Alignment.TopCenter).offset(y = barTop), fromTop = false) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = edge).height(FoldPlayerBarHeight)
                .foldPlayerGlass(glass, corner = 28.dp).padding(horizontal = 12.dp, vertical = 2.dp),
        ) {
            FoldTimeRow(clock, chapters, scrub, remaining, onInteraction, onRemainingClick)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val chapter = @Composable {
                    PlayerChapterTitle(chapters, clock.positionMs, Modifier.widthIn(max = this@BoxWithConstraints.maxWidth / 3).padding(horizontal = 8.dp))
                }
                if (hand == FoldDockSide.Right) chapter()
                PlayerControlActions(actions, onInteraction, atEnd = hand == FoldDockSide.Right, Modifier.weight(1f))
                if (hand != FoldDockSide.Right) chapter()
            }
        }
    }
}

/** Back and what plays, in one piece of glass, with the stream's badges under it. */
@Composable
private fun TitlePill(title: FoldPlayerTitle, badges: List<StreamBadge>, glass: FoldPlayerGlass, onBack: () -> Unit) = Column {
    Row(Modifier.height(TitleHeight).foldPlayerGlass(glass), verticalAlignment = Alignment.CenterVertically) {
        FoldBackIcon(onBack, Modifier.size(TitleHeight - 8.dp, TitleHeight).padding(start = 4.dp))
        Column(Modifier.padding(end = 28.dp)) {
            Text(
                title.title,
                color = Color.White,
                style = MaterialTheme.nuvioTypeScale.titleMd.copy(fontSize = 18.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            title.detail()?.let { PlayerDetail(it) }
        }
    }
    if (badges.isNotEmpty()) PlayerBadges(badges, Modifier.padding(start = 12.dp, top = 8.dp))
}

@Composable
internal fun PlayerDetail(text: String) = Text(
    text,
    color = Color.White.copy(alpha = 0.85f),
    style = MaterialTheme.nuvioTypeScale.bodyMd.copy(fontSize = 14.sp, lineHeight = 18.sp),
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
)

@Composable
private fun FoldBackIcon(onBack: () -> Unit, modifier: Modifier) = Box(
    Modifier.fillMaxHeight().clickable(role = Role.Button, onClick = onBack).then(modifier),
    contentAlignment = Alignment.Center,
) {
    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, stringResource(Res.string.compose_player_close), Modifier.size(32.dp), Color.White)
}

/** Comes in from its own edge of the screen and leaves the same way. */
@Composable
private fun Reveal(shown: Boolean, modifier: Modifier, fromTop: Boolean, content: @Composable () -> Unit) {
    val shift = with(LocalDensity.current) { RevealShift.roundToPx() } * if (fromTop) -1 else 1
    // Hidden to begin with, so the first showing moves in too.
    val state = remember { MutableTransitionState(false) }
    state.targetState = shown
    AnimatedVisibility(
        state,
        modifier,
        enter = fadeIn(FoldMotion.fade()) + slideInVertically(FoldMotion.settle()) { shift },
        exit = fadeOut(FoldMotion.fade()) + slideOutVertically(FoldMotion.settle()) { shift },
    ) { content() }
}

@Composable
private fun Fading(shown: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) =
    AnimatedVisibility(shown, modifier, enter = fadeIn(FoldMotion.fade()), exit = fadeOut(FoldMotion.fade())) { content() }

private val TopShade = Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.4f), Color.Transparent))
private val BottomShade = Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.5f)))
