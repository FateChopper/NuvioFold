package com.nuvio.app.core.ui

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.player.PlayerSettingsStorage
import com.nuvio.app.foldable.glass.FoldGlassPreference
import com.nuvio.app.foldable.glass.FoldGlassSettings
import com.nuvio.app.foldable.glass.FoldGlassShaderCache
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.pow
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Plan §2.4's hard floor, measured on the real bar: rendered over the worst case for dark glass (a white backdrop),
 * the idle labels and icons must reach 4.5:1 against the glass behind them. They are white
 * at `FoldGlassTokens.SecondaryContentAlpha`, on glass with the fixed `FallbackAlpha` tint.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class, qualifiers = "w400dp-h300dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FloatingNavigationBarContrastTest {
    @get:Rule
    val compose = createComposeRule()

    @BeforeTest
    fun initialize() {
        PlayerSettingsStorage.initialize(RuntimeEnvironment.getApplication())
        FoldGlassSettings.setPreference(FoldGlassPreference.Liquid)
        FoldGlassShaderCache.resetForTest()
    }

    @Test
    fun idleLabelsOverAWhiteBackdropReachTheTextFloor() {
        compose.setContent {
            NuvioTheme(darkTheme = true) {
                val haze = rememberHazeState()
                Box(Modifier.size(360.dp, 120.dp).testTag(BAR), contentAlignment = Alignment.BottomCenter) {
                    Box(Modifier.fillMaxSize().hazeSource(haze).background(Color.White))
                    FloatingNavigationBar(
                        items = Labels.mapIndexed { index, (label, icon) ->
                            FloatingNavigationItem(label = label, selected = index == 0, onClick = {}, icon = icon)
                        },
                        hazeState = haze,
                        contentPadding = PaddingValues(bottom = 16.dp),
                    )
                }
            }
        }
        compose.waitForIdle()
        val image = compose.onNodeWithTag(BAR).captureToImage()
        (System.getProperty("nuvio.contrastProbeDir") ?: "build/contrast-probe").let { dir ->
            java.io.File(dir).mkdirs()
            java.io.File(dir, "bar-over-white.png").outputStream().use { image.asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
        val pixels = image.toPixelMap()

        // The glass capsule is every pixel the bar darkens; its four tabs split it evenly.
        val dark = buildList { for (x in 0 until pixels.width) for (y in 0 until pixels.height) if (luminance(pixels[x, y]) < 0.9) add(x to y) }
        assertTrue(dark.isNotEmpty(), "the bar drew nothing over the white backdrop")
        val barLeft = dark.minOf { it.first }
        val barRight = dark.maxOf { it.first }
        val barTop = dark.minOf { it.second }
        val barBottom = dark.maxOf { it.second }
        val tabWidth = (barRight - barLeft + 1) / Labels.size
        val inset = (12 * DENSITY).toInt() // plan's TextEdgeInset: clear of the rim and specular band
        // Tabs 2 and 3 are idle and clear of the selected pill and its glow.
        for (tab in 2..3) {
            // The middle 60 % of the tab holds the glyph cores and stays clear of the capsule's curved rim.
            val left = barLeft + tabWidth * tab + tabWidth / 5
            val right = barLeft + tabWidth * (tab + 1) - tabWidth / 5
            val region = buildList { for (x in left until right) for (y in barTop + inset until barBottom - inset / 3) add(pixels[x, y]) }
            val glass = region.groupingBy { it }.eachCount().maxBy { it.value }.key
            // The glyph cores: the commonest colour brighter than the glass (rim pixels at the capsule's ends are rare).
            val ink = region.filter { luminance(it) > luminance(glass) + 0.05 }.groupingBy { it }.eachCount().maxBy { it.value }.key
            val ratio = contrast(ink, glass)
            println("FloatingNavigationBarContrastTest tab $tab: bar=[$barLeft,$barTop..$barRight,$barBottom] glass=$glass ink=$ink contrast=${"%.2f".format(ratio)}")
            assertTrue(ratio >= TEXT_FLOOR, "tab $tab idle content measures ${"%.2f".format(ratio)}:1 over white, below $TEXT_FLOOR")
        }
    }

    private companion object {
        const val BAR = "bar"
        const val DENSITY = 3f // xxhdpi
        const val TEXT_FLOOR = 4.5
        val Labels = listOf(
            "Home" to Icons.Filled.Home,
            "Search" to Icons.Filled.Search,
            "Library" to Icons.Filled.Star,
            "Settings" to Icons.Filled.Settings,
        )

        fun contrast(a: Color, b: Color): Double {
            val (lighter, darker) = listOf(luminance(a), luminance(b)).sortedDescending()
            return (lighter + 0.05) / (darker + 0.05)
        }

        fun luminance(color: Color): Double {
            fun linear(channel: Float): Double =
                if (channel <= 0.03928f) channel / 12.92 else ((channel + 0.055) / 1.055).pow(2.4)
            return 0.2126 * linear(color.red) + 0.7152 * linear(color.green) + 0.0722 * linear(color.blue)
        }
    }
}
