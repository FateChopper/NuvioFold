package com.nuvio.app.features.player

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.window.layout.FoldingFeature.Orientation
import androidx.window.layout.FoldingFeature.State
import androidx.window.testing.layout.FoldingFeature
import androidx.window.testing.layout.TestWindowLayoutInfo
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.foldable.ProvideFoldPosture
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** An 840 × 900 dp window at 1x density; a 20 px window-testing hinge spans x = 410–430 dp. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w840dp-h900dp-mdpi")
class PostureTransitionTest {
    private val motionScale = object : MotionDurationScale {
        override var scaleFactor = 1f
    }

    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>(effectContext = motionScale)

    private var playersCreated = 0
    private var playerCompositions = 0

    @Test
    fun `unfolding into book posture resizes the player and slides the panel in`() {
        showFlat()

        flipTo(State.HALF_OPENED)
        compose.mainClock.advanceTimeBy(150)
        val midway = player()
        assertTrue(midway.width > 410.dp && midway.width < 840.dp, "Midway the player is ${midway.width} wide")
        assertTrue(panel().left < 0.dp, "Midway the panel is still sliding in from the left")

        compose.mainClock.advanceTimeBy(200)
        assertEquals(DpRect(430.dp, 0.dp, 840.dp, 900.dp), player())
        assertEquals(DpRect(0.dp, 0.dp, 410.dp, 900.dp), panel())
        assertEquals(1, playersCreated, "The player is never recreated")
        assertEquals(1, playerCompositions, "The transition only relayouts the player")
    }

    @Test
    fun `leaving book posture slides the panel out before dropping it`() {
        showFlat()
        flipTo(State.HALF_OPENED)
        compose.mainClock.advanceTimeBy(400)

        flipTo(State.FLAT)
        compose.mainClock.advanceTimeBy(150)
        assertTrue(panel().right > 0.dp && panel().right < 410.dp, "Midway the panel is sliding out")

        compose.mainClock.advanceTimeBy(200)
        compose.onNodeWithTag(PANEL).assertDoesNotExist()
        assertEquals(DpRect(0.dp, 0.dp, 840.dp, 900.dp), player())
        assertEquals(1, playerCompositions)
    }

    @Test
    fun `with animations off the book layout holds after one frame`() {
        motionScale.scaleFactor = 0f
        showFlat()

        flipTo(State.HALF_OPENED)
        compose.mainClock.advanceTimeByFrame()
        assertEquals(DpRect(430.dp, 0.dp, 840.dp, 900.dp), player())
        assertEquals(DpRect(0.dp, 0.dp, 410.dp, 900.dp), panel())
    }

    private fun showFlat() {
        compose.setContent {
            ProvideFoldPosture {
                val split = remember { BookPostureSplit() }
                Box(Modifier.fillMaxSize().then(split.playerModifier).testTag(PLAYER)) {
                    remember { ++playersCreated }
                    SideEffect { playerCompositions++ }
                }
                split.SidePane { Box(Modifier.fillMaxSize().testTag(PANEL)) }
            }
        }
        publish(State.FLAT)
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    /** Publishes [state] and runs the frame that recomposes with it, which starts the transition. */
    private fun flipTo(state: State) {
        publish(state)
        compose.mainClock.advanceTimeByFrame()
    }

    private fun publish(state: State) {
        val feature = FoldingFeature(compose.activity, size = 20, state = state, orientation = Orientation.VERTICAL)
        publisher.overrideWindowLayoutInfo(TestWindowLayoutInfo(listOf(feature)))
    }

    private fun player() = compose.onNodeWithTag(PLAYER).getUnclippedBoundsInRoot()

    private fun panel() = compose.onNodeWithTag(PANEL).getUnclippedBoundsInRoot()

    private companion object {
        const val PLAYER = "player"
        const val PANEL = "panel"
    }
}
