package com.nuvio.app.foldable.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.nuvioTypeScale
import com.nuvio.app.features.player.PlayerChapter
import com.nuvio.app.features.player.PlayerTimeline
import com.nuvio.app.features.livetv.LocalPlayerLiveChannels
import com.nuvio.app.features.player.ScrubTracking
import com.nuvio.app.features.player.formatPlaybackRuntime
import com.nuvio.app.features.player.formatPlaybackTime
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.compose_player_show_elapsed_time
import nuvio.composeapp.generated.resources.compose_player_show_remaining_time
import org.jetbrains.compose.resources.stringResource

/** Where playback is. Only what shows it reads it, so playing on recomposes the times and the bar and nothing around them. */
@Immutable
internal class FoldPlayerClock(val positionMs: () -> Long, val bufferedMs: () -> Long, val durationMs: Long)

/** The time played, the bar and the time in all, on one line. */
@Composable
internal fun FoldTimeRow(
    clock: FoldPlayerClock,
    chapters: List<PlayerChapter>,
    scrub: ScrubTracking,
    remaining: Boolean,
    onInteraction: () -> Unit,
    onRemainingClick: () -> Unit,
    modifier: Modifier = Modifier,
    showScrubTime: Boolean = true,
    moments: List<Long> = emptyList(),
) = Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    FoldElapsedTime(clock, Modifier.padding(horizontal = 8.dp))
    PlayerTimeline(
        durationMs = clock.durationMs,
        displayedPositionMs = clock.positionMs,
        bufferedPositionMs = clock.bufferedMs,
        chapters = chapters,
        moments = moments,
        onScrubChange = scrub.onChange,
        onScrubFinished = {
            onInteraction()
            scrub.onFinished(it)
        },
        showScrubTime = showScrubTime,
        modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
    )
    FoldTotalTime(clock, remaining, onRemainingClick)
}

@Composable
internal fun FoldElapsedTime(clock: FoldPlayerClock, modifier: Modifier = Modifier) {
    // A live channel has no start or end to count from.
    if (LocalPlayerLiveChannels.current == null) FoldTimeText(formatPlaybackTime(clock.positionMs()), modifier)
}

/** The whole length, or what is left of it; a tap changes which. */
@Composable
internal fun FoldTotalTime(clock: FoldPlayerClock, remaining: Boolean, onClick: () -> Unit, alignment: Alignment = Alignment.Center) = if (LocalPlayerLiveChannels.current != null) Unit else Box(
    Modifier
        .clip(CircleShape)
        .clickable(
            role = Role.Button,
            onClickLabel = stringResource(
                if (remaining) Res.string.compose_player_show_elapsed_time else Res.string.compose_player_show_remaining_time,
            ),
            onClick = onClick,
        )
        .sizeIn(minWidth = 56.dp, minHeight = 48.dp),
    contentAlignment = alignment,
) {
    if (remaining) FoldRemainingTime(clock) else FoldTimeText(formatPlaybackTime(clock.durationMs))
}

@Composable
private fun FoldRemainingTime(clock: FoldPlayerClock) = FoldTimeText(formatPlaybackRuntime(clock.positionMs(), clock.durationMs, true))

@Composable
internal fun FoldTimeText(text: String, modifier: Modifier = Modifier) = Text(
    text,
    modifier,
    color = Color.White,
    style = MaterialTheme.nuvioTypeScale.bodyMd.copy(
        fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum",
    ),
    maxLines = 1,
)
