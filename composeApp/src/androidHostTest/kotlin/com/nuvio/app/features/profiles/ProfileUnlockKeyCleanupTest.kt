package com.nuvio.app.features.profiles

import android.app.Application
import androidx.startup.AppInitializer
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthStorage
import com.nuvio.app.core.network.ServerConfigurationStorage
import com.nuvio.app.core.storage.PlatformLocalAccountDataCleaner
import com.russhwolf.settings.SettingsInitializer
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * R6: a profile's key-store key goes whenever its biometric flag is turned off (the editor, an invalidated key, the
 * anonymous profile delete, both PIN clears and the pull prune all write that flag) and for every slot at sign-out.
 * The repository paths that need a server are covered in [ProfileCreationTest].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ProfileUnlockKeyCleanupTest {
    @BeforeTest
    fun initialize() {
        val context = RuntimeEnvironment.getApplication()
        ProfilePinCacheStorage.initialize(context)
        PlatformLocalAccountDataCleaner.initialize(context)
    }

    @Test
    fun `turning unlock off deletes the slot's key, turning it on keeps it`() = withRecordedUnlockKeys { keys ->
        ProfilePinCacheStorage.saveBiometricUnlock(3, true)
        assertTrue(keys.deleted.isEmpty(), "turning on never deletes the key it was just given")

        ProfilePinCacheStorage.saveBiometricUnlock(3, false)
        assertEquals(listOf(3), keys.deleted)
        assertTrue(!ProfilePinCacheStorage.loadBiometricUnlock(3))
    }

    @Test
    fun `the anonymous profile delete removes the key`() = withRecordedUnlockKeys { keys ->
        val context = RuntimeEnvironment.getApplication()
        AppInitializer.getInstance(context).initializeComponent(SettingsInitializer::class.java)
        AuthStorage.initialize(context)
        ServerConfigurationStorage.initialize(context)
        ProfileStorage.initialize(context)
        AuthStorage.clearAnonymousUserId()
        AuthRepository.reinitialize()
        AuthRepository.signInAnonymously()
        try {
            ProfilePinCacheStorage.saveBiometricUnlock(2, true)
            runBlocking { ProfileRepository.deleteProfile(2) }
            assertEquals(listOf(2), keys.deleted)
            assertTrue(!ProfilePinCacheStorage.loadBiometricUnlock(2))
        } finally {
            AuthStorage.clearAnonymousUserId()
            AuthRepository.reinitialize()
            ProfileRepository.clearInMemory()
        }
    }

    @Test
    fun `sign-out deletes the key of every profile slot`() = withRecordedUnlockKeys { keys ->
        (1..MAX_PROFILES).forEach { ProfilePinCacheStorage.saveBiometricUnlock(it, true) }
        PlatformLocalAccountDataCleaner.wipe()
        assertEquals((1..MAX_PROFILES).toList(), keys.deleted.sorted())
        (1..MAX_PROFILES).forEach { assertTrue(!ProfilePinCacheStorage.loadBiometricUnlock(it), "slot $it flag wiped") }
    }
}
