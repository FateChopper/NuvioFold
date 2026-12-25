package com.nuvio.app.foldable

/**
 * Small per-profile payloads of the fold features, on this device only and never synced. Keys are profile-scoped
 * (`<base>_<profile>`); every base key is on the sign-out wipe lists.
 */
internal expect object FoldProfileStorage {
    fun load(key: String): String?
    fun save(key: String, payload: String?) // null deletes
}
