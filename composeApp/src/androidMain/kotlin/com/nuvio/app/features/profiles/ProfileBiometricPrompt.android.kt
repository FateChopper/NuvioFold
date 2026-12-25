package com.nuvio.app.features.profiles

import android.content.Context
import android.content.ContextWrapper
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import javax.crypto.Cipher
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.profile_biometric_prompt_title
import nuvio.composeapp.generated.resources.profile_biometric_use_pin
import org.jetbrains.compose.resources.stringResource

/**
 * A strong (class 3) biometric only, on every API level. The phone's screen lock never opens a PIN profile: the
 * prompt's negative button, "Use PIN", returns to the profile's own keypad, so the app PIN is the only fallback.
 */
internal const val ProfileBiometricAuthenticators: Int = BIOMETRIC_STRONG

/** Whether the device can authenticate with exactly the given authenticators. A seam for host tests. */
internal fun interface ProfileBiometricCapability {
    fun canAuthenticate(authenticators: Int): Boolean
}

private fun FragmentActivity.biometricCapability() = ProfileBiometricCapability { authenticators ->
    BiometricManager.from(this).canAuthenticate(authenticators) == BiometricManager.BIOMETRIC_SUCCESS
}

/** The system prompt's content: biometric only, with "Use PIN" as its required negative button. */
internal fun profileBiometricPromptInfo(title: String, profileName: String, usePin: String): BiometricPrompt.PromptInfo =
    BiometricPrompt.PromptInfo.Builder()
        .setTitle(title)
        .setSubtitle(profileName)
        .setAllowedAuthenticators(ProfileBiometricAuthenticators)
        .setConfirmationRequired(false)
        .setNegativeButtonText(usePin)
        .build()

@Composable
internal actual fun rememberPlatformProfileBiometricPrompt(): ProfileBiometricPrompt? {
    val context = LocalContext.current
    val title = stringResource(Res.string.profile_biometric_prompt_title)
    val usePin = stringResource(Res.string.profile_biometric_use_pin)
    return remember(context, title, usePin) {
        val activity = context.findFragmentActivity() ?: return@remember null
        platformProfileBiometricPrompt(activity, activity.biometricCapability(), title, usePin)
    }
}

/**
 * The prompt for [activity], or null when the device has no enrolled strong biometric. A device with only a screen
 * lock (or only a weak face unlock) gets null, so the PIN keypad alone.
 */
internal fun platformProfileBiometricPrompt(
    activity: FragmentActivity,
    capability: ProfileBiometricCapability,
    title: String,
    usePin: String,
    keys: ProfileUnlockKeys = AndroidKeyStoreProfileUnlockKeys,
): ProfileBiometricPrompt? {
    if (!capability.canAuthenticate(ProfileBiometricAuthenticators)) return null
    return AndroidProfileBiometricPrompt(
        keys = keys,
        launcher = activity.biometricLauncher(),
        isGone = { activity.isFinishing || activity.isDestroyed },
        title = title,
        usePin = usePin,
    )
}

/** Shows the system prompt. A seam so host tests can answer it as Android would. */
internal fun interface ProfileBiometricLauncher {
    fun launch(
        info: BiometricPrompt.PromptInfo,
        crypto: BiometricPrompt.CryptoObject,
        callback: BiometricPrompt.AuthenticationCallback,
    )
}

private fun FragmentActivity.biometricLauncher() = ProfileBiometricLauncher { info, crypto, callback ->
    BiometricPrompt(this, ContextCompat.getMainExecutor(this), callback).authenticate(info, crypto)
}

/**
 * The profile's prompt, bound to a CryptoObject over its key-store key. Android only unlocks that key for a strong
 * biometric enrolled when the key was made, so a fingerprint added later cannot open the profile: the key is then
 * invalidated, unlock turns off, and only the PIN (which turns it back on) works. The callbacks carry no biometric
 * data and nothing from them is logged.
 */
internal class AndroidProfileBiometricPrompt(
    private val keys: ProfileUnlockKeys,
    private val launcher: ProfileBiometricLauncher,
    private val isGone: () -> Boolean,
    private val title: String,
    private val usePin: String,
) : ProfileBiometricPrompt {
    override fun authenticate(profileIndex: Int, profileName: String, onResult: (ProfileBiometricResult) -> Unit) {
        if (isGone()) return onResult(ProfileBiometricResult.Cancelled)
        val cipher = when (val opened = keys.openCipher(profileIndex)) {
            is ProfileUnlockCipher.Ready -> opened.cipher
            ProfileUnlockCipher.Invalidated, ProfileUnlockCipher.Missing -> return onResult(ProfileBiometricResult.KeyInvalidated)
        }
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onResult(
                if (result.cryptoObject?.cipher.unlocksProfileKey()) ProfileBiometricResult.Unlocked else ProfileBiometricResult.Cancelled,
            )

            // Cancel, "Use PIN", lockout or no hardware: back to the keypad. A single failed read keeps the prompt.
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) =
                onResult(ProfileBiometricResult.Cancelled)
        }
        launcher.launch(profileBiometricPromptInfo(title, profileName, usePin), BiometricPrompt.CryptoObject(cipher), callback)
    }

    override fun isKeyValid(profileIndex: Int): Boolean = keys.openCipher(profileIndex) is ProfileUnlockCipher.Ready

    override fun createKey(profileIndex: Int): Boolean =
        keys.create(profileIndex) && keys.openCipher(profileIndex) is ProfileUnlockCipher.Ready

    override fun deleteKey(profileIndex: Int) = keys.delete(profileIndex)
}

/** The prompt passed only if the key it unlocked can actually encrypt; a cipher the prompt did not unlock throws. */
private fun Cipher?.unlocksProfileKey(): Boolean =
    this != null && runCatching { doFinal(ProfileUnlockProbe) }.isSuccess

private val ProfileUnlockProbe = byteArrayOf(0x4E, 0x75, 0x76, 0x69, 0x6F)

private tailrec fun Context.findFragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.findFragmentActivity()
    else -> null
}
