package com.nuvio.app.foldable

import com.nuvio.app.core.storage.ProfileScopedKey
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.watchprogress.ContinueWatchingItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A next-up episode by its season and episode numbers. */
@Serializable
internal data class UpNextEpisode(val season: Int, val episode: Int) : Comparable<UpNextEpisode> {
    override fun compareTo(other: UpNextEpisode): Int = compareValuesBy(this, other, { it.season }, { it.episode })
}

/**
 * What one profile took out of Continue Watching on this device (N5). Local only: nothing here reaches Trakt, Simkl
 * or the Nuvio account.
 */
@Serializable
internal data class UpNextHides(
    /** Per show, the one next-up episode hidden until another episode is next up. */
    val episodes: Map<String, UpNextEpisode> = emptyMap(),
    /** Shows dropped until they are watched again. */
    val dropped: Set<String> = emptySet(),
) {
    fun hides(item: ContinueWatchingItem): Boolean =
        item.parentMetaId in dropped || (item.isNextUp && episodes[item.parentMetaId] == item.upNextEpisode)

    /** [items] without the hidden ones; the same list when nothing is hidden. */
    fun visible(items: List<ContinueWatchingItem>): List<ContinueWatchingItem> =
        if (episodes.isEmpty() && dropped.isEmpty()) items else items.filterNot(::hides)
}

private val ContinueWatchingItem.upNextEpisode: UpNextEpisode?
    get() = seasonNumber?.let { season -> episodeNumber?.let { UpNextEpisode(season, it) } }

private val ContinueWatchingItem.isSeries: Boolean
    get() = parentMetaType.equals("series", ignoreCase = true) || seasonNumber != null

/** "Hide this episode" applies to a next-up card of a series with a known episode. */
internal val ContinueWatchingItem.canHideUpNextEpisode: Boolean
    get() = isNextUp && isSeries && upNextEpisode != null

/** "Drop show" applies to any card of a series. */
internal val ContinueWatchingItem.canDropShow: Boolean
    get() = isSeries && parentMetaId.isNotBlank()

internal enum class UpNextHideKind { Episode, Show }

/** The last hide, which the undo bar can take back while it shows. */
internal data class UpNextUndo(val profileId: Int, val kind: UpNextHideKind, val title: String, val previous: UpNextHides)

internal object UpNextHideRepository {
    private const val BaseKey = "fold_up_next_hides"
    private val json = Json { ignoreUnknownKeys = true }

    /** Each profile's hides once read or written this session. */
    private val cache = MutableStateFlow<Map<Int, UpNextHides>>(emptyMap())
    val state: StateFlow<Map<Int, UpNextHides>> = cache.asStateFlow()

    private val pendingUndo = MutableStateFlow<UpNextUndo?>(null)
    val undo: StateFlow<UpNextUndo?> = pendingUndo.asStateFlow()

    fun hidesFor(profileId: Int): UpNextHides = cache.value[profileId] ?: run {
        val loaded = FoldProfileStorage.load(ProfileScopedKey.of(BaseKey, profileId))
            ?.let { runCatching { json.decodeFromString<UpNextHides>(it) }.getOrNull() }
            ?: UpNextHides()
        cache.updateAndGet { if (profileId in it) it else it + (profileId to loaded) }.getValue(profileId)
    }

    fun hideEpisode(item: ContinueWatchingItem) {
        val episode = item.upNextEpisode?.takeIf { item.canHideUpNextEpisode } ?: return
        change(UpNextHideKind.Episode, item.title) { it.copy(episodes = it.episodes + (item.parentMetaId to episode)) }
    }

    fun dropShow(item: ContinueWatchingItem) {
        if (!item.canDropShow) return
        change(UpNextHideKind.Show, item.title) { it.copy(dropped = it.dropped + item.parentMetaId) }
    }

    /** Takes back the last hide, for the profile that made it. */
    fun undo() {
        val undo = pendingUndo.value ?: return
        pendingUndo.value = null
        write(undo.profileId, undo.previous)
    }

    fun dismissUndo(undo: UpNextUndo) {
        pendingUndo.compareAndSet(undo, null)
    }

    /**
     * The active profile watched [contentId] (an episode of it when [season] and [episode] are known): a dropped show
     * comes back, and a hidden episode at or before the watched one no longer applies.
     */
    fun onWatched(contentId: String, season: Int?, episode: Int?) {
        val profileId = ProfileRepository.activeProfileId
        val current = hidesFor(profileId)
        val watched = season?.let { s -> episode?.let { UpNextEpisode(s, it) } }
        val hidden = current.episodes[contentId]
        val passed = hidden != null && watched != null && watched >= hidden
        if (contentId !in current.dropped && !passed) return
        write(
            profileId,
            current.copy(
                episodes = if (passed) current.episodes - contentId else current.episodes,
                dropped = current.dropped - contentId,
            ),
        )
    }

    /** A deleted profile's hides go, in memory and on disk, so a new profile in its slot starts with none. */
    fun forgetProfile(profileIndex: Int) {
        cache.update { it - profileIndex }
        FoldProfileStorage.save(ProfileScopedKey.of(BaseKey, profileIndex), null)
        pendingUndo.update { undo -> undo?.takeIf { it.profileId != profileIndex } }
    }

    /** Sign-out: memory goes here, and the platform wipe removes the stored hides. */
    fun clearLocalState() {
        cache.value = emptyMap()
        pendingUndo.value = null
    }

    private fun change(kind: UpNextHideKind, title: String, transform: (UpNextHides) -> UpNextHides) {
        val profileId = ProfileRepository.activeProfileId
        val previous = hidesFor(profileId)
        val next = transform(previous)
        if (next == previous) return
        write(profileId, next)
        pendingUndo.value = UpNextUndo(profileId, kind, title, previous)
    }

    private fun write(profileId: Int, hides: UpNextHides) {
        cache.update { it + (profileId to hides) }
        val key = ProfileScopedKey.of(BaseKey, profileId)
        FoldProfileStorage.save(key, if (hides == UpNextHides()) null else json.encodeToString(UpNextHides.serializer(), hides))
    }
}
