package com.nuvio.app.foldable.hinge

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.lifecycle.Lifecycle
import androidx.window.layout.FoldingFeature.Orientation
import androidx.window.layout.FoldingFeature.State
import androidx.window.testing.layout.FoldingFeature
import androidx.window.testing.layout.TestWindowLayoutInfo
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.FoldOptions
import com.nuvio.app.core.ui.LocalFold
import com.nuvio.app.features.player.BookPostureSplit
import com.nuvio.app.features.player.TabletopPostureSplit
import com.nuvio.app.foldable.HingeSplit
import com.nuvio.app.foldable.ProvideFoldPosture
import org.junit.Before
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What follows a hinge that a hand moves. An 840 x 900 dp window at 1x density with a 20 px hinge across its middle. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w840dp-h900dp-mdpi")
class HingeFollowTest {
    private val motionScale = object : MotionDurationScale {
        override var scaleFactor = 1f
    }

    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>(effectContext = motionScale)

    private var compositions = 0
    private var postures = mutableListOf<Boolean>()

    @Before
    fun prepare() {
        FoldOptions.attach(read = { _, initial -> initial }, write = { _, _ -> })
        hingeSensor()
    }

    @Test
    fun `the picture and the controls part with the angle, there and back, without recomposing`() {
        showPlayer()
        sweep(180, 150)
        val began = compositions
        val at150 = videoHeight()
        assertNear(900 - 460 * bendAt(150f, 180f, 0f), at150)
        sweep(150, 120)
        val at120 = videoHeight()
        assertNear(900 - 460 * bendAt(120f, 180f, 0f), at120)
        sweep(120, 150)
        assertNear(at150, videoHeight())
        sweep(150, 90)
        assertEquals(440f, videoHeight())
        assertEquals(460f, compose.onNodeWithTag(CONTROLS).getUnclippedBoundsInRoot().top.value)
        sweep(90, 180)
        assertEquals(900f, videoHeight())
        assertTrue(compositions - began <= 1, "Composed ${compositions - began} times; once for the controls that leave")
    }

    @Test
    fun `a trembling hand does not make it tremble`() {
        showPlayer()
        sweep(180, 130, jitter = 1f)
        var last = videoHeight()
        for (degrees in 128 downTo 104 step 2) {
            sendHingeAngle(degrees + if (degrees % 4 == 0) 1f else -1f)
            compose.mainClock.advanceTimeByFrame()
            val now = videoHeight()
            assertTrue(now <= last, "At $degrees degrees the picture grew from $last to $now")
            last = now
        }
    }

    @Test
    fun `an open screen held loosely stays as it is`() {
        showPlayer()
        repeat(60) {
            sendHingeAngle(if (it % 2 == 0) 178.5f else 180f)
            compose.mainClock.advanceTimeByFrame()
            assertEquals(900f, videoHeight())
        }
        compose.onNodeWithTag(CONTROLS).assertDoesNotExist()
    }

    @Test
    fun `at rest it is where the system's posture puts it`() {
        showPlayer()
        sweep(180, 150)
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(900f, videoHeight(), "Stopped at 150 degrees, still flat")

        sweep(150, 130)
        publish(State.HALF_OPENED)
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(440f, videoHeight(), "Stopped at 130 degrees, half open")

        sweep(130, 128)
        assertTrue(videoHeight() < 460f, "Setting off again it goes on from its rest")
    }

    @Test
    fun `a posture that flickers at its own threshold does not get through`() {
        showPlayer()
        sweep(180, 140)
        publish(State.HALF_OPENED)
        compose.mainClock.advanceTimeByFrame()
        postures.clear()
        repeat(8) {
            sendHingeAngle(140f + it % 2)
            publish(if (it % 2 == 0) State.FLAT else State.HALF_OPENED)
            compose.mainClock.advanceTimeBy(48)
        }
        assertFalse(false in postures, "Laid out for $postures")
        publish(State.FLAT)
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(900f, videoHeight(), "A change that lasts does get through")
    }

    @Test
    fun `panes let go of the crease while it bends and lie against it at rest`() {
        compose.setContent {
            ProvideFoldPosture {
                HingeSplit(
                    start = { Box(Modifier.fillMaxSize().testTag(VIDEO)) { SideEffect { compositions++ } } },
                    end = { Box(Modifier.fillMaxSize().testTag(CONTROLS)) },
                    fallbackStartWidth = androidx.compose.ui.unit.Dp(300f),
                )
            }
        }
        begin(Orientation.VERTICAL)
        val composed = compositions
        fun start() = compose.onNodeWithTag(VIDEO).getUnclippedBoundsInRoot().right.value
        fun end() = compose.onNodeWithTag(CONTROLS).getUnclippedBoundsInRoot().left.value
        assertEquals(410f to 430f, start() to end())
        sweep(180, 130)
        assertTrue(start() < 402f && end() > 438f, "Apart by ${end() - start()}")
        val apart = start()
        sweep(130, 160)
        assertTrue(start() > apart)
        sweep(160, 90)
        assertEquals(410f to 430f, start() to end())
        assertEquals(composed, compositions)
    }

