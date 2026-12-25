package com.nuvio.app.foldable

import android.content.Context
import android.content.SharedPreferences

/** A private preferences file, cleared whole at sign-out. */
internal actual object FoldProfileStorage {
    internal const val PreferencesName = "nuvio_fold_profile"

    private var preferences: SharedPreferences? = null

    fun initialize(context: Context) {
        preferences = context.getSharedPreferences(PreferencesName, Context.MODE_PRIVATE)
    }

    actual fun load(key: String): String? = preferences?.getString(key, null)

    actual fun save(key: String, payload: String?) {
        preferences?.edit()?.apply { if (payload == null) remove(key) else putString(key, payload) }?.apply()
    }
}
