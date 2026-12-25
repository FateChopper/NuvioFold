package com.nuvio.app.foldable

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.settings.SettingsChoiceDialog
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.fold_addon_status_failing
import nuvio.composeapp.generated.resources.fold_addon_status_slow
import nuvio.composeapp.generated.resources.fold_addon_timeout_default
import nuvio.composeapp.generated.resources.fold_addon_timeout_default_description
import nuvio.composeapp.generated.resources.fold_addon_timeout_seconds
import nuvio.composeapp.generated.resources.fold_addon_timeout_title
import nuvio.composeapp.generated.resources.fold_addon_timeout_value
import org.jetbrains.compose.resources.stringResource

/** Under an installed addon in Settings › Addons: its health this session, if slow or failing, and its timeout. */
@Composable
internal fun AddonHealthRow(addonId: String, modifier: Modifier = Modifier) {
    val outcomes by AddonHealth.outcomes.collectAsStateWithLifecycle()
    val timeouts by AddonTimeouts.state.collectAsStateWithLifecycle()
    val timeout = remember(timeouts, addonId) { AddonTimeouts.timeoutFor(ProfileRepository.activeProfileId, addonId) }
    val status = remember(outcomes, addonId, timeout) { addonHealthStatus(outcomes[addonId].orEmpty(), timeout) }
    var choosing by rememberSaveable(addonId) { mutableStateOf(false) }
    val colors = MaterialTheme.nuvio.colors

    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = when (status) {
                is AddonHealthStatus.Slow -> stringResource(Res.string.fold_addon_status_slow, (status.typicalMs + 500) / 1_000)
                is AddonHealthStatus.Failing -> stringResource(Res.string.fold_addon_status_failing, status.failed, status.of)
                null -> ""
            },
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyMedium,
            color = if (status is AddonHealthStatus.Failing) colors.danger else colors.warning,
        )
        TextButton(onClick = { choosing = true }, modifier = Modifier.heightIn(min = NuvioTokens.Space.s48)) {
            Text(stringResource(Res.string.fold_addon_timeout_value, timeoutLabel(timeout)))
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null)
        }
    }

    if (choosing) {
        SettingsChoiceDialog(
            title = stringResource(Res.string.fold_addon_timeout_title),
            options = AddonTimeout.entries,
            selected = timeout,
            label = { timeoutLabel(it) },
            description = { if (it == AddonTimeout.Default) stringResource(Res.string.fold_addon_timeout_default_description) else null },
            onSelect = {
                AddonTimeouts.set(addonId, it)
                choosing = false
            },
            onDismiss = { choosing = false },
        )
    }
}

@Composable
private fun timeoutLabel(timeout: AddonTimeout): String = timeout.seconds
    ?.let { stringResource(Res.string.fold_addon_timeout_seconds, it) }
    ?: stringResource(Res.string.fold_addon_timeout_default)
