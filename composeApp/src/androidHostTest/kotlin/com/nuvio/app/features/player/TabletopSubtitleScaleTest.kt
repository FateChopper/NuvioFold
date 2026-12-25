package com.nuvio.app.features.player

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.media3.common.text.Cue
import com.nuvio.app.foldable.SubtitleSizeByClass
import com.nuvio.app.foldable.SubtitleSizeClass
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Below-hinge subtitles: Alpha's band scale ("Text size", expanded band only) times our "Size on this screen", applied
 * once. Exo and mpv hand their text cues to the band, so their own size multiplier draws nothing on top of it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w360dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE) // Real text metrics: legacy Robolectric text height ignores the font size.
class TabletopSubtitleScaleTest {
    @get:Rule
    val compose = createComposeRule()

    @AfterTest
    fun resetScales() = SubtitleSizeClass.entries.forEach { SubtitleSizeByClass.setScale(it, 1f) }

    @Test
    fun `band text scale is Alpha's band scale times the user's size`() {
        assertEquals(1f, foldCaptionTextScale(expanded = false, large = false, userScale = 1f))
        assertEquals(1.5f, foldCaptionTextScale(expanded = false, large = true, userScale = 1.5f), 1e-4f, "Text size only grows the expanded band")
        assertEquals(1.35f * 1.5f, foldCaptionTextScale(expanded = true, large = false, userScale = 1.5f), 1e-4f)
        assertEquals(1.8f * 0.5f, foldCaptionTextScale(expanded = true, large = true, userScale = 0.5f), 1e-4f)
    }

    /** Doubling "Size on this screen" doubles the band's text, not quadruples it (no second multiplier on the path). */
    @Test
    fun `the band draws the user's size once`() {
        compose.setContent {
            CompositionLocalProvider(LocalCaptionBand provides CaptionBand(top = 0.dp, height = 600.dp, expanded = false)) {
                FoldSubtitleOverlay(
                    styledSubtitleCues(listOf(StyledSubtitleBlock(AnnotatedString(SAMPLE)))),
                    SubtitleStyleState.DEFAULT,
                )
            }
        }
        val heights = listOf(1f, 2f).map { userScale ->
            SubtitleSizeClass.entries.forEach { SubtitleSizeByClass.setScale(it, userScale) }
            compose.waitForIdle()
            compose.onNodeWithText(SAMPLE, substring = true).getBoundsInRoot().height.value
        }
        val ratio = heights[1] / heights[0]
        assertTrue(ratio in 1.8f..2.2f, "2x size drew ${ratio}x (heights $heights)")
    }

    @Test
    fun `Exo sends text and pictures to the band`() {
        val presenter = SubtitleCuePresenter { SubtitleStyleState.DEFAULT }
        presenter.tabletopText = true
        val text = Cue.Builder().setText(SAMPLE).build()
        val bitmap = Cue.Builder().setBitmap(android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888)).setSize(0.4f).build()

        assertEquals(emptyList(), presenter.present(listOf(text, bitmap)))
        assertEquals(SAMPLE, presenter.cues.blocks.single().text.text)
        assertEquals(0.4f, presenter.cues.pictures.single().width)

        presenter.tabletopText = false
        assertEquals(listOf(text, bitmap), presenter.refresh(), "back on the video when the device opens")
    }

    @Test
    fun `the spoken lines of ASS go to the band, whoever draws ASS`() {
        val lines = ssaCues("Dialogue: 0,0:00:00.00,0:00:05.00,Default,,0,0,0,,{\\i1}$SAMPLE", "Dialogue: 0,0:00:00.00,0:00:05.00,Default,,0,0,0,,{\\pos(40,30)}SHOP")
        for (libass in listOf(false, true)) {
            val presenter = SubtitleCuePresenter { SubtitleStyleState.DEFAULT }
            assertEquals(if (libass) emptyList() else lines, presenter.present(lines, canStyle = false, byLibass = libass), "on the video, drawn once")
            assertTrue(presenter.cues.isEmpty)

            presenter.tabletopText = true
            assertEquals(if (libass) emptyList() else listOf("SHOP"), presenter.refresh().map { "${it.text}" })
            assertEquals(SAMPLE, presenter.cues.blocks.single().text.text)

            presenter.libassYields = false
            presenter.refresh()
            assertEquals(libass, presenter.cues.isEmpty, "never twice, when libass draws into the video's frames")
        }
    }

    private fun ssaCues(vararg dialogue: String): List<Cue> {
        val script = """
            [Script Info]
            PlayResX: 100
            PlayResY: 100

            [V4+ Styles]
            Format: Name, Fontname, Fontsize, PrimaryColour, Alignment, MarginL, MarginR, MarginV
            Style: Default,Arial,20,&H00FFFFFF,2,10,10,10
            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
        """.trimIndent() + "\n" + dialogue.joinToString("\n")
        val parsed = mutableListOf<androidx.media3.extractor.text.CuesWithTiming>()
        val bytes = script.toByteArray()
        androidx.media3.extractor.text.ssa.SsaParser()
            .parse(bytes, 0, bytes.size, androidx.media3.extractor.text.SubtitleParser.OutputOptions.allCues()) { parsed += it }
        return parsed.first { it.cues.isNotEmpty() }.cues
    }

    @Test
    fun `mpv hands text and ASS to the band and keeps pictures`() {
        for (codec in listOf("subrip", "ass")) assertTrue(mpvTextInOverlay(lowerCaptions = true, styledOverlay = false, codec), codec)
        assertFalse(mpvTextInOverlay(lowerCaptions = true, styledOverlay = false, "hdmv_pgs_subtitle"))
        assertFalse(mpvTextInOverlay(lowerCaptions = false, styledOverlay = false, "subrip"))
        assertFalse(mpvTextInOverlay(lowerCaptions = false, styledOverlay = true, "ass"), "the styled overlay would lose its styles")
        assertEquals(1.5, mpvSubScale("no", assScale = 1.2, classScale = 1.5), 1e-9)
        assertEquals(1.8, mpvSubScale("scale", assScale = 1.2, classScale = 1.5), 1e-9)
    }

    @Test
    fun `signs and drawings of ASS stay out of the band`() {
        val spoken = "{\\i1}Hello{\\i0} there"
        assertEquals(spoken, assDialogue("{\\an8\\pos(320,40)}SHOP\n$spoken\n{\\p1}m 0 0 l 10 0"))
    }

    @Test
    fun `a picture subtitle is drawn in the band`() {
        val image = android.graphics.Bitmap.createBitmap(100, 20, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(-1) }.asImageBitmap()
        compose.setContent {
            CompositionLocalProvider(LocalCaptionBand provides CaptionBand(top = 400.dp, height = 300.dp, expanded = true)) {
                FoldSubtitleOverlay(StyledSubtitleCues(pictures = listOf(SubtitlePicture(image, 0.5f))), SubtitleStyleState.DEFAULT)
            }
        }
        val pixels = compose.onRoot().captureToImage().toPixelMap()
        assertEquals(androidx.compose.ui.graphics.Color.Black, pixels[2, 410], "the band")
        assertEquals(androidx.compose.ui.graphics.Color.White, pixels[180, 550], "the picture")
    }

    private companion object {
        const val SAMPLE = "Below the hinge"
    }
}
