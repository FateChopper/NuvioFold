package com.nuvio.app.features.profiles

internal expect object ProfilePinCacheStorage {
    fun loadPayload(profileIndex: Int): String?
    fun savePayload(profileIndex: Int, payload: String)
    fun removePayload(profileIndex: Int)

    /**
     * Whether the device's biometric unlock may stand in for this profile's PIN on this device (N6). Only this flag
     * is kept: never the PIN, never biometric data.
     */
    fun loadBiometricUnlock(profileIndex: Int): Boolean
    fun saveBiometricUnlock(profileIndex: Int, enabled: Boolean)
}
