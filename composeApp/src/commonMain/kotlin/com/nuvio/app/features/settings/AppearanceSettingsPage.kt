package com.nuvio.app.features.settings

import com.nuvio.app.FoldOptions
import com.nuvio.app.foldable.dock.FoldDockSideRow

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.AppTheme
import com.nuvio.app.core.ui.LocalFoldPosture
import com.nuvio.app.core.ui.NuvioBottomSheetActionRow
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.NuvioStatusModal
import com.nuvio.app.core.ui.dismissNuvioBottomSheet
import com.nuvio.app.core.ui.labelRes
import com.nuvio.app.features.themestore.LocalSkin
import com.nuvio.app.isIos
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.theme_store_own_colors
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.cd_selected
import nuvio.composeapp.generated.resources.settings_appearance_amoled_black
import nuvio.composeapp.generated.resources.settings_fold_unfolding
import nuvio.composeapp.generated.resources.settings_fold_unfolding_description
import nuvio.composeapp.generated.resources.settings_appearance_amoled_description
import nuvio.composeapp.generated.resources.settings_appearance_app_icon
import nuvio.composeapp.generated.resources.settings_appearance_app_language
import nuvio.composeapp.generated.resources.settings_appearance_app_language_restart_message
import nuvio.composeapp.generated.resources.settings_appearance_app_language_restart_title
import nuvio.composeapp.generated.resources.settings_appearance_app_language_sheet_title
import nuvio.composeapp.generated.resources.settings_appearance_section_display
import nuvio.composeapp.generated.resources.settings_appearance_section_theme
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

