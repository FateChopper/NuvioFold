package com.nuvio.app.foldable.motion

import androidx.compose.runtime.key
import android.app.Application
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.LaunchScreen
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.core.ui.posterLiftSource
import com.nuvio.app.core.ui.rememberPosterLiftSource
import com.nuvio.app.features.profiles.NuvioProfile
import com.nuvio.app.features.profiles.SwitchedAvatar
import com.nuvio.app.foldable.screens.FoldDevice
import com.nuvio.app.foldable.screens.FoldWindow
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The real launch screen over a green Home, with a blue picker whose only avatar is a red square in the top left. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LaunchHandoffTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    private var showProfiles by mutableStateOf(false)
    private var chosen by mutableStateOf(false)
    private var layout by mutableStateOf(0)
    private var leaving by mutableStateOf(false)
    private var loadingShown = 0
    private var pickerCompositions = 0

    @Composable
    private fun Launch() = NuvioTheme(darkTheme = true) {
        val leave = animateFloatAsState(if (leaving) 1f else 0f, FoldMotion.travel())
        LaunchScreen(
            profile = null,
            backdropVisible = false,
            showProfiles = showProfiles,
            playIntro = false,
            onIntroFinished = {},
            onLoadingShown = { loadingShown++ },
            modifier = Modifier.fillMaxSize().background(Color.Green),
            profileChosen = chosen,
            leaving = leave::value,
            profiles = { Picker() },
        )
    }

    @Composable
    private fun Picker() {
        val handoff = LocalLaunchHandoff.current
        SideEffect { pickerCompositions++ }
        Box(Modifier.fillMaxSize().background(Color.Blue)) {
            key(layout) {
                val avatar = rememberPosterLiftSource(key = null)
                AvatarHandover(avatar, chosen)
                Box(Modifier.offset(40.dp, 80.dp).size(110.dp).posterLiftSource(avatar).background(Color.Red))
            }
            Box(Modifier.offset(40.dp, 20.dp).size(100.dp, 30.dp).onPlaced { handoff?.wordmark = it })
        }
    }

    /** Home, and the avatar that was chosen at [from] in the dock's switcher. */
    @Composable
    private fun Switch(from: Rect) = NuvioTheme(darkTheme = true) {
        LaunchScreen(
            profile = null,
            backdropVisible = false,
            showProfiles = true,
            playIntro = false,
            onIntroFinished = {},
            onLoadingShown = { loadingShown++ },
            modifier = Modifier.fillMaxSize().background(Color.Green),
            profileChosen = true,
            switching = true,
            profiles = { SwitchedAvatar(NuvioProfile(name = "", avatarColorHex = "#FF0000"), from) },
        )
    }

    private fun assertNear(expected: Offset, actual: Offset) =
        assertTrue((expected - actual).getDistance() <= 2 * STEP, "$actual is not $expected")

    private fun onWindow(device: FoldDevice = FoldDevice.FoldCover, block: FoldWindow.() -> Unit) =
        FoldWindow(compose, publisher, device).use {
            it.warmUpGraphics()
            it.show { Launch() }
            it.advance(1_000)
            it.block()
        }

    /** The bounds of everything red in the window. */
    private fun avatarBounds(): Rect? {
        val bitmap = compose.onNode(isRoot()).captureToImage().asAndroidBitmap()
        var bounds: Rect? = null
        for (y in 0 until bitmap.height step STEP) for (x in 0 until bitmap.width step STEP) {
            if (bitmap.getPixel(x, y) != android.graphics.Color.RED) continue
            val point = Rect(x.toFloat(), y.toFloat(), x + 1f, y + 1f)
            bounds = bounds?.let {
                Rect(minOf(it.left, point.left), minOf(it.top, point.top), maxOf(it.right, point.right), maxOf(it.bottom, point.bottom))
            } ?: point
        }
        return bounds
    }

    /** Makes a [change] that the next frame sees. */
    private fun change(change: () -> Unit) {
        compose.runOnIdle(change)
        compose.waitForIdle()
    }

    /** Also draws it, as only an avatar that has been drawn can leave. */
    private fun FoldWindow.openPicker() {
        change { showProfiles = true }
        advance(1_000)
        assertNotNull(avatarBounds())
    }

    @Test
    fun `the chosen avatar is on screen in every frame of its way`() = onWindow {
        openPicker()
        val start = assertNotNull(avatarBounds())
        change { chosen = true }
        var last = start
        repeat(12) {
            advance(32)
            val now = assertNotNull(avatarBounds(), "No avatar in frame $it")
            assertTrue(now.center.y >= last.center.y - STEP, "The avatar went back in frame $it: $last to $now")
            last = now
        }
        assertTrue(last.center.y > start.center.y + start.height, "The avatar did not leave the picker")
        assertTrue(last.width > start.width, "The avatar did not grow")
    }

    @Test
    fun `Home is asked for once the avatar has settled`() = onWindow {
        openPicker()
        val before = loadingShown
        change { chosen = true }
        advance(64)
        assertEquals(before, loadingShown)
        advance(1_000)
        assertEquals(before + 1, loadingShown)
    }

    @Test
    fun `the avatar waits clear of a bent hinge`() = onWindow(FoldDevice.FoldInnerBook) {
        openPicker()
        change { chosen = true }
        advance(1_000)
        val hinge = assertNotNull(bentHinge)
        val avatar = assertNotNull(avatarBounds())
        assertTrue(avatar.right < hinge.left || avatar.left > hinge.right, "$avatar lies across $hinge")
    }

    @Test
    fun `the avatar rests in the exact middle of a flat screen`() {
        listOf(FoldDevice.FoldInnerFlat, FoldDevice.FoldCover, FoldDevice.FlipFlat).forEach { device ->
            showProfiles = false
            chosen = false
            onWindow(device) {
                openPicker()
                change { chosen = true }
                advance(1_500)
                val window = compose.onNode(isRoot()).fetchSemanticsNode().size
                assertNear(Offset(window.width / 2f, window.height / 2f), assertNotNull(avatarBounds()).center)
            }
        }
    }

    @Test
    fun `the avatar rests in the middle of the half it is in while bent`() = onWindow(FoldDevice.FoldInnerBook) {
        openPicker()
        change { chosen = true }
        advance(1_500)
        val window = compose.onNode(isRoot()).fetchSemanticsNode().size
        assertNear(Offset(assertNotNull(bentHinge).left / 2f, window.height / 2f), assertNotNull(avatarBounds()).center)
    }

    @Test
    fun `an avatar chosen in the dock sets off there and rests in the middle`() =
        FoldWindow(compose, publisher, FoldDevice.FoldInnerFlat).use {
            it.warmUpGraphics()
            val from = Rect(Offset(1_500f, 1_400f), 48f)
            it.show { Switch(from) }
            it.advance(32)
            val first = redness()
            assertTrue((first - from.center).getDistance() < 60f, "It sets off at $first")
            it.advance(1_500)
            val window = compose.onNode(isRoot()).fetchSemanticsNode().size
            assertNear(Offset(window.width / 2f, window.height / 2f), redness())
            assertEquals(1, loadingShown)
        }

    /** The middle of everything reddish: an avatar without a picture is a faint disc in a ring. */
    private fun redness(): Offset {
        val bitmap = compose.onNode(isRoot()).captureToImage().asAndroidBitmap()
        var bounds: Rect? = null
        for (y in 0 until bitmap.height step STEP) for (x in 0 until bitmap.width step STEP) {
            val color = bitmap.getPixel(x, y)
            if (android.graphics.Color.red(color) < android.graphics.Color.blue(color) + 20) continue
            if (android.graphics.Color.red(color) < 25) continue
            val at = Rect(x.toFloat(), y.toFloat(), x + 1f, y + 1f)
            bounds = bounds?.let { Rect(minOf(it.left, at.left), minOf(it.top, at.top), maxOf(it.right, at.right), maxOf(it.bottom, at.bottom)) } ?: at
        }
        return assertNotNull(bounds, "No avatar").center
    }

    @Test
    fun `a choice taken back returns the avatar to the picker`() = onWindow {
        openPicker()
        val start = assertNotNull(avatarBounds())
        change { chosen = true }
        advance(100)
        change { chosen = false }
        advance(1_000)
        assertEquals(start, avatarBounds())
        change { showProfiles = false }
        advance(1_000)
        assertNull(avatarBounds())
    }

    @Test
    fun `folding while the avatar waits brings its new card's avatar back`() = onWindow {
        openPicker()
        change { chosen = true }
        advance(1_000)
        val waiting = assertNotNull(avatarBounds())
        change { layout++ }
        repeat(3) {
            advance(32)
            avatarBounds() // only a capture draws, and only an avatar that has been drawn can leave
        }
        advance(32)
        assertEquals(waiting, avatarBounds())
    }

    @Test
    fun `Home opens in a circle around the avatar and nothing is left over it`() = onWindow {
        openPicker()
        change { chosen = true }
        advance(1_000)
        val avatar = assertNotNull(avatarBounds())
        change { leaving = true }
        advance(150)
        val middle = compose.onNode(isRoot()).captureToImage().asAndroidBitmap()
        assertEquals(android.graphics.Color.GREEN, middle.getPixel(avatar.center.x.toInt(), avatar.top.toInt() - 20))
        assertEquals(android.graphics.Color.BLUE, middle.getPixel(2, 2))
        advance(1_500)
        val end = compose.onNode(isRoot()).captureToImage().asAndroidBitmap()
        assertEquals(android.graphics.Color.GREEN, end.getPixel(2, 2))
        assertEquals(android.graphics.Color.GREEN, end.getPixel(avatar.center.x.toInt(), avatar.center.y.toInt()))
    }

    @Test
    fun `the picker does not recompose while the avatar moves`() = onWindow {
        openPicker()
        change { chosen = true }
        advance(48)
        val before = pickerCompositions
        advance(200)
        change { leaving = true }
        advance(200)
        assertEquals(before, pickerCompositions)
    }

    private companion object {
        const val STEP = 4
    }
}
