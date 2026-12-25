package com.nuvio.app.features.player.skip

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.Role
import com.nuvio.app.foldable.home.FoldActionFill
import com.nuvio.app.foldable.home.FoldActionInk
import com.nuvio.app.foldable.motion.pressScale
import com.nuvio.app.foldable.motion.recede
import com.nuvio.app.foldable.motion.rememberBackSwipe
import com.nuvio.app.foldable.motion.swipeAway
import com.nuvio.app.foldable.player.foldGlassOverVideo
import com.nuvio.app.foldable.player.foldPlayerGlass
import com.nuvio.app.foldable.player.foldPromptEnter
import com.nuvio.app.foldable.player.foldPromptExit
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.compose_player_episode_title_format
import nuvio.composeapp.generated.resources.detail_btn_play
import nuvio.composeapp.generated.resources.player_next_episode
import nuvio.composeapp.generated.resources.player_next_episode_finding_source
import nuvio.composeapp.generated.resources.player_next_episode_playing_via_countdown
import nuvio.composeapp.generated.resources.player_next_episode_thumbnail
import nuvio.composeapp.generated.resources.player_next_episode_unaired
import nuvio.composeapp.generated.resources.player_still_watching_countdown
import nuvio.composeapp.generated.resources.player_still_watching_exit
import nuvio.composeapp.generated.resources.player_still_watching_title
import org.jetbrains.compose.resources.stringResource

@Composable
fun NextEpisodeCard(
    nextEpisode: NextEpisodeInfo?,
    visible: Boolean,
    isAutoPlaySearching: Boolean,
    autoPlaySourceName: String?,
    autoPlayCountdownSec: Int?,
    stillWatchingCountdownSec: Int?,
    blurred: Boolean,
    compact: Boolean = false,
    onPlayNext: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (nextEpisode == null) return

    val backSwipe = rememberBackSwipe(enabled = visible, onBack = onDismiss)
    val isPlayable = nextEpisode.hasAired
    val offsetX = remember(nextEpisode.videoId) { Animatable(0f).apply { updateBounds(lowerBound = 0f) } } // leaves to the right only
    val currentOnDismiss by rememberUpdatedState(onDismiss)

    LaunchedEffect(offsetX, visible) {
        if (visible) offsetX.snapTo(0f)
    }

    AnimatedVisibility(
        visible = visible,
        enter = foldPromptEnter,
        exit = foldPromptExit,
        modifier = modifier,
    ) {
        val press = remember { MutableInteractionSource() }
        val glass = foldGlassOverVideo()
        val small = compact && stillWatchingCountdownSec == null
        Row(
            modifier = Modifier
                .widthIn(max = if (small) 250.dp else if (stillWatchingCountdownSec != null) 460.dp else 380.dp)
                .graphicsLayer {
                    translationX = offsetX.value
                    recede(backSwipe.progress)
                }
                .pressScale(press)
                .foldPlayerGlass(glass, corner = 26.dp)
                .swipeAway(offsetX, Orientation.Horizontal, enabled = visible) { currentOnDismiss() }
                .semantics {
                    if (visible) dismiss { currentOnDismiss(); true }
                }
                .clickable(press, LocalIndication.current, enabled = visible) { if (isPlayable) onPlayNext() }
                .padding(if (small) PaddingValues(start = 16.dp, top = 4.dp, end = 4.dp, bottom = 4.dp) else PaddingValues(10.dp)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Thumbnail
            if (!small) Box(
                modifier = Modifier
                    .padding(end = 12.dp)
                    .size(width = 100.dp, height = 56.dp)
                    .clip(RoundedCornerShape(16.dp)),
            ) {
                AsyncImage(
                    model = nextEpisode.thumbnail,
                    contentDescription = stringResource(Res.string.player_next_episode_thumbnail),
                    modifier = Modifier
                        .fillMaxSize()
                        .then(if (blurred) Modifier.blur(18.dp) else Modifier),
                    contentScale = ContentScale.Crop,
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    Color.Black.copy(alpha = 0.32f),
                                ),
                            ),
                        ),
                )
            }

            // Info
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = if (stillWatchingCountdownSec != null) {
                        stringResource(Res.string.player_still_watching_title)
                    } else {
                        stringResource(Res.string.player_next_episode)
                    },
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = if (small) 12.sp else 13.sp,
                    lineHeight = if (small) 14.sp else 16.sp,
                    fontWeight = FontWeight.Medium,
                )
                if (!small) Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = stringResource(
                        Res.string.compose_player_episode_title_format,
                        nextEpisode.season,
                        nextEpisode.episode,
                        nextEpisode.title,
                    ),
                    color = Color.White,
                    fontSize = if (small) 14.sp else 15.sp,
                    lineHeight = if (small) 17.sp else 19.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = FontWeight.SemiBold,
                )
                val autoPlayStatus = when {
                    stillWatchingCountdownSec != null ->
                        stringResource(Res.string.player_still_watching_countdown, stillWatchingCountdownSec)
                    !isPlayable && !nextEpisode.unairedMessage.isNullOrBlank() -> nextEpisode.unairedMessage
                    isAutoPlaySearching -> stringResource(Res.string.player_next_episode_finding_source)
                    !autoPlaySourceName.isNullOrBlank() && autoPlayCountdownSec != null ->
                        stringResource(
                            Res.string.player_next_episode_playing_via_countdown,
                            autoPlaySourceName,
                            autoPlayCountdownSec,
                        )
                    else -> null
                }
                if (autoPlayStatus != null) {
                    if (!small) Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = autoPlayStatus,
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = if (small) 12.sp else 13.sp,
                        lineHeight = if (small) 14.sp else 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.MiddleEllipsis,
                    )
                }
            }

            CardAction(
                text = stringResource(if (isPlayable) Res.string.detail_btn_play else Res.string.player_next_episode_unaired),
                filled = isPlayable,
            )
            if (stillWatchingCountdownSec != null) {
                CardAction(
                    text = stringResource(Res.string.player_still_watching_exit),
                    filled = false,
                    modifier = Modifier.clip(CircleShape).clickable(role = Role.Button, onClick = onDismiss),
                )
            }
        }
    }
}

/** White for what the card does when tapped anywhere, bare for the rest. */
@Composable
private fun CardAction(text: String, filled: Boolean, modifier: Modifier = Modifier) = Box(
    modifier
        .padding(start = 8.dp)
        .then(if (filled) Modifier.clip(CircleShape).background(FoldActionFill) else Modifier)
        .heightIn(min = 48.dp)
        .widthIn(min = 48.dp)
        .padding(horizontal = if (filled) 18.dp else 10.dp),
    contentAlignment = Alignment.Center,
) {
    Text(text, color = if (filled) FoldActionInk else Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
}
