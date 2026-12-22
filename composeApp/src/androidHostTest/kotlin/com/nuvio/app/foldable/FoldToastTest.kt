package com.nuvio.app.foldable

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.window.layout.FoldingFeature.Orientation
import androidx.window.layout.FoldingFeature.State
import androidx.window.testing.layout.FoldingFeature
import androidx.window.testing.layout.TestWindowLayoutInfo
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.ui.NuvioToastHost
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue

/** The app's toast host at 1x density with a 20 px window-testing hinge in the middle of the window. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FoldToastTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @AfterTest
    fun dismissToast() = NuvioToastController.dismiss()

    @Test
    @Config(qualifiers = "w840dp-h900dp-mdpi")
    fun `book centres the toast in the end pane, clear of the hinge`() {
        val toast = showToast(Orientation.VERTICAL, State.HALF_OPENED)

        assertTrue(toast.left >= 430.dp + HingeClearance, "the toast starts at ${toast.left}, inside the hinge clearance")
        assertTrue(toast.right <= 840.dp - HingeClearance, "the toast ends at ${toast.right}")
        assertCentredOn(635.dp, toast) // the end pane's centre
    }

    @Test
    @Config(qualifiers = "w900dp-h840dp-mdpi")
    fun `tabletop keeps the toast in the top pane`() {
        val toast = showToast(Orientation.HORIZONTAL, State.HALF_OPENED)

        assertTrue(toast.bottom <= 410.dp - HingeClearance, "the toast ends at ${toast.bottom}, on the hinge")
    }

    @Test
    @Config(qualifiers = "w840dp-h900dp-mdpi")
    fun `a flat crease keeps the toast centred on the window`() {
        val toast = showToast(Orientation.VERTICAL, State.FLAT)

        assertCentredOn(420.dp, toast)
    }

    private fun showToast(orientation: Orientation, state: State): DpRect {
        compose.setContent {
            NuvioTheme(darkTheme = true) {
                ProvideFoldPosture {
                    Box(Modifier.fillMaxSize()) {
                        NuvioToastHost(modifier = Modifier.align(Alignment.TopCenter).foldToastPane())
                    }
                }
            }
        }
        val feature = FoldingFeature(compose.activity, size = 20, state = state, orientation = orientation)
        publisher.overrideWindowLayoutInfo(TestWindowLayoutInfo(listOf(feature)))
        compose.waitForIdle()
        NuvioToastController.show(MESSAGE, durationMillis = 60_000L)
        compose.mainClock.advanceTimeBy(1_000L)
        compose.waitForIdle()
        return compose.onNodeWithText(MESSAGE).getUnclippedBoundsInRoot()
    }

    private fun assertCentredOn(centre: Dp, toast: DpRect) {
        val actual = (toast.left + toast.right) / 2
        assertTrue(abs((actual - centre).value) <= 1f, "the toast is centred on $actual, not $centre")
    }

    private companion object {
        const val MESSAGE = "Added to Plan to Watch"
    }
}
