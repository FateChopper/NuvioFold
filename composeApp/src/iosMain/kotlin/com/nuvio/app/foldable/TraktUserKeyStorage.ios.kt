package com.nuvio.app.foldable

/** Not stored on iOS yet: the app falls back to the build's `TraktConfig` values. */
internal actual object TraktUserKeyStorage {
    actual fun load(): String? = null

    actual fun save(payload: String?) = Unit
}
