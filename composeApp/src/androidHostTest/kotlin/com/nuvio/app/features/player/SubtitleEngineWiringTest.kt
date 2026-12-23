package com.nuvio.app.features.player

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.AnnotatedString
import androidx.media3.common.text.Cue
import androidx.media3.ui.PlayerView
import com.nuvio.app.foldable.SubtitleSizeByClass
import com.nuvio.app.foldable.SubtitleSizeClass
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The engines' "Size on this screen" wiring (r015 R1-2, R2-1): Exo's `SubtitleView` and the styled overlay draw the
 * window's size multiplier, so deleting the wiring fails here and not only on a device.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w480dp-h360dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SubtitleEngineWiringTest {
    @get:Rule
    val compose = createComposeRule()

    @AfterTest
    fun resetScales() = SubtitleSizeClass.entries.forEach { SubtitleSizeByClass.setScale(it, 1f) }

    @Test
    fun `Exo's fixed subtitle size follows the window's scale`() {
        assertScaled(pipVideoHeightPx = null)
    }

    @Test
    fun `Exo's PiP subtitle size, a fraction of the video height, follows the window's scale`() {
        assertScaled(pipVideoHeightPx = 360f)
    }

    @Test
    fun `the styled overlay draws the cover's size`() {
        compose.setContent { FoldStyledSubtitleOverlay(CUE, SubtitleStyleState.DEFAULT) }
        val atDefault = cueHeight()

        SubtitleSizeByClass.setScale(SubtitleSizeClass.COVER, 1.2f)
        compose.waitForIdle()

        val atCover = cueHeight()
        assertTrue(atCover >= atDefault * 1.12f, "cue $atCover px at COVER 120 %, $atDefault px at 100 %")
    }

    @Test
    fun `the libass scale is the style's own scale times the window's`() {
        assertEquals(1.2f, assFontScale(1.0, 1.2f))
        assertEquals(1.5f, assFontScale(1.5, 1f))
        assertEquals(0.9f, assFontScale(1.5, 0.6f), 0.0001f)
    }

    private fun assertScaled(pipVideoHeightPx: Float?) {
        val atDefault = textInkHeight(pipVideoHeightPx, classScale = 1f)
        val scaled = textInkHeight(pipVideoHeightPx, classScale = 1.5f)
        val ratio = scaled.toFloat() / atDefault
        assertTrue(ratio in 1.4f..1.6f, "ink $scaled px at 1.5, $atDefault px at 1 (×$ratio)")
    }

    /** Height of the drawn cue's ink in a 480×360 player, after [applySubtitleStyle] at [classScale]. */
    private fun textInkHeight(pipVideoHeightPx: Float?, classScale: Float): Int {
        val view = PlayerView(RuntimeEnvironment.getApplication())
        view.applySubtitleStyle(SubtitleStyleState.DEFAULT.copy(fontSizeSp = 40), pipVideoHeightPx, classScale)
        val subtitles = checkNotNull(view.subtitleView)
        subtitles.setCues(listOf(Cue.Builder().setText("Hi").build()))
        subtitles.measure(exactly(480), exactly(360))
        subtitles.layout(0, 0, 480, 360)
        val bitmap = Bitmap.createBitmap(480, 360, Bitmap.Config.ARGB_8888)
        subtitles.draw(Canvas(bitmap))
        val inkRows = (0 until bitmap.height).filter { y -> (0 until bitmap.width).any { x -> bitmap.getPixel(x, y) ushr 24 != 0 } }
        check(inkRows.isNotEmpty()) { "no cue drawn" }
        return inkRows.last() - inkRows.first() + 1
    }

    private fun exactly(px: Int) = View.MeasureSpec.makeMeasureSpec(px, View.MeasureSpec.EXACTLY)

    private fun cueHeight(): Float = compose.onNodeWithText(CUE_TEXT).fetchSemanticsNode().boundsInRoot.height
}

private const val CUE_TEXT = "Fold it away, the night is young."
private val CUE = StyledSubtitleCues(listOf(StyledSubtitleBlock(AnnotatedString(CUE_TEXT))))
