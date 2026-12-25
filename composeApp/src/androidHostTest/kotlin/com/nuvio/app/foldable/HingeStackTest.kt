package com.nuvio.app.foldable

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.window.layout.FoldingFeature.Orientation
import androidx.window.layout.FoldingFeature.State
import androidx.window.testing.layout.FoldingFeature
import androidx.window.testing.layout.TestWindowLayoutInfo
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A 900 × 840 dp window at 1x density (a Z Fold inner screen in tabletop), so the hinge sits at y = 420 dp. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w900dp-h840dp-mdpi")
class HingeStackTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `tabletop fills the top pane up to the hinge and the bottom pane after it`() {
        showStack()
        publishHinge(State.HALF_OPENED, Orientation.HORIZONTAL, sizePx = 20)

        assertPanes(topBottom = 410.dp, bottomTop = 430.dp)
    }

    @Test
    fun `without a hinge the top pane keeps its own height`() {
        showStack()

        assertPanes(topBottom = 120.dp, bottomTop = 120.dp)
    }

    @Test
    fun `a vertical hinge does not split the stack`() {
        showStack()
        publishHinge(State.HALF_OPENED, Orientation.VERTICAL)

        assertPanes(topBottom = 120.dp, bottomTop = 120.dp)
    }

    private fun showStack() {
        compose.setContent {
            ProvideFoldPosture {
                HingeStack(
                    modifier = Modifier.fillMaxSize(),
                    top = { Box(Modifier.fillMaxWidth().height(120.dp).testTag(TOP)) },
                    bottom = { Box(Modifier.fillMaxSize().testTag(BOTTOM)) },
                )
            }
        }
        compose.waitForIdle()
    }

    private fun publishHinge(state: State, orientation: Orientation, sizePx: Int = 0) {
        val feature = FoldingFeature(compose.activity, size = sizePx, state = state, orientation = orientation)
        publisher.overrideWindowLayoutInfo(TestWindowLayoutInfo(listOf(feature)))
        compose.waitForIdle()
    }

    /** Pane edges within 1 px (1 dp here) of the expected ones; the bottom pane always reaches the window's end. */
    private fun assertPanes(topBottom: Dp, bottomTop: Dp) {
        val top = bounds(TOP)
        val bottom = bounds(BOTTOM)
        assertEquals(0.dp, top.top)
        assertWithinPx(topBottom, top.bottom)
        assertWithinPx(bottomTop, bottom.top)
        assertEquals(840.dp, bottom.bottom)
    }

    private fun assertWithinPx(expected: Dp, actual: Dp) =
        assertTrue(abs((expected - actual).value) <= 1f, "Expected $expected ± 1 px, was $actual")

    private fun bounds(tag: String): DpRect = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot()

    private companion object {
        const val TOP = "top"
        const val BOTTOM = "bottom"
    }
}
