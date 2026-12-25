package com.nuvio.app.core.storage

import android.app.Application
import android.content.Context
import com.nuvio.app.features.collection.CollectionStorage
import com.nuvio.app.features.player.PlayerSettingsStorage
import com.nuvio.app.features.profiles.MAX_PROFILES
import com.nuvio.app.features.profiles.ProfilePinCacheStorage
import com.nuvio.app.features.profiles.ProfileRepository
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * R5: iOS removes the account's NSUserDefaults key by key at sign-out. The round-20 keys (N6 fingerprint flag, N7
 * folder snapshot, N8 night schedule) are written here through the real storages, under the same names iOS uses,
 * and each must be on the wipe list, for every profile slot.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AccountDefaultsWipeKeysTest {
    private val files = listOf("nuvio_collections", "nuvio_player_settings", "nuvio_profile_pin_cache")

    @BeforeTest
    fun initialize() {
        val context = RuntimeEnvironment.getApplication()
        clear()
        CollectionStorage.initialize(context)
        PlayerSettingsStorage.initialize(context)
        ProfilePinCacheStorage.initialize(context)
    }

    @AfterTest
    fun clear() {
        files.forEach { preferences(it).edit().clear().commit() }
    }

    @Test
    fun `the fingerprint flag, folder snapshot and night schedule are wiped for every profile`() {
        val profile = ProfileRepository.activeProfileId
        CollectionStorage.saveFolderSnapshot("{}")
        PlayerSettingsStorage.saveNightModeSchedule("{}")
        ProfilePinCacheStorage.saveBiometricUnlock(profile, true)
        ProfilePinCacheStorage.saveBiometricUnlock(MAX_PROFILES, true)

        val written = files.flatMap { preferences(it).all.keys }.toSet()
        val expected = setOf(
            "folder_snapshot_$profile",
            "night_mode_schedule_$profile",
            "profile_biometric_unlock_$profile",
            "profile_biometric_unlock_$MAX_PROFILES",
        )
        assertTrue(written.containsAll(expected), "the storages write these names: $written")

        val wiped = AccountDefaultsWipeKeys.keys(MAX_PROFILES).toSet()
        val missed = written - wiped
        assertTrue(missed.isEmpty(), "keys the iOS sign-out wipe would leave behind: $missed")
        (1..MAX_PROFILES).forEach { slot ->
            listOf("folder_snapshot_$slot", "night_mode_schedule_$slot", "profile_biometric_unlock_$slot").forEach {
                assertTrue(it in wiped, "$it is wiped")
            }
        }
    }

    private fun preferences(name: String) =
        RuntimeEnvironment.getApplication().getSharedPreferences(name, Context.MODE_PRIVATE)
}
