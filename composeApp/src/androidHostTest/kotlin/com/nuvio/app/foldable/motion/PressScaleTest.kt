package com.nuvio.app.foldable.motion

import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertEquals

/** A red 100 dp square on white at 1x density, pressed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PressScaleTest {
    @get:Rule
    val compose = createComposeRule()

    private var clicks = 0

    private val edge get() = compose.onNodeWithTag("button").captureToImage().asAndroidBitmap().getPixel(1, 50)

    @Test
    fun `it goes in under the finger, comes back and still clicks`() {
        compose.setContent {
            Box(Modifier.background(Color.White).testTag("button")) {
                Box(Modifier.clickable(null, PressScale) { clicks++ }.size(100.dp).background(Color.Red))
            }
        }
        assertEquals(android.graphics.Color.RED, edge)
        compose.onNodeWithTag("button").performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(500)
        assertEquals(android.graphics.Color.WHITE, edge)
        compose.onNodeWithTag("button").performTouchInput { up() }
        compose.mainClock.advanceTimeBy(500)
        assertEquals(android.graphics.Color.RED, edge)
        assertEquals(1, clicks)
    }

    @Test
    fun `it is outlined while it has focus`() {
        val source = MutableInteractionSource()
        compose.setContent { Box(Modifier.testTag("button").indication(source, PressScale).size(100.dp).background(Color.Red)) }
        assertEquals(android.graphics.Color.RED, edge)
        val focus = FocusInteraction.Focus()
        compose.runOnIdle { source.tryEmit(focus) }
        compose.waitForIdle()
        assertEquals(android.graphics.Color.WHITE, edge)
        compose.runOnIdle { source.tryEmit(FocusInteraction.Unfocus(focus)) }
        compose.waitForIdle()
        assertEquals(android.graphics.Color.RED, edge)
    }
}
