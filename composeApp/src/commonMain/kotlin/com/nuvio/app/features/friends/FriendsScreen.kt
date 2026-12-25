package com.nuvio.app.features.friends

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.PersonRemove
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.NuvioIconActionButton
import com.nuvio.app.core.ui.NuvioInputField
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.NuvioPosterCard
import com.nuvio.app.core.ui.NuvioScreenHeader
import com.nuvio.app.core.ui.NuvioShelfSection
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.nuvioPlatformExtraTopPadding
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.features.party.ConfirmDialog
import com.nuvio.app.features.settings.SettingsGroup
import com.nuvio.app.features.settings.SettingsGroupDivider
import com.nuvio.app.features.settings.SettingsNavigationRow
import com.nuvio.app.features.settings.SettingsSection
import com.nuvio.app.features.settings.SettingsSwitchRow
import com.nuvio.app.features.watched.WatchedRepository
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import com.nuvio.app.foldable.FoldWidthClass
import com.nuvio.app.foldable.HingeSplit
import com.nuvio.app.foldable.glass.foldScreenBackground
import com.nuvio.app.foldable.hasVerticalHinge
import com.nuvio.app.foldable.of
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun FriendsScreen(
    initialCode: String,
    onBack: () -> Unit,
    onOpen: (type: String, id: String, title: String, poster: String?) -> Unit,
    onJoinParty: (code: String) -> Unit,
) {
    val state by FriendsRepository.state.collectAsStateWithLifecycle()
    val watched by WatchedRepository.uiState.collectAsStateWithLifecycle()
    val progress by WatchProgressRepository.uiState.collectAsStateWithLifecycle()
    val seen = remember(watched.items, progress.entries) {
        watched.items.mapTo(HashSet()) { it.id }.apply { progress.entries.mapTo(this) { it.parentMetaId } }
    }
    DisposableEffect(Unit) {
        FriendsRepository.pageOpen.value = true
        onDispose { FriendsRepository.pageOpen.value = false }
    }
    FriendsContent(state, seen, initialCode, onBack, onOpen, onJoinParty)
}

@Composable
internal fun FriendsContent(
    state: FriendsUiState,
    seen: Set<String>,
    initialCode: String,
    onBack: () -> Unit,
    onOpen: (type: String, id: String, title: String, poster: String?) -> Unit,
    onJoinParty: (code: String) -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val runner = rememberFriendsRunner()
    val snapshot = state.snapshot
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val open = { media: FriendMedia -> onOpen(media.type, media.id, media.title, posterOf(media.id, media.poster)) }
    var selected by remember { mutableStateOf<String?>(null) }
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .foldScreenBackground(tokens.colors.background)
            .imePadding()
            .padding(top = tokens.spacing.screenTop + statusBarTop + nuvioPlatformExtraTopPadding)
            .padding(horizontal = tokens.spacing.screenHorizontal),
    ) {
        val wide = snapshot != null && (hasVerticalHinge() || FoldWidthClass.of(maxWidth) != FoldWidthClass.Compact)
        val paneWidth = maxWidth / 2
        Column(Modifier.fillMaxSize()) {
            NuvioScreenHeader(title = stringResource(Res.string.friends_title), onBack = onBack, includeStatusBarPadding = false)
            when {
                snapshot == null -> Pane(Modifier.widthIn(max = 520.dp).align(Alignment.CenterHorizontally)) {
                    if (state.joined) Waiting(state.problem) else Intro(runner)
                    DiscordSettings()
                }
                wide -> HingeSplit(
                    modifier = Modifier.weight(1f),
                    fallbackStartWidth = paneWidth,
                    start = {
                        Pane(Modifier.padding(end = PaneGap)) {
                            Requests(snapshot, runner)
                            FriendsList(snapshot, state.problem) { selected = it.id }
                            AddFriend(snapshot.me, initialCode, runner)
                            Privacy(snapshot, runner)
                            DiscordSettings()
                        }
                    },
                    end = {
                        Pane(Modifier.padding(start = PaneGap)) {
                            Invites(snapshot, runner, onJoinParty)
                            Picks(snapshot, seen, wrap = true, open)
                        }
                    },
                )
                else -> Pane(Modifier.weight(1f)) {
                    Invites(snapshot, runner, onJoinParty)
                    Requests(snapshot, runner)
                    FriendsList(snapshot, state.problem) { selected = it.id }
                    Picks(snapshot, seen, wrap = false, open)
                    AddFriend(snapshot.me, initialCode, runner)
                    Privacy(snapshot, runner)
                    DiscordSettings()
                }
            }
        }
    }
    snapshot?.friends?.firstOrNull { it.id == selected }?.let { friend ->
        FriendSheet(friend, runner, onDismiss = { selected = null }) { media ->
            selected = null
            open(media)
        }
    }
}

