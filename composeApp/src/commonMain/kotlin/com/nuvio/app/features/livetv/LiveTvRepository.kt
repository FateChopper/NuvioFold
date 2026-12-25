package com.nuvio.app.features.livetv

import com.nuvio.app.core.storage.ProfileScopedKey
import com.nuvio.app.features.watchprogress.WatchProgressClock
import com.nuvio.app.foldable.FoldProfileStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlin.concurrent.Volatile

/** Which channels the list shows. */
internal sealed interface LiveTvFilter {
    data object All : LiveTvFilter
    data object Favourites : LiveTvFilter
    data class Group(val name: String) : LiveTvFilter
}

internal data class LiveTvUiState(
    val profileId: Int? = null,
    val library: LiveTvLibrary = LiveTvLibrary(),
    /** Channels by playlist id, for the playlists read so far. */
    val channelsByPlaylist: Map<String, List<LiveTvChannel>> = emptyMap(),
    val problems: Map<String, LiveTvProblem> = emptyMap(),
    /** Playlists being read or updated. */
    val busy: Set<String> = emptySet(),
    val guide: LiveTvGuide = LiveTvGuide(),
    /** Kept here so the player's channel list shows the same channels as the tab. */
    val filter: LiveTvFilter = LiveTvFilter.All,
) {
    val playlists: List<LiveTvPlaylist> get() = library.playlists

    private val lineup: LiveTvLineup by lazy { LiveTvLineup.of(playlists.mapNotNull { channelsByPlaylist[it.id] }) }

    /** The same list for as long as the playlists hold the same channels. */
    val channels: List<LiveTvChannel> get() = lineup.channels

    val groups: List<String> get() = lineup.groups

    val favourites: Set<String> by lazy { library.favourites.toHashSet() }

    /** The channels of [filter] whose name holds every word of [query]. */
    fun shown(query: String = ""): List<LiveTvChannel> {
        val filtered = when (filter) {
            LiveTvFilter.All -> channels
            LiveTvFilter.Favourites -> {
                val byId = channels.associateBy { it.id }
                library.favourites.mapNotNull(byId::get)
            }
            is LiveTvFilter.Group -> channels.filter { it.group == filter.name }
        }
        return filtered.named(query)
    }
}

/** Those whose name holds every word of [query]. */
internal fun List<LiveTvChannel>.named(query: String): List<LiveTvChannel> {
    val words = query.split(' ').filter(String::isNotBlank)
    return if (words.isEmpty()) this else filter { channel -> words.all { channel.name.contains(it, ignoreCase = true) } }
}

/** All playlists' channels in one list. Kept while they stay the same, because the state changes far more often. */
private class LiveTvLineup(private val parts: List<List<LiveTvChannel>>) {
    val channels: List<LiveTvChannel> = parts.singleOrNull() ?: parts.flatten()
    val groups: List<String> = channels.mapTo(LinkedHashSet()) { it.group }.filter(String::isNotBlank)

    companion object {
        @Volatile
        private var last: LiveTvLineup? = null

        fun of(parts: List<List<LiveTvChannel>>): LiveTvLineup =
            last?.takeIf { it.parts.size == parts.size && it.parts.indices.all { index -> it.parts[index] === parts[index] } }
                ?: LiveTvLineup(parts).also { last = it }
    }
}

/** The active profile's playlists, favourites and guide. On this device only, never synced. */
internal object LiveTvRepository {
    private const val BaseKey = "fold_live_tv"
    private const val PlaylistMaxAgeMs = 24L * 60 * 60 * 1000
    private const val GuideMaxAgeMs = 12L * 60 * 60 * 1000

    /** How long a guide in memory is used before the hours it covers are read again. */
    private const val GuideReloadMs = 3L * 60 * 60 * 1000

    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutableState = MutableStateFlow(LiveTvUiState())
    val state: StateFlow<LiveTvUiState> = mutableState.asStateFlow()

    private var loadJob: Job? = null
    private val refreshes = SupervisorJob()
    private var guideJob: Job? = null
    private var guideLoadedAtMs = 0L

