package com.nuvio.app.features.player

import androidx.compose.ui.Modifier
import com.nuvio.app.features.streams.StreamItem

/** What a player page for a channel, or another [contentType], is opened with. */
internal fun playerScreenArgs(contentType: String = "movie", url: String = "http://tv.test/live/1.m3u8") = PlayerScreenArgs(
    profileId = 1,
    title = "Channel",
    sourceUrl = url,
    sourceAudioUrl = null,
    sourceHeaders = emptyMap(),
    sourceResponseHeaders = emptyMap(),
    streamType = null,
    providerName = "Test",
    streamTitle = "Channel",
    streamSubtitle = null,
    initialBingeGroup = null,
    pauseDescription = null,
    onBack = {},
    onOpenInExternalPlayer = null,
    onOpenExternalUrl = null,
    modifier = Modifier,
    logo = null,
    poster = null,
    background = null,
    seasonNumber = null,
    episodeNumber = null,
    episodeTitle = null,
    episodeThumbnail = null,
    contentType = contentType,
    videoId = "channel",
    parentMetaId = "channel",
    parentMetaType = contentType,
    providerAddonId = "test",
    torrentInfoHash = null,
    torrentFileIdx = null,
    torrentFilename = null,
    torrentTrackers = emptyList(),
    initialPositionMs = 0L,
    initialProgressFraction = null,
    stream = StreamItem(name = "Channel", url = url, addonName = "Test", addonId = "test"),
    sourceAutoSelected = false,
)