@Composable
private fun Pane(modifier: Modifier = Modifier, content: @Composable () -> Unit) = Column(
    modifier = modifier
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(top = 12.dp, bottom = nuvioSafeBottomPadding(MaterialTheme.nuvio.spacing.screenBottom)),
    verticalArrangement = Arrangement.spacedBy(24.dp),
) { content() }

@Composable
private fun Note(text: String, modifier: Modifier = Modifier) = Text(
    text = text,
    modifier = modifier.fillMaxWidth(),
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.nuvio.colors.textSecondary,
)

@Composable
private fun Waiting(problem: FriendsProblem?) =
    Note(stringResource(problem?.messageRes ?: Res.string.friends_loading), Modifier.padding(vertical = 24.dp))

@Composable
private fun Intro(runner: FriendsRunner) {
    val tokens = MaterialTheme.nuvio
    var sharing by rememberSaveable { mutableStateOf(false) }
    var enteringKey by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = stringResource(Res.string.friends_intro_title),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold,
            color = tokens.colors.textPrimary,
        )
        Note(stringResource(Res.string.friends_intro_message))
    }
    SettingsGroup(isTablet = false) {
        SettingsSwitchRow(
            title = stringResource(Res.string.friends_share_title),
            description = stringResource(Res.string.friends_share_description),
            checked = sharing,
            isTablet = false,
            onCheckedChange = { sharing = it },
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        DialogButton(
            text = stringResource(Res.string.friends_start),
            onClick = { runner.run { FriendsRepository.join(sharing) } },
            style = DialogButtonStyle.Primary,
            loading = runner.busy,
            modifier = Modifier.fillMaxWidth().height(52.dp),
        )
        DialogButton(
            text = stringResource(Res.string.friends_have_key),
            onClick = { enteringKey = true },
            enabled = !runner.busy,
            modifier = Modifier.fillMaxWidth().height(52.dp),
        )
    }
    if (enteringKey) {
        var key by remember { mutableStateOf("") }
        DialogSurface(
            onDismissRequest = { enteringKey = false },
            title = stringResource(Res.string.friends_key_enter_title),
            message = stringResource(Res.string.friends_key_enter_message),
        ) {
            NuvioInputField(value = key, onValueChange = { key = it }, placeholder = stringResource(Res.string.friends_key_placeholder))
            DialogButtons {
                DialogButton(text = stringResource(Res.string.action_cancel), onClick = { enteringKey = false })
                DialogButton(
                    text = stringResource(Res.string.friends_start),
                    onClick = {
                        runner.run(
                            messages = { if (it == FriendsProblem.Network || it == FriendsProblem.RateLimited) it.messageRes else Res.string.friends_key_wrong },
                            onDone = { enteringKey = false },
                        ) { FriendsRepository.join(sharing = false, key = key) }
                    },
                    style = DialogButtonStyle.Primary,
                    enabled = key.isNotBlank(),
                    loading = runner.busy,
                )
            }
        }
    }
}

@Composable
private fun Invites(snapshot: FriendsSnapshot, runner: FriendsRunner, onJoinParty: (String) -> Unit) {
    if (snapshot.invites.isEmpty()) return
    SettingsSection(title = stringResource(Res.string.friends_invites_title), isTablet = false) {
        SettingsGroup(isTablet = false) {
            snapshot.invites.forEach { invite ->
                Column(Modifier.padding(bottom = 12.dp)) {
                    FriendRow(
                        friend = invite.from,
                        detail = "${stringResource(Res.string.friends_invite_from, invite.from.name)}\n${titleLine(invite.title, invite.season, invite.episode)}",
                    )
                    AnswerButtons(
                        yes = stringResource(Res.string.friends_invite_join),
                        no = stringResource(Res.string.friends_invite_decline),
                        enabled = !runner.busy,
                        onYes = { runner.run(onDone = { onJoinParty(invite.partyCode) }) { FriendsRepository.answerInvite(invite.id, true) } },
                        onNo = { runner.run { FriendsRepository.answerInvite(invite.id, false) } },
                    )
                }
            }
        }
    }
}

@Composable
private fun AnswerButtons(yes: String, no: String, enabled: Boolean, onYes: () -> Unit, onNo: () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    horizontalArrangement = Arrangement.spacedBy(10.dp),
) {
    DialogButton(text = no, onClick = onNo, enabled = enabled, modifier = Modifier.weight(1f))
    DialogButton(text = yes, onClick = onYes, enabled = enabled, style = DialogButtonStyle.Primary, modifier = Modifier.weight(1f))
}