    /** Switches to [profileId]'s playlists. Reads only their names; [open] reads the channels. */
    fun activate(profileId: Int) {
        if (mutableState.value.profileId == profileId) return
        stopLoading()
        mutableState.value = LiveTvUiState(profileId = profileId, library = stored(profileId))
    }

    /** Live TV is on screen: reads the channels and guide, and updates what is old. */
    fun open() {
        val now = WatchProgressClock.nowEpochMs()
        if (loadJob?.isActive == true) return
        val profileId = mutableState.value.profileId ?: return
        loadJob = scope.launch {
            mutableState.value.playlists.forEach { playlist ->
                if (playlist.id in mutableState.value.channelsByPlaylist) return@forEach
                attempt(profileId, playlist, download = false)
            }
            if (now - guideLoadedAtMs > GuideReloadMs) loadGuide()
            mutableState.value.playlists
                .filter { it.url != null && now - it.updatedAtMs > PlaylistMaxAgeMs }
                .forEach { if (mutableState.value.profileId == profileId) attempt(profileId, it, download = true) }
        }
    }

    /** Adds the playlist at [url]. Null when it worked; a failed one leaves nothing behind. */
    suspend fun add(url: String, name: String, guideUrl: String): LiveTvProblem? {
        val link = webLink(url) ?: return LiveTvProblem.NotAPlaylist
        val playlist = LiveTvPlaylist(
            id = newLiveTvPlaylistId(),
            name = name.trim().ifEmpty { hostOf(link) },
            url = link,
            guideUrl = webLink(guideUrl),
        )
        return addNew(playlist, download = true)
    }

    /** Adds the playlist file already copied under [id]. */
    suspend fun addFile(id: String, fileName: String): LiveTvProblem? =
        addNew(LiveTvPlaylist(id = id, name = fileName.substringBeforeLast('.').ifBlank { "M3U" }), download = false)

    /** Downloads a playlist again. Its channels stay as they are when that fails. */
    fun refresh(id: String) {
        val current = mutableState.value
        val profileId = current.profileId ?: return
        val playlist = current.playlists.firstOrNull { it.id == id && it.url != null } ?: return
        scope.launch(refreshes) {
            if (attempt(profileId, playlist, download = true)) loadGuide()
        }
    }

    fun edit(id: String, name: String, guideUrl: String) {
        val before = mutableState.value.playlists.firstOrNull { it.id == id } ?: return
        val after = before.copy(name = name.trim().ifEmpty { before.name }, guideUrl = webLink(guideUrl))
        if (after == before) return
        changeLibrary { library -> library.copy(playlists = library.playlists.map { if (it.id == id) after else it }) }
        if (after.guideUrl != before.guideUrl) loadGuide()
    }

    fun remove(id: String) {
        val gone = mutableState.value.channelsByPlaylist[id].orEmpty().mapTo(HashSet()) { it.id }
        mutableState.update {
            it.copy(channelsByPlaylist = it.channelsByPlaylist - id, problems = it.problems - id, busy = it.busy - id, filter = LiveTvFilter.All)
        }
        changeLibrary { library ->
            library.copy(
                playlists = library.playlists.filterNot { it.id == id },
                favourites = library.favourites.filterNot { it in gone },
            )
        }
        LiveTvFiles.delete(id)
    }

    fun toggleFavourite(channelId: String) = changeLibrary { library ->
        library.copy(favourites = if (channelId in library.favourites) library.favourites - channelId else library.favourites + channelId)
    }

    fun show(filter: LiveTvFilter) = mutableState.update { it.copy(filter = filter) }

    fun channel(id: String?): LiveTvChannel? = mutableState.value.channels.firstOrNull { it.id == id }

    /** A deleted profile's playlists go, so a new profile in its slot starts with none. */
    fun forgetProfile(profileIndex: Int) {
        val playlists = stored(profileIndex).playlists
        FoldProfileStorage.save(ProfileScopedKey.of(BaseKey, profileIndex), null)
        playlists.forEach { LiveTvFiles.delete(it.id) } // after the save, which a download that ends now looks at
        if (mutableState.value.profileId == profileIndex) clearLocalState()
    }

    /** Sign-out: memory goes here, and the platform wipe removes what is stored. */
    fun clearLocalState() {
        stopLoading()
        mutableState.value = LiveTvUiState()
    }

