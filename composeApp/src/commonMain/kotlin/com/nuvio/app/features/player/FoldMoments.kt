package com.nuvio.app.features.player

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Alpha's Moments: up to [Max] saved positions, plus the session-only spot a jump left from ([previous]). */
internal data class FoldMoments(
    val marks: List<Long> = emptyList(),
    val previous: Long? = null,
) {
    fun save(position: Long, duration: Long): FoldMoments {
        if (duration <= 0L || marks.size >= Max) return this
        val at = position.coerceIn(0L, duration - 1)
        if (marks.any { kotlin.math.abs(it - at) < 1000L }) return this
        return copy(marks = (marks + at).sorted())
    }
    fun remove(mark: Long) = copy(marks = marks - mark)
    fun target(position: Long, delta: Long, duration: Long): Long {
        if (duration <= 0) return 0L
        val origin = position.coerceIn(0L, duration - 1)
        return origin + delta.coerceIn(-origin, duration - 1 - origin)
    }

    companion object {
        const val Max = 4
    }
}

/** What moments are saved under: the title id, plus season and episode for an episode. Null without an id. */
internal fun foldMomentsKey(contentId: String?, season: Int?, episode: Int?): String? {
    val id = contentId?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return if (season == null && episode == null) id else "$id:${season ?: 0}:${episode ?: 0}"
}

/**
 * The marks of each title + episode for the active profile, device-local and never synced. Holds the [MaxTitles] most
 * recently changed titles. Only positions are stored; the account wipe and profile deletion clear them.
 */
internal class FoldMomentsStore(
    private val load: () -> String?,
    private val save: (String?) -> Unit,
) {
    fun marks(key: String?): List<Long> =
        key?.let { read()[it] }.orEmpty().filter { it >= 0L }.distinct().sorted().take(FoldMoments.Max)

    fun setMarks(key: String?, marks: List<Long>) {
        if (key == null) return
        val all = LinkedHashMap(read())
        all.remove(key)
        if (marks.isNotEmpty()) all[key] = marks.take(FoldMoments.Max)
        while (all.size > MaxTitles) all.remove(all.keys.first())
        save(if (all.isEmpty()) null else json.encodeToString<Map<String, List<Long>>>(all))
    }

    private fun read(): Map<String, List<Long>> =
        load()?.let { runCatching { json.decodeFromString<Map<String, List<Long>>>(it) }.getOrNull() }.orEmpty()

    companion object {
        const val MaxTitles = 200
        private val json = Json { ignoreUnknownKeys = true }

        val Default = FoldMomentsStore(
            load = PlayerSettingsStorage::loadFoldMoments,
            save = PlayerSettingsStorage::saveFoldMoments,
        )
    }
}
