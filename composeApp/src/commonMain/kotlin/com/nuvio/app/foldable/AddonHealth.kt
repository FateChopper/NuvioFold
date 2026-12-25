package com.nuvio.app.foldable

import com.nuvio.app.core.storage.ProfileScopedKey
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.addonTransportBaseUrl
import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.fold_addon_timed_out
import org.jetbrains.compose.resources.getString
import kotlin.time.TimeSource

/** How long the app waits for one addon (N10). [Default] adds no limit of its own: the network client's applies. */
internal enum class AddonTimeout(val seconds: Int?) {
    Default(null),
    Seconds5(5),
    Seconds10(10),
    Seconds15(15),
    Seconds30(30),
    ;

    /** The limit that applies, the network client's for [Default]. */
    val limitMs: Long get() = seconds?.let { it * 1_000L } ?: NetworkLimitMs

    companion object {
        /** The addon HTTP client's connect and read timeout, which [Default] leaves alone. */
        const val NetworkLimitMs = 60_000L

        fun of(seconds: Int?): AddonTimeout = entries.firstOrNull { it.seconds == seconds } ?: Default
    }
}

/** An addon request that went past its [AddonTimeout]. The message names the limit, never the request. */
internal class AddonTimeoutException(message: String) : IllegalStateException(message)

/** One finished addon request: how long it took and whether it failed. No URL, query or payload is kept. */
internal data class AddonRequestOutcome(val durationMs: Long, val failed: Boolean)

internal sealed interface AddonHealthStatus {
    /** Most recent requests took longer than half the timeout; [typicalMs] is their median. */
    data class Slow(val typicalMs: Long) : AddonHealthStatus

    /** More than half of the [of] recent requests failed or timed out. */
    data class Failing(val failed: Int, val of: Int) : AddonHealthStatus
}

/** The status shown for an addon from its [recent] requests, or null while it is fine or unused. */
internal fun addonHealthStatus(recent: List<AddonRequestOutcome>, timeout: AddonTimeout): AddonHealthStatus? {
    if (recent.isEmpty()) return null
    val failed = recent.count { it.failed }
    if (failed * 2 > recent.size) return AddonHealthStatus.Failing(failed, recent.size)
    val answered = recent.filterNot { it.failed }.map { it.durationMs }.sorted()
    val slowAfterMs = timeout.limitMs / 2
    if (answered.count { it > slowAfterMs } * 2 <= answered.size) return null
    return AddonHealthStatus.Slow(answered[answered.size / 2])
}

/**
 * Addon health for this session, in memory only: the last [RecentLimit] outcomes per addon, keyed by its manifest
 * id. Each request runs on its own, so a slow or failing addon never holds back another addon's results; its own
 * timeout only cuts it short sooner.
 */
internal object AddonHealth {
    const val RecentLimit = 5

    internal var timeSource: TimeSource = TimeSource.Monotonic

    private val recent = MutableStateFlow<Map<String, List<AddonRequestOutcome>>>(emptyMap())
    val outcomes: StateFlow<Map<String, List<AddonRequestOutcome>>> = recent.asStateFlow()

    /** Runs the request for [url], timed and limited as its addon's, when the url belongs to an installed addon. */
    suspend fun track(url: String, request: suspend () -> String): String = trackAddon(addonIdFor(url), request)

    internal suspend fun trackAddon(addonId: String?, request: suspend () -> String): String {
        if (addonId == null) return request()
        val timeout = AddonTimeouts.timeoutFor(ProfileRepository.activeProfileId, addonId)
        val started = timeSource.markNow()
        try {
            val payload = if (timeout.seconds == null) {
                request()
            } else {
                withTimeoutOrNull(timeout.limitMs) { request() }
                    ?: throw AddonTimeoutException(getString(Res.string.fold_addon_timed_out, timeout.seconds))
            }
            record(addonId, AddonRequestOutcome(started.elapsedNow().inWholeMilliseconds, failed = false))
            return payload
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            record(addonId, AddonRequestOutcome(started.elapsedNow().inWholeMilliseconds, failed = true))
            throw error
        }
    }

    fun clearLocalState() {
        recent.value = emptyMap()
    }

    private fun record(addonId: String, outcome: AddonRequestOutcome) {
        recent.update { all -> all + (addonId to ((all[addonId].orEmpty() + outcome).takeLast(RecentLimit))) }
    }

    /** The installed addon whose base the request starts with (the longest, if bases nest). */
    private fun addonIdFor(url: String): String? = AddonRepository.uiState.value.addons
        .mapNotNull { addon -> addon.manifest }
        .map { manifest -> addonTransportBaseUrl(manifest.transportUrl) to manifest.id }
        .filter { (base, _) -> base.isNotEmpty() && url.startsWith("$base/") }
        .maxByOrNull { (base, _) -> base.length }
        ?.second
}

/** Each profile's addon timeouts on this device, by manifest id. Not synced. */
internal object AddonTimeouts {
    private const val BaseKey = "fold_addon_timeouts"
    private val serializer = MapSerializer(String.serializer(), Int.serializer())

    /** Each profile's timeouts once read or written this session. */
    private val cache = MutableStateFlow<Map<Int, Map<String, Int>>>(emptyMap())
    val state: StateFlow<Map<Int, Map<String, Int>>> = cache.asStateFlow()

    fun timeoutFor(profileId: Int, addonId: String): AddonTimeout = AddonTimeout.of(stored(profileId)[addonId])

    fun set(addonId: String, timeout: AddonTimeout) {
        val profileId = ProfileRepository.activeProfileId
        val current = stored(profileId)
        val next = timeout.seconds?.let { current + (addonId to it) } ?: (current - addonId)
        if (next == current) return
        cache.update { it + (profileId to next) }
        FoldProfileStorage.save(
            ProfileScopedKey.of(BaseKey, profileId),
            next.takeIf { it.isNotEmpty() }?.let { Json.encodeToString(serializer, it) },
        )
    }

    fun forgetProfile(profileIndex: Int) {
        cache.update { it - profileIndex }
        FoldProfileStorage.save(ProfileScopedKey.of(BaseKey, profileIndex), null)
    }

    fun clearLocalState() {
        cache.value = emptyMap()
    }

    private fun stored(profileId: Int): Map<String, Int> = cache.value[profileId] ?: run {
        val loaded = FoldProfileStorage.load(ProfileScopedKey.of(BaseKey, profileId))
            ?.let { runCatching { Json.decodeFromString(serializer, it) }.getOrNull() }
            .orEmpty()
        cache.updateAndGet { if (profileId in it) it else it + (profileId to loaded) }.getValue(profileId)
    }
}
