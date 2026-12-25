package com.nuvio.app.core.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * S6: the Open file pill's colours are theme tokens. On the player's dark glass panel (its controls background over
 * anything from black to white behind it) the fill keeps ≥ 3:1 against the panel and the label ≥ 4.5:1 on the fill.
 * PlayerModalFoldTest measures the same on the drawn pill.
 */
class GlassControlTokensTest {
    @Test
    fun `the control fill and ink on glass keep 3 to 1 and 4_5 to 1 in every theme`() {
        listOf(false, true).forEach { amoled ->
            val colors = defaultNuvioThemeTokens(ThemeColors.White, amoled = amoled, colorScheme = null).colors
            listOf(Color.Black, Color(0xFF808080), Color.White).forEach { behind ->
                val panel = colors.playerControlsBackground.compositeOver(behind)
                val fill = colors.controlFillOnGlass.compositeOver(panel)
                val fillContrast = contrast(fill, panel)
                val inkContrast = contrast(colors.controlInkOnGlass, fill)
                assertTrue(fillContrast >= 3.0, "fill $fill on panel $panel is ${"%.2f".format(fillContrast)}:1")
                assertTrue(inkContrast >= 4.5, "ink on fill $fill is ${"%.2f".format(inkContrast)}:1")
            }
        }
    }

    private fun contrast(a: Color, b: Color): Double {
        val (light, dark) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (light + 0.05) / (dark + 0.05)
    }
}
