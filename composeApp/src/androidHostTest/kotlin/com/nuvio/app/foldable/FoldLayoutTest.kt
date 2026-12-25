package com.nuvio.app.foldable

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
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
import kotlin.test.Test
import kotlin.test.assertEquals

/** An 840 × 900 dp window at 1x density, so the window-testing hinge sits at x = 420 dp. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w840dp-h900dp-mdpi")
class FoldLayoutTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `width classes switch at 600 and 840 dp`() {
        assertEquals(FoldWidthClass.Compact, FoldWidthClass.of(599.dp))
        assertEquals(FoldWidthClass.Medium, FoldWidthClass.of(600.dp))
        assertEquals(FoldWidthClass.Medium, FoldWidthClass.of(839.dp))
        assertEquals(FoldWidthClass.Expanded, FoldWidthClass.of(840.dp))
    }

    @Test
    fun `without a hinge the start pane takes the fallback width`() {
        showSplit()

        assertPanes(startRight = 280.dp, endLeft = 280.dp)
    }

    @Test
    fun `book posture splits the panes at the hinge edges`() {
        showSplit()
        publishHinge(State.HALF_OPENED, Orientation.VERTICAL, sizePx = 20)

        assertPanes(startRight = 410.dp, endLeft = 430.dp)
    }

    @Test
    fun `the crease of a flat inner screen also splits the panes`() {
        showSplit()
        publishHinge(State.FLAT, Orientation.VERTICAL)

        assertPanes(startRight = 420.dp, endLeft = 420.dp)
    }

    @Test
    fun `panes that need the width split at a bent hinge only`() {
        showSplit(bentOnly = true)
        publishHinge(State.FLAT, Orientation.VERTICAL)
        assertPanes(startRight = 280.dp, endLeft = 280.dp)

        publishHinge(State.HALF_OPENED, Orientation.VERTICAL)
        assertPanes(startRight = 420.dp, endLeft = 420.dp)
    }

    @Test
    fun `a horizontal hinge keeps the fallback width`() {
        showSplit()
        publishHinge(State.HALF_OPENED, Orientation.HORIZONTAL)

        assertPanes(startRight = 280.dp, endLeft = 280.dp)
    }

    @Test
    fun `the hinge is found in the split's own coordinates when it does not start at the root`() {
        showSplit(offset = 80.dp)
        publishHinge(State.HALF_OPENED, Orientation.VERTICAL)

        assertPanes(startLeft = 80.dp, startRight = 420.dp, endLeft = 420.dp)
    }

    @Test
    fun `a hinge outside the split keeps the fallback width`() {
        showSplit(offset = 500.dp)
        publishHinge(State.HALF_OPENED, Orientation.VERTICAL)

        assertPanes(startLeft = 500.dp, startRight = 780.dp, endLeft = 780.dp)
    }

    @Test
    fun `a full-width split lays out at the hinge on its first frame`() {
        var shown by mutableStateOf(false)
        val startWidths = mutableListOf<Int>()
        compose.setContent {
            ProvideFoldPosture {
                if (shown) {
                    HingeSplit(
                        modifier = Modifier.fillMaxSize(),
                        start = { Box(Modifier.fillMaxSize().onSizeChanged { startWidths += it.width }) },
                        end = {},
                        fallbackStartWidth = 280.dp,
                    )
                }
            }
        }
        publishHinge(State.HALF_OPENED, Orientation.VERTICAL)
        shown = true
        compose.waitForIdle()

        assertEquals(listOf(420), startWidths, "No frame may lay the split out at the fallback width")
    }

    private fun showSplit(offset: Dp = 0.dp, bentOnly: Boolean = false) {
        compose.setContent {
            ProvideFoldPosture {
                HingeSplit(
                    modifier = Modifier.fillMaxSize().padding(start = offset),
                    start = { Box(Modifier.fillMaxSize().testTag(START)) },
                    end = { Box(Modifier.fillMaxSize().testTag(END)) },
                    fallbackStartWidth = 280.dp,
                    bentOnly = bentOnly,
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

    private fun assertPanes(startRight: Dp, endLeft: Dp, startLeft: Dp = 0.dp) {
        val start = bounds(START)
        val end = bounds(END)
        assertEquals(startLeft, start.left)
        assertEquals(startRight, start.right)
        assertEquals(endLeft, end.left)
        assertEquals(840.dp, end.right)
    }

    private fun bounds(tag: String): DpRect = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot()

    private companion object {
        const val START = "start"
        const val END = "end"
    }
}
