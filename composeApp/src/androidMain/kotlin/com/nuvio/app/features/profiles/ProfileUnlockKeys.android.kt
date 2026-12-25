package com.nuvio.app.features.profiles

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** A profile's key-store key, opened as a cipher for the biometric prompt's CryptoObject. */
internal sealed interface ProfileUnlockCipher {
    class Ready(val cipher: Cipher) : ProfileUnlockCipher

    /** A biometric was enrolled (or all removed) since the key was made. */
    data object Invalidated : ProfileUnlockCipher

    data object Missing : ProfileUnlockCipher
}

/**
 * One key per profile slot, only usable after a strong biometric. Behind an interface so host tests, which have no
 * Android key store, can fake it. No PIN or biometric data goes in or out: the key never leaves the key store.
 */
internal interface ProfileUnlockKeys {
    /** Creates the slot's key, replacing any old one. False if the device cannot. */
    fun create(profileIndex: Int): Boolean

    fun openCipher(profileIndex: Int): ProfileUnlockCipher

    fun delete(profileIndex: Int)
}

internal fun profileUnlockKeyAlias(profileIndex: Int): String = "nuvio_profile_unlock_$profileIndex"

internal const val ProfileUnlockTransformation = "AES/GCM/NoPadding"

/**
 * An AES key that needs a strong biometric for every use and is invalidated when a new biometric is enrolled.
 */
internal fun profileUnlockKeySpec(alias: String, sdkInt: Int = Build.VERSION.SDK_INT): KeyGenParameterSpec =
    KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .setKeySize(256)
        .setUserAuthenticationRequired(true)
        .setInvalidatedByBiometricEnrollment(true)
        .apply {
            if (sdkInt >= Build.VERSION_CODES.R) {
                // Every use needs a fresh strong biometric (timeout 0); never the screen lock.
                setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
            }
        }
        .build()

/** Opens a cipher with [init], mapping an invalidated key and any other key-store failure to unlock-off states. */
internal fun openProfileUnlockCipher(init: () -> Cipher): ProfileUnlockCipher = try {
    ProfileUnlockCipher.Ready(init())
} catch (_: KeyPermanentlyInvalidatedException) {
    ProfileUnlockCipher.Invalidated
} catch (_: Exception) {
    ProfileUnlockCipher.Missing
}

internal object AndroidKeyStoreProfileUnlockKeys : ProfileUnlockKeys {
    private const val Provider = "AndroidKeyStore"

    private fun keyStore(): KeyStore = KeyStore.getInstance(Provider).apply { load(null) }

    override fun create(profileIndex: Int): Boolean = runCatching {
        val alias = profileUnlockKeyAlias(profileIndex)
        keyStore().deleteEntry(alias)
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, Provider).apply {
            init(profileUnlockKeySpec(alias))
        }.generateKey()
    }.isSuccess

    override fun openCipher(profileIndex: Int): ProfileUnlockCipher {
        val key = runCatching { keyStore().getKey(profileUnlockKeyAlias(profileIndex), null) as? SecretKey }.getOrNull()
            ?: return ProfileUnlockCipher.Missing
        return openProfileUnlockCipher {
            Cipher.getInstance(ProfileUnlockTransformation).apply { init(Cipher.ENCRYPT_MODE, key) }
        }
    }

    override fun delete(profileIndex: Int) {
        runCatching { keyStore().deleteEntry(profileUnlockKeyAlias(profileIndex)) }
    }
}
