package com.nuvio.app.foldable.screens

import android.app.Application
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.window.layout.FoldingFeature.State
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.AppEnvironment
import com.nuvio.app.FoldOptions
import com.nuvio.app.navigation.DetailRoute
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Each page while a hand folds the device, as `folding-<page>-<degrees>_<device>.png`, and while it changes screens. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FoldingFilmstripTest(private val device: FoldDevice) {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    @Before
    fun motion() = FoldOptions.attach(read = { key, initial -> if (key == "dockChosen" || key == "stillHome") true else initial }, write = { _, _ -> })

    @Test
    fun home() = onDevice {
        bend(180f)
        showApp(posture = State.FLAT)
        film("home")
    }

    @Test
    fun titlePage() = onDevice {
        bend(180f)
        showApp(route = DetailRoute(type = "series", id = Series), posture = State.FLAT)
        film("title")
    }

    @Test
    fun player() = onDevice {
        initializeAppPlatforms()
        bend(180f)
        show(posture = State.FLAT) { AppEnvironment { SeriesPlayer(fixtures.episodes(Series)) } }
        advance(1_000)
        film("player")
    }

    @Test
    fun settings() = onDevice {
        bend(180f)
        showApp(tab = "Profile", posture = State.FLAT)
        film("settings")
    }

    @Test
    fun homeFromCover() = fromCover("home") { showApp(posture = State.FLAT) }

    @Test
    fun titlePageFromCover() = fromCover("title") { showApp(route = DetailRoute(type = "series", id = Series), posture = State.FLAT) }

    private fun fromCover(page: String, show: FoldWindow.() -> Unit) {
        org.junit.Assume.assumeTrue(device == FoldDevice.FoldInnerFlat)
        onDevice {
            show()
            toCover()
            advance(2_000)
            capture("unfold-$page-0-cover")
            toInner()
            capture("unfold-$page-1-first")
            listOf(64L, 64L, 96L, 1_500L).forEachIndexed { index, step ->
                advance(step)
                capture("unfold-$page-${index + 2}")
            }
        }
    }

    private fun FoldWindow.film(page: String) {
        capture("folding-$page-180")
        if (device == FoldDevice.FoldInnerFlat) return
        bend(from = 180, to = 150)
        capture("folding-$page-150")
        bend(from = 150, to = 140)
        fold(State.HALF_OPENED)
        settleImages()
        bend(from = 140, to = 120)
        capture("folding-$page-120")
        bend(from = 120, to = 90)
        advance(1_000)
        capture("folding-$page-090")
        bend(from = 90, to = 130)
        capture("folding-$page-back-130")
    }

    private fun onDevice(block: FoldWindow.() -> Unit) = FoldWindow(compose, publisher, device).use {
        it.warmUpGraphics()
        it.block()
    }

    companion object {
        private const val Series = "fx-s1"

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun devices() = listOf(FoldDevice.FoldInnerFlat, FoldDevice.FoldInnerBook, FoldDevice.FoldInnerTabletop, FoldDevice.FlipTabletop)
    }
}
