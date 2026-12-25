package com.nuvio.app.features.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.player.NightMode
import com.nuvio.app.features.player.NightModeSchedule
import com.nuvio.app.features.player.formatMinuteOfDay
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.settings_playback_night_mode_light
import nuvio.composeapp.generated.resources.settings_playback_night_mode_medium
import nuvio.composeapp.generated.resources.settings_playback_night_mode_off
import nuvio.composeapp.generated.resources.settings_playback_night_mode_strong
import nuvio.composeapp.generated.resources.settings_playback_night_schedule
import nuvio.composeapp.generated.resources.settings_playback_night_schedule_description
import nuvio.composeapp.generated.resources.settings_playback_night_schedule_end
import nuvio.composeapp.generated.resources.settings_playback_night_schedule_level
import nuvio.composeapp.generated.resources.settings_playback_night_schedule_same_as_end
import nuvio.composeapp.generated.resources.settings_playback_night_schedule_same_as_start
import nuvio.composeapp.generated.resources.settings_playback_night_schedule_same_time
import nuvio.composeapp.generated.resources.settings_playback_night_schedule_start
import org.jetbrains.compose.resources.stringResource

/** Which part of the schedule a dialog edits. */
internal enum class NightScheduleDialog { START, END, LEVEL }

/** Times the schedule can start or end at: every half hour. */
internal val NightScheduleTimes: List<Int> = (0 until 48).map { it * 30 }

/**
 * N8, under Night Mode: a switch that lets the clock turn night mode on, and while it is on, the start, the end and
 * the level used in between.
 */
@Composable
internal fun NightModeScheduleRows(
    schedule: NightModeSchedule,
    enabled: Boolean,
    isTablet: Boolean,
    onChange: (NightModeSchedule) -> Unit,
    onOpen: (NightScheduleDialog) -> Unit,
) {
    SettingsGroupDivider(isTablet = isTablet)
    SettingsSwitchRow(
        title = stringResource(Res.string.settings_playback_night_schedule),
        description = stringResource(
            Res.string.settings_playback_night_schedule_description,
            formatMinuteOfDay(schedule.startMinute),
            formatMinuteOfDay(schedule.endMinute),
        ),
        checked = schedule.enabled,
        enabled = enabled,
        isTablet = isTablet,
        onCheckedChange = { on -> onChange(schedule.copy(enabled = on)) },
    )
    if (!schedule.enabled) return
    listOf(
        Triple(NightScheduleDialog.START, Res.string.settings_playback_night_schedule_start, schedule.startMinute),
        Triple(NightScheduleDialog.END, Res.string.settings_playback_night_schedule_end, schedule.endMinute),
    ).forEach { (dialog, title, minute) ->
        SettingsGroupDivider(isTablet = isTablet)
        SettingsNavigationRow(
            title = stringResource(title),
            description = null,
            enabled = enabled,
            isTablet = isTablet,
            trailingContent = { ScheduleValue(formatMinuteOfDay(minute)) },
            onClick = { onOpen(dialog) },
        )
    }
    SettingsGroupDivider(isTablet = isTablet)
    SettingsNavigationRow(
        title = stringResource(Res.string.settings_playback_night_schedule_level),
        description = null,
        enabled = enabled,
        isTablet = isTablet,
        trailingContent = { ScheduleValue(nightLevelLabel(schedule.level)) },
        onClick = { onOpen(NightScheduleDialog.LEVEL) },
    )
}

@Composable
internal fun NightModeScheduleDialog(
    dialog: NightScheduleDialog,
    schedule: NightModeSchedule,
    onChange: (NightModeSchedule) -> Unit,
    onDismiss: () -> Unit,
) {
    when (dialog) {
        NightScheduleDialog.START, NightScheduleDialog.END -> {
            val start = dialog == NightScheduleDialog.START
            val title = if (start) {
                Res.string.settings_playback_night_schedule_start
            } else {
                Res.string.settings_playback_night_schedule_end
            }
            // The other end of the window: picking it would make a window that never runs, so it is refused.
            val other = if (start) schedule.endMinute else schedule.startMinute
            val sameAs = stringResource(
                if (start) Res.string.settings_playback_night_schedule_same_as_end else Res.string.settings_playback_night_schedule_same_as_start,
            )
            var refused by remember(dialog) { mutableStateOf(false) }
            SettingsChoiceDialog(
                title = stringResource(title),
                options = NightScheduleTimes,
                selected = if (start) schedule.startMinute else schedule.endMinute,
                label = { formatMinuteOfDay(it) },
                description = { minute -> sameAs.takeIf { minute == other } },
                message = if (refused) stringResource(Res.string.settings_playback_night_schedule_same_time) else null,
                onSelect = { minute ->
                    val changed = if (start) schedule.withStart(minute) else schedule.withEnd(minute)
                    if (changed == null) {
                        refused = true
                    } else {
                        onChange(changed)
                        onDismiss()
                    }
                },
                onDismiss = onDismiss,
            )
        }

        NightScheduleDialog.LEVEL -> SettingsChoiceDialog(
            title = stringResource(Res.string.settings_playback_night_schedule_level),
            options = NightModeSchedule.Levels,
            selected = schedule.level,
            label = { nightLevelLabel(it) },
            onSelect = { level ->
                onChange(schedule.copy(level = level))
                onDismiss()
            },
            onDismiss = onDismiss,
        )
    }
}

@Composable
private fun ScheduleValue(text: String) {
    Text(text = text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.nuvio.colors.textSecondary)
}

@Composable
private fun nightLevelLabel(mode: NightMode): String = when (mode) {
    NightMode.OFF -> stringResource(Res.string.settings_playback_night_mode_off)
    NightMode.LIGHT -> stringResource(Res.string.settings_playback_night_mode_light)
    NightMode.MEDIUM -> stringResource(Res.string.settings_playback_night_mode_medium)
    NightMode.STRONG -> stringResource(Res.string.settings_playback_night_mode_strong)
}
