package com.nuvio.app.foldable

/** iOS connections use the system's resolver, so there is nothing to choose or store. */
internal actual object SecureDnsStorage {
    actual val supported: Boolean = false

    actual fun load(): String? = null

    actual fun save(name: String?) = Unit
}
