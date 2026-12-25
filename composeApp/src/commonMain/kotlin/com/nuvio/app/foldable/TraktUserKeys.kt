package com.nuvio.app.foldable

import com.nuvio.app.features.trakt.TraktConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** App keys the user registered with Trakt. [toString] never prints them. */
@Serializable
internal data class TraktAppKeys(val clientId: String, val clientSecret: String) {
    override fun toString(): String = "TraktAppKeys(***)"
}

/** The user's own Trakt app keys, stored on this device only (never synced, logged or exported). */
internal object TraktUserKeys {
    /** Null until [reload] reads the storage, so nothing decrypts at class init or during composition. */
    private val state = MutableStateFlow<TraktAppKeys?>(null)
    val keys: StateFlow<TraktAppKeys?> = state.asStateFlow()

    /** Re-reads the stored payload. `TraktUserKeyStorage.initialize` calls it last. Never throws. */
    fun reload() {
        state.value = decodeTraktAppKeys(TraktUserKeyStorage.load())
    }

    /**
     * Trims both values; blank values clear instead. [keys] then holds what was actually stored, so it is null if the
     * storage failed. The caller disconnects Trakt profiles first.
     */
    fun save(clientId: String, clientSecret: String) {
        val keys = TraktAppKeys(clientId.trim(), clientSecret.trim())
        if (keys.clientId.isEmpty() || keys.clientSecret.isEmpty()) return clear()
        TraktUserKeyStorage.save(Json.encodeToString(keys))
        reload()
    }

    fun clear() {
        TraktUserKeyStorage.save(null)
        state.value = null
    }
}

/** The keys in a stored [payload], or null when there is none or it cannot be read. */
internal fun decodeTraktAppKeys(payload: String?): TraktAppKeys? = payload
    ?.let { runCatching { Json.decodeFromString<TraktAppKeys>(it) }.getOrNull() }
    ?.takeIf { it.clientId.isNotBlank() && it.clientSecret.isNotBlank() }

/** User keys first, otherwise the build's `TraktConfig` values (blank in this fork). */
internal object TraktCredentials {
    val clientId: String get() = TraktUserKeys.keys.value?.clientId ?: TraktConfig.CLIENT_ID
    val clientSecret: String get() = TraktUserKeys.keys.value?.clientSecret ?: TraktConfig.CLIENT_SECRET
}

/** The stored [TraktUserKeys] payload, on this device only (encrypted on Android). */
internal expect object TraktUserKeyStorage {
    fun load(): String?
    fun save(payload: String?)   // null deletes
}
