package com.nuvio.app.features.settings

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.player.PlayerSettingsUiState
import com.nuvio.app.features.player.upscale.UpscaleMode
import com.nuvio.app.features.player.upscale.UpscaleSettings
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w384dp-h832dp")
class UpscaleSettingsTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `choosing a mode shows its limits, saves it and closes the dialog`() {
        var saved: String? = null
        UpscaleSettings.attach(savedMode = { null }) { saved = it }
        compose.setContent {
            NuvioTheme { PlaybackVideoSettings(isTablet = false, settings = PlayerSettingsUiState()) }
        }
        compose.onNodeWithText("AI upscaling").performClick()
        compose.onNodeWithText("HDR and Dolby Vision", substring = true).assertIsDisplayed()

        compose.onNodeWithText("Balanced").performClick()

        assertEquals("Auto", saved)
        assertEquals(UpscaleMode.Auto, UpscaleSettings.mode)
        compose.onNodeWithText("HDR and Dolby Vision", substring = true).assertDoesNotExist()
    }
}
