package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogOption
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.nuvio
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.player.PlayerGestureToggles
import com.nuvio.app.features.player.PlayerSettingsRepository
import com.nuvio.app.features.player.PrecisionSeekStepsSeconds
import com.nuvio.app.features.player.formatPlaybackSpeedLabel
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import com.nuvio.app.features.player.PlayerSettingsUiState

@Composable
internal fun PlaybackInterfaceSettings(
    isTablet: Boolean,
    settings: PlayerSettingsUiState,
) {
    var showHoldToSpeedValueDialog by remember { mutableStateOf(false) }
    var showSeekStepDialog by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(if (isTablet) 18.dp else 12.dp)) {
        SettingsSection(
            title = stringResource(Res.string.settings_playback_page_interface),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                SettingsSwitchRow(
                    title = stringResource(Res.string.settings_playback_legacy_layout),
                    description = stringResource(Res.string.settings_playback_legacy_layout_description),
                    checked = settings.useLegacyPlayerLayout,
                    isTablet = isTablet,
                    onCheckedChange = PlayerSettingsRepository::setUseLegacyPlayerLayout,
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.settings_playback_show_loading_overlay),
                    description = stringResource(Res.string.settings_playback_show_loading_overlay_description),
                    checked = settings.showLoadingOverlay,
                    isTablet = isTablet,
                    onCheckedChange = PlayerSettingsRepository::setShowLoadingOverlay,
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.playback_show_loading_status),
                    description = stringResource(Res.string.playback_show_loading_status_sub),
                    checked = settings.showPlayerLoadingStatus,
                    isTablet = isTablet,
                    onCheckedChange = PlayerSettingsRepository::setShowPlayerLoadingStatus,
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.settings_playback_pause_overlay),
                    description = stringResource(Res.string.settings_playback_pause_overlay_description),
                    checked = settings.pauseOverlayEnabled,
                    isTablet = isTablet,
                    onCheckedChange = PlayerSettingsRepository::setPauseOverlayEnabled,
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.settings_playback_parental_guide),
                    description = stringResource(Res.string.settings_playback_parental_guide_description),
                    checked = settings.showParentalGuide,
                    isTablet = isTablet,
                    onCheckedChange = PlayerSettingsRepository::setShowParentalGuide,
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.settings_playback_touch_gestures),
                    description = stringResource(Res.string.settings_playback_touch_gestures_description),
                    checked = settings.touchGesturesEnabled,
                    enabled = !settings.externalPlayerEnabled,
                    isTablet = isTablet,
                    onCheckedChange = PlayerSettingsRepository::setTouchGesturesEnabled,
                )
                GestureToggleRows(
                    settings = settings,
                    isTablet = isTablet,
                    onSeekStepClick = { showSeekStepDialog = true },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.settings_playback_remember_brightness),
                    description = stringResource(Res.string.settings_playback_remember_brightness_description),
                    checked = settings.rememberBrightness,
                    enabled = !settings.externalPlayerEnabled,
                    isTablet = isTablet,
                    onCheckedChange = PlayerSettingsRepository::setRememberBrightness,
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.settings_playback_hold_to_speed),
                    description = stringResource(Res.string.settings_playback_hold_to_speed_description),
                    checked = settings.holdToSpeedEnabled,
                    enabled = !settings.externalPlayerEnabled,
                    isTablet = isTablet,
                    onCheckedChange = PlayerSettingsRepository::setHoldToSpeedEnabled,
                )
                if (settings.holdToSpeedEnabled && !settings.externalPlayerEnabled) {
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsNavigationRow(
                        title = stringResource(Res.string.settings_playback_hold_speed),
                        description = formatPlaybackSpeedLabel(settings.holdToSpeedValue),
                        isTablet = isTablet,
                        onClick = { showHoldToSpeedValueDialog = true },
                    )
                }
                // Chapters work on every engine: ExoPlayer and libmpv on Android, mpv on iOS.
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.settings_playback_exo_chapters),
                    description = stringResource(Res.string.settings_playback_exo_chapters_description),
                    checked = settings.androidExoChaptersEnabled,
                    enabled = !settings.externalPlayerEnabled,
                    isTablet = isTablet,
                    onCheckedChange = PlayerSettingsRepository::setAndroidExoChaptersEnabled,
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.settings_playback_chapter_title),
                    description = stringResource(Res.string.settings_playback_chapter_title_description),
                    checked = settings.chapterTitleEnabled,
                    enabled = !settings.externalPlayerEnabled && settings.androidExoChaptersEnabled,
                    isTablet = isTablet,
                    onCheckedChange = PlayerSettingsRepository::setChapterTitleEnabled,
                )
            }
        }
    }

    if (showHoldToSpeedValueDialog) {
        PlaybackOptionDialog(
            title = stringResource(Res.string.settings_playback_hold_speed),
            options = listOf(1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f),
            selected = settings.holdToSpeedValue,
            label = { speed -> formatPlaybackSpeedLabel(speed) },
            onSelected = { speed ->
                PlayerSettingsRepository.setHoldToSpeedValue(speed)
                showHoldToSpeedValueDialog = false
            },
            onDismiss = { showHoldToSpeedValueDialog = false },
        )
    }
    if (showSeekStepDialog) {
        PlaybackOptionDialog(
            title = stringResource(Res.string.fold_playback_seek_step),
            options = PrecisionSeekStepsSeconds,
            selected = settings.precisionSeekStepSeconds,
            label = { seconds -> stringResource(Res.string.fold_playback_seek_step_value, seconds) },
            onSelected = { seconds ->
                PlayerSettingsRepository.setPrecisionSeekStepSeconds(seconds)
                showSeekStepDialog = false
            },
            onDismiss = { showSeekStepDialog = false },
        )
    }
}

