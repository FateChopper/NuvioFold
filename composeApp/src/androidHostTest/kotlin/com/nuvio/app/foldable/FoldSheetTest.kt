package com.nuvio.app.foldable

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.width
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.window.layout.FoldingFeature.Orientation
import androidx.window.layout.FoldingFeature.State
import androidx.window.testing.layout.FoldingFeature
import androidx.window.testing.layout.TestWindowLayoutInfo
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.core.ui.FoldPosture
import com.nuvio.app.core.ui.LocalFoldPosture
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.NuvioTheme
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * An 840 × 900 dp window at 1x density; a 20 px window-testing hinge spans x = 410–430 dp. The sheet column has a
 * 10 dp margin, so its content sits 10 dp inside the column.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w840dp-h900dp-mdpi")
class FoldSheetTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `book posture puts the sheet in the end pane, clear of the hinge`() {
        showSheet()
        publishHinge(State.HALF_OPENED)

        val content = contentBounds()
        assertTrue(content.left >= HingeRight + HingeClearance, "content starts at ${content.left}")
        assertWithinDp(content.left - HingeRight, WindowWidth - content.right)
    }

    /** On the modifier alone: the dialog window follows the app's RTL support, which the host test app lacks. */
    @Test
    fun `book posture in RTL uses the physical left pane`() {
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                ProvideFoldPosture {
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.foldSheetPane().fillMaxWidth().height(200.dp).testTag(CONTENT))
                    }
                }
            }
        }
        publishHinge(State.HALF_OPENED)

        val content = contentBounds()
        assertEquals(HingeClearance, content.left)
        assertEquals(HingeLeft - HingeClearance, content.right)
    }

    /** The sheet column sits right of the hinge, in a window twice as wide: Material's cap and centring apply. */
    @Test
    @Config(qualifiers = "w1700dp-h900dp-mdpi")
    fun `a book hinge that misses the sheet keeps it capped and centred`() {
        val posture = FoldPosture(
            state = FoldPosture.State.HalfOpened,
            orientation = FoldPosture.Orientation.Vertical,
            hinge = DpRect(HingeLeft, 0.dp, HingeRight, 900.dp),
            isSeparating = true,
            isOccluding = false,
        )
        compose.setContent {
            CompositionLocalProvider(LocalFoldPosture provides posture) {
                Box(Modifier.fillMaxSize().padding(start = PaneStart)) {
                    Box(Modifier.foldSheetPane().fillMaxWidth().height(200.dp).testTag(CONTENT))
                }
            }
        }
        compose.waitForIdle()

        val content = contentBounds()
        assertTrue(content.width <= 640.dp, "sheet is ${content.width} wide")
        assertWithinDp(content.left - PaneStart, 1700.dp - content.right)
    }

    /** The end pane is 10 dp wide, less than the clearance on both sides: the sheet collapses instead of throwing. */
    @Test
    fun `an end pane narrower than twice the clearance does not throw`() {
        val posture = FoldPosture(
            state = FoldPosture.State.HalfOpened,
            orientation = FoldPosture.Orientation.Vertical,
            hinge = DpRect(810.dp, 0.dp, 830.dp, 900.dp),
            isSeparating = true,
            isOccluding = false,
        )
        compose.setContent {
            CompositionLocalProvider(LocalFoldPosture provides posture) {
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.foldSheetPane().fillMaxWidth().height(200.dp).testTag(CONTENT))
                }
            }
        }
        compose.waitForIdle()

        assertEquals(0.dp, contentBounds().width)
    }

    @Test
    fun `a flat crease keeps the centred sheet`() {
        showSheet()
        publishHinge(State.FLAT)

        assertCentredSheet()
    }

    @Test
    fun `no hinge keeps the centred sheet`() {
        showSheet()

        assertCentredSheet()
    }

    /** Material's 640 dp sheet, centred in 840 dp, minus the column's 10 dp margin: as in r007. */
    @Test
    fun `a dialog fills the window only while the fold is bent, so its pane can place it`() {
        val hinge = DpRect(HingeLeft, 0.dp, HingeRight, 900.dp)
        var state by mutableStateOf(FoldPosture.State.HalfOpened)
        var fillsWindow = false
        compose.setContent {
            val posture = FoldPosture(state, FoldPosture.Orientation.Vertical, hinge, isSeparating = true, isOccluding = false)
            CompositionLocalProvider(LocalFoldPosture provides posture) {
                fillsWindow = !foldDialogProperties().usePlatformDefaultWidth
            }
        }
        compose.waitForIdle()
        assertTrue(fillsWindow, "bent")

        state = FoldPosture.State.Flat
        compose.waitForIdle()
        assertFalse(fillsWindow, "flat")
    }

    private fun assertCentredSheet() {
        val content = contentBounds()
        assertEquals(110.dp, content.left)
        assertEquals(730.dp, content.right)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    private fun showSheet() {
        compose.setContent {
            NuvioTheme(darkTheme = true) {
                ProvideFoldPosture {
                    NuvioModalBottomSheet(
                        onDismissRequest = {},
                        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                    ) {
                        Box(Modifier.fillMaxWidth().height(200.dp).testTag(CONTENT))
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun publishHinge(state: State) {
        val feature = FoldingFeature(compose.activity, size = 20, state = state, orientation = Orientation.VERTICAL)
        publisher.overrideWindowLayoutInfo(TestWindowLayoutInfo(listOf(feature)))
        compose.waitForIdle()
    }

    private fun assertWithinDp(expected: Dp, actual: Dp) =
        assertTrue(abs((expected - actual).value) <= 1f, "Expected $expected ± 1 dp, was $actual")

    private fun contentBounds(): DpRect = compose.onNodeWithTag(CONTENT).getUnclippedBoundsInRoot()

    private companion object {
        const val CONTENT = "sheet-content"
        val HingeLeft = 410.dp
        val HingeRight = 430.dp
        val WindowWidth = 840.dp
        val PaneStart = 440.dp
    }
}
