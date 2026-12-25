package com.nuvio.app.features.livetv

/*
 * M3U parsing, adapted from NuvioMobile-Reshaped (GPL-3.0), features/reshaped/livetv/LiveTvRepository.kt:
 * https://github.com/DavidVamaiotu/NuvioMobile-Reshaped
 */

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class ParsedLiveTvPlaylist(
    val channels: List<LiveTvChannel>,
    /** Programme guide links in the playlist's header. */
    val guideUrls: List<String> = emptyList(),
    /** The link is one HLS stream rather than a list of channels. */
    val isStream: Boolean = false,
)

/** Channels kept from one playlist, so a huge one cannot use up the memory. */
internal const val MaxLiveTvChannels = 50_000

/** What many providers expect from a playlist app; a playlist's own headers win over it. */
internal const val LiveTvUserAgent = "VLC/3.0.0 LibVLC/3.0.0"

/** Channels read before the first of them are shown; each time that many more are, the list is shown again. */
internal const val FirstLiveTvChannels = 200

private const val LinesPerCheck = 2_000

/**
 * Reads a playlist line by line. [playlistId] goes into the channel ids. [keep] gets the lines that matter, which read
 * the same on their own: many playlists hold far more films than channels. [onChannels] gets the channels so far.
 */
internal suspend fun parseLiveTvPlaylist(
    lines: Sequence<String>,
    playlistId: String,
    keep: (String) -> Unit = {},
    onChannels: (List<LiveTvChannel>) -> Unit = {},
): ParsedLiveTvPlaylist {
    val channels = LinkedHashMap<String, LiveTvChannel>()
    val guideUrls = LinkedHashSet<String>()
    // Worked out only for a link that is kept.
    var infoLine: String? = null
    val headerLines = ArrayList<String>()
    var showAt = FirstLiveTvChannels
    var count = 0
    var group = ""
    var headers = emptyMap<String, String>()

    for (rawLine in lines) {
        if (++count % LinesPerCheck == 0) {
            currentCoroutineContext().ensureActive()
            LiveTvPlayback.awaitStarted()
        }
        val line = rawLine.removePrefix("\uFEFF").trim()
        when {
            line.isEmpty() -> Unit
            line.startsWith("#EXT-X-", ignoreCase = true) -> {
                keep(line)
                return ParsedLiveTvPlaylist(emptyList(), isStream = true)
            }
            line.startsWith("#EXTM3U", ignoreCase = true) -> {
                keep(line)
                val attributes = attributesOf(line)
                listOfNotNull(attributes["url-tvg"], attributes["x-tvg-url"])
                    .flatMap { it.split(',', ';') }
                    .map(String::trim)
                    .filterTo(guideUrls, ::isWebLink)
            }
            line.startsWith("#EXTINF", ignoreCase = true) -> infoLine = line
            line.startsWith("#EXTGRP:", ignoreCase = true) -> {
                keep(line)
                group = line.substringAfter(':').trim()
            }
            line.startsWith("#EXTVLCOPT:http-user-agent=", ignoreCase = true) -> {
                headerLines += line
                headers = headers + ("User-Agent" to line.substringAfter('=').trim())
            }
            line.startsWith("#EXTVLCOPT:http-referrer=", ignoreCase = true) -> {
                headerLines += line
                headers = headers + ("Referer" to line.substringAfter('=').trim())
            }
            line.startsWith("#EXTHTTP:", ignoreCase = true) -> {
                headerLines += line
                headers = headers + jsonHeaders(line.substringAfter(':'))
            }
            line.startsWith("#") -> Unit
            else -> {
                val url = line.substringBefore('|').trim()
                if (isStreamLink(url) && !isVideoOnDemand(url)) {
                    val info = infoLine?.let(::channelInfo)
                    val name = info?.name?.takeIf(String::isNotBlank) ?: "Channel ${channels.size + 1}"
                    val id = liveTvChannelId(playlistId, url)
                    if (!isGroupHeading(name) && id !in channels) {
                        infoLine?.let(keep)
                        headerLines.forEach(keep)
                        keep(line)
                        channels[id] = LiveTvChannel(
                            id = id,
                            name = name,
                            streamUrl = url,
                            guideId = info?.guideId,
                            logoUrl = info?.logoUrl,
                            group = info?.group?.takeIf(String::isNotBlank) ?: group,
                            headers = DefaultHeaders + headers + inlineHeaders(line.substringAfter('|', "")),
                            streamType = streamTypeOf(url),
                        )
                    }
                }
                infoLine = null
                headerLines.clear()
                headers = emptyMap()
                if (channels.size >= showAt) {
                    onChannels(channels.values.toList())
                    showAt = channels.size * 2
                }
                if (channels.size >= MaxLiveTvChannels) break
            }
        }
    }
    return ParsedLiveTvPlaylist(channels.values.toList(), guideUrls.toList())
}

