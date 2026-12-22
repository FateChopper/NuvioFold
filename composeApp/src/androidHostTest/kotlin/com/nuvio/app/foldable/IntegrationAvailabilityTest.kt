package com.nuvio.app.foldable

import android.app.Application
import android.content.Context
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.mdblist.MdbListSettingsRepository
import com.nuvio.app.features.mdblist.MdbListSettingsStorage
import com.nuvio.app.features.settings.TrackingProviderCards
import com.nuvio.app.features.settings.mdbListSettingsContent
import com.nuvio.app.features.simkl.SimklAuthUiState
import com.nuvio.app.features.trakt.TraktAuthUiState
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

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
        repeat(headers.fetchSemanticsNodes().size) { headers[it].performClick() }

        compose.onNodeWithText("Not available in this build (needs a Trakt app key).").assertExists()
        compose.onNodeWithText("Not available in this build (needs a Simkl app key).").assertExists()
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

    private fun clearMdbListStorage() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("nuvio_mdblist_settings", Context.MODE_PRIVATE).edit().clear().commit()
        MdbListSettingsStorage.initialize(context)
        MdbListSettingsRepository.onProfileChanged()
    }
}
