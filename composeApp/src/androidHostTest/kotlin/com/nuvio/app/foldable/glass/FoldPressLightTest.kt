package com.nuvio.app.foldable.glass

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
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
import kotlin.test.assertTrue

/** A black panel, 200 dp wide at 1x density, pressed near its left end. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FoldPressLightTest {
    @get:Rule
    val compose = createComposeRule()

    private var clicks = 0

    private fun lightAt(x: Int) = android.graphics.Color.red(compose.onNodeWithTag("panel").captureToImage().asAndroidBitmap().getPixel(x, 30))

    @Test
    fun `the glass lights up where it is pressed, goes dark again and still clicks`() {
        compose.setContent {
            Box(Modifier.testTag("panel").size(200.dp, 60.dp).background(Color.Black).foldPressLight().clickable(null, null) { clicks++ })
        }
        assertEquals(0, lightAt(20))
        compose.onNodeWithTag("panel").performTouchInput { down(Offset(20f, 30f)) }
        compose.mainClock.advanceTimeBy(500)
        assertTrue(lightAt(20) > lightAt(180) + 10, "near ${lightAt(20)}, far ${lightAt(180)}")
        compose.onNodeWithTag("panel").performTouchInput { up() }
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(0, lightAt(20))
        assertEquals(1, clicks)
    }
}
