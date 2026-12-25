package com.nuvio.app.foldable.glass

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val TextFloor = 4.5f

internal val FoldGlassSecondaryInk = Color.White.copy(alpha = FoldGlassTokens.SecondaryContentAlpha)

internal fun foldGlassContrast(ink: Color, glass: Color): Float =
    (ink.compositeOver(glass).luminance() + 0.05f) / (glass.luminance() + 0.05f)

/** Every colour of a 17-step RGB cube, white, black and the saturated corners included. */
internal val FoldGlassCube = List(17 * 17 * 17) { Color(it % 17 / 16f, it / 17 % 17 / 16f, it / 289 / 16f) }

/** The text contrast floor on every tier, over every backdrop. The Liquid tier's rendered proof is in FoldGlassLensTest. */
class FoldGlassTokensTest {
    private val looks = with(FoldGlassTokens) { listOf(E1, E2, E3, E4) }

    @Test
    fun `the adaptive tint holds the luminance target and the text floor over any colour`() {
        for (look in looks + FoldGlassTokens.Pill) for (highlight in listOf(0f, look.specular * 0.12f)) for (art in FoldGlassCube) {
            val lifted = Color.White.copy(alpha = look.lift).compositeOver(art)
            val alpha = foldGlassTintAlpha(
                lifted.red, lifted.green, lifted.blue, look.tint, look.alphaFloor, look.lumTarget, highlight,
            )
            assertTrue(alpha in look.alphaFloor..1f, "$art: α $alpha")
            val tinted = look.tint.copy(alpha = alpha).compositeOver(lifted)
            val glass = Color(
                (tinted.red + highlight).coerceAtMost(1f), (tinted.green + highlight).coerceAtMost(1f), (tinted.blue + highlight).coerceAtMost(1f),
            )
            assertTrue(glass.luminance() <= look.lumTarget + 0.004f, "$art: luminance ${glass.luminance()}")
            val ink = if (look == FoldGlassTokens.Pill) Color.White else FoldGlassSecondaryInk
            assertTrue(foldGlassContrast(ink, glass) >= TextFloor, "$art: ${foldGlassContrast(ink, glass)}:1")
        }
    }

    @Test
    fun `the tint stays at its floor over dark art and rises only as far as it must`() {
        val target = FoldGlassTokens.TextLuminance
        fun alphaOver(grey: Float) = foldGlassTintAlpha(grey, grey, grey, FoldGlassTokens.Tint, 0.16f, target)
        assertTrue(alphaOver(0.2f) == 0.16f)
        val white = FoldGlassTokens.Tint.copy(alpha = alphaOver(1f)).compositeOver(Color.White)
        assertTrue(white.luminance() in target - 0.003f..target + 0.001f, "over white: ${white.luminance()}")
    }

    @Test
    fun `the fixed tint of the fallback tiers holds the text floor over any colour, the pill included`() {
        val pill = Color.White.copy(alpha = FoldGlassTokens.Pill.lift)
        val sheen = Color.White.copy(alpha = FoldGlassTokens.Sheen)
        for (tint in listOf(FoldGlassTokens.Tint, FoldGlassTokens.E4.tint)) for (art in FoldGlassCube) {
            val glass = sheen.compositeOver(tint.copy(alpha = FoldGlassTokens.FallbackAlpha).compositeOver(art))
            assertTrue(foldGlassContrast(FoldGlassSecondaryInk, glass) >= TextFloor, "secondary over $art")
            assertTrue(foldGlassContrast(Color.White, pill.compositeOver(glass)) >= TextFloor, "selected over $art")
        }
    }

    @Test
    fun `the glass over video samples nothing and starts at the fallback tint`() = with(FoldGlassTokens.E4) {
        assertEquals(0.dp, blurRadius)
        assertEquals(0.dp, lens)
        assertEquals(FoldGlassTokens.FallbackAlpha, alphaFloor)
    }

    @Test
    fun `no look bends light past the hinge clearance or into the text inset`() {
        for (look in looks + FoldGlassTokens.Pill) {
            assertTrue(look.lens <= FoldGlassMaxOffsetDp.dp)
            assertTrue(look.lensBand <= 18.dp)
        }
    }
}
