package com.nuvio.app.features.livetv

import androidx.compose.runtime.Composable
import platform.Foundation.NSUUID

/** Live TV is not offered on iOS yet: its settings row and tab are hidden. */
internal actual object LiveTvFiles {
    actual val supported: Boolean = false

    actual suspend fun download(id: String, url: String, onChannels: (List<LiveTvChannel>) -> Unit): ParsedLiveTvPlaylist =
        throw LiveTvException(LiveTvProblem.FileMissing)

    actual suspend fun read(id: String): ParsedLiveTvPlaylist = throw LiveTvException(LiveTvProblem.FileMissing)

    actual suspend fun guide(url: String, channels: List<LiveTvChannel>, nowMs: Long, maxAgeMs: Long): LiveTvGuide = LiveTvGuide()

    actual suspend fun savedGuide(url: String, channels: List<LiveTvChannel>): SavedLiveTvGuide? = null

    actual fun delete(id: String) = Unit
}

internal actual fun newLiveTvPlaylistId(): String = NSUUID().UUIDString

@Composable
internal actual fun rememberLiveTvFilePicker(onPicked: (id: String, fileName: String) -> Unit): (() -> Unit)? = null

@Composable
internal actual fun rememberLiveTvClock(): (epochMs: Long) -> String = { "" }
