package com.nuvio.app.features.profiles

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.profile_biometric_use
import org.jetbrains.compose.resources.stringResource

/** How a biometric prompt ended. */
internal enum class ProfileBiometricResult {
    /** The person passed it, and the profile's key was unlocked. */
    Unlocked,

    /** Cancelled, "Use PIN", lockout or a failed read: the keypad stays. */
    Cancelled,

    /** The profile's key is missing or was invalidated (a new fingerprint was enrolled): unlock turns off. */
    KeyInvalidated,
}

/**
 * The device's own biometric prompt (N6), bound to a per-profile key in the platform key store. It only answers
 * whether the person passed it: nothing about the biometric is seen, kept or logged here, and no PIN is stored.
 */
internal interface ProfileBiometricPrompt {
    /** Shows the system prompt for the profile in [profileIndex], called [profileName]. */
    fun authenticate(profileIndex: Int, profileName: String, onResult: (ProfileBiometricResult) -> Unit)

    /** Whether [profileIndex]'s key exists and is still valid; false once a new biometric was enrolled. */
    fun isKeyValid(profileIndex: Int): Boolean

    /** Creates a fresh key for [profileIndex], once its PIN has been checked. False if the device cannot. */
    fun createKey(profileIndex: Int): Boolean

    /** Deletes [profileIndex]'s key, when unlock is turned off. */
    fun deleteKey(profileIndex: Int)
}

/**
 * Whether [profile] may use biometric unlock on this device now. A flag whose key is gone or invalidated (a new
 * fingerprint was enrolled since it was turned on) is turned off here, so only the PIN opens it, and turning it
 * back on needs the PIN again.
 */
internal fun ProfileBiometricPrompt.reconcileBiometricUnlock(profile: NuvioProfile): Boolean {
    if (!ProfileRepository.isBiometricUnlockEnabled(profile)) return false
    if (isKeyValid(profile.profileIndex)) return true
    turnOffBiometricUnlock(profile.profileIndex)
    return false
}

/**
 * Turns biometric unlock on for [profileIndex] once its PIN has been checked: a fresh key, bound to the biometrics
 * enrolled now, so one added later invalidates it. The flag stays off if no key could be made.
 */
internal fun ProfileBiometricPrompt.turnOnBiometricUnlock(profileIndex: Int): Boolean {
    val created = createKey(profileIndex)
    ProfileRepository.setBiometricUnlock(profileIndex, created)
    return created
}

internal fun ProfileBiometricPrompt.turnOffBiometricUnlock(profileIndex: Int) {
    ProfileRepository.setBiometricUnlock(profileIndex, false)
    deleteKey(profileIndex)
}

/** Replaces the platform prompt (tests); null keeps the platform's. */
internal val LocalProfileBiometricPromptOverride = staticCompositionLocalOf<ProfileBiometricPrompt?> { null }

/** The platform prompt, or null where the device has no enrolled strong biometric, or no prompt at all (iOS). */
@Composable
internal expect fun rememberPlatformProfileBiometricPrompt(): ProfileBiometricPrompt?

@Composable
internal fun rememberProfileBiometricPrompt(): ProfileBiometricPrompt? =
    LocalProfileBiometricPromptOverride.current ?: rememberPlatformProfileBiometricPrompt()

/**
 * Starts the biometric unlock of [profile], or null when it is not offered: the profile has no PIN, its biometric
 * toggle is off on this device, its key was invalidated (which turns the toggle off), or the device cannot prompt. [onUnlocked] runs once the prompt passes; a cancel or a
 * failure leaves the PIN keypad, so the PIN always remains a way in.
 */
@Composable
internal fun rememberProfileBiometricUnlock(profile: NuvioProfile, onUnlocked: () -> Unit): (() -> Unit)? {
    val prompt = rememberProfileBiometricPrompt() ?: return null
    val enabled = remember(prompt, profile.profileIndex, profile.pinEnabled) {
        mutableStateOf(prompt.reconcileBiometricUnlock(profile))
    }
    if (!enabled.value) return null
    val unlocked by rememberUpdatedState(onUnlocked)
    return remember(prompt, profile.profileIndex, profile.name) {
        {
            prompt.authenticate(profile.profileIndex, profile.name) { result ->
                when (result) {
                    ProfileBiometricResult.Unlocked -> unlocked()
                    ProfileBiometricResult.Cancelled -> Unit
                    ProfileBiometricResult.KeyInvalidated -> {
                        prompt.turnOffBiometricUnlock(profile.profileIndex)
                        enabled.value = false
                    }
                }
            }
        }
    }
}

/** Opens the prompt once when a PIN entry with [biometricUnlock] appears, so a finger is all it takes. */
@Composable
internal fun AutoPromptBiometricUnlock(biometricUnlock: (() -> Unit)?) {
    if (biometricUnlock == null) return
    LaunchedEffect(Unit) { biometricUnlock() }
}

internal const val ProfileBiometricButtonTag = "profile-biometric-unlock"

/** "Use fingerprint" under a PIN entry: reopens the prompt after a cancel. A 48 dp target. */
@Composable
internal fun ProfileBiometricButton(onClick: () -> Unit, color: Color, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Fingerprint, contentDescription = null, tint = color, modifier = Modifier.size(22.dp))
        Text(
            text = stringResource(Res.string.profile_biometric_use),
            style = MaterialTheme.typography.bodyMedium,
            color = color,
            fontWeight = FontWeight.Medium,
        )
    }
}
