package com.nuvio.app.foldable

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.plus
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.AppIconResource
import com.nuvio.app.core.ui.Menu
import com.nuvio.app.core.ui.appIconPainter
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.nuvioTypeScale
import com.nuvio.app.features.player.PlayerChapter
import com.nuvio.app.features.player.PlayerControlAction
import com.nuvio.app.features.player.PlayerPlaybackSnapshot
import com.nuvio.app.features.player.PlayerTimeline
import com.nuvio.app.features.player.ScrubTracking
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.cd_switch_player_engine
import nuvio.composeapp.generated.resources.compose_action_pause
import nuvio.composeapp.generated.resources.compose_player_close
import nuvio.composeapp.generated.resources.compose_player_lock_controls
import nuvio.composeapp.generated.resources.compose_player_more_actions
import nuvio.composeapp.generated.resources.compose_player_seek_back_10
import nuvio.composeapp.generated.resources.compose_player_seek_forward_10
import nuvio.composeapp.generated.resources.detail_btn_play
import nuvio.composeapp.generated.resources.fold_sleep_timer
import nuvio.composeapp.generated.resources.party_title
import org.jetbrains.compose.resources.stringResource

/** How much of the player's controls the app window has room for. */
internal enum class PlayerWindowClass { Full, Compact, Strip }

/**
 * Narrower windows get the one-row [PlayerWindowClass.Compact] controls. 412 dp, not 480: the Flip's tabletop window
 * (412 dp wide) must keep its full controls, and the full layout keeps every control whole down to 280 dp.
 */
internal val CompactPlayerBelowWidth = 412.dp

/** Shorter windows get the [PlayerWindowClass.Strip]: the full layout squeezes the ⟲10 ⏸ ⟳10 buttons below it. */
internal val StripPlayerBelowHeight = 200.dp

/** The class of an app window [width] × [height]: a split-screen pane, not the device's screen. */
internal fun playerWindowClass(width: Dp, height: Dp): PlayerWindowClass = when {
    height < StripPlayerBelowHeight -> PlayerWindowClass.Strip
    width < CompactPlayerBelowWidth -> PlayerWindowClass.Compact
    else -> PlayerWindowClass.Full
}

/** [playerWindowClass] of the app window this composition draws in. */
@Composable
@ReadOnlyComposable
internal fun currentPlayerWindowClass(): PlayerWindowClass {
    val size = LocalWindowInfo.current.containerSize
    return with(LocalDensity.current) { playerWindowClass(size.width.toDp(), size.height.toDp()) }
}

/**
 * The player's controls for a [PlayerWindowClass.Compact] or [PlayerWindowClass.Strip] window, in one row along the
 * bottom. Compact: ⟲10 ⏸ ⟳10, the timeline, and every other control in an overflow menu ([overflow]). Strip: play/pause
 * beside the title and the timeline. Every control is at least 48 dp.
 */
@Composable
internal fun NarrowPlayerControls(
    windowClass: PlayerWindowClass,
    title: String,
    playbackSnapshot: PlayerPlaybackSnapshot,
    displayedPositionMs: Long,
    chapters: List<PlayerChapter>,
    scrub: ScrubTracking,
    onTogglePlayback: () -> Unit,
    onSeekBack: () -> Unit,
    onSeekForward: () -> Unit,
    onInteraction: () -> Unit,
    overflow: List<PlayerControlAction>,
    modifier: Modifier = Modifier,
) {
    val interact: (() -> Unit) -> () -> Unit = { action ->
        {
            onInteraction()
            action()
        }
    }
    val timeline = @Composable { timelineModifier: Modifier ->
        PlayerTimeline(
            snapshot = playbackSnapshot,
            displayedPositionMs = displayedPositionMs,
            onScrubChange = scrub.onChange,
            onScrubFinished = {
                onInteraction()
                scrub.onFinished(it)
            },
            chapters = chapters,
            modifier = timelineModifier,
        )
    }
    Box(modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f))))
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (windowClass == PlayerWindowClass.Strip) {
                PlayPauseButton(playbackSnapshot, interact(onTogglePlayback))
                Column(Modifier.weight(1f)) {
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
                TransportButton(
                    Icons.Rounded.Replay10,
                    stringResource(Res.string.compose_player_seek_back_10),
                    interact(onSeekBack),
                )
                PlayPauseButton(playbackSnapshot, interact(onTogglePlayback))
                TransportButton(
                    Icons.Rounded.Forward10,
                    stringResource(Res.string.compose_player_seek_forward_10),
                    interact(onSeekForward),
                )
                timeline(Modifier.weight(1f).padding(horizontal = TimelineInset))
                OverflowMenu(overflow, interact)
            }
        }
    }
}

@Composable
private fun TransportButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, modifier = Modifier.size(ControlSize)) {
        Icon(icon, description, tint = Color.White)
    }
}

@Composable
private fun PlayPauseButton(snapshot: PlayerPlaybackSnapshot, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(ControlSize)) {
        Icon(
            painter = appIconPainter(if (snapshot.isPlaying) AppIconResource.PlayerPause else AppIconResource.PlayerPlay),
            contentDescription = stringResource(
                if (snapshot.isPlaying) Res.string.compose_action_pause else Res.string.detail_btn_play,
            ),
            tint = Color.White,
        )
    }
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
    PlayerControlAction(stringResource(Res.string.compose_player_close), onBack, icon = Icons.AutoMirrored.Rounded.ArrowBack),
)

private val ControlSize = 48.dp

/** The slider takes touches 10 dp past its track; with the row's 4 dp gap this keeps them off the buttons beside it. */
private val TimelineInset = 6.dp
