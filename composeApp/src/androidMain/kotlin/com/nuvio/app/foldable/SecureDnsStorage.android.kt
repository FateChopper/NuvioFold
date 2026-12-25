package com.nuvio.app.foldable

import android.content.Context
import android.content.SharedPreferences

/** A private preferences file of its own, which the sign-out wipe leaves alone. */
internal actual object SecureDnsStorage {
    private const val PreferencesName = "nuvio_fold_network"
    private const val Key = "secure_dns"

    private var preferences: SharedPreferences? = null

    actual val supported: Boolean = true

    /** Opens the file and reads the stored choice, before the app's first request. */
    fun initialize(context: Context) {
        preferences = context.getSharedPreferences(PreferencesName, Context.MODE_PRIVATE)
        SecureDnsSettings.load()
    }

    actual fun load(): String? = preferences?.getString(Key, null)

    actual fun save(name: String?) {
        preferences?.edit()?.apply { if (name == null) remove(Key) else putString(Key, name) }?.apply()
    }
}
