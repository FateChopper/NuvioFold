package com.nuvio.app.foldable

import platform.Foundation.NSUserDefaults

/** The standard user defaults; the sign-out wipe removes each base key listed in `AccountDefaultsWipeKeys`. */
internal actual object FoldProfileStorage {
    actual fun load(key: String): String? = NSUserDefaults.standardUserDefaults.stringForKey(key)

    actual fun save(key: String, payload: String?) {
        val defaults = NSUserDefaults.standardUserDefaults
        if (payload == null) defaults.removeObjectForKey(key) else defaults.setObject(payload, forKey = key)
    }
}
