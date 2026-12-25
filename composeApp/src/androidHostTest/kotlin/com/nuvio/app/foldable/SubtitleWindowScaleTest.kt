package com.nuvio.app.foldable

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.player.StyledSubtitleBlock
import com.nuvio.app.features.player.StyledSubtitleCues
import com.nuvio.app.features.player.StyledSubtitleOverlay
import com.nuvio.app.features.player.SubtitleStyleState
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w500dp-h500dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SubtitleWindowScaleTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `the scale is 1 at full size and follows the window height below it`() {
        assertEquals(1f, subtitleWindowScale(windowHeightPx = 1080f, fullHeightPx = 1080f))
        assertEquals(1f, subtitleWindowScale(windowHeightPx = 1200f, fullHeightPx = 1080f))
        assertEquals(0.5f, subtitleWindowScale(windowHeightPx = 540f, fullHeightPx = 1080f))
    }

    @Test
    fun `a tiny window keeps the floor, and an unknown full size falls back to 0_4`() {
        assertEquals(MinSubtitleWindowScale, subtitleWindowScale(windowHeightPx = 100f, fullHeightPx = 1080f))
        // PiP from the inner screen is no smaller than r011's 135 / 360 dp.
        assertEquals(0.375f, subtitleWindowScale(windowHeightPx = 135f, fullHeightPx = 840f))
        assertEquals(0.4f, subtitleWindowScale(windowHeightPx = 300f, fullHeightPx = 0f))
        assertEquals(0.4f, subtitleWindowScale(windowHeightPx = 300f, fullHeightPx = -1f))
    }

    @Test
    fun `the overlay at scale 0_4 draws its text at most 0_45 of the height it has at 1`() {
        var scale by mutableFloatStateOf(1f)
        val cues = StyledSubtitleCues(listOf(StyledSubtitleBlock(AnnotatedString(Line))))
        compose.setContent {
            Box(Modifier.size(400.dp).background(Color.Blue)) { StyledSubtitleOverlay(cues, Style, scale = scale) }
        }

        val full = textHeight()
        scale = 0.4f
        compose.waitForIdle()

        val small = textHeight()
        assertTrue(small in 1..(full * 0.45f).toInt(), "$small px tall at 0.4 against $full px at 1")
    }

    @Test
    fun `on a 360 dp tall player the user's 120 percent draws the cue larger than 100 percent`() {
        // r015 finding 1: the PiP cap (player height / 360 dp) used to swallow the user's class scale here.
        var userScale by mutableFloatStateOf(1f)
        val cues = StyledSubtitleCues(listOf(StyledSubtitleBlock(AnnotatedString(Line))))
        compose.setContent {
            Box(Modifier.size(width = 480.dp, height = 360.dp).background(Color.Blue)) {
                StyledSubtitleOverlay(cues, Style, userScale = userScale)
            }
        }

        val normal = textHeight()
        userScale = 1.2f
        compose.waitForIdle()

        val larger = textHeight()
        assertTrue(larger >= normal * 1.12f, "$larger px tall at 120 % against $normal px at 100 %")
    }

    /** The number of pixel rows with text in them: white glyphs, antialiased over the blue background. */
    private fun textHeight(): Int {
        val pixels = compose.onRoot().captureToImage().toPixelMap()
        return (0 until pixels.height).count { y ->
            (0 until pixels.width).any { x -> pixels[x, y].red > 0.5f }
        }
    }

    private companion object {
        const val Line = "A subtitle line"
        val Style = SubtitleStyleState(fontSizeSp = 40, outlineEnabled = false)
    }
}
