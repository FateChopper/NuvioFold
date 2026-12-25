package com.nuvio.app.foldable.screens

import android.app.Application
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText as showsText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import com.nuvio.app.App
import com.nuvio.app.AppEnvironment
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.foldable.motion.BackSwipeNavDisplay
import com.nuvio.app.foldable.motion.FoldMotion
import com.nuvio.app.navigation.DetailRoute
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The real app's transitions, frame by frame and under a held back swipe, as `motion-<flow>-<step>-<ms>_<device>.png`. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FoldMotionFilmstripTest(private val device: FoldDevice) {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun posterToDetailsAndBack() = onDevice {
        showApp()
        capture("motion-poster-1-home")
        compose.onAllNodes(hasContentDescription(POSTER) and hasClickAction())[0].performClick()
        film("motion-poster-2-open")
        assertTrue(hasText(DETAILS_TEXT), "the title page did not open")
        startBack()
        film("motion-poster-3-back")
        assertTrue(hasText(SHELF), "Home did not come back")
    }

    @Test
    fun heroToDetails() = onDevice {
        showApp()
        capture("motion-hero-1-home")
        compose.onAllNodes(showsText("View Details"))[0].performClick()
        film("motion-hero-2-open")
    }

    @Test
    fun bootToProfilesToHome() = asGuest {
        runBlocking {
            PROFILES.forEach { (name, color) -> ProfileRepository.createProfile(name = name, avatarColorHex = color) }
        }
        initializeAppPlatforms()
        installFixtureAddon()
        pickTheme()
        onDevice {
            show { App() }
            advanceUntil { hasText(WHO_IS_WATCHING) }
            film("motion-launch-1-profiles")
            compose.onAllNodes(showsText(PROFILES[0].first))[0].performClick()
            film("motion-launch-2-chosen", steps = listOf(48, 48, 64, 96, 160, 200))
            var step = 0
            advanceUntil(timeoutMs = 20_000) { !hasText(WHO_IS_WATCHING) || step++ > 400 }
            capture("motion-launch-3-home")
        }
    }

    @Test
    fun swipeBackFromDetails() = onDevice {
        showApp()
        capture("motion-back-details-home") // draws the posters, which the page needs to grow out of one
        compose.onAllNodes(hasContentDescription(POSTER) and hasClickAction())[0].performClick()
        advance(PAGE_LOAD_MS)
        filmSwipe("motion-back-details")
        assertTrue(hasText(SHELF), "Home did not come back")
    }

    @Test
    fun swipeBackFromSettings() = onDevice {
        showApp(tab = "Profile")
        tapSettingsPage("Media", "Playback")
        filmSwipe("motion-back-settings")
    }

    @Test
    fun swipeBackFromSheet() = onDevice {
        showApp(overlay = { SheetMenu(nextUpCard()) })
        filmSwipe("motion-back-sheet")
        assertFalse(hasText(SHEET_ACTION), "the sheet did not close")
    }

    /** The app's title page under the fixture player: the engine itself does not run here. */
    @Test
    fun swipeBackFromPlayer() = onDevice(device.playerWindow) {
        initializeAppPlatforms()
        installFixtureAddon()
        show {
            val pages = remember { mutableStateListOf("title", "player") }
            BackSwipeNavDisplay(
                entries = rememberDecoratedNavEntries(pages) { page ->
                    NavEntry(page) {
                        if (page == "title") {
                            App(initialRoute = DetailRoute(type = "series", id = SERIES), bypassAppGate = true)
                        } else {
                            AppEnvironment { SeriesPlayer(fixtures.episodes(SERIES)) }
                        }
                    }
                },
                onBack = { pages.removeLast() },
                transitionSpec = { with(FoldMotion) { push() } },
                popTransitionSpec = { with(FoldMotion) { pop() } },
                swipeTransitionSpec = { with(FoldMotion) { swipe(scale = false) } },
            )
        }
        advance(PAGE_LOAD_MS)
        filmSwipe("motion-back-player")
    }

    private fun FoldWindow.filmSwipe(name: String) {
        capture("$name-000")
        listOf(25, 50, 75, 100).forEach { percent ->
            swipeBack(from = (percent - 25) / 100f, to = percent / 100f)
            capture("$name-${percent.toString().padStart(3, '0')}")
        }
        releaseSwipe()
        capture("$name-done")
    }

    private fun FoldWindow.film(name: String, steps: List<Long> = STEPS) {
        var time = 0L
        steps.forEach { step ->
            advance(step)
            time += step
            capture("$name-${time.toString().padStart(4, '0')}")
        }
    }

    private fun onDevice(window: DeviceWindow = device.window, block: FoldWindow.() -> Unit) = FoldWindow(compose, publisher, device, window).use {
        it.warmUpGraphics()
        it.block()
    }

    companion object {
        private val STEPS = listOf<Long>(32, 32, 32, 48, 64, 96, 160, 800)
        private const val PAGE_LOAD_MS = 2_000L
        private const val SERIES = "fx-s1"
        private const val SHEET_ACTION = "Drop show"
        private const val POSTER = "Paper Harbor"
        private const val SHELF = "Popular Movies"
        private const val DETAILS_TEXT = "No streams"
        private const val WHO_IS_WATCHING = "Who's watching?"
        private val PROFILES = listOf("Alex" to "#1E88E5", "Sam" to "#E53935", "Jordan" to "#43A047", "Kids" to "#FB8C00")

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun devices() = listOf(FoldDevice.FoldCover, FoldDevice.FoldInnerFlat, FoldDevice.FoldInnerBook)
    }
}
