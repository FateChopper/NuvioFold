package com.nuvio.app.foldable.screens

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.AppEnvironment
import com.nuvio.app.features.themestore.FirstThemePage
import com.nuvio.app.features.themestore.SkinRepository
import com.nuvio.app.features.themestore.Skins
import com.nuvio.app.foldable.FoldProfileStorage
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The first-launch theme page on every window: each theme in front once, and the one in front when the button is pressed is kept. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FirstThemeTest(private val device: FoldDevice) {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    private val preferences = RuntimeEnvironment.getApplication().getSharedPreferences("nuvio_fold_profile", 0)

    @Before
    fun firstLaunch() {
        FoldProfileStorage.initialize(RuntimeEnvironment.getApplication())
        SkinRepository.load()
    }

    @After
    fun forget() {
        preferences.edit().clear().commit()
        SkinRepository.clearLocalState()
    }

    @Test
    fun everyTheme() = FoldWindow(compose, publisher, device).use { window ->
        window.warmUpGraphics()
        window.show { AppEnvironment { FirstThemePage() } }
        window.advance(2_000)
        Skins.all.forEachIndexed { index, skin ->
            compose.onAllNodes(hasScrollToIndexAction())[0].performScrollToIndex(index)
            window.advance(1_500)
            window.settleImages()
            window.capture("first-theme-$index-${skin.id}")
            compose.onNodeWithText("Start with ${skin.name}").assertIsDisplayed()
            window.assertClearOfHinge("Start with ${skin.name}", "Pick your look")
        }
        compose.onAllNodes(hasScrollToIndexAction())[0].performScrollToIndex(Skins.all.indexOf(Skins.Plaza))
        window.advance(1_500)
        compose.onAllNodes(hasText("Night") and hasClickAction())[0].performClick()
        window.advance(500)
        assertTrue(SkinRepository.asksFirst.value)
        compose.onNodeWithText("Start with Plaza").performClick()
        window.advance(1_500)
        assertEquals("plaza/Night", Skins.encode(SkinRepository.choice.value))
        assertEquals(false, SkinRepository.asksFirst.value)
    }

    companion object {
        @JvmStatic
        @Parameters(name = "{0}")
        fun devices(): List<FoldDevice> = FoldDevice.matrix
    }
}
