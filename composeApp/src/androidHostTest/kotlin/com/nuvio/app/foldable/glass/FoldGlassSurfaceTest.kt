package com.nuvio.app.foldable.glass

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.player.PlayerSettingsStorage
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/** API 32: the Robolectric matrix's level, so the best tier a surface can get is Frosted (plan §8). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
class FoldGlassSurfaceTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun setUp() {
        PlayerSettingsStorage.initialize(RuntimeEnvironment.getApplication())
        FoldGlassSettings.setPreference(FoldGlassPreference.Liquid)
    }

    @After
    fun tearDown() = FoldGlassSettings.setPreference(FoldGlassPreference.Liquid)

    @Test
    fun aSurfaceOverABackdropDrawsFrostedAtApi32() {
        showSurface(withBackdrop = true)
        assertEquals(FoldGlassTier.Frosted, drawnTier())
    }

    @Test
    fun aSurfaceWithoutABackdropDrawsTinted() {
        showSurface(withBackdrop = false)
        assertEquals(FoldGlassTier.Tinted, drawnTier())
    }

    @Test
    fun preferenceSolidDrawsSolid() {
        FoldGlassSettings.setPreference(FoldGlassPreference.Solid)
        showSurface(withBackdrop = true)
        assertEquals(FoldGlassTier.Solid, drawnTier())
    }

    @Test
    fun theSurfaceAndItsContentKeepTheirBoundsAcrossTiers() {
        var backdrop by mutableStateOf(true)
        showSurface(withBackdrop = { backdrop })
        val frosted = boundsOfGlassAndContent()

        backdrop = false
        compose.waitForIdle()
        assertEquals(FoldGlassTier.Tinted, drawnTier())
        assertEquals(frosted, boundsOfGlassAndContent(), "Tinted")

        FoldGlassSettings.setPreference(FoldGlassPreference.Solid)
        compose.waitForIdle()
        assertEquals(FoldGlassTier.Solid, drawnTier())
        assertEquals(frosted, boundsOfGlassAndContent(), "Solid")
    }

    @Test
    fun choosingSolidInSettingsTurnsALiveSurfaceSolidAndIsSaved() {
        compose.setContent {
            val haze = rememberHazeState()
            Column {
                Box(Modifier.size(200.dp, 40.dp).hazeSource(haze))
                FoldGlassSettingsRows(isTablet = false)
                FoldGlassSurface(FoldGlassTokens.E2, haze, Modifier.size(200.dp, 64.dp))
            }
        }
        compose.onNodeWithText("Liquid").assertIsSelected()
        assertEquals(FoldGlassTier.Frosted, drawnTier())

        compose.onNodeWithText("Solid").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("Solid").assertIsSelected()
        assertEquals(FoldGlassTier.Solid, drawnTier(), "the surface on screen follows at once")
        // What a fresh process (an activity recreate after the process dies) reads back from the device store.
        assertEquals(FoldGlassPreference.Solid, decodeFoldGlassPreference(PlayerSettingsStorage.loadFoldDeviceSettings()))
    }

    private fun showSurface(withBackdrop: Boolean) = showSurface { withBackdrop }

    private fun showSurface(withBackdrop: () -> Boolean) {
        compose.setContent {
            val haze = rememberHazeState()
            Box {
                Box(Modifier.size(240.dp, 120.dp).hazeSource(haze))
                FoldGlassSurface(
                    style = FoldGlassTokens.E2,
                    hazeState = haze.takeIf { withBackdrop() },
                    modifier = Modifier.testTag(SURFACE).padding(16.dp).size(200.dp, 64.dp),
                ) {
                    Text("Home", Modifier.testTag(CONTENT).padding(FoldGlassTokens.TextEdgeInset))
                }
            }
        }
        compose.waitForIdle()
    }

    private fun drawnTier(): FoldGlassTier =
        compose.onNode(SemanticsMatcher.keyIsDefined(FoldGlassTierKey)).fetchSemanticsNode().config[FoldGlassTierKey]

    private fun boundsOfGlassAndContent() = listOf(
        compose.onNode(SemanticsMatcher.keyIsDefined(FoldGlassTierKey)).getBoundsInRoot(),
        compose.onNodeWithTag(SURFACE).getBoundsInRoot(),
        compose.onNodeWithTag(CONTENT).getBoundsInRoot(),
    )

    private companion object {
        const val SURFACE = "surface"
        const val CONTENT = "content"
    }
}
