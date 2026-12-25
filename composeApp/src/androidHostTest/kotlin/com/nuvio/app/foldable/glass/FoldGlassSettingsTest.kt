package com.nuvio.app.foldable.glass

import android.app.Application
import com.nuvio.app.features.player.PlayerSettingsStorage
import com.nuvio.app.features.profiles.ProfileRepository
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The glass preference through the real device-local record (`fold_device_settings`). A new store is a reload. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FoldGlassSettingsTest {
    private fun reloaded() = FoldGlassSettingsStore(PlayerSettingsStorage::loadFoldDeviceSettings, PlayerSettingsStorage::saveFoldDeviceSettings)

    @BeforeTest
    fun initialize() = PlayerSettingsStorage.initialize(RuntimeEnvironment.getApplication())

    @AfterTest
    fun reset() {
        PlayerSettingsStorage.saveFoldDeviceSettings("")
        ProfileRepository.selectProfile(1)
    }

    @Test
    fun `a round trip survives a reload`() {
        reloaded().setPreference(FoldGlassPreference.Solid)

        assertEquals(FoldGlassPreference.Solid, reloaded().preference.value)
    }

    @Test
    fun `the app-wide settings object writes the device record`() {
        FoldGlassSettings.setPreference(FoldGlassPreference.Frosted)

        assertEquals(FoldGlassPreference.Frosted, FoldGlassSettings.preference.value)
        assertEquals(FoldGlassPreference.Frosted, reloaded().preference.value)
        FoldGlassSettings.setPreference(FoldGlassPreference.Liquid)
    }

    @Test
    fun `calm glass is on until turned off, and each setting keeps the other`() {
        assertTrue(reloaded().calmWhileScrolling.value)

        reloaded().setPreference(FoldGlassPreference.Frosted)
        reloaded().setCalmWhileScrolling(false)

        assertEquals(false, reloaded().calmWhileScrolling.value)
        assertEquals(FoldGlassPreference.Frosted, reloaded().preference.value)
    }

    @Test
    fun `a profile switch keeps the value`() {
        ProfileRepository.selectProfile(1)
        reloaded().setPreference(FoldGlassPreference.Frosted)

        ProfileRepository.selectProfile(2)

        assertEquals(FoldGlassPreference.Frosted, reloaded().preference.value)
    }

    @Test
    fun `a garbled value reads as Liquid`() {
        PlayerSettingsStorage.saveFoldDeviceSettings("{\"glass\":")
        assertEquals(FoldGlassPreference.Liquid, reloaded().preference.value)

        PlayerSettingsStorage.saveFoldDeviceSettings("{\"glass\":\"mirror\"}")
        assertEquals(FoldGlassPreference.Liquid, reloaded().preference.value)
    }

    @Test
    fun `writing the preference keeps the record's other keys`() {
        PlayerSettingsStorage.saveFoldDeviceSettings("{\"future\":\"kept\"}")

        reloaded().setPreference(FoldGlassPreference.Solid)

        val record = PlayerSettingsStorage.loadFoldDeviceSettings().orEmpty()
        assertTrue("\"future\":\"kept\"" in record, record)
        assertTrue("\"glass\":\"solid\"" in record, record)
    }
}
