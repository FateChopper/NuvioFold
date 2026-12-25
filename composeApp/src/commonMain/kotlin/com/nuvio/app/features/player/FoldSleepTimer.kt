package com.nuvio.app.features.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.LocalFold
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.nuvioTypeScale
import kotlinx.coroutines.delay
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.fold_sleep_end_of_episode
import nuvio.composeapp.generated.resources.fold_sleep_episode_end_short
import nuvio.composeapp.generated.resources.fold_sleep_minutes
import nuvio.composeapp.generated.resources.fold_sleep_minutes_short
import nuvio.composeapp.generated.resources.fold_sleep_off
import nuvio.composeapp.generated.resources.fold_sleep_paused
import nuvio.composeapp.generated.resources.fold_sleep_timer
import org.jetbrains.compose.resources.stringResource
import kotlin.math.ceil
import kotlin.time.TimeSource

internal sealed interface SleepTimerChoice {
    data object Off : SleepTimerChoice
    data class Minutes(val minutes: Int) : SleepTimerChoice
    data object EndOfEpisode : SleepTimerChoice
}

internal val SleepTimerChoices: List<SleepTimerChoice> = listOf(SleepTimerChoice.Off) +
    listOf(15, 30, 45, 60, 90).map(SleepTimerChoice::Minutes) + SleepTimerChoice.EndOfEpisode

private const val FadeMs = 10_000L
private const val ExtensionMinutes = 5
private const val TickMs = 1_000L
private const val FadeTickMs = 250L
private const val NoticeMs = 3_000L
/** End of episode pauses this close to the end, before the engine reports it ended. */
private const val EpisodeEndMarginMs = 1_000L
/** How dark the video gets at the end of the fade. */
private const val MaxDim = 0.85f

/** Remaining ms until the timer pauses playback, or null when Off. Pure; uses no clock of its own. */
internal fun sleepTimerRemainingMs(
    choice: SleepTimerChoice,
    startedAtMs: Long,
    nowMs: Long,
    positionMs: Long,
    durationMs: Long,
): Long? = when (choice) {
    SleepTimerChoice.Off -> null
    is SleepTimerChoice.Minutes -> (startedAtMs + choice.minutes * 60_000L - nowMs).coerceAtLeast(0L)
    SleepTimerChoice.EndOfEpisode -> (durationMs - positionMs).coerceAtLeast(0L)
}

/** Output volume factor for the fade: 1f until 10 s remain, then linear to 0f at 0. */
internal fun sleepTimerFadeFactor(remainingMs: Long?): Float =
    if (remainingMs == null) 1f else (remainingMs.toFloat() / FadeMs).coerceIn(0f, 1f)

/** One player session's sleep timer; nothing is persisted. [nowMs] is a monotonic clock. */
@Stable
internal class SleepTimer(private val nowMs: () -> Long) {
    var choice: SleepTimerChoice by mutableStateOf(SleepTimerChoice.Off)
        private set
    private var startedAtMs by mutableLongStateOf(0L)

    /** Set by [SleepTimerHost] on each tick; null while Off or before an episode's duration is known. */
    var remainingMs: Long? by mutableStateOf(null)
        private set

    fun select(choice: SleepTimerChoice) {
        this.choice = choice
        startedAtMs = nowMs()
        remainingMs = null
    }

    /** Five more minutes: added to a running countdown, or started in place of the end of the episode. */
    fun extend() {
        if (choice is SleepTimerChoice.Minutes) {
            startedAtMs += ExtensionMinutes * 60_000L
        } else {
            select(SleepTimerChoice.Minutes(ExtensionMinutes))
        }
    }

    internal fun tick(positionMs: Long, durationMs: Long): Long? {
        val unknownEnd = choice == SleepTimerChoice.EndOfEpisode && durationMs <= 0L
        remainingMs = if (unknownEnd) null else sleepTimerRemainingMs(choice, startedAtMs, nowMs(), positionMs, durationMs)
        return remainingMs
    }
}

@Composable
internal fun rememberSleepTimer(): SleepTimer = remember {
    val start = TimeSource.Monotonic.markNow()
    SleepTimer { start.elapsedNow().inWholeMilliseconds }
}

