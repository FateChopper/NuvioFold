package com.nuvio.app.features.profiles

import android.app.Application
import android.content.Context
import android.hardware.biometrics.BiometricManager.Authenticators
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.fragment.app.FragmentActivity
import com.nuvio.app.core.ui.NuvioTheme
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.profile_biometric_toggle_description
import org.jetbrains.compose.resources.stringResource
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowBiometricManager
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** N6: fingerprint unlock for PIN profiles, with a fake system prompt standing in for BiometricPrompt. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ProfileBiometricUnlockTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val prompt = FakePrompt()
    private var unlocked = 0
    private val pins = mutableListOf<String>()

    @BeforeTest
    fun storage() {
        ProfilePinCacheStorage.initialize(RuntimeEnvironment.getApplication())
        preferences().edit().clear().commit()
    }

    @AfterTest
    fun reset() {
        preferences().edit().clear().commit()
        ShadowBiometricManager.reset()
    }

    @Test
    fun `a PIN profile with fingerprint on prompts once on open and unlocks without the PIN`() {
        ProfileRepository.setBiometricUnlock(Locked.profileIndex, true)
        showPinDialog(Locked)

        assertEquals(listOf("Kid"), prompt.asked, "the prompt opens by itself, once")
        prompt.answer(true)
        compose.waitForIdle()
        assertEquals(1, unlocked)
        assertTrue(pins.isEmpty(), "no PIN was checked")
    }

    @Test
    fun `a cancelled prompt leaves the keypad, and Use fingerprint asks again`() {
        ProfileRepository.setBiometricUnlock(Locked.profileIndex, true)
        showPinDialog(Locked)
        prompt.answer(false)
        compose.waitForIdle()
        assertEquals(0, unlocked)

        compose.onNodeWithTag(ProfileBiometricButtonTag).performScrollTo().performClick()
        assertEquals(2, prompt.asked.size, "Use fingerprint reopens the prompt")
        prompt.answer(false)

        listOf("1", "2", "3", "4").forEach { compose.onNodeWithText(it).performScrollTo().performClick() }
        compose.waitForIdle()
        assertEquals(listOf("1234"), pins, "the PIN still unlocks")
        assertEquals(1, unlocked)
    }

    @Test
    fun `no prompt and no button when fingerprint is off, the profile has no PIN, or the device cannot prompt`() {
        showPinDialog(Locked)
        assertTrue(prompt.asked.isEmpty())
        compose.onNodeWithTag(ProfileBiometricButtonTag).assertDoesNotExist()

        // A flag left over on a profile whose PIN was removed elsewhere does nothing.
        ProfileRepository.setBiometricUnlock(Open.profileIndex, true)
        assertTrue(!ProfileRepository.isBiometricUnlockEnabled(Open))
        ProfileRepository.setBiometricUnlock(Locked.profileIndex, true)
        assertTrue(ProfileRepository.isBiometricUnlockEnabled(Locked))
    }

    @Test
    fun `a key invalidated by a newly enrolled fingerprint turns unlock off before any prompt, PIN only`() {
        ProfileRepository.setBiometricUnlock(Locked.profileIndex, true)
        prompt.validKeys.clear() // Android invalidated the key when a fingerprint was added
        showPinDialog(Locked)

        assertTrue(prompt.asked.isEmpty(), "no prompt: the new fingerprint cannot open the profile")
        compose.onNodeWithTag(ProfileBiometricButtonTag).assertDoesNotExist()
        assertTrue(!ProfileRepository.isBiometricUnlockEnabled(Locked), "the switch is off for this profile")
        assertTrue(preferences().all.isEmpty(), "the flag is gone")
        assertEquals(listOf(Locked.profileIndex), prompt.deleted, "the dead key is deleted")

        listOf("1", "2", "3", "4").forEach { compose.onNodeWithText(it).performScrollTo().performClick() }
        compose.waitForIdle()
        assertEquals(1, unlocked, "the PIN still unlocks")
    }

    @Test
    fun `a prompt that finds the key invalidated turns unlock off and hides Use fingerprint`() {
        ProfileRepository.setBiometricUnlock(Locked.profileIndex, true)
        showPinDialog(Locked)
        compose.onNodeWithTag(ProfileBiometricButtonTag).assertExists()

        prompt.answer(ProfileBiometricResult.KeyInvalidated)
        compose.waitForIdle()
        assertEquals(0, unlocked)
        assertTrue(!ProfileRepository.isBiometricUnlockEnabled(Locked))
        compose.onNodeWithTag(ProfileBiometricButtonTag).assertDoesNotExist()
    }

    @Test
    fun `turning unlock back on after the PIN makes a fresh key, and off deletes it`() {
        prompt.validKeys.clear()
        assertTrue(prompt.turnOnBiometricUnlock(Locked.profileIndex))
        assertTrue(prompt.isKeyValid(Locked.profileIndex), "a fresh key")
        assertTrue(ProfileRepository.isBiometricUnlockEnabled(Locked))

        prompt.turnOffBiometricUnlock(Locked.profileIndex)
        assertTrue(!ProfileRepository.isBiometricUnlockEnabled(Locked))
        assertEquals(listOf(Locked.profileIndex), prompt.deleted)

        val noKeyStore = object : ProfileBiometricPrompt by prompt {
            override fun createKey(profileIndex: Int) = false
        }
        assertTrue(!noKeyStore.turnOnBiometricUnlock(Locked.profileIndex))
        assertTrue(preferences().all.isEmpty(), "no key, no flag")
    }

    @Test
    fun `the PIN dialogs that change or remove a PIN never offer fingerprint`() {
        ProfileRepository.setBiometricUnlock(Locked.profileIndex, true)
        compose.setContent {
            NuvioTheme(darkTheme = true) {
                CompositionLocalProvider(LocalProfileBiometricPromptOverride provides prompt) {
                    PinSetupDialog(profileIndex = Locked.profileIndex, hasExistingPin = true, onDone = {}, onDismiss = {})
                }
            }
        }
        compose.waitForIdle()
        assertTrue(prompt.asked.isEmpty())
        compose.onNodeWithTag(ProfileBiometricButtonTag).assertDoesNotExist()
    }

    @Test
    fun `only a true flag is stored, never a PIN or biometric data`() {
        ProfileRepository.setBiometricUnlock(Locked.profileIndex, true)
        assertEquals(mapOf("profile_biometric_unlock_2" to true), preferences().all)
        ProfileRepository.setBiometricUnlock(Locked.profileIndex, false)
        assertTrue(preferences().all.isEmpty(), "off removes the key")
    }

    @Test
    fun `a strong biometric only, never the screen lock, with Use PIN as the way back`() {
        assertEquals(Authenticators.BIOMETRIC_STRONG, ProfileBiometricAuthenticators)
        val info = profileBiometricPromptInfo(title = "Unlock profile", profileName = "Kid", usePin = "Use PIN")
        assertEquals(Authenticators.BIOMETRIC_STRONG, info.allowedAuthenticators)
        assertEquals(0, info.allowedAuthenticators and Authenticators.DEVICE_CREDENTIAL, "no device credential")
        assertTrue(!info.isDeviceCredentialAllowed)
        assertEquals("Use PIN", info.negativeButtonText?.toString(), "the negative button returns to the app PIN")
        assertEquals("Kid", info.subtitle?.toString())
    }

    @Test
    fun `a device with a screen lock but no strong biometric gets no prompt, so the PIN keypad only`() {
        val activity = Robolectric.buildActivity(FragmentActivity::class.java).setup().get()
        val asked = mutableListOf<Int>()
        // A phone with a PIN/pattern screen lock and at most a weak face unlock.
        val screenLockOnly = ProfileBiometricCapability { authenticators ->
            asked += authenticators
            authenticators == Authenticators.BIOMETRIC_WEAK || authenticators and Authenticators.DEVICE_CREDENTIAL != 0
        }
        assertNull(platformProfileBiometricPrompt(activity, screenLockOnly, "Unlock profile", "Use PIN"))
        assertEquals(listOf(Authenticators.BIOMETRIC_STRONG), asked, "only a strong biometric is asked for")

        val strong = ProfileBiometricCapability { it == Authenticators.BIOMETRIC_STRONG }
        assertNotNull(platformProfileBiometricPrompt(activity, strong, "Unlock profile", "Use PIN"))
    }

    @Test
    fun `the toggle description names the fingerprint only, never the screen lock`() {
        var text = ""
        compose.setContent { text = stringResource(Res.string.profile_biometric_toggle_description) }
        compose.waitForIdle()
        assertEquals("On this device, your fingerprint can open this profile instead of the PIN. The PIN still works.", text)
        assertTrue("screen lock" !in text)
    }

    @Test
    fun `the platform prompt exists only in a FragmentActivity that can authenticate`() {
        assertNull(platformPromptIn(Robolectric.buildActivity(ComponentActivity::class.java).setup().get()))

        val activity = Robolectric.buildActivity(FragmentActivity::class.java).setup().get()
        val manager: ShadowBiometricManager =
            Shadow.extract(activity.getSystemService(android.hardware.biometrics.BiometricManager::class.java))
        manager.setCanAuthenticate(false)
        assertNull(platformPromptIn(activity), "no enrolled strong biometric")

        val enrolled = Robolectric.buildActivity(FragmentActivity::class.java).setup().get()
        manager.setCanAuthenticate(true)
        manager.setAuthenticatorType(Authenticators.BIOMETRIC_STRONG)
        assertNotNull(platformPromptIn(enrolled))
    }

    private fun platformPromptIn(activity: ComponentActivity): ProfileBiometricPrompt? {
        var result: ProfileBiometricPrompt? = null
        var composed = false
        activity.setContent {
            result = rememberPlatformProfileBiometricPrompt()
            composed = true
        }
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(composed)
        return result
    }

    private fun showPinDialog(profile: NuvioProfile) {
        compose.setContent {
            NuvioTheme(darkTheme = true) {
                CompositionLocalProvider(LocalProfileBiometricPromptOverride provides prompt) {
                    PinEntryDialog(
                        profileName = profile.name,
                        onVerify = { pin -> pins += pin; PinVerifyResult(unlocked = pin == "1234") },
                        onVerified = { unlocked++ },
                        onDismiss = {},
                        biometricUnlock = rememberProfileBiometricUnlock(profile) { unlocked++ },
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun preferences() =
        RuntimeEnvironment.getApplication().getSharedPreferences("nuvio_profile_pin_cache", Context.MODE_PRIVATE)

    /** Records each prompt and lets the test answer it, as the system prompt would; keys are a set of valid slots. */
    private class FakePrompt : ProfileBiometricPrompt {
        val asked = mutableListOf<String>()
        val validKeys = mutableSetOf(Locked.profileIndex)
        val deleted = mutableListOf<Int>()
        private var pending: ((ProfileBiometricResult) -> Unit)? = null

        override fun authenticate(profileIndex: Int, profileName: String, onResult: (ProfileBiometricResult) -> Unit) {
            asked += profileName
            pending = onResult
        }

        override fun isKeyValid(profileIndex: Int) = profileIndex in validKeys

        override fun createKey(profileIndex: Int): Boolean {
            validKeys += profileIndex
            return true
        }

        override fun deleteKey(profileIndex: Int) {
            deleted += profileIndex
            validKeys -= profileIndex
        }

        fun answer(passed: Boolean) = answer(if (passed) ProfileBiometricResult.Unlocked else ProfileBiometricResult.Cancelled)

        fun answer(result: ProfileBiometricResult) {
            checkNotNull(pending) { "no prompt is open" }.invoke(result)
            pending = null
        }
    }

    private companion object {
        val Locked = NuvioProfile(profileIndex = 2, name = "Kid", pinEnabled = true)
        val Open = NuvioProfile(profileIndex = 3, name = "Guest", pinEnabled = false)
    }
}
