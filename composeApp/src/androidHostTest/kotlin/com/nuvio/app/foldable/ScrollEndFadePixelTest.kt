package com.nuvio.app.foldable

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A 200 dp viewport at 1x density over a coloured background, with white content on one half of it. The fade must
 * leave the background as it is and blend only the content toward it (r010 painted a black band instead).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w400dp-h400dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScrollEndFadePixelTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `a vertical fade blends the content toward the background and leaves the background unchanged`() {
        compose.setContent {
            Box(Modifier.size(200.dp).background(Background)) {
                // Content covers x 0–100; the background shows through x 100–200 at every height.
                Column(Modifier.size(200.dp).fadingVerticalScroll()) {
                    repeat(10) { Box(Modifier.size(width = 100.dp, height = 40.dp).background(Content)) }
                }
            }
        }

        // The fade band is y 168–200.
        assertFade(background = 150 to 192, faded = 50 to 184, unfaded = 50 to 100)
    }

    @Test
    fun `a lazy list fade blends the content toward the background and leaves the background unchanged`() {
        compose.setContent {
            Box(Modifier.size(200.dp).background(Background)) {
                // Content covers x 0–100; the background shows through x 100–200 at every height.
                val state = rememberLazyListState()
                LazyColumn(Modifier.size(200.dp).fadeLazyListEnd(state), state) {
                    items(10) { Box(Modifier.size(width = 100.dp, height = 40.dp).background(Content)) }
                }
            }
        }

        // The fade band is y 168–200.
        assertFade(background = 150 to 192, faded = 50 to 184, unfaded = 50 to 100)
    }

    @Test
    fun `a horizontal fade in RTL blends at the left end and leaves the background unchanged`() {
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                Box(Modifier.size(200.dp).background(Background)) {
                    // Content covers y 0–100; it starts at the right and overflows past the left edge.
                    val state = rememberScrollState()
                    Row(Modifier.size(200.dp).fadeScrollEnd(state).horizontalScroll(state)) {
                        repeat(10) { Box(Modifier.size(width = 40.dp, height = 100.dp).background(Content)) }
                    }
                }
            }
        }

        // The fade band is x 0–32.
        assertFade(background = 8 to 150, faded = 16 to 50, unfaded = 100 to 50)
    }

    private fun assertFade(background: Pair<Int, Int>, faded: Pair<Int, Int>, unfaded: Pair<Int, Int>) {
        val pixels = compose.onRoot().captureToImage().toPixelMap()
        fun at(point: Pair<Int, Int>) = pixels[point.first, point.second]

        assertTrue(at(background).near(Background), "The background under the fade at $background is ${at(background)}")
        assertTrue(at(unfaded).near(Content), "Content before the fade at $unfaded is ${at(unfaded)}")
        val blended = at(faded)
        val between = listOf(
            Triple(blended.red, Content.red, Background.red),
            Triple(blended.green, Content.green, Background.green),
            Triple(blended.blue, Content.blue, Background.blue),
        ).all { (value, from, to) -> value in minOf(from, to) - Tolerance..maxOf(from, to) + Tolerance }
        assertTrue(
            between && !blended.near(Content) && !blended.near(Background),
            "Content in the fade at $faded is $blended, not between $Content and $Background",
        )
    }

    private fun Color.near(other: Color) =
        abs(red - other.red) < Tolerance && abs(green - other.green) < Tolerance && abs(blue - other.blue) < Tolerance

    private companion object {
        val Background = Color(0xFF2E7D32)
        val Content = Color.White
        const val Tolerance = 0.02f
    }
}
