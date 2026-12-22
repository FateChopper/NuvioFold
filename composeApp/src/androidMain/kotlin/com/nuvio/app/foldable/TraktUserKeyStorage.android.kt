package com.nuvio.app.foldable

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The payload, encrypted by [cipher], in a private preferences file (the app opts out of backup). A payload that
 * cannot be decrypted, or a cipher that fails, reads as none and the stored payload is deleted.
 */
internal actual object TraktUserKeyStorage {
    private const val PreferencesName = "nuvio_fold_trakt_user_keys"
    private const val PayloadKey = "payload"

    private var preferences: SharedPreferences? = null
    private var cipher: PayloadCipher = KeystorePayloadCipher

    fun initialize(context: Context, cipher: PayloadCipher = KeystorePayloadCipher) {
        preferences = context.getSharedPreferences(PreferencesName, Context.MODE_PRIVATE)
        this.cipher = cipher
        TraktUserKeys.reload()
    }

    actual fun load(): String? {
        val stored = preferences?.getString(PayloadKey, null) ?: return null
        return runCatching { cipher.decrypt(stored) }.getOrElse {
            save(null)
            null
        }
    }

    actual fun save(payload: String?) {
        val encrypted = payload?.let { runCatching { cipher.encrypt(it) }.getOrNull() }
        preferences?.edit()?.apply {
            if (encrypted == null) remove(PayloadKey) else putString(PayloadKey, encrypted)
        }?.apply()
    }
}

/** Encrypts the stored payload. Host tests use a fake: Robolectric has no `AndroidKeyStore`. */
internal interface PayloadCipher {
    fun encrypt(plain: String): String
    fun decrypt(stored: String): String
}

/** AES-GCM with a key that never leaves `AndroidKeyStore`. The stored form is Base64 of the IV and the ciphertext. */
private object KeystorePayloadCipher : PayloadCipher {
    private const val KeyStoreType = "AndroidKeyStore"
    private const val KeyAlias = "nuvio_fold_trakt_user_keys"
    private const val Transformation = "AES/GCM/NoPadding"
    private const val IvBytes = 12
    private const val TagBits = 128

    override fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(Transformation).apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(cipher.iv + cipher.doFinal(plain.encodeToByteArray()), Base64.NO_WRAP)
    }

    override fun decrypt(stored: String): String {
        val bytes = Base64.decode(stored, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(Transformation).apply {
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TagBits, bytes, 0, IvBytes))
        }
        return cipher.doFinal(bytes, IvBytes, bytes.size - IvBytes).decodeToString()
    }

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance(KeyStoreType).apply { load(null) }
        (keyStore.getKey(KeyAlias, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(KeyAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KeyStoreType).apply { init(spec) }.generateKey()
    }
}
