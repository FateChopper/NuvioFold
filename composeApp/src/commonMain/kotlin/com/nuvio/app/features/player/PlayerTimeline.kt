package com.nuvio.app.features.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.nuvioTypeScale
import com.nuvio.app.features.livetv.LiveTvBadge
import com.nuvio.app.features.livetv.LocalPlayerLiveChannels
import com.nuvio.app.foldable.SeekPreviewBubble
import com.nuvio.app.foldable.motion.FoldMotion
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerTimeline(
    durationMs: Long,
    displayedPositionMs: () -> Long,
    onScrubChange: (Long) -> Unit,
    onScrubFinished: (Long) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    /** Each chapter after the first gets a mark where it starts. */
    chapters: List<PlayerChapter> = emptyList(),
    /** False where another control already shows the scrub time (Alpha's tabletop ScrubPreviewTile): the bubble drops it. */
    showScrubTime: Boolean = true,
    bufferedPositionMs: () -> Long = { 0L },
    /** Saved moments, each a pin on the track. */
    moments: List<Long> = emptyList(),
    trackHeight: Dp = 7.dp,
    knobSize: Dp = 18.dp,
) {
    // A live channel has no length to seek in.
    if (LocalPlayerLiveChannels.current != null) {
        Box(modifier.fillMaxWidth().height(48.dp), contentAlignment = Alignment.Center) { LiveTvBadge() }
        return
    }
    val rangeEnd = durationMs.coerceAtLeast(1L).toFloat()
    val description = stringResource(Res.string.player_seek_position)
    var scrubPosition by remember { mutableStateOf<Long?>(null) }
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val isDragged by interactionSource.collectIsDraggedAsState()
    val isInteracting = enabled && durationMs > 0L && (isPressed || isDragged)
    val grown = animateFloatAsState(if (isInteracting) 1f else 0f, FoldMotion.settle(), label = "playerTimelineGrown")

    val sliderState = remember(rangeEnd) { SliderState(trackRange = 0f..rangeEnd) }
    sliderState.value = displayedPositionMs().coerceIn(0L, durationMs.coerceAtLeast(0L)).toFloat()

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Slider(
            state = sliderState,
            onValueChange = { value ->
                val position = value.toLong().coerceIn(0L, durationMs)
                scrubPosition = position
                onScrubChange(position)
            },
            onValueChangeFinished = {
                onScrubFinished((scrubPosition ?: displayedPositionMs()).coerceIn(0L, durationMs))
                scrubPosition = null
            },
            enabled = enabled && durationMs > 0L,
            interactionSource = interactionSource,
            thumb = {},
            track = { state ->
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .drawBehind {
                            val track = trackHeight.toPx() * (1f + 0.4f * grown.value)
                            val top = (size.height - track) / 2
                            val radius = CornerRadius(track / 2)
                            fun bar(brush: Brush, fraction: Float) =
                                drawRoundRect(brush, Offset(0f, top), Size(size.width * fraction.coerceIn(0f, 1f), track), radius)
                            val played = (state.value / rangeEnd).coerceIn(0f, 1f)
                            bar(TrackRest, 1f)
                            bar(TrackBuffered, bufferedPositionMs() / rangeEnd)
                            bar(Brush.horizontalGradient(TrackPlayed, endX = (size.width * played).coerceAtLeast(1f)), played)
                            if (durationMs <= 0L) return@drawBehind
                            chapters.forEach { chapter ->
                                val fraction = chapter.startMs / rangeEnd
                                if (fraction > 0f && fraction < 1f) {
                                    drawRect(TrackInk, Offset(size.width * fraction - 1.dp.toPx(), top), Size(2.dp.toPx(), track))
                                }
                            }
                            moments.forEach { moment ->
                                val pin = Offset(size.width * (moment / rangeEnd).coerceIn(0f, 1f), center.y)
                                drawCircle(TrackInk, track / 2 + 2.dp.toPx(), pin)
                                drawCircle(MomentPin, track / 2, pin)
                            }
                            val knob = knobSize.toPx() / 2 * (1f + 0.15f * grown.value)
                            drawCircle(Color.White, knob, Offset((size.width * played).coerceIn(knob, (size.width - knob).coerceAtLeast(knob)), center.y))
                        },
                ) {
                    if (isInteracting) {
                        SeekPreviewBubble(
                            positionMs = scrubPosition ?: state.value.toLong(),
                            durationMs = durationMs,
                            fraction = (state.value / rangeEnd).coerceIn(0f, 1f),
                            showTime = showScrubTime,
                        )
                    }
                }
            },
            modifier = modifier
                .fillMaxWidth()
                .height(48.dp)
                .semantics { contentDescription = description },
        )
    }
}

private val TrackRest = SolidColor(Color.White.copy(alpha = 0.24f))
private val TrackBuffered = SolidColor(Color.White.copy(alpha = 0.34f))
private val TrackPlayed = listOf(Color(0xFF46E0F5), Color(0xFF8F93FF), Color.White)
private val TrackInk = Color.Black.copy(alpha = 0.6f)
private val MomentPin = Color(0xFFFFDA92)

/**
 * The name of the chapter at [positionMs], or "Chapter N" when the file gives it none. Hidden when
 * "Show Chapter Title" is off.
 */
@Composable
internal fun PlayerChapterTitle(
    chapters: List<PlayerChapter>,
    positionMs: () -> Long,
    modifier: Modifier = Modifier,
) {
    val settings by PlayerSettingsRepository.uiState.collectAsState()
    if (!settings.chapterTitleEnabled) return
    val currentPositionMs by rememberUpdatedState(positionMs)
    val index by remember(chapters) { derivedStateOf { PlayerChapters.indexAt(chapters, currentPositionMs()) } }
    if (index < 0) return
    Text(
        text = chapters[index].title ?: stringResource(Res.string.compose_player_chapter_number, index + 1),
        style = MaterialTheme.nuvioTypeScale.bodyMd,
        color = Color.White.copy(alpha = 0.9f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}
