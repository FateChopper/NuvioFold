package com.nuvio.app.features.player

import com.nuvio.app.features.streams.StreamSubtitle

internal fun String.isLocalSubtitleUri(): Boolean {
    val trimmed = trim()
    val scheme = trimmed.substringBefore(':', missingDelimiterValue = "")
        .lowercase()
    return when {
        scheme == "file" || scheme == "content" || scheme == "android.resource" -> true
        ':' !in trimmed && trimmed.startsWith("/") -> true
        else -> false
    }
}

/** Whether an add-on may hand the player this subtitle url: only http(s); file:, content:, data: and the like are refused. */
internal fun String.isRemoteSubtitleUrl(): Boolean {
    val scheme = trim().substringBefore(':', missingDelimiterValue = "").lowercase()
    return scheme == "http" || scheme == "https"
}

internal fun StreamSubtitle.toAddonSubtitle(): AddonSubtitle = AddonSubtitle(
    id = url,
    url = url,
    language = language,
    display = name?.takeIf { it.isNotBlank() } ?: language,
    addonName = name,
)

internal fun mergeStreamAndAddonSubtitles(
    addonSubtitles: List<AddonSubtitle>,
    streamSubtitles: List<StreamSubtitle>,
): List<AddonSubtitle> {
    val remoteStreamSubtitles = streamSubtitles.filterNot { it.url.isLocalSubtitleUri() }
    val remoteAddonSubtitles = addonSubtitles.filter { it.url.isRemoteSubtitleUrl() }
    if (remoteStreamSubtitles.isEmpty()) return remoteAddonSubtitles
    return (remoteStreamSubtitles.map { it.toAddonSubtitle() } + remoteAddonSubtitles)
        .distinctBy { "${it.id}|${it.url}" }
}