internal fun LazyListScope.appearanceSettingsContent(
    isTablet: Boolean,
    selectedTheme: AppTheme,
    onThemeSelected: (AppTheme) -> Unit,
    amoledEnabled: Boolean,
    onAmoledToggle: (Boolean) -> Unit,
    appIconState: AppIconSettingsState,
    onAppIconSelected: (AppIconOption) -> Unit,
    onAppIconFailureDismissed: () -> Unit,
    selectedAppLanguage: AppLanguage,
    onAppLanguageSelected: (AppLanguage) -> Unit,
) {
    item {
        val skin = LocalSkin.current
        SettingsSection(
            title = stringResource(Res.string.settings_appearance_section_theme),
            isTablet = isTablet,
        ) {
            // The colours below are the app's own look's; another theme brings its own.
            if (skin.palette != null) {
                Text(
                    stringResource(Res.string.theme_store_own_colors, skin.skin.name),
                    Modifier.padding(horizontal = 4.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            SettingsGroup(isTablet = isTablet) {
                AppearanceThemePicker(
                    isTablet = isTablet,
                    selectedTheme = selectedTheme,
                    onThemeSelected = onThemeSelected,
                )
            }
        }
    }
    item {
        if (FoldOptions.available) {
            SettingsSection(title = "Fold & motion", isTablet = isTablet) {
                SettingsGroup(isTablet = isTablet) {
                    SettingsSwitchRow(
                        title = "Smooth browsing",
                        description = "Use up to 120 Hz while browsing when your display and battery settings allow.",
                        checked = FoldOptions.boost,
                        isTablet = isTablet,
                        onCheckedChange = { FoldOptions.change("boost", it) },
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsSwitchRow(
                        title = "Animate tab changes",
                        description = "Slide between tabs and let glass controls respond to touch.",
                        checked = FoldOptions.motion,
                        isTablet = isTablet,
                        onCheckedChange = { FoldOptions.change("motion", it) },
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsSwitchRow(
                        title = stringResource(Res.string.settings_fold_unfolding),
                        description = stringResource(Res.string.settings_fold_unfolding_description),
                        checked = FoldOptions.unfolding,
                        isTablet = isTablet,
                        onCheckedChange = { FoldOptions.change("unfolding", it) },
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsSwitchRow(
                        title = "Lightweight navigation",
                        description = "Switch tabs instantly with a steady, opaque bar. Playback controls keep their own effects.",
                        checked = FoldOptions.lightweight,
                        isTablet = isTablet,
                        onCheckedChange = { FoldOptions.change("lightweight", it) },
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    FoldDockSideRow(isTablet = isTablet)
                }
            }
            SettingsSection(title = "Browsing", isTablet = isTablet) {
                SettingsGroup(isTablet = isTablet) {
                    SettingsSwitchRow(
                        title = "Pause featured rotation",
                        description = "Keep the Home banner still until you swipe.",
                        checked = FoldOptions.stillHome,
                        isTablet = isTablet,
                        onCheckedChange = { FoldOptions.change("stillHome", it) },
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsSwitchRow(
                        title = "Roomier posters",
                        description = "Show fewer, larger covers in Search, Library and Catalog.",
                        checked = FoldOptions.roomy,
                        isTablet = isTablet,
                        onCheckedChange = { FoldOptions.change("roomy", it) },
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsSwitchRow(
                        title = "Keep tab labels visible",
                        description = "Keep the floating bar steady as you scroll.",
                        checked = FoldOptions.fixedLabels,
                        isTablet = isTablet,
                        onCheckedChange = { FoldOptions.change("fixedLabels", it) },
                    )
                }
            }
            SettingsSection(title = "Tabletop subtitles", isTablet = isTablet) {
                SettingsGroup(isTablet = isTablet) {
                    SettingsSwitchRow(
                        title = "Subtitles below the hinge",
                        description = "Show subtitles on the lower half in tabletop. Signs placed on the picture are left out, and picture subtitles in mpv stay on the video.",
                        checked = FoldOptions.subtitles,
                        isTablet = isTablet,
                        onCheckedChange = { FoldOptions.change("subtitles", it) },
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsSwitchRow(
                        title = "Larger tabletop subtitles",
                        description = "Enlarge text by up to a third. Long lines shrink to fit.",
                        checked = FoldOptions.largeCaptions,
                        isTablet = isTablet,
                        onCheckedChange = { FoldOptions.change("largeCaptions", it) },
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsSwitchRow(
                        title = "Lower tabletop subtitles",
                        description = "Place text closer to the bottom instead of the center.",
                        checked = FoldOptions.lowCaptions,
                        isTablet = isTablet,
                        onCheckedChange = { FoldOptions.change("lowCaptions", it) },
                    )
                }
            }
            SettingsSection(title = "Glass & contrast", isTablet = isTablet) {
                SettingsGroup(isTablet = isTablet) {
                    // Alpha 7's "Solid navigation bar" switch is now Settings → Look → Glass effect → Solid (one setting).
                    SettingsSwitchRow(
                        title = "Clear rim",
                        description = when {
                            FoldOptions.lightweight -> "Turn off lightweight navigation to see glass on the bar."
                            FoldOptions.solid -> "Glass effect is Solid (Settings → Look)."
                            FoldOptions.reduced -> "Glass is paused to keep scrolling smooth."
                            else -> "On Android 13+, bend light at the edges. Turn off to magnify the center."
                        },
                        checked = FoldOptions.clearRim,
                        enabled = !FoldOptions.solid,
                        isTablet = isTablet,
                        onCheckedChange = { FoldOptions.change("clearRim", it) },
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsSwitchRow(
                        title = "Adaptive navigation effects",
                        description = if (FoldOptions.solid) "Glass effect is Solid (Settings → Look)."
                            else "Ease the glass in battery saver or after sustained stutter.",
                        checked = FoldOptions.automatic,
                        enabled = !FoldOptions.solid,
                        isTablet = isTablet,
                        onCheckedChange = { FoldOptions.change("automatic", it) },
                    )
                }
            }
        }
    }
    item {
        var showLanguageSheet by remember { mutableStateOf(false) }
        var showLanguageRestartDialog by remember { mutableStateOf(false) }
        val layoutDirection = LocalLayoutDirection.current
        var showAppIconPicker by remember { mutableStateOf(false) }
        SettingsSection(
            title = stringResource(Res.string.settings_appearance_section_display),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                SettingsSwitchRow(
                    title = stringResource(Res.string.settings_appearance_amoled_black),
                    description = stringResource(Res.string.settings_appearance_amoled_description),
                    checked = amoledEnabled,
                    isTablet = isTablet,
                    onCheckedChange = onAmoledToggle,
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsNavigationRow(
                    title = stringResource(Res.string.settings_appearance_app_icon),
                    description = stringResource(appIconState.selected.labelResource),
                    enabled = appIconState.pending == null,
                    isTablet = isTablet,
                    trailingContent = {
                        AppIconThumbnail(
                            icon = appIconState.selected,
                            modifier = Modifier.size(if (isTablet) 44.dp else 40.dp),
                            cornerRadius = if (isTablet) 11.dp else 10.dp,
                        )
                    },
                    onClick = {
                        onAppIconFailureDismissed()
                        showAppIconPicker = true
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsNavigationRow(
                    title = stringResource(Res.string.settings_appearance_app_language),
                    description = stringResource(selectedAppLanguage.labelRes),
                    isTablet = isTablet,
                    onClick = { showLanguageSheet = true },
                )
            }
        }

        if (showLanguageSheet) {
            val onLanguageSelected: (AppLanguage) -> Unit = {
                onAppLanguageSelected(it)
                showLanguageSheet = false
                val newLayoutDirection = if (it.isRightToLeft()) LayoutDirection.Rtl else LayoutDirection.Ltr
                if (isIos && newLayoutDirection != layoutDirection) showLanguageRestartDialog = true
            }
            // Bent, the list opens as a choice dialog, which keeps to one pane; a tall sheet would cross a tabletop hinge.
            // The short tabletop pane lists the languages in two columns.
            val posture = LocalFoldPosture.current
            if (posture?.isHalfOpened == true) {
                SettingsChoiceDialog(
                    title = stringResource(Res.string.settings_appearance_app_language_sheet_title),
                    options = AppLanguage.entries,
                    selected = selectedAppLanguage,
                    label = { stringResource(it.labelRes) },
                    columns = if (posture.toFold() != null) 2 else 1,
                    onSelect = onLanguageSelected,
                    onDismiss = { showLanguageSheet = false },
                )
            } else {
                AppearanceLanguageBottomSheet(
                    selectedLanguage = selectedAppLanguage,
                    onLanguageSelected = onLanguageSelected,
                    onDismiss = { showLanguageSheet = false },
                )
            }
        }

        NuvioStatusModal(
            title = stringResource(Res.string.settings_appearance_app_language_restart_title),
            message = stringResource(Res.string.settings_appearance_app_language_restart_message),
            isVisible = showLanguageRestartDialog,
            onConfirm = { showLanguageRestartDialog = false },
        )

        if (showAppIconPicker) {
            AppIconPicker(
                isTablet = isTablet,
                state = appIconState,
                onSelected = onAppIconSelected,
                onDismiss = {
                    onAppIconFailureDismissed()
                    showAppIconPicker = false
                },
            )
        }
    }
}

private data class AppLanguageSheetOption(
    val language: AppLanguage,
    val labelRes: StringResource,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppearanceLanguageBottomSheet(
    selectedLanguage: AppLanguage,
    onLanguageSelected: (AppLanguage) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val coroutineScope = rememberCoroutineScope()
    val options = remember {
        AppLanguage.entries.map { language ->
            AppLanguageSheetOption(
                language = language,
                labelRes = language.labelRes,
            )
        }
    }

    NuvioModalBottomSheet(
        onDismissRequest = {
            coroutineScope.launch {
                dismissNuvioBottomSheet(sheetState = sheetState, onDismiss = onDismiss)
            }
        },
        sheetState = sheetState,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp),
        ) {
            item {
                Text(
                    text = stringResource(Res.string.settings_appearance_app_language_sheet_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                )
            }

            items(options) { option ->
                NuvioBottomSheetActionRow(
                    title = stringResource(option.labelRes),
                    selected = option.language == selectedLanguage,
                    onClick = {
                        onLanguageSelected(option.language)
                        coroutineScope.launch {
                            dismissNuvioBottomSheet(sheetState = sheetState, onDismiss = onDismiss)
                        }
                    },
                    trailingContent = {
                        if (option.language == selectedLanguage) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = stringResource(Res.string.cd_selected),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    },
                )
            }
        }
    }
}
