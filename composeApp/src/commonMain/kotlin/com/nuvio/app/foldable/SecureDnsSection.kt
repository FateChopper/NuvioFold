package com.nuvio.app.foldable

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.settings.SettingsChoiceDialog
import com.nuvio.app.features.settings.SettingsGroup
import com.nuvio.app.features.settings.SettingsNavigationRow
import com.nuvio.app.features.settings.SettingsSection
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.fold_network_section
import nuvio.composeapp.generated.resources.fold_secure_dns_off_description
import nuvio.composeapp.generated.resources.fold_secure_dns_provider_description
import nuvio.composeapp.generated.resources.fold_secure_dns_title
import org.jetbrains.compose.resources.stringResource

/** Settings › Advanced › Network: the [SecureDns] choice, where it applies. */
internal fun LazyListScope.secureDnsSection(isTablet: Boolean) {
    if (!SecureDnsStorage.supported) return
    item {
        val choice by SecureDnsSettings.state.collectAsStateWithLifecycle()
        var choosing by rememberSaveable { mutableStateOf(false) }
        val title = stringResource(Res.string.fold_secure_dns_title)
        SettingsSection(title = stringResource(Res.string.fold_network_section), isTablet = isTablet) {
            SettingsGroup(isTablet = isTablet) {
                SettingsNavigationRow(
                    title = title,
                    description = stringResource(choice.label),
                    isTablet = isTablet,
                    onClick = { choosing = true },
                )
            }
        }
        if (choosing) {
            SettingsChoiceDialog(
                title = title,
                options = SecureDns.entries,
                selected = choice,
                label = { stringResource(it.label) },
                description = { if (it == SecureDns.Off) stringResource(Res.string.fold_secure_dns_off_description) else null },
                footer = stringResource(Res.string.fold_secure_dns_provider_description),
                onSelect = {
                    SecureDnsSettings.set(it)
                    choosing = false
                },
                onDismiss = { choosing = false },
            )
        }
    }
}