/** The per-gesture switches, indented under the master "Touch gestures" switch, which disables them all when off. */
@Composable
private fun GestureToggleRows(
    settings: PlayerSettingsUiState,
    isTablet: Boolean,
    onSeekStepClick: () -> Unit,
) {
    val toggles = settings.gestureToggles
    val enabled = settings.touchGesturesEnabled && !settings.externalPlayerEnabled
    Column(Modifier.padding(start = GestureChildIndent)) {
        GestureToggleRow(
            title = Res.string.fold_playback_gesture_seek,
            description = Res.string.fold_playback_gesture_seek_description,
            checked = toggles.horizontalSeek,
            enabled = enabled,
            isTablet = isTablet,
            toggled = { toggles.copy(horizontalSeek = it) },
        )
        GestureToggleRow(
            title = Res.string.fold_playback_gesture_brightness,
            description = Res.string.fold_playback_gesture_brightness_description,
            checked = toggles.brightness,
            enabled = enabled,
            isTablet = isTablet,
            toggled = { toggles.copy(brightness = it) },
        )
        GestureToggleRow(
            title = Res.string.fold_playback_gesture_volume,
            description = Res.string.fold_playback_gesture_volume_description,
            checked = toggles.volume,
            enabled = enabled,
            isTablet = isTablet,
            toggled = { toggles.copy(volume = it) },
        )
        GestureToggleRow(
            title = Res.string.fold_playback_gesture_double_tap,
            description = Res.string.fold_playback_gesture_double_tap_description,
            checked = toggles.doubleTapSeek,
            enabled = enabled,
            isTablet = isTablet,
            toggled = { toggles.copy(doubleTapSeek = it) },
        )
        if (enabled && toggles.doubleTapSeek) {
            SettingsGroupDivider(isTablet = isTablet)
            SettingsNavigationRow(
                title = stringResource(Res.string.fold_playback_seek_step),
                description = null,
                isTablet = isTablet,
                trailingContent = {
                    Text(
                        text = stringResource(Res.string.fold_playback_seek_step_value, settings.precisionSeekStepSeconds),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.nuvio.colors.textMuted,
                    )
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null)
                },
                onClick = onSeekStepClick,
            )
        }
    }
}

@Composable
private fun GestureToggleRow(
    title: StringResource,
    description: StringResource,
    checked: Boolean,
    enabled: Boolean,
    isTablet: Boolean,
    toggled: (Boolean) -> PlayerGestureToggles,
) {
    SettingsGroupDivider(isTablet = isTablet)
    SettingsSwitchRow(
        title = stringResource(title),
        description = stringResource(description),
        checked = checked,
        enabled = enabled,
        isTablet = isTablet,
        onCheckedChange = { PlayerSettingsRepository.setGestureToggles(toggled(it)) },
    )
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun <T> PlaybackOptionDialog(
    title: String,
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelected: (T) -> Unit,
    onDismiss: () -> Unit,
) {
    DialogSurface(
        onDismissRequest = onDismiss,
        title = title,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { option ->
                DialogOption(
                    text = label(option),
                    selected = option == selected,
                    onClick = { onSelected(option) },
                )
            }
        }

        DialogButtons {
            DialogButton(
                text = stringResource(Res.string.action_done),
                onClick = onDismiss,
            )
        }
    }
}

private val GestureChildIndent = 16.dp
