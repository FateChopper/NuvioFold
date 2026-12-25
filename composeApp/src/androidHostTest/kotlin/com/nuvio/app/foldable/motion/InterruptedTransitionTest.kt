package com.nuvio.app.foldable.motion

import android.app.Application
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText as showsText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.App
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthState
import com.nuvio.app.core.network.NetworkCondition
import com.nuvio.app.core.network.NetworkStatusRepository
import com.nuvio.app.core.network.NetworkStatusUiState
import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.foldable.screens.FoldDevice
import com.nuvio.app.foldable.screens.FoldWindow
import com.nuvio.app.foldable.screens.asGuest
import com.nuvio.app.foldable.screens.initializeAppPlatforms
import com.nuvio.app.foldable.screens.pickTheme
import com.nuvio.app.foldable.screens.installFixtureAddon
import com.nuvio.app.foldable.screens.showApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InterruptedTransitionTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun `a title page keeps its content while another title loads`() = onCover {
        showApp()
        compose.onAllNodes(hasContentDescription("Paper Harbor") and hasClickAction())[0].performClick()
        advanceUntil { hasText("No streams") }
        advance(1_500)
        MetaDetailsRepository.load("movie", "tt9999999")
        advance(200)
        assertTrue(hasText("No streams"), "the page under the opening title went blank")
    }

    @Test
    fun `losing the network while Home opens never leaves the launch screen stuck`() = asGuest {
        runBlocking {
            listOf("Alex", "Sam").forEach { ProfileRepository.createProfile(name = it, avatarColorHex = "#1E88E5") }
        }
        initializeAppPlatforms()
        installFixtureAddon()
        pickTheme()
        onCover {
            show { App() }
            advanceUntil { hasText("Who's watching?") }
            advance(1_200)
            choose("Alex")
            advanceUntil(timeoutMs = 30_000) { homeShown() }
            AuthRepository.setForTest("_state", AuthState.Loading)
            NetworkStatusRepository.setForTest("_uiState", NetworkStatusUiState(NetworkCondition.NoInternet))
            advance(3_000)
            assertTrue(hasText("Who's watching?"), "the change did not bring the picker back, so this proves nothing")
            choose("Alex")
            advanceUntil(timeoutMs = 30_000) { homeShown() && !hasText("Who's watching?") }
        }
    }

    private fun choose(name: String) = compose.onAllNodes(showsText(name))[0].performClick()

    private fun homeShown() = compose.onAllNodes(hasContentDescription("Home")).fetchSemanticsNodes().isNotEmpty()

    private fun onCover(block: FoldWindow.() -> Unit) =
        FoldWindow(compose, publisher, FoldDevice.FoldCover).use { it.block() }

    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> Any.setForTest(field: String, value: T) {
        val flow = javaClass.getDeclaredField(field).apply { isAccessible = true }.get(this) as MutableStateFlow<T>
        flow.value = value
    }
}