/** The button's text while the timer is on ("23 m", "0:05" in the last minute, "Ep end"), or null for the bare icon. */
@Composable
internal fun sleepTimerLabel(timer: SleepTimer): String? {
    // Separate, so the label (and its caller) recomposes once a minute, and once a second only in the last minute.
    val minutesLeft by remember(timer) {
        derivedStateOf { timer.remainingMs?.let { ceil(it / 60_000.0).toInt() } }
    }
    val lastSeconds by remember(timer) {
        derivedStateOf { timer.remainingMs?.let { ceil(it / 1_000.0).toInt() }?.takeIf { it < 60 } }
    }
    return when (val choice = timer.choice) {
        SleepTimerChoice.Off -> null
        SleepTimerChoice.EndOfEpisode -> stringResource(Res.string.fold_sleep_episode_end_short)
        // "0:05" rather than "00:05", to read as short as the minutes label.
        is SleepTimerChoice.Minutes -> lastSeconds?.let { formatPlaybackTime(it * 1_000L).removePrefix("0") }
            ?: stringResource(Res.string.fold_sleep_minutes_short, minutesLeft ?: choice.minutes)
    }
}

/** A round button (a pill while it shows [label]) for the player's top bar. */
@Composable
internal fun SleepTimerButton(
    label: String?,
    onClick: () -> Unit,
    size: Dp,
    iconSize: Dp,
    modifier: Modifier = Modifier,
    background: Color = Color.Transparent,
) {
    Box(
        modifier = modifier
            .height(size)
            .widthIn(min = size)
            .clip(CircleShape)
            .background(background)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        SleepTimerButtonContent(label = label, iconSize = iconSize)
    }
}

/** The moon icon, followed by [label] while the timer is on, so the countdown says what it counts down to. */
@Composable
internal fun SleepTimerButtonContent(label: String?, iconSize: Dp = NuvioTokens.Icon.lg) {
    Row(
        modifier = if (label == null) Modifier else Modifier.padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.Bedtime,
            contentDescription = stringResource(Res.string.fold_sleep_timer),
            tint = Color.White,
            modifier = Modifier.size(iconSize),
        )
        if (label != null) {
            Text(
                text = label,
                color = Color.White,
                style = MaterialTheme.nuvioTypeScale.bodyMd.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 1,
            )
        }
    }
}

/** A short sheet of the timer's choices, with the current one selected. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun SleepTimerSheet(current: SleepTimerChoice, onSelect: (SleepTimerChoice) -> Unit, onDismiss: () -> Unit) {
    NuvioModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        val spacing = MaterialTheme.nuvio.spacing
        Column(Modifier.fillMaxWidth().padding(horizontal = spacing.screenHorizontal, vertical = 12.dp)) {
            Text(
                text = stringResource(Res.string.fold_sleep_timer),
                style = MaterialTheme.nuvioTypeScale.titleMd,
                color = MaterialTheme.nuvio.colors.textPrimary,
            )
            FlowRow(
                modifier = Modifier.padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SleepTimerChoices.forEach { choice ->
                    FilterChip(
                        selected = choice == current,
                        onClick = { onSelect(choice) },
                        label = { Text(choiceLabel(choice)) },
                    )
                }
            }
        }
    }
}

@Composable
private fun choiceLabel(choice: SleepTimerChoice): String = when (choice) {
    SleepTimerChoice.Off -> stringResource(Res.string.fold_sleep_off)
    is SleepTimerChoice.Minutes -> stringResource(Res.string.fold_sleep_minutes, choice.minutes)
    SleepTimerChoice.EndOfEpisode -> stringResource(Res.string.fold_sleep_end_of_episode)
}

/**
 * While "End of episode" is selected, keeps next-episode auto-play from starting, so the timer pauses this episode
 * instead (a downloaded next episode would otherwise switch at the credits). [hold] runs whenever [held] is false,
 * so it is applied again after the player resets it. Runs during apply, before any effect can start auto-play.
 */
@Composable
internal fun HoldAutoPlayForEndOfEpisode(timer: SleepTimer, held: Boolean, hold: () -> Unit) {
    if (timer.choice == SleepTimerChoice.EndOfEpisode && !held) {
        SideEffect { hold() }
    }
}

