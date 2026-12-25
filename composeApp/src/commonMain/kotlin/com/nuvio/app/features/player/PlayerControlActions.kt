package com.nuvio.app.features.player

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Toc
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.AppIconResource
import com.nuvio.app.core.ui.appIconPainter
import com.nuvio.app.features.livetv.LocalPlayerLiveChannels
import com.nuvio.app.foldable.player.FoldPlayerButton
import com.nuvio.app.foldable.player.foldGlassOverVideo
import com.nuvio.app.foldable.player.foldPlayerGlass
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** The round buttons at the top of the player, the lock last. */
@Composable
internal fun PlayerToolbar(
    onLockToggle: () -> Unit,
    modifier: Modifier = Modifier,
    onPartyClick: (() -> Unit)? = null,
    partyActive: Boolean = false,
    onSwitchEngineClick: (() -> Unit)? = null,
    sleepTimerLabel: String? = null,
    onSleepTimerClick: (() -> Unit)? = null,
) {
    val glass = foldGlassOverVideo()
    Row(modifier, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        if (onSwitchEngineClick != null) {
            FoldPlayerButton(
                rememberVectorPainter(Icons.Rounded.SwapHoriz), stringResource(Res.string.cd_switch_player_engine),
                glass, PlayerActionSize, onSwitchEngineClick,
            )
        }
        if (onPartyClick != null) {
            FoldPlayerButton(
                rememberVectorPainter(Icons.Rounded.Groups), stringResource(Res.string.party_title), glass, PlayerActionSize, onPartyClick,
                tint = if (partyActive) MaterialTheme.colorScheme.primary else Color.White,
            )
        }
        if (onSleepTimerClick != null) {
            SleepTimerButton(
                label = sleepTimerLabel,
                onClick = onSleepTimerClick,
                size = PlayerActionSize,
                iconSize = 24.dp,
                modifier = Modifier.foldPlayerGlass(glass),
            )
        }
        FoldPlayerButton(
            rememberVectorPainter(Icons.Rounded.Lock), stringResource(Res.string.compose_player_lock_controls), glass, PlayerActionSize, onLockToggle,
        )
    }
}

/** As many of [actions] as fit, then "more". [atEnd] keeps them at the end of the row. */
@Composable
internal fun PlayerControlActions(
    actions: List<PlayerControlAction>,
    onInteraction: () -> Unit,
    atEnd: Boolean,
    modifier: Modifier = Modifier,
) {
    val scrollState = rememberScrollState()
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BoxWithConstraints(modifier, if (atEnd) Alignment.CenterEnd else Alignment.CenterStart) {
            val slot = if (maxWidth >= PlayerActionSlot * (MAX_COLLAPSED_ACTIONS + 1)) PlayerActionSlot else PlayerActionSize
            val collapsedCount = collapsedActionCount(actions.size, slots = (maxWidth / slot).toInt())
            val hasOverflow = actions.size > collapsedCount
            var expanded by remember(hasOverflow) { mutableStateOf(false) }
            LaunchedEffect(expanded, scrollState.maxValue) {
                if (expanded) scrollState.animateScrollTo(scrollState.maxValue) else scrollState.scrollTo(0)
            }
            Row(Modifier.horizontalScroll(scrollState), Arrangement.spacedBy(slot - PlayerActionSize), Alignment.CenterVertically) {
                actions.take(if (expanded) actions.size else collapsedCount).forEach { action ->
                    PlayerAction(
                        description = action.description,
                        onClick = {
                            onInteraction()
                            action.onClick()
                        },
                        icon = action.icon,
                        painter = action.painter,
                        iconSize = action.iconSize,
                        onLongClick = action.onLongClick?.let { longClick ->
                            {
                                onInteraction()
                                longClick()
                            }
                        },
                    )
                }
                if (hasOverflow) {
                    PlayerAction(
                        description = stringResource(
                            if (expanded) Res.string.compose_player_fewer_actions else Res.string.compose_player_more_actions,
                        ),
                        onClick = {
                            expanded = !expanded
                            onInteraction()
                        },
                        icon = if (expanded) Icons.AutoMirrored.Rounded.KeyboardArrowLeft else Icons.Rounded.MoreHoriz,
                    )
                }
            }
        }
    }
}

private val PlayerActionSize = 48.dp

/** An action with the gap after it, where the bar is wide enough. */
private val PlayerActionSlot = 60.dp
private const val MAX_COLLAPSED_ACTIONS = 5

/** How many of [actionCount] actions show before the "more" toggle: at most five, and never more than [slots] fit. */
internal fun collapsedActionCount(actionCount: Int, slots: Int): Int =
    if (actionCount <= minOf(MAX_COLLAPSED_ACTIONS, slots)) {
        actionCount
    } else {
        minOf(MAX_COLLAPSED_ACTIONS, slots - 1).coerceAtLeast(1)
    }