    private suspend fun addNew(playlist: LiveTvPlaylist, download: Boolean): LiveTvProblem? {
        val profileId = mutableState.value.profileId
        val outcome = CompletableDeferred<LiveTvProblem?>()
        val added = playlist.copy(updatedAtMs = WatchProgressClock.nowEpochMs())
        fun show(channels: List<LiveTvChannel>, busy: Boolean) {
            if (mutableState.value.profileId != profileId) return
            if (!outcome.isCompleted) changeLibrary { it.copy(playlists = it.playlists + added) }
            showChannels(profileId, added.id, channels, busy)
            outcome.complete(null)
        }
        // On its own, because the rest of a long playlist arrives after the user has gone on to its first channels.
        val job = scope.launch(refreshes) {
            try {
                show(channelsOf(playlist, download) { show(it, busy = true) }, busy = false)
                loadGuide()
            } catch (error: LiveTvException) {
                mutableState.update { state ->
                    if (state.playlists.none { it.id == added.id }) state
                    else state.copy(problems = state.problems + (added.id to error.problem), busy = state.busy - added.id)
                }
                deleteUnlessListed(profileId, added.id)
                outcome.complete(error.problem)
            } finally {
                deleteUnlessListed(profileId, added.id)
            }
        }
        // The profile may have changed before there was anything to show.
        job.invokeOnCompletion { outcome.complete(null) }
        return try {
            outcome.await()
        } catch (error: CancellationException) {
            if (!outcome.isCompleted) job.cancel()
            throw error
        }
    }

    private fun showChannels(profileId: Int?, id: String, channels: List<LiveTvChannel>, busy: Boolean) = mutableState.update { state ->
        if (state.profileId != profileId || state.playlists.none { it.id == id }) return@update state
        state.copy(
            channelsByPlaylist = state.channelsByPlaylist + (id to channels),
            problems = state.problems - id,
            busy = if (busy) state.busy + id else state.busy - id,
        ).let { updated ->
            // The groups are also worked out here to spare the main thread.
            val groups = updated.groups
            val shownGroup = (updated.filter as? LiveTvFilter.Group)?.name
            if (shownGroup == null || shownGroup in groups) updated else updated.copy(filter = LiveTvFilter.All)
        }
    }

    /** A playlist removed while it was arriving leaves no copy. */
    private fun deleteUnlessListed(profileId: Int?, id: String) {
        if (profileId == null || stored(profileId).playlists.none { it.id == id }) LiveTvFiles.delete(id)
    }

    /** Reads [profileId]'s [playlist] into the state, or records why that failed. */
    private suspend fun attempt(profileId: Int, playlist: LiveTvPlaylist, download: Boolean): Boolean {
        fun update(change: (LiveTvUiState) -> LiveTvUiState) = mutableState.update { state ->
            if (state.profileId == profileId && state.playlists.any { it.id == playlist.id }) change(state) else state
        }
        update { it.copy(busy = it.busy + playlist.id) }
        return try {
            val channels = channelsOf(playlist, download)
            showChannels(profileId, playlist.id, channels, busy = false)
            if (download && mutableState.value.profileId == profileId) {
                val now = WatchProgressClock.nowEpochMs()
                changeLibrary { library ->
                    library.copy(playlists = library.playlists.map { if (it.id == playlist.id) it.copy(updatedAtMs = now) else it })
                }
            }
            true
        } catch (error: LiveTvException) {
            update { it.copy(problems = it.problems + (playlist.id to error.problem)) }
            false
        } finally {
            update { it.copy(busy = it.busy - playlist.id) }
            // Cancelling may come too late to stop the file of a playlist that is gone from being put back.
            if (playlist.url != null) deleteUnlessListed(profileId, playlist.id)
        }
    }

