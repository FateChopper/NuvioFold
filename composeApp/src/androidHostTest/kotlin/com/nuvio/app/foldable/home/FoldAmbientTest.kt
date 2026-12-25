package com.nuvio.app.foldable.home

import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import com.nuvio.app.core.ui.PosterCardStyleUiState
import com.nuvio.app.core.ui.SampledPixels
import com.nuvio.app.core.ui.NuvioPosterShape
import androidx.compose.ui.unit.dp
import com.nuvio.app.foldable.glass.FoldGlassTokens
import com.nuvio.app.foldable.glass.foldGlassContrast
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import com.nuvio.app.foldable.dock.FoldDockSide
import kotlin.test.assertTrue

class FoldAmbientTest {
    private val meta = Color.White.copy(alpha = 0.84f)
    private val colors = listOf(Color.White, Color.Red, Color.Yellow, Color.Cyan, Color(0xFFE8D9B0), Color(0xFF2A1518), Color.Black)

    private fun art(at: (Int, Int) -> Color) = SampledPixels(
        IntArray(96 * 54) { i -> at(i % 96, i / 96).let { (0xFF shl 24) or ((it.red * 255).toInt() shl 16) or ((it.green * 255).toInt() shl 8) or (it.blue * 255).toInt() } },
        96, 54,
    )

    private val styles = FoldDockSide.entries.flatMap { dock -> listOf(false, true).map { FoldLightStyle(Color.White, it, dock) } }
    private fun FoldLightStyle.light(art: SampledPixels, x: Float, y: Float) =
        Color(foldLightPixels(art, this).pixels[(y * 255).toInt() * FoldLightSize + (x * 255).toInt()])

    @Test
    fun `text and glass buttons are readable on the light of any art`() {
        for (color in colors) for (style in styles) {
            val brightest = foldLightPixels(art { x, _ -> if (x < 48) color else Color.White }, style).pixels.map(::Color).maxBy { it.luminance() }
            assertTrue(foldGlassContrast(meta, brightest) >= 4.5f, "$color: ${foldGlassContrast(meta, brightest)}")
            val button = Color.White.copy(alpha = FoldGlassTokens.Sheen).compositeOver(
                Color.White.copy(alpha = FoldGlassTokens.Button.lift)
                    .compositeOver(FoldGlassTokens.Button.tint.copy(alpha = FoldGlassTokens.Button.alphaFloor)).compositeOver(brightest),
            )
            assertTrue(foldGlassContrast(Color.White, button) >= 4.5f, "button on $color")
        }
    }

    @Test
    fun `a page keeps the art's colours where they are, dark art too`() {
        for (dim in listOf(1f, 0.25f)) {
            val sunset = art { x, _ -> if (x < 48) Color(0.7f * dim, 0.3f * dim, 0.1f * dim) else Color(0.1f * dim, 0.3f * dim, 0.7f * dim) }
            val style = FoldLightStyle(Color.White, black = false, FoldDockSide.Right)
            val left = style.light(sunset, 0.1f, 0.1f)
            val right = style.light(sunset, 0.9f, 0.1f)
            assertTrue(left.red > left.blue * 2 && right.blue > right.red * 2, "$left $right")
            assertTrue(left.luminance() > 0.05f && right.luminance() > 0.05f, "lit, however dark the art: $left $right")
        }
    }

    @Test
    fun `on black the light stays at the header and the dock`() {
        val white = art { _, _ -> Color.White }
        for (dock in FoldDockSide.entries) {
            val style = FoldLightStyle(Color.White, black = true, dock)
            val pixels = foldLightPixels(white, style).pixels.map(::Color)
            val black = pixels.count { it == Color.Black } * 100 / pixels.size
            assertTrue(black >= 50, "$dock: mostly true black, not $black %")
            val beside = when (dock) {
                FoldDockSide.Left -> style.light(white, 0.03f, 0.55f)
                FoldDockSide.Right -> style.light(white, 0.97f, 0.55f)
                FoldDockSide.Bottom -> style.light(white, 0.5f, 0.97f)
            }
            assertTrue(beside.luminance() > 0.05f, "$dock: the dock has light to bend: $beside")
            assertTrue(style.light(white, 0.5f, 0.02f).luminance() > 0.05f, "$dock: the header is lit")
        }
    }

    @Test
    fun `the calm light has the accent's colour`() {
        val style = FoldLightStyle(Color(0xFFE53935), black = false, FoldDockSide.Right)
        val top = style.light(foldVeils(style.accent), 0.9f, 0.2f)
        assertTrue(top.red > top.blue * 1.5f && top.red > top.green * 1.5f, "$top")
    }

    @Test
    fun `bright art is shaded behind text and dark art stays`() {
        val whole = Rect(0f, 0f, 1f, 1f)
        for (color in colors) {
            val art = art { _, _ -> color }
            val behind = foldArtShadeColor(art).copy(alpha = foldArtShade(art, whole)).compositeOver(color)
            assertTrue(foldGlassContrast(meta, behind) >= 4.5f, "$color: ${foldGlassContrast(meta, behind)}")
        }
        assertEquals(0f, foldArtShade(art { _, _ -> Color(0xFF2A1518) }, whole))
        val bottomDark = art { _, y -> if (y < 27) Color.White else Color.Black }
        assertEquals(0f, foldArtShade(bottomDark, Rect(0f, 0.6f, 0.5f, 1f)), "only the art under the text counts")
    }

    @Test
    fun `the region under text follows the crop and the zoom`() {
        // 200 x 100 art in a 100 x 100 hero: the middle half shows, enlarged twice.
        val region = foldArtRegion(IntSize(200, 100), Size(100f, 100f), Rect(0f, 50f, 100f, 100f), Alignment.Center, 2f, LayoutDirection.Ltr)
        assertEquals(Rect(0.375f, 0.5f, 0.625f, 0.75f), region)
    }

    @Test
    fun `Home's own poster look ends where the user has chosen`() {
        val automatic = PosterCardStyleUiState().forHomeShelves(840.dp, 900.dp)
        assertEquals(listOf(178, 267, 20), listOf(automatic.widthDp, automatic.heightDp, automatic.cornerRadiusDp))
        assertTrue(automatic.hidesLabelUnder(NuvioPosterShape.Poster))
        assertFalse(automatic.hidesLabelUnder(NuvioPosterShape.Square), "square art rarely shows its title")
        assertEquals(140, PosterCardStyleUiState().forHomeShelves(360.dp, 800.dp).widthDp)

        val chosen = PosterCardStyleUiState(widthDp = 104, heightDp = 156, cornerRadiusDp = 0, widthChosen = true, cornerRadiusChosen = true, labelsChosen = true)
        assertEquals(chosen, chosen.forHomeShelves(840.dp, 900.dp))
        assertFalse(PosterCardStyleUiState(catalogLandscapeModeEnabled = true).forHomeShelves(840.dp, 900.dp).hideLabelsEnabled)
    }
}