/** The one channel of a link that is a stream itself. */
internal fun liveTvStreamChannel(playlist: LiveTvPlaylist, url: String) = LiveTvChannel(
    id = liveTvChannelId(playlist.id, url),
    name = playlist.name,
    streamUrl = url,
    headers = DefaultHeaders,
    streamType = "hls",
)

/** The guide of a "get.php" playlist link, which such servers offer next to it with the same login. */
internal fun guideUrlBeside(playlistUrl: String): String? {
    val query = playlistUrl.substringAfter("/get.php?", "").takeIf(String::isNotEmpty) ?: return null
    val login = query.split('&').filter { it.startsWith("username=") || it.startsWith("password=") }
    if (login.size != 2) return null
    return playlistUrl.substringBefore("/get.php?") + "/xmltv.php?" + login.joinToString("&")
}

internal fun isWebLink(value: String): Boolean =
    value.startsWith("http://", ignoreCase = true) || value.startsWith("https://", ignoreCase = true)

private val DefaultHeaders = mapOf("User-Agent" to LiveTvUserAgent)
private val StreamSchemes = setOf("http", "https", "rtsp", "rtmp", "udp", "rtp")
private val GroupHeadingRegex = Regex("""#{2,}.+#{2,}""")

private class ChannelInfo(val name: String, val guideId: String?, val logoUrl: String?, val group: String)

private fun channelInfo(line: String): ChannelInfo {
    // The name follows the first comma outside quotes: names and quoted attributes can hold commas too.
    var quoted = false
    val comma = line.indexOfFirst { char ->
        if (char == '"') quoted = !quoted
        char == ',' && !quoted
    }.let { if (it < 0) line.lastIndexOf(',') else it }
    val attributes = attributesOf(if (comma < 0) line else line.substring(0, comma))
    val name = if (comma < 0) "" else line.substring(comma + 1).trim()
    return ChannelInfo(
        name = name.ifBlank { attributes["tvg-name"].orEmpty() },
        guideId = attributes["tvg-id"]?.takeIf(String::isNotBlank),
        logoUrl = attributes["tvg-logo"]?.takeIf(::isWebLink),
        group = attributes["group-title"].orEmpty(),
    )
}

/** The `name="value"` pairs of [line]. By hand, because a pattern takes several times as long on a big playlist. */
private fun attributesOf(line: String): Map<String, String> {
    val attributes = HashMap<String, String>()
    var from = 0
    while (true) {
        val equals = line.indexOf("=\"", from)
        if (equals < 0) return attributes
        val end = line.indexOf('"', equals + 2)
        if (end < 0) return attributes
        var start = equals
        while (start > from && (line[start - 1].isLetterOrDigit() || line[start - 1] == '-' || line[start - 1] == '_')) start--
        if (start < equals) attributes[line.substring(start, equals).lowercase()] = line.substring(equals + 2, end).trim()
        from = end + 1
    }
}

/** `Referer=…&User-Agent=…` after a `|` in the stream's line. */
private fun inlineHeaders(value: String): Map<String, String> = headerPairs(value.split('&'), '=')

/** The flat JSON object of an `#EXTHTTP` line. */
private fun jsonHeaders(value: String): Map<String, String> =
    headerPairs(value.trim().removeSurrounding("{", "}").split(Regex(""",(?=\s*")""")), ':')

private fun headerPairs(entries: List<String>, separator: Char): Map<String, String> = entries.mapNotNull { entry ->
    val name = entry.substringBefore(separator).trim().trim('"')
    val value = entry.substringAfter(separator, "").trim().trim('"')
    if (name.isEmpty() || value.isEmpty()) null else name to value
}.toMap()

private fun isStreamLink(url: String): Boolean = url.substringBefore("://", "").lowercase() in StreamSchemes

/** Films and episodes that some providers list next to the channels. */
private fun isVideoOnDemand(url: String): Boolean = "/movie/" in url || "/series/" in url

/** "#### NEWS ####" entries, which only split the list into sections. */
private fun isGroupHeading(name: String): Boolean = name.startsWith("##") && GroupHeadingRegex.matches(name)

/** Only HLS needs naming: the player finds out the rest from the link or the stream. */
private fun streamTypeOf(url: String): String? =
    "hls".takeIf { url.substringBefore('#').substringBefore('?').endsWith(".m3u8", ignoreCase = true) }
