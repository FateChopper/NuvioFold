package com.nuvio.app.foldable.dock

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import com.nuvio.app.core.ui.AppTheme
import com.nuvio.app.core.ui.FloatingNavigationItem
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.player.PlayerSettingsStorage
import com.nuvio.app.foldable.glass.FoldGlassPreference
import com.nuvio.app.foldable.glass.FoldGlassSettings
import com.nuvio.app.foldable.glass.FoldGlassShaderCache
import com.nuvio.app.foldable.glass.FoldGlassTier
import com.nuvio.app.foldable.glass.FoldGlassTierKey
import com.nuvio.app.foldable.glass.foldGlassContrast
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The dock with its accent glow in the White theme, the brightest accent, over the hardest art. sdk 36 draws the real lens. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "w840dp-h400dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FoldDockContrastTest {
    @get:Rule
    val compose = createComposeRule()

    @BeforeTest
    fun initialize() {
        System.setProperty(RenderMode, "hardware")
        PlayerSettingsStorage.initialize(RuntimeEnvironment.getApplication())
        FoldGlassSettings.setPreference(FoldGlassPreference.Liquid)
        FoldGlassShaderCache.resetForTest()
    }

    @AfterTest
    fun reset() {
        System.clearProperty(RenderMode)
    }

    @Test
    fun `labels hold 4,5 to 1 on the lens over white`() = assertLabelsReadable(FoldGlassTier.Liquid, SolidColor(Color.White))

    @Test
    fun `labels hold 4,5 to 1 on the lens over saturated art`() = assertLabelsReadable(
        FoldGlassTier.Liquid,
        Brush.verticalGradient(listOf(Color.Red, Color.Yellow, Color.Cyan, Color.Magenta, Color.White)),
    )

    @Test
    fun `labels hold 4,5 to 1 on the fixed tint over white`() = assertLabelsReadable(FoldGlassTier.Tinted, SolidColor(Color.White))

    /** The labels are blank, so every pixel measured is the glass behind one. "Keep tab labels visible" shows them all. */
    private fun assertLabelsReadable(tier: FoldGlassTier, art: Brush) {
        compose.setContent {
            NuvioTheme(appTheme = AppTheme.WHITE) {
                val haze = rememberHazeState()
                Box(Modifier.fillMaxSize().hazeSource(haze).background(art))
                FoldDock(
                    items = Blanks.mapIndexed { index, label -> FloatingNavigationItem(selected = index == 0, onClick = {}, label = label) },
                    side = FoldDockSide.Right,
                    hazeState = haze.takeIf { tier == FoldGlassTier.Liquid },
                    labelsAlways = true,
                    animated = false,
                )
            }
        }
        compose.waitForIdle()
        val drawn = compose.onNode(SemanticsMatcher.keyIsDefined(FoldGlassTierKey)).fetchSemanticsNode().config[FoldGlassTierKey]
        assertEquals(tier, drawn)
        val pixels = compose.onRoot().captureToImage().toPixelMap()
        val density = compose.density.density
        Blanks.forEachIndexed { index, label ->
            val centre = compose.onNodeWithContentDescription(label).fetchSemanticsNode().boundsInRoot.center
            val ink = if (index == 0) Color.White else Color.White.copy(alpha = FoldDockIdleAlpha)
            // The widest a label gets, and as tall as its letters.
            var worst = Float.MAX_VALUE
            for (x in (centre.x - 21 * density).toInt()..(centre.x + 21 * density).toInt()) {
                for (y in (centre.y + 9 * density).toInt()..(centre.y + 19 * density).toInt()) {
                    val glass = pixels[x, y]
                    worst = minOf(worst, foldGlassContrast(ink.compositeOver(glass), glass))
                }
            }
            assertTrue(worst >= 4.5f, "$tier, item $index: ${"%.2f".format(worst)}:1")
        }
    }

    private companion object {
        const val RenderMode = "robolectric.pixelCopyRenderMode"
        val Blanks = listOf(" ", "  ", "   ", "    ")
    }
}
