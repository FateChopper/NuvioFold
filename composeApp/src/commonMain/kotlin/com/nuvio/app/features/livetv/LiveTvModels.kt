package com.nuvio.app.features.livetv

import kotlinx.serialization.Serializable

/** The content type of a live channel in the player. Nothing with this type is looked up, tracked or resumed. */
internal const val LiveTvContentType = "live-tv"

internal fun isLiveTvContent(type: String?): Boolean = type == LiveTvContentType

/** A playlist the user added. [url] and [guideUrl] can hold a login, so they are never logged or shown. */
@Serializable
internal data class LiveTvPlaylist(
    val id: String,
    val name: String,
    /** Null for a playlist opened from a file on this device. */
    val url: String? = null,
    /** The guide link the user typed, which wins over the one in the playlist. */
    val guideUrl: String? = null,
    val updatedAtMs: Long = 0,
)

/** What one profile keeps for Live TV on this device. Not synced. */
@Serializable
internal data class LiveTvLibrary(
    val playlists: List<LiveTvPlaylist> = emptyList(),
    /** Favourite [LiveTvChannel.id]s in the order they were added. */
    val favourites: List<String> = emptyList(),
)

internal data class LiveTvChannel(
    /** Opaque ([liveTvChannelId]): safe to hand to the player as a video id. */
    val id: String,
    val name: String,
    val streamUrl: String,
    /** The channel's id in the programme guide. */
    val guideId: String? = null,
    val logoUrl: String? = null,
    val group: String = "",
    val headers: Map<String, String> = emptyMap(),
    val streamType: String? = null,
)

internal data class LiveTvProgramme(
    val title: String,
    val startMs: Long,
    val endMs: Long,
) {
    fun isOn(nowMs: Long): Boolean = nowMs in startMs until endMs

    fun progress(nowMs: Long): Float = ((nowMs - startMs).toFloat() / (endMs - startMs)).coerceIn(0f, 1f)
}

/** A stable id that does not reveal [streamUrl]. The same stream keeps its id when its playlist is updated. */
internal fun liveTvChannelId(playlistId: String, streamUrl: String): String {
    var hash = FnvOffset
    "$playlistId|$streamUrl".forEach { char -> hash = (hash xor char.code.toULong()) * FnvPrime }
    return "livetv:" + hash.toString(16).padStart(16, '0')
}

private const val FnvOffset = 0xcbf29ce484222325uL
private const val FnvPrime = 0x100000001b3uL
