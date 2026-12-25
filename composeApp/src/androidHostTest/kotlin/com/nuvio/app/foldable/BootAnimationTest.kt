package com.nuvio.app.foldable

import android.app.Application
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.App
import com.nuvio.app.LaunchScreen
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.settings.AppIconOption
import com.nuvio.app.features.updater.AndroidAppUpdaterPlatform
import com.nuvio.app.foldable.screens.FoldDevice
import com.nuvio.app.foldable.screens.FoldWindow
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The glass intro on the real launch screen, on Robolectric's sdk 36 runtime, which draws AGSL; 33's draws nothing. Writes `launch-boot*.png` beside the screen matrix. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BootAnimationTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    private var playing by mutableStateOf(true)
    private var finishes = 0

    /** Frames the animation moved in. */
    private var frames = 0

    @Composable
    private fun Launch(animate: Boolean = true, amoled: Boolean = false, icon: AppIconOption = AppIconOption.ORIGINAL) = NuvioTheme(darkTheme = true, amoled = amoled) {
        CompositionLocalProvider(
            LocalBootAnimation provides { playing, onFinished -> BootLogo(icon, playing, onFinished, animate) { frames++ } },
        ) {
            LaunchScreen(
                profile = null,
                backdropVisible = false,
                showProfiles = false,
                playIntro = playing,
                onIntroFinished = {
                    finishes++
                    playing = false
                },
                onLoadingShown = {},
                modifier = Modifier.fillMaxSize(),
                profiles = {},
            )
        }
    }

    private fun onWindow(device: FoldDevice = FoldDevice.FoldInnerFlat, block: FoldWindow.() -> Unit) =
        FoldWindow(compose, publisher, device).use {
            it.warmUpGraphics()
            it.block()
        }

    @Test
    fun `it plays, finishes once and leaves the glass and the name`() = onWindow {
        show { Launch() }
        advanceUntil { frames > 0 }
        assertEquals(0, finishes)
        listOf(200, 300, 400).forEachIndexed { i, ms ->
            advance(ms.toLong())
            capture("launch-boot-$i")
        }
        assertEquals(0, finishes)

        advanceUntil { finishes > 0 }
        advance(2_000)
        capture("launch-boot-done")

        assertEquals(1, finishes)
        assertBlue(glass())
    }

    @Test
    fun `it starts out of the dark`() = onWindow {
        show { Launch() }
        advanceUntil { frames > 0 }
        assertEquals(BootBackground, glass())
    }

    @Test
    fun `every icon has its own glass`() = onWindow {
        var icon by mutableStateOf(AppIconOption.ORIGINAL)
        show { Launch(animate = false, icon = icon) }
        advance(1_000)
        val seen = AppIconOption.entries.map {
            icon = it
            advance(100)
            glass()
        }
        assertEquals(AppIconOption.entries.size, seen.toSet().size, "$seen")
    }

    @Test
    fun `a tap anywhere skips it`() = onWindow {
        show { Launch() }
        advanceUntil { frames > 0 }

        compose.onRoot().performTouchInput { click(topLeft) }
        advance(2_000)

        assertEquals(1, finishes)
        assertBlue(glass())
    }

    @Test
    fun `Back skips it`() = onWindow {
        show { Launch() }
        advanceUntil { frames > 0 }

        back()

        assertEquals(1, finishes)
        assertBlue(glass())
    }

    @Test
    fun `a still launch goes straight on`() = onWindow {
        show { Launch(animate = false) }
        advanceUntil { finishes > 0 }
        assertEquals(0, frames)
        assertBlue(glass())
    }

    @Test
    fun `in book posture the logo sits in the start pane`() = onWindow(FoldDevice.FoldInnerBook) {
        show { Launch() }
        advanceUntil { frames > 0 }
        advance(300)
        capture("launch-boot")
        assertClearOfHinge(hasContentDescription(LOGO))
        assertTrue(logo().right <= checkNotNull(bentHinge).left)
    }

    @Test
    fun `in tabletop the logo sits in the top pane`() = onWindow(FoldDevice.FoldInnerTabletop) {
        show { Launch() }
        advanceUntil { frames > 0 }
        advance(300)
        capture("launch-boot")
        assertClearOfHinge(hasContentDescription(LOGO))
        assertTrue(logo().bottom <= checkNotNull(bentHinge).top)
    }

    @Test
    fun `on AMOLED the background fades from the splash's grey to black`() = onWindow {
        show { Launch(amoled = true) }
        advanceUntil { frames > 0 }
        assertEquals(BootBackground, corner())

        advanceUntil { finishes > 0 }
        advance(1_000)

        assertEquals(Color.Black, corner())
    }

    @Test
    fun `every icon colour gets it`() =
        AppIconOption.entries.forEach { assertNotNull(bootAnimation(it, fromLink = false), "$it") }

    @Test
    fun `it moves on the first start only, and not from a link`() {
        assertTrue(bootAnimationMoves(played = false, fromLink = false))
        assertFalse(bootAnimationMoves(played = true, fromLink = false))
        assertFalse(bootAnimationMoves(played = false, fromLink = true))
        assertFalse(bootAnimationMoves(played = true, fromLink = true))
    }

    @Test
    @Config(sdk = [32])
    fun `Android 12 keeps the plain intro`() = assertNull(bootAnimation(AppIconOption.ORIGINAL, fromLink = false))

    private fun logo() = compose.onNodeWithContentDescription(LOGO).fetchSemanticsNode().boundsInWindow

    private fun corner(): Color = compose.onRoot().captureToImage().toPixelMap()[4, 4]

    /** The colour in the middle of the mark. */
    private fun glass(): Color = compose.onNodeWithContentDescription(LOGO).captureToImage().toPixelMap().let { it[it.width / 2, it.height / 2] }

    private fun assertBlue(color: Color) = assertTrue(color.blue > 0.8f && color.red < 0.5f, "$color")

    private companion object {
        const val LOGO = "NUVIO MAX"
    }
}

/** The app gate with animations off in the system, which Compose reads as a [MotionDurationScale] of 0. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BootAnimationReducedMotionTest {
    private object NoMotion : MotionDurationScale {
        override val scaleFactor = 0f
    }

    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule(NoMotion)

    @Test
    fun `the app starts on the still logo`() = FoldWindow(compose, publisher, FoldDevice.FoldInnerFlat).use {
        AndroidAppUpdaterPlatform.initialize(RuntimeEnvironment.getApplication())
        var composed = false
        it.show { CompositionLocalProvider(LocalBootAnimation provides { _, _ -> composed = true }) { App() } }
        compose.onNodeWithContentDescription("NUVIO MAX").assertExists()
        it.advance(500)
        assertFalse(composed)
    }
}
