package com.nuvio.app.features.player

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** The shape of the player window: w/h < 0.8 Tall, 0.8..1.25 Square, > 1.25 Wide. */
enum class FoldAspectClass {
    Tall,
    Square,
    Wide,
    ;

    companion object {
        fun of(widthDp: Float, heightDp: Float): FoldAspectClass {
            val ratio = widthDp / heightDp
            return when {
                ratio < 0.8f -> Tall
                ratio <= 1.25f -> Square
                else -> Wide
            }
        }
    }
}

/**
 * Playback choices remembered per profile: the speed per series (the [MaxSeries] most recently set), the resize
 * mode per [FoldAspectClass] and the "Subtitles when I rewind" switch. Every call reads the store, so a profile switch takes effect at once.
 */
internal class FoldPlaybackMemory(
    private val load: () -> String?,
    private val save: (String) -> Unit,
) {
    fun seriesSpeed(seriesId: String): Float? = read().seriesSpeeds[seriesId]

    /**
     * Remembers [speed] for [seriesId] (null for a movie, which is not remembered). A hold-to-speed boost or a Watch
     * Party rate is not the user's choice for the series, so neither is saved.
     */
    fun rememberSpeed(seriesId: String?, speed: Float, holdingSpeed: Boolean, inWatchParty: Boolean) {
        if (seriesId == null || holdingSpeed || inWatchParty) return
        val record = read()
        val speeds = LinkedHashMap(record.seriesSpeeds)
        speeds.remove(seriesId)
        speeds[seriesId] = speed
        while (speeds.size > MaxSeries) speeds.remove(speeds.keys.first())
        write(record.copy(seriesSpeeds = speeds))
    }

    fun resizeMode(aspect: FoldAspectClass): PlayerResizeMode? = read().resizeModes[aspect]

    fun rememberResizeMode(aspect: FoldAspectClass, mode: PlayerResizeMode) {
        val record = read()
        write(record.copy(resizeModes = record.resizeModes + (aspect to mode)))
    }

    /** Forgets every per-class mode, so each class starts with the settings default again. */
    fun clearResizeModes() {
        val record = read()
        if (record.resizeModes.isNotEmpty()) write(record.copy(resizeModes = emptyMap()))
    }

    /** "Subtitles when I rewind" (r017 E2): off unless this profile turned it on. */
    fun rewindSubtitles(): Boolean = read().rewindSubtitles

    fun setRewindSubtitles(enabled: Boolean) {
        val record = read()
        if (record.rewindSubtitles != enabled) write(record.copy(rewindSubtitles = enabled))
    }

    private fun read(): Record =
        load()?.let { runCatching { json.decodeFromString<Record>(it) }.getOrNull() } ?: Record()

    private fun write(record: Record) = save(json.encodeToString(record))

    /** [seriesSpeeds] is ordered from least to most recently set. */
    @Serializable
    private data class Record(
        val seriesSpeeds: Map<String, Float> = emptyMap(),
        val resizeModes: Map<FoldAspectClass, PlayerResizeMode> = emptyMap(),
        val rewindSubtitles: Boolean = false,
    )

    companion object {
        const val MaxSeries = 200
        private val json = Json { ignoreUnknownKeys = true }

        val Default = FoldPlaybackMemory(
            load = PlayerSettingsStorage::loadFoldPlaybackMemory,
            save = PlayerSettingsStorage::saveFoldPlaybackMemory,
        )
    }
}

private val PlayerScreenRuntime.seriesId: String? get() = parentMetaId.takeIf { isSeries }

/** Remembers a speed the user picked for this series. */
internal fun PlayerScreenRuntime.rememberChosenSpeed(speed: Float) {
    FoldPlaybackMemory.Default.rememberSpeed(
        seriesId = seriesId,
        speed = speed,
        holdingSpeed = speedBoostRestoreSpeed != null,
        inWatchParty = isPartySynced,
    )
}

/** Starts a new controller at the speed remembered for this series. A Watch Party sets its own rate. */
internal fun PlayerScreenRuntime.applyRememberedSpeed(controller: PlayerEngineController) {
    if (isPartySynced) return
    val speed = seriesId?.let(FoldPlaybackMemory.Default::seriesSpeed) ?: return
    controller.setPlaybackSpeed(speed)
}

/** On entering a window of another [aspect] class, switches to its remembered resize mode or the settings default. */
internal fun PlayerScreenRuntime.enterAspectClass(aspect: FoldAspectClass) {
    if (aspect == playerAspectClass) return
    playerAspectClass = aspect
    resizeMode = FoldPlaybackMemory.Default.resizeMode(aspect) ?: playerSettingsUiState.resizeMode
}

/** Remembers [mode] for the current window's aspect class. */
internal fun PlayerScreenRuntime.rememberResizeMode(mode: PlayerResizeMode) {
    playerAspectClass?.let { FoldPlaybackMemory.Default.rememberResizeMode(it, mode) }
}
