package com.nuvio.app.features.friends

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.network.ServerConfigurationRepository
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.party.PartyAvatar
import com.nuvio.app.features.party.PartyPresenceState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.friends_activity_finished
import nuvio.composeapp.generated.resources.friends_activity_none
import nuvio.composeapp.generated.resources.friends_activity_now
import nuvio.composeapp.generated.resources.friends_activity_watched
import nuvio.composeapp.generated.resources.friends_ago_days
import nuvio.composeapp.generated.resources.friends_ago_hours
import nuvio.composeapp.generated.resources.friends_ago_minutes
import nuvio.composeapp.generated.resources.friends_ago_now
import nuvio.composeapp.generated.resources.friends_episode
import nuvio.composeapp.generated.resources.friends_error_already
import nuvio.composeapp.generated.resources.friends_error_full
import nuvio.composeapp.generated.resources.friends_error_invalid
import nuvio.composeapp.generated.resources.friends_error_network
import nuvio.composeapp.generated.resources.friends_error_not_found
import nuvio.composeapp.generated.resources.friends_error_own_code
import nuvio.composeapp.generated.resources.friends_error_rate_limited
import nuvio.composeapp.generated.resources.friends_error_unknown
import nuvio.composeapp.generated.resources.friends_not_sharing
import nuvio.composeapp.generated.resources.friends_reason_more
import nuvio.composeapp.generated.resources.friends_reason_one
import nuvio.composeapp.generated.resources.friends_reason_two
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

internal val FriendsProblem.messageRes: StringResource
    get() = when (this) {
        FriendsProblem.Network -> Res.string.friends_error_network
        FriendsProblem.NotFound -> Res.string.friends_error_not_found
        FriendsProblem.OwnCode -> Res.string.friends_error_own_code
        FriendsProblem.AlreadyFriends -> Res.string.friends_error_already
        FriendsProblem.Full -> Res.string.friends_error_full
        FriendsProblem.RateLimited -> Res.string.friends_error_rate_limited
        FriendsProblem.Unknown -> Res.string.friends_error_unknown
        FriendsProblem.Invalid -> Res.string.friends_error_invalid
    }

/** Runs one friends action at a time and says in a toast why it failed. */
internal class FriendsRunner(private val scope: CoroutineScope) {
    var busy by mutableStateOf(false)
        private set

    fun run(messages: (FriendsProblem) -> StringResource = { it.messageRes }, onDone: suspend () -> Unit = {}, action: suspend () -> FriendsProblem?) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                when (val problem = action()) {
                    null -> onDone()
                    else -> NuvioToastController.show(getString(messages(problem)))
                }
            } finally {
                busy = false
            }
        }
    }
}

@Composable
internal fun rememberFriendsRunner(): FriendsRunner {
    val scope = rememberCoroutineScope()
    return remember(scope) { FriendsRunner(scope) }
}

@Composable
internal fun FriendAvatar(friend: Friend, size: Dp = 44.dp, ringColor: Color = MaterialTheme.nuvio.colors.background) {
    // Only the shared Nuvio storage: any other address would tell its owner who looks at it.
    val storage = "${ServerConfigurationRepository.active.value.backendUrl}/storage/v1/object/"
    PartyAvatar(
        name = friend.name,
        imageUrl = friend.avatarUrl?.takeIf { it.startsWith(storage) },
        color = friend.avatarColor,
        size = size,
        presence = PartyPresenceState.Watching.takeIf { friend.isOnline },
        ringColor = ringColor,
    )
}

/** A person with a line about them, and what can be done on the right. */
@Composable
internal fun FriendRow(
    friend: Friend,
    detail: String?,
    modifier: Modifier = Modifier,
    detailColor: Color = MaterialTheme.nuvio.colors.textMuted,
    onClick: (() -> Unit)? = null,
    /** Lines up with rows that have no card around them. */
    flush: Boolean = false,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val tokens = MaterialTheme.nuvio
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = if (flush) 0.dp else 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FriendAvatar(friend)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = friend.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = tokens.colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (detail != null) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = detailColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailing()
    }
}

@Composable
internal fun titleLine(title: String, season: Int?, episode: Int?): String =
    if (season != null && episode != null) stringResource(Res.string.friends_episode, title, season, episode) else title

@Composable
internal fun FriendMedia.agoLine(): String = when {
    ago < 60 -> stringResource(Res.string.friends_ago_now)
    ago < 60 * 60 -> stringResource(Res.string.friends_ago_minutes, (ago / 60).toInt())
    ago < 24 * 60 * 60 -> stringResource(Res.string.friends_ago_hours, (ago / (60 * 60)).toInt())
    else -> stringResource(Res.string.friends_ago_days, (ago / (24 * 60 * 60)).toInt())
}

@Composable
internal fun Friend.activityLine(): String {
    val latest = activity.minByOrNull { it.ago }
        ?: return stringResource(if (sharing) Res.string.friends_activity_none else Res.string.friends_not_sharing)
    val title = titleLine(latest.title, latest.season, latest.episode)
    return when {
        latest.isPlaying -> stringResource(Res.string.friends_activity_now, title)
        latest.finished -> stringResource(Res.string.friends_activity_finished, title, latest.agoLine())
        else -> stringResource(Res.string.friends_activity_watched, title, latest.agoLine())
    }
}

@Composable
internal fun FriendPick.reasonLine(): String = when (friends.size) {
    1 -> stringResource(Res.string.friends_reason_one, friends[0].name)
    2 -> stringResource(Res.string.friends_reason_two, friends[0].name, friends[1].name)
    else -> stringResource(Res.string.friends_reason_more, friends[0].name, friends.size - 1)
}
