package com.nuvio.app.features.profiles

import androidx.compose.runtime.Composable

/** iOS has no profile biometric unlock yet: the PIN keypad alone. */
@Composable
internal actual fun rememberPlatformProfileBiometricPrompt(): ProfileBiometricPrompt? = null
