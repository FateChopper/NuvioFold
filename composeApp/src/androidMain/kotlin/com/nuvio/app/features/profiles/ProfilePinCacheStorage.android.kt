package com.nuvio.app.features.profiles

import android.content.Context
import android.content.SharedPreferences

actual object ProfilePinCacheStorage {
    private const val preferencesName = "nuvio_profile_pin_cache"

    private var preferences: SharedPreferences? = null

    /** The key-store keys behind biometric unlock (S1). A seam so host tests, which have no key store, can fake it. */
    internal var unlockKeys: ProfileUnlockKeys = AndroidKeyStoreProfileUnlockKeys

    fun initialize(context: Context) {
        preferences = context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
    }

    actual fun loadPayload(profileIndex: Int): String? =
        preferences?.getString(payloadKey(profileIndex), null)

    actual fun savePayload(profileIndex: Int, payload: String) {
        preferences
            ?.edit()
            ?.putString(payloadKey(profileIndex), payload)
            ?.commit()
    }

    actual fun removePayload(profileIndex: Int) {
        preferences
            ?.edit()
            ?.remove(payloadKey(profileIndex))
            ?.commit()
    }

    actual fun loadBiometricUnlock(profileIndex: Int): Boolean =
        preferences?.getBoolean(biometricKey(profileIndex), false) ?: false

    actual fun saveBiometricUnlock(profileIndex: Int, enabled: Boolean) {
        preferences?.edit()?.apply {
            if (enabled) putBoolean(biometricKey(profileIndex), true) else remove(biometricKey(profileIndex))
        }?.commit()
        // R6: every path that turns unlock off (editor, invalidated key, profile delete, both PIN clears, the pull
        // prune) comes through here, so the slot's key-store key never outlives its flag.
        if (!enabled) unlockKeys.delete(profileIndex)
    }

    /** Sign-out (R6): the prefs file holding the flags is wiped, so every slot's key-store key goes too. */
    internal fun deleteAllUnlockKeys() {
        (1..MAX_PROFILES).forEach { unlockKeys.delete(it) }
    }

    private fun payloadKey(profileIndex: Int): String = "profile_pin_cache_$profileIndex"

    private fun biometricKey(profileIndex: Int): String = "profile_biometric_unlock_$profileIndex"
}
