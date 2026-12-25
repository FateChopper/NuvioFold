package com.nuvio.app.foldable

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.AppIconResource
import com.nuvio.app.core.ui.Menu
import com.nuvio.app.core.ui.appIconPainter
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.nuvioTypeScale
import com.nuvio.app.features.livetv.LocalPlayerLiveChannels
import com.nuvio.app.features.player.PlayerChapter
import com.nuvio.app.features.player.PlayerControlAction
import com.nuvio.app.features.player.PlayerControlRole
import com.nuvio.app.features.player.PlayerPlaybackSnapshot
import com.nuvio.app.features.player.PlayerTimeline
import com.nuvio.app.features.player.ScrubTracking
import com.nuvio.app.features.player.formatPlaybackTime
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import com.nuvio.app.foldable.glass.drawFoldGlassRim
import com.nuvio.app.foldable.glass.foldGlassRim
import com.nuvio.app.foldable.player.FoldPlayerClock
import com.nuvio.app.foldable.player.FoldPlayerGlass
import com.nuvio.app.foldable.player.foldGlassOverVideo
import com.nuvio.app.foldable.player.foldPlayerGlass
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.cd_switch_player_engine
import nuvio.composeapp.generated.resources.compose_action_pause
import nuvio.composeapp.generated.resources.compose_player_close
import nuvio.composeapp.generated.resources.compose_player_episode_code_full
import nuvio.composeapp.generated.resources.compose_player_lock_controls
import nuvio.composeapp.generated.resources.compose_player_more_actions
import nuvio.composeapp.generated.resources.compose_player_seek_back_10
import nuvio.composeapp.generated.resources.compose_player_seek_forward_10
import nuvio.composeapp.generated.resources.compose_player_subtitles
import nuvio.composeapp.generated.resources.detail_btn_play
import nuvio.composeapp.generated.resources.fold_sleep_timer
import nuvio.composeapp.generated.resources.party_title
import org.jetbrains.compose.resources.stringResource

private val ControlSize = 48.dp

/** One line of time labels under the tall layout's timeline. */
private val TimeLabelsHeight = 16.dp

/**
 * Compact panes at least this tall (392 dp) get the tall layout: the title line (48 dp), the timeline (48 dp), its
 * time labels and the transport row (48 dp) add up to the space a 16:9 picture as wide as the widest compact pane
 * (412 dp wide, 232 dp tall) leaves. The picture is centred, so these overlay controls may cover its edges. A Fold
 * cover or phone split (360 × 640 and up) is tall.
 */
internal val CompactTallMinHeight = ControlSize * 3 + TimeLabelsHeight + CompactPlayerBelowWidth * 9 / 16

/** Whether this composition's app window is tall enough for the tall compact layout ([CompactTallMinHeight]). */
@Composable
@ReadOnlyComposable
private fun isTallWindow(): Boolean =
    with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } >= CompactTallMinHeight

/**
 * The player's controls for a [PlayerWindowClass.Compact] or [PlayerWindowClass.Strip] window. Every control is at
 * least 48 dp.
 * - Strip: play/pause beside the title and the timeline, in one row along the bottom.
 * - Compact, shorter than [CompactTallMinHeight]: ⟲10 ⏸ ⟳10, the timeline and ⋮ ([overflow]) in one row.
 * - Compact and tall, with no panel open ([modalOpen]): back and the title on a line at the top. At the bottom, the
 *   timeline on its own full-width row with the elapsed and total times under it, then CC, ⟲10 ⏸ ⟳10 and ⋮, which
 *   drops the back and CC it repeats.
 */
