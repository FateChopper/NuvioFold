package com.nuvio.app.foldable

import android.app.Application
import android.content.res.Resources
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.view.ViewGroup
import android.widget.ImageView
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
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.core.view.children
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.App
import com.nuvio.app.LaunchScreen
import com.nuvio.app.LocalLaunchAnimationLoading
import com.nuvio.app.R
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
import java.util.concurrent.CountDownLatch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The rendered intro on the real launch screen. Writes `launch-boot*.png` beside the screen matrix. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BootAnimationTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    private var playing by mutableStateOf(true)
    private var finishes = 0

    /** What the launch asked of the system splash, in order: true holds it, false lets it go. */
    private val splash = mutableListOf<Boolean>()

    private val asset: (Resources) -> AnimatedImageDrawable = {
        (ImageDecoder.decodeDrawable(ImageDecoder.createSource(it, R.raw.nuvio_boot)) as AnimatedImageDrawable).apply { repeatCount = 0 }
    }

    @Composable
    private fun Launch(decode: ((Resources) -> AnimatedImageDrawable)?, amoled: Boolean = false) = NuvioTheme(darkTheme = true, amoled = amoled) {
        CompositionLocalProvider(
            LocalLaunchAnimationLoading provides { splash += it },
            LocalBootAnimation provides { playing, onFinished -> BootLogo(playing, onFinished, decode) },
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
    fun `the asset is an animation that decodes`() {
        val drawable = asset(RuntimeEnvironment.getApplication().resources)
        assertEquals(720 to 720, drawable.intrinsicWidth to drawable.intrinsicHeight)
    }

    @Test
    fun `it plays, finishes once and leaves the still logo`() = onWindow {
        show { Launch(asset) }
        advanceUntil { animationView() != null }
        assertEquals(listOf(true, false), splash)
        assertEquals(0, finishes)

        advanceUntil { finishes > 0 }
        advance(2_000)
        capture("launch-boot-done")

        assertEquals(1, finishes)
        assertNull(animationView())
        compose.onNodeWithContentDescription(LOGO).assertExists()
    }

    @Test
    fun `a failed decode goes straight on with the still logo`() = onWindow {
        show { Launch({ error("corrupt") }) }
        advanceUntil { finishes > 0 }
        advance(100)
        assertEquals(listOf(true, false), splash)
        assertNull(animationView())
        compose.onNodeWithContentDescription(LOGO).assertExists()
    }

    @Test
    fun `a slow decode holds the system splash only briefly`() = onWindow {
        val stuck = CountDownLatch(1)
        try {
            show { Launch({ stuck.await(); asset(it) }) }
            advanceUntil(timeoutMs = 2_000) { finishes > 0 }
            advance(100)
            assertEquals(listOf(true, false), splash)
            assertNull(animationView())
        } finally {
            stuck.countDown()
        }
    }

    @Test
    fun `a tap anywhere skips it`() = onWindow {
        show { Launch(asset) }
        advanceUntil { animationView() != null }

        compose.onRoot().performTouchInput { click(topLeft) }
        advance(2_000)

        assertEquals(1, finishes)
        assertNull(animationView())
    }

    @Test
    fun `Back skips it`() = onWindow {
        show { Launch(asset) }
        advanceUntil { animationView() != null }

        back()

        assertEquals(1, finishes)
        assertNull(animationView())
    }

    @Test
    fun `a still launch goes straight on`() = onWindow {
        show { Launch(decode = null) }
        advanceUntil { finishes > 0 }
        assertTrue(splash.isEmpty())
    }

    @Test
    fun `in book posture the logo sits in the start pane`() = onWindow(FoldDevice.FoldInnerBook) {
        show { Launch(asset) }
        advanceUntil { animationView() != null }
        advance(300)
        capture("launch-boot")
        assertClearOfHinge(hasContentDescription(LOGO))
        assertTrue(logo().right <= checkNotNull(bentHinge).left)
    }

    @Test
    fun `in tabletop the logo sits in the top pane`() = onWindow(FoldDevice.FoldInnerTabletop) {
        show { Launch(asset) }
        advanceUntil { animationView() != null }
        advance(300)
        capture("launch-boot")
        assertClearOfHinge(hasContentDescription(LOGO))
        assertTrue(logo().bottom <= checkNotNull(bentHinge).top)
    }

    @Test
    fun `on AMOLED the background fades from the splash's grey to black`() = onWindow {
        show { Launch(asset, amoled = true) }
        advanceUntil { animationView() != null }
        assertEquals(BootBackground, corner())

        advanceUntil { finishes > 0 }
        advance(1_000)

        assertEquals(Color.Black, corner())
    }

    @Test
    fun `other icon colours keep the plain intro`() {
        AppIconOption.entries.filter { it != AppIconOption.ORIGINAL }.forEach { assertNull(bootAnimation(it, fromLink = false), "$it") }
        assertNotNull(bootAnimation(AppIconOption.ORIGINAL, fromLink = false))
    }

    @Test
    fun `it moves on the first start only, and not from a link`() {
        assertTrue(bootAnimationMoves(played = false, fromLink = false))
        assertFalse(bootAnimationMoves(played = true, fromLink = false))
        assertFalse(bootAnimationMoves(played = false, fromLink = true))
        assertFalse(bootAnimationMoves(played = true, fromLink = true))
    }

    @Test
    @Config(sdk = [26])
    @GraphicsMode(GraphicsMode.Mode.LEGACY)
    fun `Android 8 keeps the plain intro`() = assertNull(bootAnimation(AppIconOption.ORIGINAL, fromLink = false))

    private fun logo() = compose.onNodeWithContentDescription(LOGO).fetchSemanticsNode().boundsInWindow

    private fun corner(): Color = compose.onRoot().captureToImage().toPixelMap()[4, 4]

    /** The view playing the animation, if any. */
    private fun animationView(): ImageView? {
        val root = (compose.onRoot().fetchSemanticsNode().root as ViewRootForTest).view
        return generateSequence(listOf(root)) { views ->
            views.filterIsInstance<ViewGroup>().flatMap { it.children }.takeIf { it.isNotEmpty() }
        }.flatten().filterIsInstance<ImageView>().firstOrNull { it.drawable is AnimatedImageDrawable }
    }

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
