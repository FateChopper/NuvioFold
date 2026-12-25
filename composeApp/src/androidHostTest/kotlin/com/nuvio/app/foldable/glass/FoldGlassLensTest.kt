package com.nuvio.app.foldable.glass

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.MutableRect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.player.PlayerSettingsStorage
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val Scale = 2f // xhdpi

/** The real AGSL lens, drawn. Robolectric's sdk 36 runtime compiles it and builds its RenderEffect; 34's can't. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "w400dp-h300dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FoldGlassLensTest {
    @get:Rule
    val compose = createComposeRule()

    @BeforeTest
    fun initialize() {
        System.setProperty("robolectric.pixelCopyRenderMode", "hardware")
        PlayerSettingsStorage.initialize(RuntimeEnvironment.getApplication())
        FoldGlassSettings.setPreference(FoldGlassPreference.Liquid)
        FoldGlassShaderCache.resetForTest()
    }

    @AfterTest
    fun reset() {
        System.clearProperty("robolectric.pixelCopyRenderMode")
        runBlocking { FoldGlassCalm.animation.snapTo(0f) }
    }

    private object EndPill : FoldGlassPill() {
        override fun Density.place(size: Size, out: MutableRect) =
            out.set(size.width - 100.dp.toPx(), 4.dp.toPx(), size.width - 4.dp.toPx(), size.height - 4.dp.toPx())
    }

    @Test
    fun `text on the lens holds its floor over white, a checkerboard and saturated art`() {
        val stripes = listOf(Color.Red, Color.Yellow, Color.Magenta, Color.Cyan, Color.Green, Color.White, Color.Blue)
        val backdrops = mapOf<String, DrawScope.() -> Unit>(
            "white" to { drawRect(Color.White) },
            "checker" to {
                val cell = 12.dp.toPx()
                for (x in 0..(size.width / cell).toInt()) for (y in 0..(size.height / cell).toInt()) {
                    drawRect(if ((x + y) % 2 == 0) Color.White else Color.Black, Offset(x * cell, y * cell), Size(cell, cell))
                }
            },
            "bright" to {
                val band = size.width / stripes.size
                stripes.forEachIndexed { index, color -> drawRect(color, Offset(index * band, 0f), Size(band, size.height)) }
            },
        )
        var art by mutableStateOf(backdrops.getValue("white"))
        compose.setContent {
            val haze = rememberHazeState()
            Box(Modifier.testTag("scene").size(360.dp, 120.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.fillMaxSize().hazeSource(haze).background(Color.Black).drawBehind { art() })
                FoldGlassSurface(FoldGlassTokens.E2, haze, Modifier.size(320.dp, 72.dp), pill = EndPill)
            }
        }
        for ((name, draw) in backdrops) {
            art = draw
            compose.waitForIdle()
            assertEquals(
                FoldGlassTier.Liquid,
                compose.onNode(SemanticsMatcher.keyIsDefined(FoldGlassTierKey)).fetchSemanticsNode().config[FoldGlassTierKey],
            )
            val pixels = capture("scene", "lens-$name")
            // Where text may sit: 12 dp in from the edge, clear of the pill, then inside the pill.
            assertFloor(pixels, 36..224, 36..84, FoldGlassSecondaryInk, name)
            assertFloor(pixels, 252..324, 40..80, Color.White, "$name, pill")
        }
    }

    @Test
    fun `every sample lands inside the surface, at most 12 dp away, and calm glass bends 4 dp`() {
        val clear = FoldGlassStyle(
            alphaFloor = 0f, lumTarget = 1f, blurRadius = 0.dp, rimTopAlpha = 0f, rimBottomAlpha = 0f, specular = 0f,
            cornerRadius = 32.dp, lens = 12.dp, lensBand = 18.dp, magnification = 0.05f,
        )
        // Red and green encode where a pixel was sampled; blue stays 1, so it carries the edge darkening to divide out.
        FoldGlassShaderCache.createIfPending()
        compose.setContent {
            Box(assertNotNull(rememberFoldGlassLens(clear, null)).testTag("lens").size(128.dp, 128.dp).drawBehind {
                drawRect(Color.Blue)
                drawRect(Brush.horizontalGradient(listOf(Color.Black, Color.Red)), blendMode = BlendMode.Plus)
                drawRect(Brush.verticalGradient(listOf(Color.Black, Color.Green)), blendMode = BlendMode.Plus)
            })
        }
        val refracted = offsets(capture("lens", "lens-offsets"))
        assertTrue(refracted.maxOf { it.length } in 10f..13f, "farthest sample ${refracted.maxOf { it.length }} dp")
        assertTrue(refracted.all { it.inward }, "a sample moved outwards")

        compose.runOnIdle { runBlocking { FoldGlassCalm.animation.snapTo(1f) } }
        val calm = offsets(capture("lens", "lens-offsets-calm"))
        assertTrue(calm.maxOf { it.length } in 3f..5f, "calm: farthest sample ${calm.maxOf { it.length }} dp")
    }

    private class Sample(val length: Float, val inward: Boolean)

    private fun offsets(pixels: PixelMap): List<Sample> = buildList {
        val width = pixels.width
        for (x in 0 until width) for (y in 0 until pixels.height) {
            val radius = 32 * Scale
            val cornerX = (abs(x - width / 2f) - (width / 2f - radius)).coerceAtLeast(0f)
            val cornerY = (abs(y - width / 2f) - (width / 2f - radius)).coerceAtLeast(0f)
            if (hypot(cornerX, cornerY) > radius - 2) continue
            val color = pixels[x, y]
            val dx = (color.red / color.blue).coerceAtMost(1f) * width - x
            val dy = (color.green / color.blue).coerceAtMost(1f) * width - y
            val fromCentre = hypot(x - width / 2f, y - width / 2f)
            val sampled = hypot(x + dx - width / 2f, y + dy - width / 2f)
            add(Sample(hypot(dx, dy) / Scale, sampled <= fromCentre + 3f))
        }
    }

    private fun assertFloor(pixels: PixelMap, x: IntRange, y: IntRange, ink: Color, name: String) {
        var worst = Float.MAX_VALUE
        for (column in x) for (row in y) {
            worst = minOf(worst, foldGlassContrast(ink, pixels[(column * Scale).toInt(), (row * Scale).toInt()]))
        }
        println("FoldGlassLensTest $name: ${"%.2f".format(worst)}:1")
        assertTrue(worst >= 4.5f, "$name: ${"%.2f".format(worst)}:1")
    }

    private fun capture(tag: String, name: String): PixelMap {
        val image = compose.onNodeWithTag(tag).captureToImage()
        val file = File("build/fold-glass", "$name.png").apply { parentFile.mkdirs() }
        file.outputStream().use { image.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
        return image.toPixelMap()
    }
}
