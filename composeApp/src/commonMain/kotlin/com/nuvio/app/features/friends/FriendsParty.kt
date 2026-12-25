package com.nuvio.app.features.friends

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.NuvioFloatingPrompt
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.party.ActiveParty
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.friends_error_unavailable
import nuvio.composeapp.generated.resources.friends_invite_from
import nuvio.composeapp.generated.resources.friends_invite_join
import nuvio.composeapp.generated.resources.friends_online
import nuvio.composeapp.generated.resources.friends_party_invite
import nuvio.composeapp.generated.resources.friends_party_invited
import nuvio.composeapp.generated.resources.friends_party_suggested
import nuvio.composeapp.generated.resources.friends_party_together
import nuvio.composeapp.generated.resources.friends_party_watching_this
import org.jetbrains.compose.resources.stringResource

/** Friends worth inviting to [party], under its open seats. */
@Composable
internal fun PartyFriendSuggestions(party: ActiveParty) {
    val state by FriendsRepository.state.collectAsStateWithLifecycle()
    PartyFriendSuggestions(party, state)
}

@Composable
internal fun PartyFriendSuggestions(party: ActiveParty, state: FriendsUiState) {
    if (party.members.size >= party.maxMembers || party.media.toFriendMedia() == null) return
    val invited = state.invited[party.code].orEmpty()
    val names = party.members.mapTo(HashSet()) { it.displayName }
    val suggestions = remember(state.snapshot?.friends, party.media.metaId, invited, names) {
        suggestForParty(state.snapshot?.friends.orEmpty(), party.media.metaId)
            // Seats carry no friend id, so whoever was invited and now sits here is known by name.
            .filterNot { it.friend.id in invited && it.friend.name in names }
            .take(MaxSuggestions)
    }
    if (suggestions.isEmpty()) return
    val tokens = MaterialTheme.nuvio
    val runner = rememberFriendsRunner()
    Column {
        Text(
            text = stringResource(Res.string.friends_party_suggested),
            modifier = Modifier.padding(bottom = 6.dp),
            style = MaterialTheme.typography.labelLarge,
            color = tokens.colors.textMuted,
        )
        suggestions.forEach { (friend, reason) ->
            val sent = friend.id in invited
            FriendRow(
                friend = friend,
                detail = when (reason) {
                    PartyReason.WatchingThis -> stringResource(Res.string.friends_party_watching_this)
                    PartyReason.Online -> stringResource(Res.string.friends_online)
                    PartyReason.WatchedTogether -> stringResource(Res.string.friends_party_together)
                    PartyReason.None -> null
                },
                flush = true,
            ) {
                DialogButton(
                    text = stringResource(if (sent) Res.string.friends_party_invited else Res.string.friends_party_invite),
                    onClick = {
                        runner.run(messages = { if (it == FriendsProblem.NotFound) Res.string.friends_error_unavailable else it.messageRes }) {
                            FriendsRepository.invite(friend.id, party.code, party.media)
                        }
                    },
                    enabled = !sent && !runner.busy,
                    style = if (sent) DialogButtonStyle.Secondary else DialogButtonStyle.Primary,
                )
            }
        }
    }
}

/** Shows a new watch party invite once, over any page but the player's. Later it waits on the friends page. */
@Composable
internal fun FriendsInvitePrompt(enabled: Boolean, onJoin: (partyCode: String) -> Unit, modifier: Modifier = Modifier) {
    val state by FriendsRepository.state.collectAsStateWithLifecycle()
    val runner = rememberFriendsRunner()
    val shown = remember { mutableSetOf<String>() }
    var current by remember { mutableStateOf<FriendInvite?>(null) }
    val invites = state.snapshot?.invites.orEmpty()
    LaunchedEffect(invites, enabled, current == null) {
        // Withdrawn, answered elsewhere, or another profile's.
        if (current != null && invites.none { it.id == current?.id }) current = null
        if (enabled && current == null) current = invites.firstOrNull { shown.add(it.id) }
    }
    val invite = current
    NuvioFloatingPrompt(
        visible = enabled && invite != null,
        imageUrl = invite?.let { posterOf(it.mediaId, it.poster) },
        title = invite?.let { titleLine(it.title, it.season, it.episode) }.orEmpty(),
        subtitle = invite?.let { stringResource(Res.string.friends_invite_from, it.from.name) }.orEmpty(),
        progressFraction = 0f,
        actionLabel = stringResource(Res.string.friends_invite_join),
        onAction = {
            invite?.let {
                current = null
                runner.run(onDone = { onJoin(it.partyCode) }) { FriendsRepository.answerInvite(it.id, true) }
            }
        },
        onDismiss = { current = null },
        modifier = modifier,
    )
}

private const val MaxSuggestions = 4
