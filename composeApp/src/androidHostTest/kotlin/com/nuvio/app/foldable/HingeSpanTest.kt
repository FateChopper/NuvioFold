package com.nuvio.app.foldable

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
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
import kotlin.test.assertNull

/** An 840 × 900 dp window at 1x density, so a window-testing hinge sits at x = 420 or y = 450 (px = dp). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w840dp-h900dp-mdpi")
class HingeSpanTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var vertical: IntRange? = null
    private var horizontal: IntRange? = null

    @Test
    fun `a flat crease is an empty range at its position`() {
        show()
        publishHinge(State.FLAT, Orientation.VERTICAL)

        assertEquals(420 until 420, vertical)
        assertEquals(420, vertical?.end)
        assertNull(horizontal)
    }

    @Test
    fun `a half-opened hinge covers its width`() {
        show()
        publishHinge(State.HALF_OPENED, Orientation.VERTICAL, sizePx = 20)

        assertEquals(410 until 430, vertical)
    }

    @Test
    fun `the range is in the layout's own coordinates`() {
        show(startOffset = 80.dp)
        publishHinge(State.FLAT, Orientation.VERTICAL)

        assertEquals(340 until 340, vertical)
    }

    @Test
    fun `right-to-left layouts still count from the physical left`() {
        show(startOffset = 80.dp, layoutDirection = LayoutDirection.Rtl)
        publishHinge(State.HALF_OPENED, Orientation.VERTICAL, sizePx = 20)

        assertEquals(410 until 430, vertical)
    }

    @Test
    fun `a hinge outside the layout is not reported`() {
        show(startOffset = 500.dp)
        publishHinge(State.FLAT, Orientation.VERTICAL)

        assertNull(vertical)
    }

    @Test
    fun `halfOpenedOnly ignores a flat crease`() {
        show(halfOpenedOnly = true)
        publishHinge(State.FLAT, Orientation.VERTICAL)

        assertNull(vertical)
    }

    @Test
    fun `halfOpenedOnly reports a half-opened hinge`() {
        show(halfOpenedOnly = true)
        publishHinge(State.HALF_OPENED, Orientation.VERTICAL)

        assertEquals(420 until 420, vertical)
    }

    @Test
    fun `a horizontal hinge is reported by horizontalIn only`() {
        show(topOffset = 100.dp)
        publishHinge(State.HALF_OPENED, Orientation.HORIZONTAL, sizePx = 20)

        assertEquals(340 until 360, horizontal)
        assertNull(vertical)
    }

    @Test
    fun `no posture means no hinge`() {
        show()

        assertNull(vertical)
        assertNull(horizontal)
    }

    private fun show(
        startOffset: Dp = 0.dp,
        topOffset: Dp = 0.dp,
        halfOpenedOnly: Boolean = false,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
    ) {
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                ProvideFoldPosture {
                    val span = rememberHingeSpan(halfOpenedOnly)
                    Layout(
                        modifier = Modifier.fillMaxSize().padding(start = startOffset, top = topOffset).then(span.modifier),
                    ) { _, constraints ->
                        vertical = with(span) { verticalIn(constraints.maxWidth) }
                        horizontal = with(span) { horizontalIn(constraints.maxHeight) }
                        layout(constraints.maxWidth, constraints.maxHeight) {}
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun publishHinge(state: State, orientation: Orientation, sizePx: Int = 0) {
        val feature = FoldingFeature(compose.activity, size = sizePx, state = state, orientation = orientation)
        publisher.overrideWindowLayoutInfo(TestWindowLayoutInfo(listOf(feature)))
        compose.waitForIdle()
    }
}
