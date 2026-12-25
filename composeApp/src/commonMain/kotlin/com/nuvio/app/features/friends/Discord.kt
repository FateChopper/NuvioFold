package com.nuvio.app.features.friends

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.network.createApiHttpClient
import com.nuvio.app.core.storage.ProfileScopedKey
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.NuvioInputField
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.party.ActiveParty
import com.nuvio.app.features.party.formatPartyCode
import com.nuvio.app.features.party.partyInviteLink
import com.nuvio.app.features.settings.SettingsGroup
import com.nuvio.app.features.settings.SettingsNavigationRow
import com.nuvio.app.features.settings.SettingsSection
import com.nuvio.app.foldable.FoldProfileStorage
import io.ktor.client.HttpClient
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_cancel
import nuvio.composeapp.generated.resources.discord_connect
import nuvio.composeapp.generated.resources.discord_connect_description
import nuvio.composeapp.generated.resources.discord_connected
import nuvio.composeapp.generated.resources.discord_connected_description
import nuvio.composeapp.generated.resources.discord_disconnect
import nuvio.composeapp.generated.resources.discord_failed
import nuvio.composeapp.generated.resources.discord_gone
import nuvio.composeapp.generated.resources.discord_help
import nuvio.composeapp.generated.resources.discord_message
import nuvio.composeapp.generated.resources.discord_message_code
import nuvio.composeapp.generated.resources.discord_placeholder
import nuvio.composeapp.generated.resources.discord_save
import nuvio.composeapp.generated.resources.discord_send
import nuvio.composeapp.generated.resources.discord_sent
import nuvio.composeapp.generated.resources.discord_title
import nuvio.composeapp.generated.resources.discord_wrong_link
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

internal enum class DiscordResult { Sent, Gone, Failed }

/**
 * Posts watch party invites to a Discord channel through a webhook its owner made. The link lets anyone post there, so
 * it stays on this device, is never logged, and is wiped at sign-out.
 */
internal object DiscordRepository {
    private const val BaseKey = "fold_discord_webhook"
    private val Link = Regex("^https://(?:(?:ptb|canary)\\.)?discord(?:app)?\\.com/api/(?:v[0-9]{1,2}/)?webhooks/([0-9]{15,22})/([A-Za-z0-9_-]{30,100})/?$")

    internal var client: () -> HttpClient = ::createApiHttpClient
    private var profileId: Int? = null
    private val mutableConnected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = mutableConnected.asStateFlow()

    fun activate(profile: Int) {
        profileId = profile
        mutableConnected.value = stored() != null
    }

    /** Returns false when [link] isn't a Discord webhook. */
    fun connect(link: String): Boolean {
        val profile = profileId ?: return false
        val (id, token) = Link.matchEntire(link.trim())?.destructured ?: return false
        // Rebuilt from its parts, so the invite can only ever go to Discord itself.
        FoldProfileStorage.save(ProfileScopedKey.of(BaseKey, profile), "https://discord.com/api/webhooks/$id/$token")
        mutableConnected.value = true
        return true
    }

    fun disconnect() {
        profileId?.let(::forgetProfile)
    }

    fun forgetProfile(profile: Int) {
        FoldProfileStorage.save(ProfileScopedKey.of(BaseKey, profile), null)
        if (profile == profileId) mutableConnected.value = false
    }

    fun clearLocalState() {
        profileId = null
        mutableConnected.value = false
    }

    suspend fun send(message: String, title: String, detail: String, link: String, poster: String?): DiscordResult {
        val webhook = stored() ?: return DiscordResult.Gone
        val body = buildJsonObject {
            put("username", "NUVIO MAX")
            put("content", message)
            // Titles come from catalogues, so nothing in them may ping a server.
            putJsonObject("allowed_mentions") { putJsonArray("parse") {} }
            putJsonArray("embeds") {
                addJsonObject {
                    put("title", title.take(256))
                    put("description", detail)
                    put("url", link)
                    if (poster != null) putJsonObject("thumbnail") { put("url", poster) }
                }
            }
        }
        val http = client()
        return try {
            val status = http.preparePost(webhook) {
                contentType(ContentType.Application.Json)
                setBody(body.toString())
            }.execute { it.status }
            when {
                status.isSuccess() -> DiscordResult.Sent
                status.value == 401 || status.value == 404 -> DiscordResult.Gone
                else -> DiscordResult.Failed
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            DiscordResult.Failed
        } finally {
            http.close()
        }
    }

    private fun stored(): String? = profileId?.let { FoldProfileStorage.load(ProfileScopedKey.of(BaseKey, it)) }?.takeIf(Link::matches)
}

@Composable
internal fun DiscordSettings() {
    val connected by DiscordRepository.connected.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf(false) }
    SettingsSection(title = stringResource(Res.string.discord_title), isTablet = false) {
        SettingsGroup(isTablet = false) {
            SettingsNavigationRow(
                title = stringResource(if (connected) Res.string.discord_connected else Res.string.discord_connect),
                description = stringResource(if (connected) Res.string.discord_connected_description else Res.string.discord_connect_description),
                icon = Icons.Rounded.Forum,
                isTablet = false,
                onClick = { editing = true },
            )
        }
    }
    if (!editing) return
    var link by remember { mutableStateOf("") }
    DialogSurface(
        onDismissRequest = { editing = false },
        title = stringResource(Res.string.discord_connect),
        message = stringResource(Res.string.discord_help),
    ) {
        NuvioInputField(value = link, onValueChange = { link = it }, placeholder = stringResource(Res.string.discord_placeholder))
        if (connected) {
            DialogButton(
                text = stringResource(Res.string.discord_disconnect),
                onClick = {
                    DiscordRepository.disconnect()
                    editing = false
                },
                style = DialogButtonStyle.Destructive,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        DialogButtons {
            DialogButton(text = stringResource(Res.string.action_cancel), onClick = { editing = false })
            DialogButton(
                text = stringResource(Res.string.discord_save),
                onClick = {
                    if (DiscordRepository.connect(link)) editing = false
                    else scope.launch { NuvioToastController.show(getString(Res.string.discord_wrong_link)) }
                },
                enabled = link.isNotBlank(),
                style = DialogButtonStyle.Primary,
            )
        }
    }
}

/** Sends the invite to [party] to the connected channel, once for each tap and only on a tap. */
@Composable
internal fun PartyDiscordInvite(party: ActiveParty) {
    val connected by DiscordRepository.connected.collectAsStateWithLifecycle()
    if (!connected || party.members.size >= party.maxMembers) return
    val scope = rememberCoroutineScope()
    var sending by remember { mutableStateOf(false) }
    var sent by remember(party.code) { mutableStateOf(false) }
    val message = stringResource(Res.string.discord_message)
    val title = titleLine(party.media.title, party.media.season, party.media.episode)
    val detail = stringResource(Res.string.discord_message_code, formatPartyCode(party.code))
    DialogButton(
        text = stringResource(if (sent) Res.string.discord_sent else Res.string.discord_send),
        onClick = {
            sending = true
            scope.launch {
                val poster = posterOf(party.media.metaId, party.media.poster)
                when (DiscordRepository.send(message, title, detail, partyInviteLink(party.code), poster)) {
                    DiscordResult.Sent -> sent = true
                    DiscordResult.Gone -> NuvioToastController.show(getString(Res.string.discord_gone))
                    DiscordResult.Failed -> NuvioToastController.show(getString(Res.string.discord_failed))
                }
                sending = false
            }
        },
        enabled = !sent && !sending,
        loading = sending,
        modifier = Modifier.fillMaxWidth(),
    )
}
