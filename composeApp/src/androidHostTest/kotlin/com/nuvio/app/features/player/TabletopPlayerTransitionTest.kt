package com.nuvio.app.features.player

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.height
import androidx.window.layout.FoldingFeature.Orientation
import androidx.window.layout.FoldingFeature.State
import androidx.window.testing.layout.FoldingFeature
import androidx.window.testing.layout.TestWindowLayoutInfo
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.core.ui.LocalFold
import com.nuvio.app.foldable.ProvideFoldPosture
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** An 840 × 900 dp window at 1x density; a 20 px window-testing hinge spans y = 440–460 dp. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w840dp-h900dp-mdpi")
class TabletopPlayerTransitionTest {
    private val motionScale = object : MotionDurationScale {
        override var scaleFactor = 1f
    }

    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>(effectContext = motionScale)

    private var videosCreated = 0
    private var videoCompositions = 0

    @Test
    fun `folding into tabletop shrinks the video and slides the controls up`() {
        showFlat()

        flipTo(State.HALF_OPENED)
        compose.mainClock.advanceTimeBy(150)
        val midway = video()
        assertTrue(midway.height > 440.dp && midway.height < 900.dp, "Midway the video is ${midway.height} tall")
        assertTrue(controls().top > 460.dp && controls().top < 900.dp, "Midway the controls are coming up, at ${controls().top}")

        compose.mainClock.advanceTimeBy(200)
        assertEquals(DpRect(0.dp, 0.dp, 840.dp, 440.dp), video())
        assertEquals(DpRect(0.dp, 460.dp, 840.dp, 900.dp), controls())
        assertEquals(1, videosCreated, "The video is never recreated")
        assertEquals(1, videoCompositions, "The transition only relayouts the video")
    }

    @Test
    fun `unfolding grows the video back and slides the controls out`() {
        showFlat()
        flipTo(State.HALF_OPENED)
        compose.mainClock.advanceTimeBy(400)

        flipTo(State.FLAT)
        compose.mainClock.advanceTimeBy(150)
        assertTrue(video().height > 440.dp && video().height < 900.dp, "Midway the video is ${video().height} tall")
        assertTrue(controls().top > 460.dp && controls().top < 900.dp, "Midway the controls are leaving")

        compose.mainClock.advanceTimeBy(200)
        assertEquals(DpRect(0.dp, 0.dp, 840.dp, 900.dp), video())
        compose.onNodeWithTag(CONTROLS).assertDoesNotExist()
        assertEquals(1, videoCompositions)
    }

    @Test
    fun `with animations off the tabletop layout holds after one frame`() {
        motionScale.scaleFactor = 0f
        showFlat()

        flipTo(State.HALF_OPENED)
        compose.mainClock.advanceTimeByFrame()
        assertEquals(DpRect(0.dp, 0.dp, 840.dp, 440.dp), video())
        assertEquals(DpRect(0.dp, 460.dp, 840.dp, 900.dp), controls())
    }

    private fun showFlat() {
        compose.setContent {
            ProvideFoldPosture {
                val split = remember { TabletopPostureSplit() }
                val fold = LocalFold.current
                split.Follow(fold)
                Box(Modifier.fillMaxSize()) {
                    Video(split.videoModifier.testTag(VIDEO))
                    if (split.controlsShown(tabletop = fold != null)) {
                        Box(split.controlsModifier.testTag(CONTROLS))
                    }
                }
            }
        }
        publish(State.FLAT)
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    /** Stands in for the player surface, which skips recomposing while its modifier is unchanged. */
    @Composable
    private fun Video(modifier: Modifier) {
        remember { ++videosCreated }
        SideEffect { videoCompositions++ }
        Box(modifier)
    }

    /** Publishes [state] and runs the frame that recomposes with it, which starts the transition. */
    private fun flipTo(state: State) {
        publish(state)
        compose.mainClock.advanceTimeByFrame()
    }

    private fun publish(state: State) {
        val feature = FoldingFeature(compose.activity, size = 20, state = state, orientation = Orientation.HORIZONTAL)
        publisher.overrideWindowLayoutInfo(TestWindowLayoutInfo(listOf(feature)))
    }

    private fun video() = compose.onNodeWithTag(VIDEO).getUnclippedBoundsInRoot()

    private fun controls() = compose.onNodeWithTag(CONTROLS).getUnclippedBoundsInRoot()

    private companion object {
        const val VIDEO = "video"
        const val CONTROLS = "controls"
    }
}