/**
 * Runs [timer] while it is on. In its last 10 s it dims everything below it (in tabletop, the video pane) and fades
 * the sound: through [controller]'s output gain when it has one, otherwise through the system [volume]. A touch then
 * adds five minutes and undoes both at once. At 0, or for the end of an episode once [autoPlayStarting], it calls
 * [pause], turns itself off and shows a one-line notice. Stops with the composition.
 */
@Composable
internal fun SleepTimerHost(
    timer: SleepTimer,
    positionMs: () -> Long,
    durationMs: () -> Long,
    autoPlayStarting: () -> Boolean,
    volume: PlayerGestureController?,
    pause: () -> Unit,
    modifier: Modifier = Modifier,
    controller: PlayerEngineController? = null,
) {
    val currentPositionMs by rememberUpdatedState(positionMs)
    val currentDurationMs by rememberUpdatedState(durationMs)
    val currentAutoPlayStarting by rememberUpdatedState(autoPlayStarting)
    val currentPause by rememberUpdatedState(pause)
    var fade by remember { mutableFloatStateOf(1f) }
    val fading by remember { derivedStateOf { fade < 1f } }
    var showNotice by remember { mutableStateOf(false) }
    val volumeFade = remember(volume, controller) { VolumeFade(volume, controller) }
    DisposableEffect(volumeFade) { onDispose { volumeFade.restore() } }

    LaunchedEffect(timer, timer.choice) {
        val choice = timer.choice
        fade = 1f
        volumeFade.restore()
        if (choice == SleepTimerChoice.Off) return@LaunchedEffect
        while (true) {
            val remaining = timer.tick(currentPositionMs(), currentDurationMs())
            val expired = when (choice) {
                SleepTimerChoice.EndOfEpisode ->
                    currentAutoPlayStarting() || remaining != null && remaining <= EpisodeEndMarginMs
                else -> remaining == 0L
            }
            if (expired) break
            fade = sleepTimerFadeFactor(remaining)
            volumeFade.apply(fade)
            delay(if (remaining != null && remaining <= FadeMs + TickMs) FadeTickMs else TickMs)
        }
        currentPause()
        showNotice = true
        timer.select(SleepTimerChoice.Off)
    }
    LaunchedEffect(showNotice) {
        if (showNotice) {
            delay(NoticeMs)
            showNotice = false
        }
    }

    // In tabletop only the video pane above the hinge dims, so the controls below do not look disabled.
    val dimmedPane = LocalFold.current?.let { Modifier.height(it.top) } ?: Modifier
    Box(modifier.then(dimmedPane).fillMaxSize()) {
        if (fading) {
            Box(
                Modifier
                    .fillMaxSize()
                    .drawBehind { drawRect(Color.Black.copy(alpha = (1f - fade) * MaxDim)) }
                    .pointerInput(timer, volumeFade) {
                        awaitEachGesture {
                            awaitFirstDown().consume()
                            timer.extend()
                            fade = 1f
                            volumeFade.restore()
                        }
                    },
            )
        }
        AnimatedVisibility(
            visible = showNotice,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(top = 16.dp),
        ) {
            Text(
                text = stringResource(Res.string.fold_sleep_paused),
                color = Color.White,
                style = MaterialTheme.nuvioTypeScale.bodyMd,
                maxLines = 1,
                modifier = Modifier
                    .background(Color.Black.copy(alpha = 0.7f), CircleShape)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }
    }
}

/**
 * Scales the sound during the fade: the player's own output gain when [controller] supports it, which leaves the
 * system volume alone, otherwise the system [volume] from the level it had when the fade began.
 */
private class VolumeFade(private val volume: PlayerGestureController?, controller: PlayerEngineController?) {
    private val gain = controller?.takeIf { it.supportsOutputGain }
    private var base: Float? = null
    private var fading = false

    fun apply(factor: Float) {
        if (factor >= 1f) return restore()
        if (gain != null) {
            gain.setOutputGain(factor)
        } else {
            val level = base ?: volume?.currentVolume()?.fraction?.also { base = it } ?: return
            volume?.setVolume(level * factor)
        }
        fading = true
    }

    fun restore() {
        if (!fading) return
        if (gain != null) gain.setOutputGain(1f) else base?.let { volume?.setVolume(it) }
        fading = false
        base = null
    }
}