@Composable
internal fun NarrowPlayerControls(
    windowClass: PlayerWindowClass,
    title: String,
    seasonNumber: Int?,
    episodeNumber: Int?,
    playbackSnapshot: PlayerPlaybackSnapshot,
    clock: FoldPlayerClock,
    chapters: List<PlayerChapter>,
    scrub: ScrubTracking,
    onTogglePlayback: () -> Unit,
    onSeekBack: () -> Unit,
    onSeekForward: () -> Unit,
    onSubtitleClick: () -> Unit,
    onSubtitleLongClick: () -> Unit,
    onBack: () -> Unit,
    onInteraction: () -> Unit,
    overflow: List<PlayerControlAction>,
    modalOpen: Boolean,
    modifier: Modifier = Modifier,
) {
    val interact: (() -> Unit) -> () -> Unit = { action ->
        {
            onInteraction()
            action()
        }
    }
    // A live channel has no times to show and nothing to skip to.
    val live = LocalPlayerLiveChannels.current != null
    val timeline = @Composable { timelineModifier: Modifier ->
        PlayerTimeline(
            durationMs = clock.durationMs,
            displayedPositionMs = clock.positionMs,
            bufferedPositionMs = clock.bufferedMs,
            onScrubChange = scrub.onChange,
            onScrubFinished = {
                onInteraction()
                scrub.onFinished(it)
            },
            chapters = chapters,
            modifier = timelineModifier,
        )
    }
    val transport = @Composable {
        if (!live) TransportButton(Icons.Rounded.Replay10, stringResource(Res.string.compose_player_seek_back_10), interact(onSeekBack))
        PlayPauseButton(playbackSnapshot, interact(onTogglePlayback))
        if (!live) TransportButton(Icons.Rounded.Forward10, stringResource(Res.string.compose_player_seek_forward_10), interact(onSeekForward))
    }
    // An open panel runs from the top to just above one row, so it gets the one-row layout under it, as before.
    val tall = windowClass == PlayerWindowClass.Compact && !modalOpen && isTallWindow()
    val glass = foldGlassOverVideo()
    Box(modifier.fillMaxSize()) {
        if (tall) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))
                    .padding(horizontal = 8.dp)
                    // The glass starts below the window's edge; back takes touches up to it.
                    .insetGlass(glass, top = 8.dp, corner = 24.dp)
                    .padding(end = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = interact(onBack), modifier = Modifier.size(ControlSize, ControlSize + 8.dp)) {
                    Icon(
                        Icons.AutoMirrored.Rounded.ArrowBack, stringResource(Res.string.compose_player_close),
                        Modifier.padding(top = 8.dp), Color.White,
                    )
                }
                Text(
                    text = title,
                    style = MaterialTheme.nuvioTypeScale.bodyMd.copy(fontWeight = FontWeight.SemiBold),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false).padding(top = 8.dp),
                )
                if (seasonNumber != null && episodeNumber != null) {
                    SmallLabel(
                        stringResource(Res.string.compose_player_episode_code_full, seasonNumber, episodeNumber),
                        Modifier.padding(start = 8.dp, top = 8.dp),
                    )
                }
            }
        }
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                .padding(start = 8.dp, end = 8.dp, bottom = 8.dp)
                .foldPlayerGlass(glass, corner = if (tall) 28.dp else 24.dp)
                .padding(horizontal = 4.dp),
        ) {
            if (tall) {
                timeline(Modifier.fillMaxWidth().padding(horizontal = TimelineInset))
                if (!live) Row(Modifier.fillMaxWidth().padding(horizontal = TimelineInset), Arrangement.SpaceBetween) {
                    ElapsedLabel(clock)
                    SmallLabel(formatPlaybackTime(clock.durationMs))
                }
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    TransportButton(
                        appIconPainter(AppIconResource.PlayerSubtitles),
                        stringResource(Res.string.compose_player_subtitles),
                        interact(onSubtitleClick),
                        interact(onSubtitleLongClick),
                    )
                    Row { transport() }
                    // Back and CC are on screen, so the menu leaves out the actions it would repeat.
                    OverflowMenu(overflow.filter { it.role == PlayerControlRole.Other }, interact)
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (windowClass == PlayerWindowClass.Strip) {
                        PlayPauseButton(playbackSnapshot, interact(onTogglePlayback))
                        Column(Modifier.weight(1f).padding(top = 6.dp)) {
                            Text(
                                text = title,
                                style = MaterialTheme.nuvioTypeScale.bodyMd.copy(fontWeight = FontWeight.SemiBold),
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            timeline(Modifier)
                        }
                    } else {
                        transport()
                        timeline(Modifier.weight(1f).padding(horizontal = TimelineInset))
                        OverflowMenu(overflow, interact)
                    }
                }
            }
        }
    }
}