@Composable
private fun Requests(snapshot: FriendsSnapshot, runner: FriendsRunner) {
    if (snapshot.received.isEmpty() && snapshot.sent.isEmpty()) return
    SettingsSection(title = stringResource(Res.string.friends_requests_title), isTablet = false) {
        SettingsGroup(isTablet = false) {
            snapshot.received.forEach { person ->
                Column(Modifier.padding(bottom = 12.dp)) {
                    FriendRow(friend = person, detail = stringResource(Res.string.friends_request_received))
                    AnswerButtons(
                        yes = stringResource(Res.string.friends_accept),
                        no = stringResource(Res.string.friends_decline),
                        enabled = !runner.busy,
                        onYes = { runner.run { FriendsRepository.answer(person.id, true) } },
                        onNo = { runner.run { FriendsRepository.answer(person.id, false) } },
                    )
                }
            }
            snapshot.sent.forEach { person ->
                FriendRow(friend = person, detail = stringResource(Res.string.friends_request_sent)) {
                    NuvioIconActionButton(
                        icon = Icons.Rounded.Close,
                        contentDescription = stringResource(Res.string.action_cancel),
                        tint = MaterialTheme.nuvio.colors.textMuted,
                        onClick = { runner.run { FriendsRepository.remove(person.id) } },
                    )
                }
            }
        }
    }
}

