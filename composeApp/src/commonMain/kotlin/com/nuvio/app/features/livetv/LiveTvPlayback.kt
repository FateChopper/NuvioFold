package com.nuvio.app.features.livetv

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import com.nuvio.app.features.player.PlayerLaunch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile

/** Lets the player's engine tell a live channel by its link, which is all it is given. */
internal object LiveTvPlayback {
    /** The links of the live players on screen by launch id: while channels change, the old and the new one. */
    @Volatile
    private var streamUrls = emptyMap<Long, String>()

    fun isLive(url: String): Boolean = url in streamUrls.values

    /** While a channel plays, requests stay out of the crash log's trail: their paths often hold the user's login. */
    val isPlaying: Boolean get() = streamUrls.isNotEmpty()

    private val starting = MutableStateFlow(false)

    /** Whether links like the key turned out to be HLS, for links that do not say so. */
    private val learnedHls = MutableStateFlow<Map<String, Boolean>>(emptyMap())

    /** The channel shows its picture, or failed to. */
    fun started() {
        starting.value = false
    }

    /** Playlists and guides wait here, so they leave the connection and the processor to a channel that is starting. */
    suspend fun awaitStarted() {
        if (starting.value && withTimeoutOrNull(MaxStartMs) { starting.first { !it } } == null) started()
    }

    /** What the link at [url] serves, found out by asking. The next channel like it starts without the failed try. */
    fun learnType(url: String, isHls: Boolean) = learnedHls.update { it + (linkKind(url) to isHls) }

    private fun streamTypeOf(channel: LiveTvChannel): String? {
        val learned = learnedHls.value[linkKind(channel.streamUrl)]
        return if (learned == null) channel.streamType else "hls".takeIf { learned }
    }

    /** The server and the ending of the link. */
    private fun linkKind(url: String): String {
        val path = url.substringBefore('#').substringBefore('?')
        return url.substringAfter("://").substringBefore('/').substringAfterLast('@') + "|" +
            path.substringAfterLast('/').substringAfterLast('.', "")
    }

    /** The player of [launchId] opens. Comes before the player itself, which asks at once whether [url] is live. */
    fun begin(launchId: Long, url: String) {
        streamUrls = streamUrls + (launchId to url)
        starting.value = true
    }

    /** The player of [launchId] is gone. Another one may have started already, even with the same link. */
    fun end(launchId: Long) {
        streamUrls = streamUrls - launchId
        if (!isPlaying) started()
    }

    /** The launch for [channel]. Its ids are opaque, so the link and a login in it stay out of the player's bookkeeping. */
    fun launch(channel: LiveTvChannel, profileId: Int) = PlayerLaunch(
        profileId = profileId,
        title = channel.name,
        sourceUrl = channel.streamUrl,
        sourceHeaders = channel.headers,
        streamType = streamTypeOf(channel),
        logo = channel.logoUrl,
        streamTitle = channel.name,
        streamSubtitle = channel.group.takeIf(String::isNotBlank),
        providerName = channel.group,
        contentType = LiveTvContentType,
        videoId = channel.id,
        parentMetaId = channel.id,
        parentMetaType = LiveTvContentType,
    )
}

/** A channel that takes longer than this no longer holds up the rest. */
private const val MaxStartMs = 10_000L

/** Plays another channel in the open player. */
internal val LocalLiveTvSwitch = staticCompositionLocalOf<(LiveTvChannel) -> Unit> { {} }

/** Set while a live channel plays: opens the player's channel list. Player controls show "Live" instead of a time. */
internal val LocalPlayerLiveChannels = compositionLocalOf<(() -> Unit)?> { null }