/** Glass that starts [top] below this layout's top. */
private fun Modifier.insetGlass(glass: FoldPlayerGlass, top: Dp, corner: Dp): Modifier = drawWithCache {
    val inset = top.toPx()
    val radius = CornerRadius(corner.toPx())
    val place = Size(size.width, size.height - inset)
    val fill = glass.style.tint.copy(alpha = if (glass.solid) 1f else glass.alpha)
    val rim = foldGlassRim(glass.style, place)
    onDrawBehind {
        drawRoundRect(fill, Offset(0f, inset), place, radius)
        if (!glass.solid) drawFoldGlassRim(rim, Offset(0f, inset), place, radius.x, Stroke(1.dp.toPx()))
    }
}

@Composable
private fun ElapsedLabel(clock: FoldPlayerClock) = SmallLabel(formatPlaybackTime(clock.positionMs()))

@Composable
private fun SmallLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.nuvioTypeScale.labelSm,
        color = Color.White.copy(alpha = 0.85f),
        maxLines = 1,
        modifier = modifier,
    )
}

@Composable
private fun TransportButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(ControlSize)) {
        Icon(icon, description, tint = Color.White)
    }
}

@Composable
private fun TransportButton(painter: Painter, description: String, onClick: () -> Unit, onLongClick: (() -> Unit)? = null) {
    Box(
        Modifier.size(ControlSize).clip(CircleShape).combinedClickable(role = Role.Button, onLongClick = onLongClick, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painter, description, tint = Color.White)
    }
}

@Composable
private fun PlayPauseButton(snapshot: PlayerPlaybackSnapshot, onClick: () -> Unit) {
    TransportButton(
        painter = appIconPainter(if (snapshot.isPlaying) AppIconResource.PlayerPause else AppIconResource.PlayerPlay),
        description = stringResource(
            if (snapshot.isPlaying) Res.string.compose_action_pause else Res.string.detail_btn_play,
        ),
        onClick = onClick,
    )
}

@Composable
private fun OverflowMenu(actions: List<PlayerControlAction>, interact: (() -> Unit) -> () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TransportButton(
            Icons.Rounded.MoreVert,
            stringResource(Res.string.compose_player_more_actions),
            interact { expanded = true },
        )
        Menu(expanded = expanded, onDismissRequest = { expanded = false }) {
            actions.forEach { action ->
                DropdownMenuItem(
                    text = { Text(action.description, color = MaterialTheme.nuvio.colors.textPrimary) },
                    onClick = {
                        expanded = false
                        interact(action.onClick)()
                    },
                    leadingIcon = {
                        val tint = MaterialTheme.nuvio.colors.textPrimary
                        val painter = action.painter
                        if (painter != null) {
                            Icon(painter, null, tint = tint, modifier = Modifier.size(24.dp))
                        } else if (action.icon != null) {
                            Icon(action.icon, null, tint = tint, modifier = Modifier.size(24.dp))
                        }
                    },
                )
            }
        }
    }
}

/** The top bar's controls, for the overflow menu of a window too narrow for the top bar. */
@Composable
internal fun playerTopBarActions(
    onSleepTimerClick: (() -> Unit)?,
    onPartyClick: (() -> Unit)?,
    onSwitchEngineClick: (() -> Unit)?,
    onLockToggle: () -> Unit,
    onBack: () -> Unit,
): List<PlayerControlAction> = listOfNotNull(
    onSleepTimerClick?.let { PlayerControlAction(stringResource(Res.string.fold_sleep_timer), it, icon = Icons.Rounded.Bedtime) },
    onPartyClick?.let { PlayerControlAction(stringResource(Res.string.party_title), it, icon = Icons.Rounded.Groups) },
    onSwitchEngineClick?.let {
        PlayerControlAction(stringResource(Res.string.cd_switch_player_engine), it, icon = Icons.Rounded.SwapHoriz)
    },
    PlayerControlAction(stringResource(Res.string.compose_player_lock_controls), onLockToggle, icon = Icons.Rounded.Lock),
    PlayerControlAction(
        stringResource(Res.string.compose_player_close), onBack, icon = Icons.AutoMirrored.Rounded.ArrowBack, role = PlayerControlRole.Back,
    ),
)

/** The slider takes touches 10 dp past its track; with the row's 4 dp gap this keeps them off the buttons beside it. */
private val TimelineInset = 8.dp
