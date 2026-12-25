package com.nuvio.app.foldable.motion

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nuvio.app.FoldOptions
import com.nuvio.app.foldable.ProvideFoldPosture
import com.nuvio.app.foldable.hinge.FoldBend
import com.nuvio.app.foldable.hinge.LocalFoldBend
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration
import org.robolectric.shadows.ShadowSystemClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A blue page with a white square in its middle, on a phone that is unfolded, folded shut, turned and resized. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w840dp-h900dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FoldTurnTest {
    private var durationScale = 1f

    @get:Rule
    val compose = createComposeRule(effectContext = object : MotionDurationScale {
        override val scaleFactor get() = durationScale
    })

    private val lifecycle = object : LifecycleOwner {
        val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
    }
    private lateinit var view: View
    private lateinit var bend: FoldBend
    private var screen by mutableStateOf(Cover)
    private var still by mutableStateOf(false)
    private var compositions = 0
    private var taps = 0

    @Before
    fun options() = options(unfolding = true, motion = true)

    @After
    fun reset() = FoldOptions.attach(read = { _, initial -> initial }, write = { _, _ -> })

    private fun options(unfolding: Boolean, motion: Boolean) = FoldOptions.attach(
        read = { key, initial -> if (key == "unfolding") unfolding else if (key == "motion") motion else initial },
        write = { _, _ -> },
    )

    private fun start(on: DeviceScreen = Cover) {
        screen = on
        compose.runOnUiThread { lifecycle.registry.currentState = Lifecycle.State.RESUMED }
        compose.mainClock.autoAdvance = false
        compose.setContent {
            view = LocalView.current
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycle) {
                ProvideFoldPosture(screen) {
                    bend = LocalFoldBend.current!!
                    Box(Modifier.fillMaxSize().turnsWithFold(still)) { Page() }
                }
            }
        }
        compose.waitForIdle()
        repeat(5) { compose.mainClock.advanceTimeByFrame() }
        assertFalse(bend.turn.playing, "It plays as the app starts")
    }

    @androidx.compose.runtime.Composable
    private fun Page() {
        SideEffect { compositions++ }
        Box(Modifier.fillMaxSize().background(Color.Blue)) {
            Box(Modifier.size(200.dp).testTag("button").background(Color.White).clickable { taps++ })
            Box(Modifier.size(56.dp).arrivesWithFold(side = 1))
        }
    }

    private fun moveTo(next: DeviceScreen) {
        compose.runOnUiThread { screen = next }
        compose.waitForIdle()
        compose.mainClock.advanceTimeByFrame()
    }

    /** The progress of every frame of the next second in which it played, and how often it began. */
    private fun watch(): Pair<List<Float>, Int> {
        val seen = mutableListOf<Float>()
        var rounds = 0
        var last = Float.MAX_VALUE
        repeat(60) {
            if (bend.turn.playing) {
                if (bend.turn.progress < last) rounds++
                last = bend.turn.progress
                seen += last
            } else {
                last = Float.MAX_VALUE
            }
            compose.mainClock.advanceTimeByFrame()
        }
        return seen to rounds
    }

    private fun pixels(): Bitmap {
        compose.waitForIdle()
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnIdle { view.draw(Canvas(bitmap)) }
        return bitmap
    }

    @Test
    fun `unfolding plays once, from its first frame, and folding shut plays a shorter one`() {
        start()
        moveTo(Inner)
        assertEquals(0f, bend.turn.progress, "The first frame on the new screen is not the first of the turn")
        val (open, rounds) = watch()
        assertEquals(1, rounds)
        assertEquals(FoldTurnKind.Open, bend.turn.kind)
        assertTrue(open.size * FrameMillis in 450..620, "${open.size} frames")
        moveTo(Cover)
        val (shut, again) = watch()
        assertEquals(1, again)
        assertEquals(FoldTurnKind.Shut, bend.turn.kind)
        assertTrue(shut.size * FrameMillis in 200..<open.size * FrameMillis, "${shut.size} frames")
    }

    @Test
    fun `turning the phone, resizing the window and another resolution play nothing`() {
        start(Inner)
        listOf(
            Inner.copy(size = IntSize(900, 840), rotated = true),
            Inner,
            Inner.copy(filled = false),
            Inner,
            DeviceScreen(IntSize(1260, 1350)),
            DeviceScreen(IntSize(1920, 1080), displayId = 7),
        ).forEach {
            moveTo(it)
            assertEquals(0, watch().second, "Played for $it")
        }
    }

    @Test
    fun `folding while it opens turns it round without a second one on top`() {
        start()
        moveTo(Inner)
        repeat(8) { compose.mainClock.advanceTimeByFrame() }
        assertTrue(bend.turn.progress in 0.1f..0.99f)
        moveTo(Cover)
        val (_, rounds) = watch()
        assertEquals(1, rounds)
        assertEquals(FoldTurnKind.Shut, bend.turn.kind)
        assertFalse(bend.turn.playing)
    }

    @Test
    fun `nothing plays when it is off, or motion is off here or in the system`() {
        start()
        options(unfolding = false, motion = true)
        moveTo(Inner)
        assertEquals(0, watch().second)
        options(unfolding = true, motion = false)
        moveTo(Cover)
        assertEquals(0, watch().second)
        options(unfolding = true, motion = true)
        moveTo(Inner)
        assertEquals(1, watch().second, "It does play once it is on again")
    }

    @Test
    fun `nothing plays when the system's animations are off`() {
        durationScale = 0f
        start()
        moveTo(Inner)
        assertEquals(0, watch().second)
    }

    @Test
    fun `nothing plays when the app comes back from the background on the other screen`() {
        start()
        compose.runOnUiThread { lifecycle.registry.currentState = Lifecycle.State.CREATED }
        ShadowSystemClock.advanceBy(Duration.ofSeconds(20))
        compose.runOnUiThread { lifecycle.registry.currentState = Lifecycle.State.RESUMED }
        moveTo(Inner)
        assertEquals(0, watch().second)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(20))
        moveTo(Cover)
        assertEquals(1, watch().second, "A fold after that does play")
    }

    @Test
    fun `the page turns, takes taps and is not composed while it does`() {
        start()
        moveTo(Inner)
        compose.mainClock.advanceTimeByFrame()
        val before = compositions
        repeat(6) { compose.mainClock.advanceTimeByFrame() }
        val turning = pixels()
        assertTrue(bend.turn.playing)
        compose.onNodeWithTag("button").performClick()
        repeat(4) { compose.mainClock.advanceTimeByFrame() }
        assertTrue(bend.turn.playing, "The tap came too late to prove anything")
        assertEquals(1, taps)
        watch()
        assertEquals(before, compositions)
        val rest = pixels()
        assertEquals(android.graphics.Color.BLUE, rest.getPixel(700, 450))
        assertFalse(turning.sameAs(rest), "The page did not turn")
    }

    @Test
    fun `a playing picture stays as it is`() {
        still = true
        start()
        val rest = pixels()
        moveTo(Inner)
        repeat(6) { compose.mainClock.advanceTimeByFrame() }
        assertTrue(bend.turn.playing)
        assertTrue(pixels().sameAs(rest), "The picture moved")
    }

    @Test
    fun `the crease stands or lies as the phone is held`() {
        start()
        moveTo(Inner)
        assertTrue(bend.turn.upright)
        moveTo(Cover)
        moveTo(Inner.copy(size = IntSize(900, 840), rotated = true))
        assertFalse(bend.turn.upright)
        assertNull(ScreenMoves().to(Inner), "The first screen is no move")
    }

    private companion object {
        const val FrameMillis = 16
        val Cover = DeviceScreen(IntSize(360, 800))
        val Inner = DeviceScreen(IntSize(840, 900))
    }
}
