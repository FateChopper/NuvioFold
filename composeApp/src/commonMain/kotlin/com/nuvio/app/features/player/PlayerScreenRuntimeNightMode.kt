package com.nuvio.app.features.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.nuvio.app.features.streams.epochMs
import kotlinx.coroutines.delay

/**
 * Night mode is a saved setting, not a per-session level: the engine follows it whether it is changed in the
 * player's audio panel or in Settings. With the schedule on (N8), the clock can turn it on between two times; a
 * choice made in the player then holds for the rest of this session.
 */
@Composable
internal fun PlayerScreenRuntime.BindNightModeEffects() {
    val scheduled = playerSettingsUiState.nightModeSchedule.enabled
    // Ticks on each wall-clock minute while the schedule is on, so a window can open or close mid-film.
    LaunchedEffect(scheduled) {
        nightModeMinute = nightModeClock.minuteOfDay()
        while (scheduled) {
            delay(nightModeClock.millisToNextMinute())
            nightModeMinute = nightModeClock.minuteOfDay()
        }
    }
    val nightMode = activeNightMode
    LaunchedEffect(playerController, nightMode) {
        playerController?.setNightMode(nightMode)
    }
}

/**
 * The player's audio panel. Without a schedule the choice is saved, as before. With one, it holds for this session
 * only, so the schedule still applies to the next film and Settings keeps the saved mode.
 */
internal fun PlayerScreenRuntime.setNightMode(mode: NightMode) {
    if (playerSettingsUiState.nightModeSchedule.enabled) {
        nightModeSessionOverride = mode
    } else {
        nightModeSessionOverride = null
        PlayerSettingsRepository.setNightMode(mode)
    }
    playerController?.setNightMode(mode)
}

/** The wall clock the night mode schedule follows. */
internal interface NightModeClock {
    /** The local minute of the day, 0 until 1440. */
    fun minuteOfDay(): Int

    /** Milliseconds until the next wall-clock minute starts. */
    fun millisToNextMinute(): Long
}

internal object SystemNightModeClock : NightModeClock {
    override fun minuteOfDay(): Int = localMinuteOfDay()

    override fun millisToNextMinute(): Long = 60_000L - (epochMs() % 60_000L)
}
