package com.nuvio.app.features.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.nuvio.app.features.updater.AppUpdaterPlatform
import com.nuvio.app.features.updater.UpdatePreferences
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.fold_auto_update_description
import nuvio.composeapp.generated.resources.fold_auto_update_title
import org.jetbrains.compose.resources.stringResource

/** Shown as on only when Android also allows this app to install updates. */
@Composable
internal fun AutoUpdateSettingsRow(isTablet: Boolean) {
    val enabled by UpdatePreferences.shared.autoInstall.collectAsState()
    var allowed by remember { mutableStateOf(AppUpdaterPlatform.canRequestPackageInstalls()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        allowed = AppUpdaterPlatform.canRequestPackageInstalls()
    }
    SettingsSwitchRow(
        title = stringResource(Res.string.fold_auto_update_title),
        description = stringResource(Res.string.fold_auto_update_description),
        checked = enabled && allowed,
        isTablet = isTablet,
        onCheckedChange = { checked ->
            UpdatePreferences.shared.setAutoInstall(checked)
            if (checked && !allowed) AppUpdaterPlatform.openUnknownSourcesSettings()
        },
    )
}