    @Test
    fun `the player and its side pane part with the angle in book posture`() {
        var created = 0
        compose.setContent {
            ProvideFoldPosture {
                val split = remember { BookPostureSplit() }
                Box(Modifier.fillMaxSize().then(split.playerModifier).testTag(VIDEO)) {
                    remember { ++created }
                    SideEffect { compositions++ }
                }
                split.SidePane { Box(Modifier.fillMaxSize().testTag(CONTROLS)) }
            }
        }
        begin(Orientation.VERTICAL)
        sweep(180, 140)
        val player = compose.onNodeWithTag(VIDEO).getUnclippedBoundsInRoot()
        assertNear(430 * bendAt(140f, 180f, 0f), player.left.value)
        sweep(140, 180)
        assertEquals(0f, compose.onNodeWithTag(VIDEO).getUnclippedBoundsInRoot().left.value)
        compose.onNodeWithTag(CONTROLS).assertDoesNotExist()
        assertEquals(1, created)
        assertEquals(1, compositions)
    }

    @Test
    fun `without motion only the posture counts`() {
        FoldOptions.change("motion", false)
        showPlayer()
        sweep(180, 100)
        assertEquals(900f, videoHeight())
        assertFalse(hingeIsWatched())
    }

    @Test
    fun `with the system's animations off it jumps`() {
        motionScale.scaleFactor = 0f
        showPlayer()
        sweep(180, 110)
        assertEquals(900f, videoHeight())
        publish(State.HALF_OPENED)
        compose.mainClock.advanceTimeByFrame()
        assertEquals(440f, videoHeight())
    }

    @Test
    fun `the sensor is read only on an open screen in front`() {
        compose.setContent { ProvideFoldPosture {} }
        compose.waitForIdle()
        assertFalse(hingeIsWatched(), "No hinge in this window")
        publish(State.FLAT)
        compose.waitForIdle()
        assertTrue(hingeIsWatched())
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        assertFalse(hingeIsWatched(), "Paused")
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        assertTrue(hingeIsWatched())
    }

    private fun showPlayer() {
        compose.setContent {
            ProvideFoldPosture {
                val split = remember { TabletopPostureSplit() }
                val fold = LocalFold.current
                split.Follow(fold)
                SideEffect {
                    compositions++
                    postures += fold != null
                }
                Box(Modifier.fillMaxSize()) {
                    Box(split.videoModifier.testTag(VIDEO))
                    if (split.controlsShown(tabletop = fold != null)) Box(split.controlsModifier.testTag(CONTROLS))
                }
            }
        }
        begin(Orientation.HORIZONTAL)
    }

    private fun begin(orientation: Orientation) {
        this.orientation = orientation
        publish(State.FLAT)
        compose.waitForIdle()
        sendHingeAngle(180f)
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    /** A hand that moves the hinge 2 degrees in a frame and then holds it for a moment. */
    private fun sweep(from: Int, to: Int, jitter: Float = 0f) {
        val step = if (to < from) -2 else 2
        IntProgression.fromClosedRange(from, to, step).forEachIndexed { index, degrees ->
            sendHingeAngle(degrees + if (index % 2 == 0) jitter else -jitter)
            compose.mainClock.advanceTimeByFrame()
        }
        sendHingeAngle(to.toFloat())
        repeat(12) { compose.mainClock.advanceTimeByFrame() }
    }

    private lateinit var orientation: Orientation

    private fun publish(state: State) {
        val axis = if (::orientation.isInitialized) orientation else Orientation.HORIZONTAL
        val feature = FoldingFeature(compose.activity, size = 20, state = state, orientation = axis)
        publisher.overrideWindowLayoutInfo(TestWindowLayoutInfo(listOf(feature)))
    }

    private fun videoHeight() = compose.onNodeWithTag(VIDEO).getUnclippedBoundsInRoot().let { it.bottom - it.top }.value

    private fun assertNear(expected: Float, actual: Float) = assertTrue(abs(expected - actual) < 6f, "Expected about $expected, was $actual")

    private companion object {
        const val VIDEO = "video"
        const val CONTROLS = "controls"
    }
}
