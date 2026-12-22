package com.nuvio.app.foldable

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.NuvioPrimaryButton
import com.nuvio.app.core.ui.NuvioSurfaceCard
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.settings.SettingsSecretTextField
import com.nuvio.app.features.trakt.TraktAuthRepository
import com.nuvio.app.features.trakt.TraktConfig
import com.nuvio.app.features.trakt.TraktConnectionMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_cancel
import nuvio.composeapp.generated.resources.fold_trakt_keys_client_id
import nuvio.composeapp.generated.resources.fold_trakt_keys_client_secret
import nuvio.composeapp.generated.resources.fold_trakt_keys_disconnect_message
import nuvio.composeapp.generated.resources.fold_trakt_keys_disconnect_title
import nuvio.composeapp.generated.resources.fold_trakt_keys_help
import nuvio.composeapp.generated.resources.fold_trakt_keys_redirect
import nuvio.composeapp.generated.resources.fold_trakt_keys_remove
import nuvio.composeapp.generated.resources.fold_trakt_keys_save
import nuvio.composeapp.generated.resources.fold_trakt_keys_save_failed
import nuvio.composeapp.generated.resources.fold_trakt_keys_saved
import nuvio.composeapp.generated.resources.fold_trakt_keys_title
import nuvio.composeapp.generated.resources.settings_trakt_disconnect
import org.jetbrains.compose.resources.stringResource

/**
 * Where the user enters the Trakt app keys they registered themselves. The fields start empty and the keys only
 * go to [TraktUserKeys]. Changing them while Trakt is connected disconnects it first, after a confirmation,
 * and waits for the token revoke (which uses the old keys) before the keys change.
 */
@Composable
internal fun TraktKeysCard(modifier: Modifier) {
    val tokens = MaterialTheme.nuvio
    val keys by TraktUserKeys.keys.collectAsStateWithLifecycle()
    val auth by TraktAuthRepository.uiState.collectAsStateWithLifecycle()
    // Plain `remember`: the typed keys never go into saved instance state.
    var clientId by remember { mutableStateOf("") }
    var clientSecret by remember { mutableStateOf("") }
    var saveFailed by remember { mutableStateOf(false) }
    var confirmDisconnect: (() -> Unit)? by remember { mutableStateOf(null) }
    var applying by remember { mutableStateOf(false) }
    val busy = applying || auth.isLoading
    val scope = rememberCoroutineScope()

    fun disconnectFirst(change: () -> Unit) {
        val applyChange = {
            change()
            TraktAuthRepository.onUserKeysChanged()
        }
        if (auth.mode != TraktConnectionMode.CONNECTED) return applyChange()
        confirmDisconnect = {
            applying = true
            scope.launch {
                try {
                    // The revoke reads the current keys, so they may only change once Trakt reports disconnected.
                    TraktAuthRepository.onDisconnectRequested()
                    TraktAuthRepository.uiState.first { it.mode != TraktConnectionMode.CONNECTED && !it.isLoading }
                    applyChange()
                } finally {
                    applying = false
                }
            }
        }
    }

    NuvioSurfaceCard(modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(Res.string.fold_trakt_keys_title), style = MaterialTheme.typography.titleMedium)
            if (keys != null) {
                Text(stringResource(Res.string.fold_trakt_keys_saved), color = tokens.colors.textMuted)
                DialogButton(
                    text = stringResource(Res.string.fold_trakt_keys_remove),
                    enabled = !busy,
                    onClick = { disconnectFirst { TraktUserKeys.clear() } },
                )
            } else {
                Text(stringResource(Res.string.fold_trakt_keys_redirect), color = tokens.colors.textMuted)
                SelectionContainer {
                    Text(TraktConfig.REDIRECT_URI, fontFamily = FontFamily.Monospace)
                }
                Text(stringResource(Res.string.fold_trakt_keys_help), color = tokens.colors.textMuted)
                SettingsSecretTextField(
                    value = clientId,
                    onValueChange = { clientId = it },
                    label = stringResource(Res.string.fold_trakt_keys_client_id),
                    modifier = Modifier.fillMaxWidth(),
                )
                SettingsSecretTextField(
                    value = clientSecret,
                    onValueChange = { clientSecret = it },
                    label = stringResource(Res.string.fold_trakt_keys_client_secret),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (saveFailed) {
                    Text(stringResource(Res.string.fold_trakt_keys_save_failed), color = tokens.colors.danger)
                }
                NuvioPrimaryButton(
                    text = stringResource(Res.string.fold_trakt_keys_save),
                    enabled = !busy && clientId.isNotBlank() && clientSecret.isNotBlank(),
                    onClick = {
                        disconnectFirst {
                            TraktUserKeys.save(clientId, clientSecret)
                            saveFailed = TraktUserKeys.keys.value == null
                            if (!saveFailed) {
                                clientId = ""
                                clientSecret = ""
                            }
                        }
                    },
                )
            }
        }
    }

    confirmDisconnect?.let { apply ->
        val dismiss = { confirmDisconnect = null }
        // Like the PIN dialog: in book it sits in the end pane and in tabletop above the hinge, never across it.
        DialogSurface(
            onDismissRequest = dismiss,
            title = stringResource(Res.string.fold_trakt_keys_disconnect_title),
            message = stringResource(Res.string.fold_trakt_keys_disconnect_message),
            properties = foldDialogProperties(),
            windowModifier = Modifier.foldDialogPane(dismiss),
        ) {
            DialogButtons {
                DialogButton(text = stringResource(Res.string.action_cancel), onClick = dismiss)
                DialogButton(
                    text = stringResource(Res.string.settings_trakt_disconnect),
                    style = DialogButtonStyle.Destructive,
                    onClick = {
                        confirmDisconnect = null
                        apply()
                    },
                )
            }
        }
    }
}
