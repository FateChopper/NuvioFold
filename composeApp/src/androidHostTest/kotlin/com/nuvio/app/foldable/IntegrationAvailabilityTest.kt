package com.nuvio.app.foldable

import android.app.Application
import android.content.Context
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.startup.AppInitializer
import com.nuvio.app.core.network.ServerCapabilities
import com.nuvio.app.core.network.ServerConfiguration
import com.nuvio.app.core.network.ServerConfigurationRepository
import com.nuvio.app.core.network.ServerConfigurationStorage
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.mdblist.MdbListSettingsRepository
import com.nuvio.app.features.mdblist.MdbListSettingsStorage
import com.nuvio.app.features.settings.TrackingProviderCards
import com.nuvio.app.features.settings.mdbListSettingsContent
import com.nuvio.app.features.settings.trackingSettingsContent
import com.nuvio.app.features.simkl.SimklAuthUiState
import com.nuvio.app.features.tracking.TrackingProviderId
import com.nuvio.app.features.tracking.TrackingSettingsUiState
import com.nuvio.app.features.trakt.TraktAuthUiState
import com.russhwolf.settings.SettingsInitializer
import org.junit.Assume.assumeFalse
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** With the host's blank build config, integrations that need a built-in app key explain themselves. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class IntegrationAvailabilityTest {
    @get:Rule
    val compose = createComposeRule()

    @AfterTest
    fun clearMdbListSettings() {
        clearMdbListStorage()
    }

    @Test
    fun `no built-in integration is configured`() {
        BuiltInIntegration.entries.forEach { assertFalse(it.isConfigured(), "$it is configured") }
    }

    @Test
    fun `only mdblist can still connect as a tracking source`() {
        assertFalse(TrackingProviderId.TRAKT.canConnectInThisBuild())
        assertFalse(TrackingProviderId.SIMKL.canConnectInThisBuild())
        assertTrue(TrackingProviderId.MDBLIST.canConnectInThisBuild())
    }

    @Test
    @Config(qualifiers = TallWindow) // the Trakt keys card (r012) pushes the later cards below a phone screen
    fun `trakt and simkl explain they are unavailable instead of offering connect`() {
        compose.setContent {
            NuvioTheme {
                TrackingProviderCards(
                    isTablet = false,
                    traktUiState = TraktAuthUiState(credentialsConfigured = BuiltInIntegration.Trakt.isConfigured()),
                    simklUiState = SimklAuthUiState(credentialsConfigured = BuiltInIntegration.Simkl.isConfigured()),
                )
            }
        }
        val headers = compose.onAllNodesWithText("Not available in this build")
        val cards = headers.fetchSemanticsNodes().size
        repeat(cards) { headers[it].performClick() }

        compose.onNodeWithText("Needs a Trakt app key, which this build doesn't include.").assertExists()
        compose.onNodeWithText("Needs a Simkl app key, which this build doesn't include.").assertExists()
        assertEquals(cards, headers.fetchSemanticsNodes().size, "each expanded card says it once")
        compose.onNodeWithText("Connect Trakt").assertDoesNotExist()
        compose.onNodeWithText("Connect Simkl").assertDoesNotExist()
    }

    @Test
    fun `the mdblist api key still saves`() {
        clearMdbListStorage()
        compose.setContent {
            NuvioTheme {
                LazyColumn { mdbListSettingsContent(isTablet = false, settings = MdbListSettingsRepository.snapshot()) }
            }
        }

        compose.onNode(hasSetTextAction()).performTextInput("user-key")
        compose.onNodeWithText("Save").performSemanticsAction(SemanticsActions.OnClick)

        compose.runOnIdle { assertEquals("user-key", MdbListSettingsRepository.snapshot().apiKey) }
    }

    @Test
    @Config(qualifiers = TallWindow) // the Trakt keys card (r012) pushes the later cards below a phone screen
    fun `the data source note follows a server switch while the page is shown`() {
        val context = RuntimeEnvironment.getApplication()
        AppInitializer.getInstance(context).initializeComponent(SettingsInitializer::class.java)
        ServerConfigurationStorage.initialize(context)
        ServerConfigurationRepository.useOfficial()
        assumeFalse(ServerConfigurationRepository.active.value.supportsAccountSignIn())
        compose.setContent {
            NuvioTheme {
                LazyColumn {
                    trackingSettingsContent(
                        isTablet = false,
                        traktUiState = TraktAuthUiState(),
                        simklUiState = SimklAuthUiState(),
                        settingsUiState = TrackingSettingsUiState(),
                        commentsEnabled = false,
                        onCommentsEnabledChange = {},
                        mdbListConnected = false,
                    )
                }
            }
        }
        compose.onAllNodesWithText(GUEST_NOTE, substring = true).onFirst().assertExists()

        try {
            compose.runOnIdle {
                val ownServer = ServerConfiguration(
                    backendUrl = "https://nuvio.example.test",
                    publishableKey = "test-publishable-key",
                    capabilities = ServerCapabilities(emailPasswordAuth = true, tvLogin = false),
                    isCustom = true,
                )
                assertTrue(ServerConfigurationRepository.saveCustom(ownServer))
            }

            compose.onAllNodesWithText(GUEST_NOTE, substring = true).assertCountEquals(0)
            compose.onAllNodesWithText("(on this device)", substring = true).onFirst().assertExists()
        } finally {
            ServerConfigurationRepository.useOfficial()
        }
    }

    private companion object {
        const val GUEST_NOTE = "Saved on this device"
        const val TallWindow = "w411dp-h1600dp"
    }

    private fun clearMdbListStorage() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("nuvio_mdblist_settings", Context.MODE_PRIVATE).edit().clear().commit()
        MdbListSettingsStorage.initialize(context)
        MdbListSettingsRepository.onProfileChanged()
    }
}
