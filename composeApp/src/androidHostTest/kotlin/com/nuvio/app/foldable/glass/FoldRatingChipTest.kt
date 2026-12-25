package com.nuvio.app.foldable.glass

import android.app.Application
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onRoot
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.features.player.PlayerSettingsStorage
import com.nuvio.app.foldable.screens.FoldDevice
import com.nuvio.app.foldable.screens.FoldWindow
import com.nuvio.app.foldable.screens.showApp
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
import kotlin.test.assertNotEquals

/** The rating chips on Home's posters follow Settings > Look > Glass effect. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FoldRatingChipTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    @BeforeTest
    fun initialize() = PlayerSettingsStorage.initialize(RuntimeEnvironment.getApplication())

    @AfterTest
    fun reset() = FoldGlassSettings.setPreference(FoldGlassPreference.Liquid)

    @Test
    fun `chips are opaque on Solid and glass otherwise`() = FoldWindow(compose, publisher, FoldDevice.FoldInnerFlat).use {
        it.warmUpGraphics()
        it.showApp()
        assertNotEquals(FoldGlassTokens.Tint, chipFill())

        FoldGlassSettings.setPreference(FoldGlassPreference.Solid)
        it.advance(500)

        assertEquals(FoldGlassTokens.Tint, chipFill())
    }

    /** The first chip's colour in the padding before its star. */
    private fun chipFill(): Color {
        val chip = compose.onAllNodes(Rating, useUnmergedTree = true).fetchSemanticsNodes().first().boundsInRoot
        val pixels = compose.onRoot().captureToImage().toPixelMap()
        return pixels[chip.left.toInt() - PaddingPx / 2, chip.center.y.toInt()]
    }

    private companion object {
        const val PaddingPx = 16 // 8 dp at xhdpi

        val Rating = SemanticsMatcher("is a rating chip") { node ->
            node.config.getOrElseNullable(SemanticsProperties.ContentDescription) { null }?.any { it.startsWith("IMDb rating ") } == true
        }
    }
}
