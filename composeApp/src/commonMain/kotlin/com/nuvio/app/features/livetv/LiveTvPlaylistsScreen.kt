package com.nuvio.app.features.livetv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.NuvioInputField
import com.nuvio.app.core.ui.NuvioScreen
import com.nuvio.app.core.ui.NuvioScreenHeader
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.ui.ScreenActivityEffect
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.settings.SettingsGroup
import com.nuvio.app.features.settings.SettingsGroupDivider
import com.nuvio.app.features.settings.SettingsNavigationRow
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_cancel
import nuvio.composeapp.generated.resources.live_tv_add
import nuvio.composeapp.generated.resources.live_tv_add_file
import nuvio.composeapp.generated.resources.live_tv_add_link
import nuvio.composeapp.generated.resources.live_tv_channel_count
import nuvio.composeapp.generated.resources.live_tv_field_guide
import nuvio.composeapp.generated.resources.live_tv_field_link
import nuvio.composeapp.generated.resources.live_tv_field_name
import nuvio.composeapp.generated.resources.live_tv_intro
import nuvio.composeapp.generated.resources.live_tv_playlists
import nuvio.composeapp.generated.resources.live_tv_problem_file_missing
import nuvio.composeapp.generated.resources.live_tv_problem_no_connection
import nuvio.composeapp.generated.resources.live_tv_problem_not_a_playlist
import nuvio.composeapp.generated.resources.live_tv_problem_refused
import nuvio.composeapp.generated.resources.live_tv_problem_too_large
import nuvio.composeapp.generated.resources.live_tv_remove
import nuvio.composeapp.generated.resources.live_tv_save
import nuvio.composeapp.generated.resources.live_tv_title
import nuvio.composeapp.generated.resources.live_tv_update
import nuvio.composeapp.generated.resources.live_tv_updating
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

internal fun LiveTvProblem.message(): StringResource = when (this) {
    LiveTvProblem.NoConnection -> Res.string.live_tv_problem_no_connection
    LiveTvProblem.Refused -> Res.string.live_tv_problem_refused
    LiveTvProblem.TooLarge -> Res.string.live_tv_problem_too_large
    LiveTvProblem.NotAPlaylist -> Res.string.live_tv_problem_not_a_playlist
    LiveTvProblem.FileMissing -> Res.string.live_tv_problem_file_missing
}