@Composable
private fun PlayerAction(
    description: String,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    painter: Painter? = null,
    iconSize: Dp = 24.dp,
    onLongClick: (() -> Unit)? = null,
) {
    Box(
        Modifier.size(PlayerActionSize).clip(CircleShape).combinedClickable(role = Role.Button, onLongClick = onLongClick, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (painter != null) {
            Icon(painter, description, tint = Color.White, modifier = Modifier.size(iconSize))
        } else if (icon != null) {
            Icon(icon, description, tint = Color.White, modifier = Modifier.size(iconSize))
        }
    }
}

@Composable
internal fun playerControlActions(
    playbackSnapshot: PlayerPlaybackSnapshot,
    resizeMode: PlayerResizeMode,
    onSubtitleClick: () -> Unit,
    onAudioClick: () -> Unit,
    onSourcesClick: (() -> Unit)?,
    onEpisodesClick: (() -> Unit)?,
    onChaptersClick: (() -> Unit)?,
    onNextEpisodeClick: (() -> Unit)?,
    onSpeedClick: () -> Unit,
    onResizeModeClick: () -> Unit,
    onVideoSettingsClick: (() -> Unit)?,
    onOpenInExternalPlayer: (() -> Unit)?,
    onStreamInfoClick: () -> Unit,
    onSubmitIntroClick: (() -> Unit)?,
    onSubtitleLongClick: (() -> Unit)? = null,
): List<PlayerControlAction> =
    listOfNotNull(
        LocalPlayerLiveChannels.current?.let {
            PlayerControlAction(stringResource(Res.string.live_tv_channels), it, icon = Icons.Rounded.LiveTv)
        },
        onNextEpisodeClick?.let {
            PlayerControlAction(
                stringResource(Res.string.player_next_episode), it,
                icon = Icons.Rounded.SkipNext, iconSize = 40.dp,
            )
        },
        PlayerControlAction(
            stringResource(Res.string.compose_player_subtitles), onSubtitleClick,
            painter = appIconPainter(AppIconResource.PlayerSubtitles), role = PlayerControlRole.Subtitles,
            onLongClick = onSubtitleLongClick,
        ),
        PlayerControlAction(
            stringResource(Res.string.compose_player_audio), onAudioClick,
            painter = appIconPainter(AppIconResource.PlayerAudioFilled),
        ),
        onChaptersClick?.let {
            PlayerControlAction(
                stringResource(Res.string.compose_player_chapters), it,
                icon = Icons.AutoMirrored.Rounded.Toc,
            )
        },
        onSourcesClick?.let {
            PlayerControlAction(
                stringResource(Res.string.compose_player_sources), it,
                painter = appIconPainter(AppIconResource.PlayerSource),
            )
        },
        onEpisodesClick?.let {
            PlayerControlAction(
                stringResource(Res.string.compose_player_episodes), it,
                painter = appIconPainter(AppIconResource.PlayerEpisodes),
            )
        },
        // A live channel can't run ahead of itself.
        formatPlaybackSpeedLabel(playbackSnapshot.playbackSpeed).takeIf { LocalPlayerLiveChannels.current == null }?.let { speed ->
            PlayerControlAction(
                "${stringResource(Res.string.compose_player_speed)} $speed",
                onSpeedClick, icon = Icons.Rounded.Speed,
                label = stringResource(Res.string.fold_player_speed_label, speed),
            )
        },
        PlayerControlAction(
            stringResource(resizeMode.labelRes), onResizeModeClick,
            painter = appIconPainter(AppIconResource.PlayerAspectRatio),
        ),
        onOpenInExternalPlayer?.let {
            PlayerControlAction(
                stringResource(Res.string.streams_open_external_player), it,
                icon = Icons.AutoMirrored.Rounded.OpenInNew,
            )
        },
        PlayerControlAction(
            stringResource(Res.string.cd_stream_info), onStreamInfoClick,
            icon = Icons.Rounded.Info,
        ),
        onVideoSettingsClick?.let {
            PlayerControlAction(
                stringResource(Res.string.player_action_video_settings), it,
                icon = Icons.Rounded.Build,
            )
        },
        onSubmitIntroClick?.let {
            PlayerControlAction(
                stringResource(Res.string.submit_intro_action), it,
                icon = Icons.Rounded.Flag,
            )
        },
    )

/** What an action duplicates on screen, so a layout that already shows it can leave it out of a menu. */
internal enum class PlayerControlRole { Other, Subtitles, Back }

internal data class PlayerControlAction(
    val description: String,
    val onClick: () -> Unit,
    val icon: ImageVector? = null,
    val painter: Painter? = null,
    val iconSize: Dp = 24.dp,
    /** Short visible label for tiles; [description] stays the accessibility text. */
    val label: String = description,
    val role: PlayerControlRole = PlayerControlRole.Other,
    val tint: Color = Color.White,
    val onLongClick: (() -> Unit)? = null,
)
