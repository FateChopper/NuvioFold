package com.nuvio.app.features.profiles

import android.app.Application
import android.hardware.biometrics.BiometricManager.Authenticators
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import androidx.biometric.BiometricPrompt
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * S1: the Android prompt is bound to a CryptoObject over a per-profile key-store key. Host tests have no Android key
 * store, so the keys are faked behind [ProfileUnlockKeys] with real software AES keys, and the system prompt is
 * answered through [ProfileBiometricLauncher] as Android would.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ProfileUnlockKeyTest {
    private val keys = FakeKeys()
    private val launcher = FakeLauncher()
    private val prompt = AndroidProfileBiometricPrompt(keys, launcher, isGone = { false }, title = "Unlock profile", usePin = "Use PIN")

    @Test
    fun `the key needs a biometric for every use and dies when a new biometric is enrolled`() {
        val spec = profileUnlockKeySpec(profileUnlockKeyAlias(2), sdkInt = 34)
        assertEquals("nuvio_profile_unlock_2", spec.keystoreAlias)
        assertTrue(spec.isUserAuthenticationRequired)
        assertTrue(spec.isInvalidatedByBiometricEnrollment)
        assertEquals(0, spec.userAuthenticationValidityDurationSeconds, "no time window: each unlock needs a biometric")
        assertEquals(KeyProperties.AUTH_BIOMETRIC_STRONG, spec.userAuthenticationType, "never the screen lock")
        assertEquals(listOf(KeyProperties.BLOCK_MODE_GCM), spec.blockModes.toList())

        val older = profileUnlockKeySpec(profileUnlockKeyAlias(1), sdkInt = 29)
        assertTrue(older.isUserAuthenticationRequired && older.isInvalidatedByBiometricEnrollment)
    }

    @Test
    fun `an invalidated key maps to Invalidated, any other key-store failure to Missing`() {
        assertIs<ProfileUnlockCipher.Invalidated>(openProfileUnlockCipher { throw KeyPermanentlyInvalidatedException() })
        assertIs<ProfileUnlockCipher.Missing>(openProfileUnlockCipher { throw IllegalStateException("no key store") })
        assertIs<ProfileUnlockCipher.Ready>(openProfileUnlockCipher { encryptCipher(softwareKey()) })
    }

    @Test
    fun `the prompt carries the profile key as a CryptoObject, strong biometric only, and a pass unlocks`() {
        assertTrue(prompt.createKey(2))
        var result: ProfileBiometricResult? = null
        prompt.authenticate(2, "Kid") { result = it }

        val shown = assertNotNull(launcher.info)
        assertEquals(Authenticators.BIOMETRIC_STRONG, shown.allowedAuthenticators)
        assertEquals("Use PIN", shown.negativeButtonText?.toString())
        assertNotNull(launcher.crypto?.cipher, "bound to a cipher over the profile's key")

        launcher.pass()
        assertEquals(ProfileBiometricResult.Unlocked, result)
    }

    @Test
    fun `a pass whose CryptoObject was not unlocked does not open the profile`() {
        assertTrue(prompt.createKey(2))
        var result: ProfileBiometricResult? = null
        prompt.authenticate(2, "Kid") { result = it }
        launcher.pass(crypto = null)
        assertEquals(ProfileBiometricResult.Cancelled, result)

        prompt.authenticate(2, "Kid") { result = it }
        val uninitialised = BiometricPrompt.CryptoObject(Cipher.getInstance(ProfileUnlockTransformation))
        launcher.pass(crypto = uninitialised)
        assertEquals(ProfileBiometricResult.Cancelled, result, "a cipher that cannot encrypt was never unlocked")
    }

    @Test
    fun `a fingerprint enrolled after unlock was turned on invalidates the key, so no prompt and unlock off`() {
        assertTrue(prompt.createKey(2))
        keys.enrollNewFingerprint()
        assertTrue(!prompt.isKeyValid(2))

        var result: ProfileBiometricResult? = null
        prompt.authenticate(2, "Kid") { result = it }
        assertNull(launcher.info, "the system prompt is never shown")
        assertEquals(ProfileBiometricResult.KeyInvalidated, result)

        assertTrue(prompt.createKey(2), "re-enabling (after the PIN) makes a fresh key")
        assertTrue(prompt.isKeyValid(2))
    }

    @Test
    fun `a missing key, or a cancel, leaves the PIN`() {
        var result: ProfileBiometricResult? = null
        prompt.authenticate(3, "Guest") { result = it }
        assertEquals(ProfileBiometricResult.KeyInvalidated, result, "no key for this slot")

        assertTrue(prompt.createKey(3))
        prompt.authenticate(3, "Guest") { result = it }
        launcher.error()
        assertEquals(ProfileBiometricResult.Cancelled, result)

        prompt.deleteKey(3)
        assertTrue(!prompt.isKeyValid(3))
    }

    private class FakeKeys : ProfileUnlockKeys {
        private val keys = mutableMapOf<Int, SecretKey>()
        private val invalidated = mutableSetOf<Int>()

        override fun create(profileIndex: Int): Boolean {
            keys[profileIndex] = softwareKey()
            invalidated -= profileIndex
            return true
        }

        override fun openCipher(profileIndex: Int): ProfileUnlockCipher {
            val key = keys[profileIndex] ?: return ProfileUnlockCipher.Missing
            return openProfileUnlockCipher {
                if (profileIndex in invalidated) throw KeyPermanentlyInvalidatedException()
                encryptCipher(key)
            }
        }

        override fun delete(profileIndex: Int) {
            keys -= profileIndex
        }

        fun enrollNewFingerprint() {
            invalidated += keys.keys
        }
    }

    private class FakeLauncher : ProfileBiometricLauncher {
        var info: BiometricPrompt.PromptInfo? = null
        var crypto: BiometricPrompt.CryptoObject? = null
        private var callback: BiometricPrompt.AuthenticationCallback? = null

        override fun launch(
            info: BiometricPrompt.PromptInfo,
            crypto: BiometricPrompt.CryptoObject,
            callback: BiometricPrompt.AuthenticationCallback,
        ) {
            this.info = info
            this.crypto = crypto
            this.callback = callback
        }

        fun pass(crypto: BiometricPrompt.CryptoObject? = this.crypto) = checkNotNull(callback).onAuthenticationSucceeded(
            BiometricPrompt.AuthenticationResult(crypto, BiometricPrompt.AUTHENTICATION_RESULT_TYPE_BIOMETRIC),
        )

        fun error() = checkNotNull(callback).onAuthenticationError(BiometricPrompt.ERROR_NEGATIVE_BUTTON, "Use PIN")
    }

    private companion object {
        fun softwareKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

        fun encryptCipher(key: SecretKey): Cipher =
            Cipher.getInstance(ProfileUnlockTransformation).apply { init(Cipher.ENCRYPT_MODE, key) }
    }
}