/** Adds, changes and removes playlists. [onFirstPlaylist] runs once the tab has something to show. */
@Composable
internal fun LiveTvPlaylistsScreen(onBack: () -> Unit, onFirstPlaylist: () -> Unit) {
    val state by LiveTvRepository.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var addingLink by remember { mutableStateOf(false) }
    var editedId by remember { mutableStateOf<String?>(null) }
    ScreenActivityEffect(state.profileId) { active -> if (active) LiveTvRepository.open() }

    val openFile = rememberLiveTvFilePicker { id, fileName ->
        val first = state.playlists.isEmpty()
        scope.launch {
            val problem = LiveTvRepository.addFile(id, fileName)
            if (problem != null) NuvioToastController.show(getString(problem.message())) else if (first) onFirstPlaylist()
        }
    }

    NuvioScreen {
        stickyHeader { NuvioScreenHeader(title = stringResource(Res.string.live_tv_title), onBack = onBack) }
        item {
            Text(
                text = stringResource(Res.string.live_tv_intro),
                color = MaterialTheme.nuvio.colors.textSecondary,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
        item {
            SettingsGroup(isTablet = false) {
                SettingsNavigationRow(
                    title = stringResource(Res.string.live_tv_add_link),
                    description = null,
                    icon = Icons.Rounded.Link,
                    isTablet = false,
                    onClick = { addingLink = true },
                )
                if (openFile != null) {
                    SettingsGroupDivider(isTablet = false)
                    SettingsNavigationRow(
                        title = stringResource(Res.string.live_tv_add_file),
                        description = null,
                        icon = Icons.Rounded.FolderOpen,
                        isTablet = false,
                        onClick = openFile,
                    )
                }
            }
        }
        if (state.playlists.isNotEmpty()) {
            item {
                Text(
                    text = stringResource(Res.string.live_tv_playlists),
                    color = MaterialTheme.nuvio.colors.textPrimary,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
            item {
                SettingsGroup(isTablet = false) {
                    state.playlists.forEachIndexed { index, playlist ->
                        if (index > 0) SettingsGroupDivider(isTablet = false)
                        SettingsNavigationRow(
                            title = playlist.name,
                            description = state.statusOf(playlist),
                            icon = Icons.AutoMirrored.Rounded.PlaylistPlay,
                            isTablet = false,
                            onClick = { editedId = playlist.id },
                        )
                    }
                }
            }
        }
    }

    if (addingLink) {
        AddLinkDialog(
            onDismiss = { addingLink = false },
            onAdded = { first ->
                addingLink = false
                if (first) onFirstPlaylist()
            },
        )
    }
    state.playlists.firstOrNull { it.id == editedId }?.let { playlist -> EditDialog(playlist, onDismiss = { editedId = null }) }
}

@Composable
private fun LiveTvUiState.statusOf(playlist: LiveTvPlaylist): String? {
    val count = channelsByPlaylist[playlist.id]?.size
    return when {
        playlist.id in busy -> stringResource(Res.string.live_tv_updating)
        problems[playlist.id] != null -> stringResource(problems.getValue(playlist.id).message())
        count != null -> pluralStringResource(Res.plurals.live_tv_channel_count, count, count)
        else -> null
    }
}

@Composable
private fun AddLinkDialog(onDismiss: () -> Unit, onAdded: (first: Boolean) -> Unit) {
    // Not saved: the link can hold a login, and saved state is written outside the app's own files.
    var link by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var guide by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<LiveTvProblem?>(null) }
    var adding by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    DialogSurface(onDismissRequest = onDismiss, title = stringResource(Res.string.live_tv_add_link)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            NuvioInputField(link, { link = it; problem = null }, stringResource(Res.string.live_tv_field_link))
            NuvioInputField(name, { name = it }, stringResource(Res.string.live_tv_field_name))
            NuvioInputField(guide, { guide = it }, stringResource(Res.string.live_tv_field_guide))
            problem?.let {
                Text(
                    text = stringResource(it.message()),
                    color = MaterialTheme.nuvio.colors.danger,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        DialogButtons {
            DialogButton(text = stringResource(Res.string.action_cancel), onClick = onDismiss)
            DialogButton(
                text = stringResource(Res.string.live_tv_add),
                style = DialogButtonStyle.Primary,
                enabled = link.isNotBlank() && !adding,
                loading = adding,
                onClick = {
                    adding = true
                    scope.launch {
                        val first = LiveTvRepository.state.value.playlists.isEmpty()
                        problem = LiveTvRepository.add(url = link, name = name, guideUrl = guide)
                        adding = false
                        if (problem == null) onAdded(first)
                    }
                },
            )
        }
    }
}

@Composable
private fun EditDialog(playlist: LiveTvPlaylist, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(playlist.name) }
    var guide by remember { mutableStateOf(playlist.guideUrl.orEmpty()) }
    DialogSurface(onDismissRequest = onDismiss, title = playlist.name) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            NuvioInputField(name, { name = it }, stringResource(Res.string.live_tv_field_name))
            NuvioInputField(guide, { guide = it }, stringResource(Res.string.live_tv_field_guide))
        }
        if (playlist.url != null) {
            DialogButtons {
                DialogButton(
                    text = stringResource(Res.string.live_tv_update),
                    onClick = {
                        LiveTvRepository.refresh(playlist.id)
                        onDismiss()
                    },
                )
            }
        }
        DialogButtons {
            DialogButton(
                text = stringResource(Res.string.live_tv_remove),
                style = DialogButtonStyle.Destructive,
                onClick = {
                    LiveTvRepository.remove(playlist.id)
                    onDismiss()
                },
            )
            DialogButton(
                text = stringResource(Res.string.live_tv_save),
                style = DialogButtonStyle.Primary,
                onClick = {
                    LiveTvRepository.edit(playlist.id, name, guide)
                    onDismiss()
                },
            )
        }
    }
}
