package com.nuvio.app.foldable.glass

import kotlin.test.assertEquals
import dev.chrisbanes.haze.HazeInputScale
import com.nuvio.app.core.ui.AppTheme
import com.nuvio.app.core.ui.ThemeColors
import com.nuvio.app.foldable.dock.FoldDockSide
import com.nuvio.app.foldable.home.FoldLightStyle
import com.nuvio.app.foldable.home.foldLightPixels
import com.nuvio.app.foldable.home.foldVeils
import com.nuvio.app.core.ui.SampledPixels
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import kotlin.test.Test
import kotlin.test.assertTrue

class FoldSettingsGlassTest {
    /** The brightest a page can be: lit by white art, or by its own light in any accent. */
    private val pages = (listOf(SampledPixels(IntArray(96 * 54) { 0xFFFFFFFF.toInt() }, 96, 54)) + AppTheme.entries.map { foldVeils(ThemeColors.getColorPalette(it).secondary) })
        .map { art -> foldLightPixels(art, FoldLightStyle(Color.White, black = false, FoldDockSide.Right)).pixels.map(::Color).maxBy { it.luminance() } }

    @Test
    fun `secondary and danger text hold the text floor straight on the light, on its panels and on the selected item`() {
        for (page in pages) {
            val tinted = FoldGlassTokens.Tint.copy(alpha = FoldGlassTokens.AmbientPanelAlpha).compositeOver(page)
            val panel = Color.White.copy(alpha = FoldGlassTokens.Sheen).compositeOver(tinted)
            val chosen = Color.White.copy(alpha = FoldGlassTokens.Pill.lift).compositeOver(panel)
            for (ink in listOf(FoldGlassSecondaryInk, FoldAmbienceDanger)) {
                assertTrue(foldGlassContrast(ink, page) >= 4.5f, "$ink on $page: ${foldGlassContrast(ink, page)}")
                assertTrue(foldGlassContrast(ink, panel) >= 4.5f)
            }
            assertTrue(foldGlassContrast(Color.White, chosen) >= 4.5f)
        }
    }

    /** Screens also draw a card at up to twice its opacity. */
    @Test
    fun `secondary text holds the text floor on the cards of a page`() {
        for (page in pages) for (alpha in listOf(GlassPanel.alpha, GlassPanel.alpha * 2)) {
            val card = GlassPanel.copy(alpha = alpha).compositeOver(page)
            assertTrue(foldGlassContrast(FoldGlassSecondaryInk, card) >= 4.5f, "$card: ${foldGlassContrast(FoldGlassSecondaryInk, card)}")
        }
    }

    @Test
    fun `clear glass is drawn at native resolution and only wide blurs are scaled down`() {
        assertEquals(HazeInputScale.None, foldGlassInputScale(FoldGlassTokens.E2.blurRadius))
        assertEquals(HazeInputScale.Auto, foldGlassInputScale(FoldGlassTokens.E3.blurRadius))
    }
}
