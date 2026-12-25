package com.nuvio.app.features.livetv

import androidx.compose.runtime.Composable

/** Why a playlist or guide could not be used. The link itself is never part of it. */
internal enum class LiveTvProblem { NoConnection, Refused, TooLarge, NotAPlaylist, FileMissing }

internal class LiveTvException(val problem: LiveTvProblem) : Exception(problem.name)

/**
 * Playlist copies in app-private storage, which sign-out removes, and guide copies in the cache. Links can hold a
 * login, so nothing here logs one or puts one in an error. All calls leave the main thread by themselves.
 */
internal expect object LiveTvFiles {
    /** Whether Live TV is offered on this platform. */
    val supported: Boolean

    /**
     * Reads the playlist that [url] serves while it arrives, and replaces the copy of playlist [id] with its channels.
     * The old copy stays when this fails. [onChannels] gets the channels so far.
     */
    suspend fun download(id: String, url: String, onChannels: (List<LiveTvChannel>) -> Unit): ParsedLiveTvPlaylist

    /** Reads the copy of playlist [id], or throws [LiveTvProblem.FileMissing]. */
    suspend fun read(id: String): ParsedLiveTvPlaylist

    /** The guide at [url] for [channels], downloaded again when the copy is over [maxAgeMs] old. */
    suspend fun guide(url: String, channels: List<LiveTvChannel>, nowMs: Long, maxAgeMs: Long): LiveTvGuide

    /** What [guide] last made of [url] for the same [channels], which takes no time to read. */
    suspend fun savedGuide(url: String, channels: List<LiveTvChannel>): SavedLiveTvGuide?

    fun delete(id: String)
}

internal class SavedLiveTvGuide(val guide: LiveTvGuide, val readAtMs: Long)

/** A random id, so ids of the same link in two playlists differ. */
internal expect fun newLiveTvPlaylistId(): String

/**
 * The system's document picker for a playlist file. A picked one is copied to the storage under a new id before
 * [onPicked] gets it. Null where there is no picker.
 */
@Composable
internal expect fun rememberLiveTvFilePicker(onPicked: (id: String, fileName: String) -> Unit): (() -> Unit)?

/** Formats a time as a short one in the device's own format and zone, such as 21:30. */
@Composable
internal expect fun rememberLiveTvClock(): (epochMs: Long) -> String
