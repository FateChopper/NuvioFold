package com.nuvio.app.foldable.screens

import android.app.Application
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText as showsText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.App
import com.nuvio.app.FoldOptions
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.foldable.MiniPlayerSession
import com.nuvio.app.foldable.dock.FoldDockSide
import com.nuvio.app.foldable.glass.FoldGlassShaderCache
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The big transitions with the real liquid dock on either side and the options of a phone (dock motion on, and the hand
 * not asked yet at launch), frame by frame, as `dock-<side>-<flow>-<step>-<ms>_<device>.png`.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FoldDockMotionTest(private val device: FoldDevice, private val side: String) {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    private val stored = mutableMapOf<String, Boolean>()

    @Before
    fun startLikeAPhone() {
        System.setProperty(RENDER_MODE, "hardware")
        FoldGlassShaderCache.resetForTest()
        MiniPlayerSession.forgetAccount()
        stored["dockLeft"] = side == "left"
        stored["dockChosen"] = true
        attach()
    }

    @After
    fun reset() {
        System.clearProperty(RENDER_MODE)
        MiniPlayerSession.dismiss()
        stored.clear()
        stored["dockChosen"] = true
        stored["motion"] = false
        attach()
    }

    private fun attach() = FoldOptions.attach(read = { key, initial -> stored[key] ?: initial }, write = { key, value -> stored[key] = value })

    @Test
    fun posterToDetailsAndBack() = onDevice {
        MiniPlayerSession.show(fixtureMiniPlayerItem())
        showApp()
        capture("dock-$side-poster-1-home")
        compose.onAllNodes(hasContentDescription(POSTER) and hasClickAction())[0].performClick()
        film("dock-$side-poster-2-open")
        assertTrue(hasText(DETAILS_TEXT), "the title page did not open")
        startBack()
        film("dock-$side-poster-3-back")
        assertTrue(hasText(SHELF), "Home did not come back")
    }

    @Test
    fun tabs() = onDevice {
        showApp()
        tap("Library")
        film("dock-$side-tab-1-library", listOf(32, 48, 64, 96, 800))
        tap("Search")
        film("dock-$side-tab-2-search", listOf(800))
        tap("Profile")
        film("dock-$side-tab-3-settings", listOf(48, 96, 800))
    }

    /** The first launch of all: profiles, Home in its circle, then the question about the hand. */
    @Test
    fun launchToTheHandPrompt() = asGuest {
        stored.remove("dockChosen")
        attach()
        runBlocking {
            PROFILES.forEach { (name, color) -> ProfileRepository.createProfile(name = name, avatarColorHex = color) }
        }
        initializeAppPlatforms()
        installFixtureAddon()
        pickTheme()
        onDevice {
            show { App() }
            advanceUntil { hasText(WHO_IS_WATCHING) }
            advance(1_200)
            capture("dock-$side-launch-1-profiles")
            val other = compose.onAllNodes(showsText(PROFILES[1].first))[0].fetchSemanticsNode().boundsInRoot.center
            compose.onAllNodes(showsText(PROFILES[0].first))[0].performClick()
            film("dock-$side-launch-2-chosen", listOf(96, 200, 300))
            val wide = device.widthDp >= 600
            advanceUntil(timeoutMs = 30_000) { hasContentDescriptionShown("Home") }
            // The unseen picker is still over Home: a tap where another face was must not choose it.
            compose.onAllNodes(isRoot())[0].performTouchInput { click(other) }
            film("dock-$side-launch-3-home", listOf(48, 48, 96, 160, 200, 1_500))
            assertFalse(hasText(WHO_IS_WATCHING), "the picker is still there")
            assertEquals(PROFILES[0].first, ProfileRepository.state.value.activeProfile?.name)
            assertTrue(hasText(ASK) == wide, "the hand is asked on an open fold only")
            assertClearOfHinge(ASK, "Left hand", "Right hand", "Done")
            if (wide) {
                assertFalse(hasContentDescriptionShown("Home"), "a screen reader can still walk into what the prompt covers")
                compose.onAllNodes(showsText("Left hand"))[0].performClick()
                film("dock-$side-launch-4-left", listOf(96, 96, 96, 800))
                compose.onAllNodes(showsText("Done"))[0].performClick()
                film("dock-$side-launch-5-done", listOf(64, 800))
                assertFalse(hasText(ASK))
                assertTrue(hasContentDescriptionShown("Home"))
            }
        }
    }

    private fun hasContentDescriptionShown(label: String) =
        compose.onAllNodes(hasContentDescription(label)).fetchSemanticsNodes().isNotEmpty()

    private fun FoldWindow.film(name: String, steps: List<Long> = STEPS) {
        var time = 0L
        steps.forEach { step ->
            advance(step)
            time += step
            capture("$name-${time.toString().padStart(4, '0')}")
        }
    }

    private fun onDevice(block: FoldWindow.() -> Unit) = FoldWindow(compose, publisher, device).use {
        it.warmUpGraphics()
        it.block()
    }

    companion object {
        private const val RENDER_MODE = "robolectric.pixelCopyRenderMode"
        private val STEPS = listOf<Long>(32, 32, 32, 48, 48, 160, 1_000)
        private const val POSTER = "Paper Harbor"
        private const val SHELF = "Popular Movies"
        private const val DETAILS_TEXT = "No streams"
        private const val WHO_IS_WATCHING = "Who's watching?"
        private const val ASK = "Which hand do you use?"
        private val PROFILES = listOf("Alex" to "#1E88E5", "Sam" to "#E53935", "Jordan" to "#43A047", "Kids" to "#FB8C00")

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {1}")
        fun windows() = listOf(FoldDevice.FoldInnerFlat, FoldDevice.FoldInnerBook, FoldDevice.FoldInnerTabletop)
            .flatMap { device -> listOf("right", "left").map { arrayOf<Any>(device, it) } } +
            listOf(arrayOf<Any>(FoldDevice.FoldCover, "right"), arrayOf<Any>(FoldDevice.FlipTabletop, "right"))
    }
}