    /** The channels of [playlist], from its copy unless [download] is set or the copy is gone. */
    private suspend fun channelsOf(
        playlist: LiveTvPlaylist,
        download: Boolean,
        onChannels: (List<LiveTvChannel>) -> Unit = {},
    ): List<LiveTvChannel> {
        val parsed = if (download && playlist.url != null) {
            LiveTvFiles.download(playlist.id, playlist.url, onChannels)
        } else try {
            LiveTvFiles.read(playlist.id)
        } catch (error: LiveTvException) {
            if (playlist.url == null) throw error
            return channelsOf(playlist, download = true, onChannels)
        }
        headerGuides.update { it + (playlist.id to parsed.guideUrls) }
        val channels = if (parsed.isStream && playlist.url != null) listOf(liveTvStreamChannel(playlist, playlist.url)) else parsed.channels
        return channels.ifEmpty { throw LiveTvException(LiveTvProblem.NotAPlaylist) }
    }

    /** Guide links found in the playlists' headers, by playlist id. */
    private val headerGuides = MutableStateFlow<Map<String, List<String>>>(emptyMap())

    private fun loadGuide() {
        guideJob?.cancel()
        guideLoadedAtMs = WatchProgressClock.nowEpochMs()
        guideJob = scope.launch {
            val now = guideLoadedAtMs
            val loading = mutableState.value
            val wanted = loading.playlists.flatMap { playlist ->
                val channels = loading.channelsByPlaylist[playlist.id] ?: return@flatMap emptyList()
                guideUrlsOf(playlist).map { it to channels }
            }
            fun show(guides: List<LiveTvGuide>) = mutableState.update {
                if (it.profileId == loading.profileId) it.copy(guide = guides.fold(LiveTvGuide(), LiveTvGuide::plus)) else it
            }
            // Going through a guide file takes seconds, so what was found in it last time comes first.
            val saved = wanted.map { (url, channels) -> LiveTvFiles.savedGuide(url, channels) }
            if (saved.any { it != null }) show(saved.mapNotNull { it?.guide })
            if (wanted.isNotEmpty() && saved.all { it != null && now - it.readAtMs in 0..GuideReloadMs }) {
                guideLoadedAtMs = saved.minOf { it?.readAtMs ?: now }
                return@launch
            }
            show(
                wanted.mapIndexedNotNull { index, (url, channels) ->
                    try {
                        LiveTvFiles.guide(url, channels, now, GuideMaxAgeMs)
                    } catch (_: LiveTvException) {
                        saved[index]?.guide // channels play without a guide
                    }
                },
            )
        }
    }

    private fun guideUrlsOf(playlist: LiveTvPlaylist): List<String> =
        playlist.guideUrl?.let(::listOf)
            ?: headerGuides.value[playlist.id]?.takeIf { it.isNotEmpty() }
            ?: listOfNotNull(playlist.url?.let(::guideUrlBeside))

    private fun stopLoading() {
        loadJob?.cancel()
        refreshes.cancelChildren()
        guideJob?.cancel()
        guideLoadedAtMs = 0L
    }

    private fun changeLibrary(change: (LiveTvLibrary) -> LiveTvLibrary) {
        val before = mutableState.getAndUpdate { it.copy(library = change(it.library)) }
        val profileId = before.profileId ?: return
        val library = mutableState.value.takeIf { it.profileId == profileId }?.library ?: return
        FoldProfileStorage.save(
            ProfileScopedKey.of(BaseKey, profileId),
            if (library == LiveTvLibrary()) null else json.encodeToString(LiveTvLibrary.serializer(), library),
        )
    }

    private fun stored(profileId: Int): LiveTvLibrary =
        FoldProfileStorage.load(ProfileScopedKey.of(BaseKey, profileId))
            ?.let { runCatching { json.decodeFromString(LiveTvLibrary.serializer(), it) }.getOrNull() }
            ?: LiveTvLibrary()
}

/** What the user typed as a web link, with the scheme they may have left out. Null when it cannot be one. */
internal fun webLink(typed: String): String? {
    val text = typed.trim()
    return when {
        text.isEmpty() || text.any(Char::isWhitespace) -> null
        isWebLink(text) -> text
        "://" in text || '.' !in text -> null
        else -> "http://$text"
    }
}

/** The server's name, without a login or port. */
internal fun hostOf(link: String): String =
    link.substringAfter("://").substringBefore('/').substringBefore('?').substringAfterLast('@').substringBefore(':').removePrefix("www.")