@Composable
private fun FriendsList(snapshot: FriendsSnapshot, problem: FriendsProblem?, onSelect: (Friend) -> Unit) {
    val tokens = MaterialTheme.nuvio
    SettingsSection(title = stringResource(Res.string.friends_title), isTablet = false) {
        if (problem == FriendsProblem.Network) Note(stringResource(problem.messageRes), Modifier.padding(horizontal = 16.dp).padding(bottom = 10.dp))
        SettingsGroup(isTablet = false) {
            if (snapshot.friends.isEmpty()) Note(stringResource(Res.string.friends_empty), Modifier.padding(16.dp))
            // Whoever is watching now stands first, then whoever watched last.
            snapshot.friends.sortedWith(compareBy({ friend -> friend.activity.minOfOrNull { it.ago } ?: Long.MAX_VALUE }, { it.name })).forEach { friend ->
                val playing = friend.activity.any { it.isPlaying }
                FriendRow(
                    friend = friend,
                    detail = friend.activityLine(),
                    detailColor = if (playing) tokens.colors.accent else tokens.colors.textMuted,
                    onClick = { onSelect(friend) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Picks(snapshot: FriendsSnapshot, seen: Set<String>, wrap: Boolean, onOpen: (FriendMedia) -> Unit) {
    val picks = remember(snapshot.friends, seen) { pickFromFriends(snapshot.friends, seen) }
    when {
        picks.isEmpty() || wrap -> SettingsSection(title = stringResource(Res.string.friends_picks_title), isTablet = false) {
            if (picks.isEmpty()) {
                Note(stringResource(Res.string.friends_picks_empty), Modifier.padding(horizontal = 16.dp))
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    picks.forEach { PickCard(it, onOpen) }
                }
            }
        }
        else -> NuvioShelfSection(title = stringResource(Res.string.friends_picks_title), entries = picks, key = { it.media.key }) {
            PickCard(it, onOpen)
        }
    }
}

@Composable
private fun PickCard(pick: FriendPick, onOpen: (FriendMedia) -> Unit) = NuvioPosterCard(
    title = pick.media.title,
    imageUrl = posterOf(pick.media.id, pick.media.poster),
    detailLine = pick.reasonLine(),
    onClick = { onOpen(pick.media) },
)

@Composable
private fun AddFriend(me: FriendsMe, initialCode: String, runner: FriendsRunner) {
    val tokens = MaterialTheme.nuvio
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var code by rememberSaveable { mutableStateOf(formatFriendCode(normalizeFriendCode(initialCode))) }
    val invite = stringResource(Res.string.friends_code_message, formatFriendCode(me.code), friendLink(me.code))
    SettingsSection(title = stringResource(Res.string.friends_add_title), isTablet = false) {
        SettingsGroup(isTablet = false) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    NuvioInputField(
                        value = code,
                        // A pasted invite holds the code after the #.
                        onValueChange = { code = formatTyped(it) },
                        placeholder = stringResource(Res.string.friends_add_placeholder),
                        modifier = Modifier.weight(1f),
                    )
                    DialogButton(
                        text = stringResource(Res.string.friends_add_action),
                        onClick = {
                            runner.run(onDone = {
                                code = ""
                                NuvioToastController.show(getString(Res.string.friends_add_done))
                            }) { FriendsRepository.request(code) }
                        },
                        enabled = normalizeFriendCode(code).length == FriendCodeLength,
                        loading = runner.busy,
                        style = DialogButtonStyle.Primary,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = stringResource(Res.string.friends_code_label),
                            style = MaterialTheme.typography.labelLarge,
                            color = tokens.colors.textMuted,
                        )
                        Text(
                            text = formatFriendCode(me.code),
                            style = MaterialTheme.typography.headlineSmall.copy(letterSpacing = 2.sp),
                            fontWeight = FontWeight.SemiBold,
                            color = tokens.colors.textPrimary,
                            maxLines = 1,
                        )
                    }
                    NuvioIconActionButton(
                        icon = Icons.Rounded.ContentCopy,
                        contentDescription = stringResource(Res.string.friends_code_copy),
                        tint = tokens.colors.textPrimary,
                        onClick = {
                            clipboard.setText(AnnotatedString(invite))
                            scope.launch { NuvioToastController.show(getString(Res.string.friends_code_copied)) }
                        },
                    )
                }
            }
        }
    }
}

/** What the code field shows for [input], which may be a whole pasted invite. */
internal fun formatTyped(input: String): String = formatFriendCode(normalizeFriendCode(input.substringAfterLast('#')))

private enum class PrivacyDialog { StopSharing, Key, Leave, Shared }

@Composable
private fun Privacy(snapshot: FriendsSnapshot, runner: FriendsRunner) {
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var dialog by remember { mutableStateOf<PrivacyDialog?>(null) }
    SettingsSection(title = stringResource(Res.string.friends_privacy_title), isTablet = false) {
        SettingsGroup(isTablet = false) {
            SettingsSwitchRow(
                title = stringResource(Res.string.friends_share_title),
                description = stringResource(Res.string.friends_share_description),
                checked = snapshot.me.sharing,
                enabled = !runner.busy,
                isTablet = false,
                onCheckedChange = { if (it) runner.run { FriendsRepository.setSharing(true) } else dialog = PrivacyDialog.StopSharing },
            )
            if (snapshot.me.sharing) {
                SettingsGroupDivider(isTablet = false)
                SettingsNavigationRow(
                    title = stringResource(Res.string.friends_shared_title),
                    description = null,
                    icon = Icons.Rounded.Visibility,
                    isTablet = false,
                    onClick = { dialog = PrivacyDialog.Shared },
                )
            }
            SettingsGroupDivider(isTablet = false)
            SettingsNavigationRow(
                title = stringResource(Res.string.friends_code_new),
                description = stringResource(Res.string.friends_code_new_description),
                icon = Icons.Rounded.Refresh,
                isTablet = false,
                onClick = {
                    runner.run(onDone = { NuvioToastController.show(getString(Res.string.friends_code_new_done)) }) { FriendsRepository.newCode() }
                },
            )
            SettingsGroupDivider(isTablet = false)
            SettingsNavigationRow(
                title = stringResource(Res.string.friends_key_copy),
                description = stringResource(Res.string.friends_key_copy_description),
                icon = Icons.Rounded.Key,
                isTablet = false,
                onClick = { dialog = PrivacyDialog.Key },
            )
            SettingsGroupDivider(isTablet = false)
            SettingsNavigationRow(
                title = stringResource(Res.string.friends_leave),
                description = stringResource(Res.string.friends_leave_description),
                icon = Icons.Rounded.DeleteOutline,
                isTablet = false,
                onClick = { dialog = PrivacyDialog.Leave },
            )
        }
    }
    if (snapshot.blocked.isNotEmpty()) {
        SettingsSection(title = stringResource(Res.string.friends_blocked_title), isTablet = false) {
            SettingsGroup(isTablet = false) {
                snapshot.blocked.forEach { person ->
                    FriendRow(friend = person, detail = null) {
                        DialogButton(
                            text = stringResource(Res.string.friends_unblock),
                            onClick = { runner.run { FriendsRepository.block(person.id, false) } },
                            enabled = !runner.busy,
                        )
                    }
                }
            }
        }
    }
    val close = { dialog = null }
    when (dialog) {
        null -> Unit
        PrivacyDialog.Shared -> SharedDialog(close)
        PrivacyDialog.StopSharing -> ConfirmDialog(
            title = stringResource(Res.string.friends_share_off_title),
            message = stringResource(Res.string.friends_share_off_message),
            confirmLabel = stringResource(Res.string.friends_share_off_confirm),
            onConfirm = {
                close()
                runner.run { FriendsRepository.setSharing(false) }
            },
            onDismiss = close,
        )
        PrivacyDialog.Key -> ConfirmDialog(
            title = stringResource(Res.string.friends_key_copy),
            message = stringResource(Res.string.friends_key_warning),
            confirmLabel = stringResource(Res.string.friends_key_copy),
            confirmStyle = DialogButtonStyle.Primary,
            onConfirm = {
                close()
                FriendsRepository.key?.let {
                    clipboard.setText(AnnotatedString(it))
                    scope.launch { NuvioToastController.show(getString(Res.string.friends_key_copied)) }
                }
            },
            onDismiss = close,
        )
        PrivacyDialog.Leave -> ConfirmDialog(
            title = stringResource(Res.string.friends_leave_title),
            message = stringResource(Res.string.friends_leave_message),
            confirmLabel = stringResource(Res.string.friends_leave_confirm),
            onConfirm = {
                close()
                runner.run { FriendsRepository.leave() }
            },
            onDismiss = close,
        )
    }
}

/** What this profile shares now, read from the server so it is exactly what friends get. */
@Composable
private fun SharedDialog(onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(true) }
    var shared by remember { mutableStateOf<List<FriendMedia>?>(null) }
    LaunchedEffect(Unit) {
        shared = FriendsRepository.shared()
        loading = false
    }
    DialogSurface(onDismissRequest = onDismiss, title = stringResource(Res.string.friends_shared_title)) {
        val titles = shared
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            when {
                loading -> Note(stringResource(Res.string.friends_loading))
                titles == null -> Note(stringResource(Res.string.friends_shared_failed))
                titles.isEmpty() -> Note(stringResource(Res.string.friends_shared_empty))
                else -> titles.forEach { media ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = titleLine(media.title, media.season, media.episode),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.nuvio.colors.textPrimary,
                            )
                            Text(
                                text = media.agoLine(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.nuvio.colors.textMuted,
                            )
                        }
                        NuvioIconActionButton(
                            icon = Icons.Rounded.Close,
                            contentDescription = stringResource(Res.string.friends_shared_remove, media.title),
                            tint = MaterialTheme.nuvio.colors.textMuted,
                            onClick = {
                                scope.launch {
                                    if (FriendsRepository.unshare(media)) {
                                        shared = shared?.filterNot { it.key == media.key }
                                    } else {
                                        NuvioToastController.show(getString(Res.string.friends_error_network))
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
        DialogButtons { DialogButton(text = stringResource(Res.string.action_close), onClick = onDismiss) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FriendSheet(friend: Friend, runner: FriendsRunner, onDismiss: () -> Unit, onOpen: (FriendMedia) -> Unit) {
    var confirmRemove by remember { mutableStateOf(false) }
    var confirmBlock by remember { mutableStateOf(false) }
    NuvioModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(bottom = nuvioSafeBottomPadding(16.dp)),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FriendRow(friend = friend, detail = friend.activityLine())
            if (friend.activity.isNotEmpty()) {
                NuvioShelfSection(
                    title = "",
                    entries = friend.activity,
                    key = { it.key },
                    rowContentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
                ) { media ->
                    NuvioPosterCard(
                        title = media.title,
                        imageUrl = posterOf(media.id, media.poster),
                        detailLine = media.agoLine(),
                        onClick = { onOpen(media) },
                    )
                }
            }
            SettingsNavigationRow(
                title = stringResource(Res.string.friends_remove),
                description = null,
                icon = Icons.Rounded.PersonRemove,
                isTablet = false,
                onClick = { confirmRemove = true },
            )
            SettingsNavigationRow(
                title = stringResource(Res.string.friends_block),
                description = null,
                icon = Icons.Rounded.Block,
                isTablet = false,
                onClick = { confirmBlock = true },
            )
        }
    }
    if (confirmRemove) {
        ConfirmDialog(
            title = stringResource(Res.string.friends_remove_title, friend.name),
            message = stringResource(Res.string.friends_remove_message),
            confirmLabel = stringResource(Res.string.action_remove),
            onConfirm = {
                confirmRemove = false
                runner.run { FriendsRepository.remove(friend.id) }
            },
            onDismiss = { confirmRemove = false },
        )
    }
    if (confirmBlock) {
        ConfirmDialog(
            title = stringResource(Res.string.friends_block_title, friend.name),
            message = stringResource(Res.string.friends_block_message),
            confirmLabel = stringResource(Res.string.friends_block),
            onConfirm = {
                confirmBlock = false
                runner.run { FriendsRepository.block(friend.id, true) }
            },
            onDismiss = { confirmBlock = false },
        )
    }
}

private val PaneGap = 14.dp
