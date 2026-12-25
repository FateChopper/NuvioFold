package com.nuvio.app.features.profiles

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.FloatingNavigationBar
import com.nuvio.app.core.ui.FloatingNavigationItem
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.player.PlayerSettingsStorage
import com.nuvio.app.foldable.dock.FoldDock
import com.nuvio.app.foldable.dock.FoldDockSide
import com.nuvio.app.foldable.glass.FoldGlassPreference
import com.nuvio.app.foldable.glass.FoldGlassSettings
import com.nuvio.app.foldable.glass.FoldGlassShaderCache
import dev.chrisbanes.haze.HazeState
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
 * r018 m1: with no active profile the Profile tab drew [ActiveProfileMiniAvatar]'s Person icon in the ambient black
 * (1.2–1.9:1 on dark glass). In the bottom and side docks it must take the other tab icons' colours and clear the 3:1
 * non-text floor: idle over a dark poster and over white; selected over the dark poster, and in the side dock over white too.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class, qualifiers = "w400dp-h400dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProfileTabIconContrastTest {
    @get:Rule
    val compose = createComposeRule()

    private var icon = Rect.Zero

    @BeforeTest
    fun initialize() {
        PlayerSettingsStorage.initialize(RuntimeEnvironment.getApplication())
        FoldGlassSettings.setPreference(FoldGlassPreference.Liquid)
        FoldGlassShaderCache.resetForTest()
    }

    @Test
    fun idleProfileIconInTheDockClearsTheFloor() = assertIconContrast(selected = false, Dock)

    @Test
    fun selectedProfileIconInTheDockClearsTheFloor() = assertIconContrast(selected = true, Dock, listOf(DarkPoster))

    @Test
    fun idleProfileIconInTheSideDockClearsTheFloor() = assertIconContrast(selected = false, SideDock)

    @Test
    fun selectedProfileIconInTheSideDockClearsTheFloor() = assertIconContrast(selected = true, SideDock)

    private fun assertIconContrast(
        selected: Boolean,
        bar: @Composable (List<FloatingNavigationItem>, HazeState) -> Unit,
        backdrops: List<Color> = listOf(DarkPoster, Color.White),
    ) {
        var backdrop by mutableStateOf(backdrops.first())
        compose.setContent {
            NuvioTheme(darkTheme = true) {
                val haze = rememberHazeState()
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize().hazeSource(haze).background(backdrop))
                    bar(tabs(selected), haze)
                }
            }
        }
        backdrops.forEach { color ->
            backdrop = color
            compose.waitForIdle()
            val pixels = compose.onRoot().captureToImage().toPixelMap()
            val glyph = buildList {
                for (x in icon.left.toInt() until icon.right.toInt()) for (y in icon.top.toInt() until icon.bottom.toInt()) add(pixels[x, y])
            }
            assertTrue(glyph.isNotEmpty(), "the profile icon was not laid out")
            // The glass is the commonest colour of the icon's row, widened to each side (a 28 dp glyph fills its own box);
            // the stroke core is the glyph pixel that stands out most from it.
            // Clamped to the capture, so an icon near a window edge widens only inward (r019 review F6).
            val side = icon.width.toInt()
            val columns = (icon.left.toInt() - side).coerceAtLeast(0) until (icon.right.toInt() + side).coerceAtMost(pixels.width)
            val row = buildList {
                for (x in columns) for (y in icon.top.toInt() until icon.bottom.toInt()) add(pixels[x, y])
            }
            val glass = row.groupingBy { it }.eachCount().maxBy { it.value }.key
            val ratio = glyph.maxOf { contrast(it, glass) }
            assertTrue(ratio >= ICON_FLOOR, "selected=$selected over $color: profile icon ${"%.2f".format(ratio)}:1 against $glass")
        }
    }

    private fun tabs(profileSelected: Boolean) = listOf(
        FloatingNavigationItem("Home", selected = !profileSelected, onClick = {}, icon = Icons.Filled.Home),
        FloatingNavigationItem("Search", selected = false, onClick = {}, icon = Icons.Filled.Search),
        FloatingNavigationItem("Library", selected = false, onClick = {}, icon = Icons.Filled.Star),
        FloatingNavigationItem("Profile", selected = profileSelected, onClick = {}, content = {
            Box(Modifier.onGloballyPositioned { icon = it.boundsInRoot() }) {
                ActiveProfileMiniAvatar(profile = null, avatars = emptyList(), selected = profileSelected, size = 28)
            }
        }),
    )

    private companion object {
        const val ICON_FLOOR = 3.0
        val DarkPoster = Color(0xFF1F3A24) // the dark green posters behind r018's library-grid dock

        val Dock: @Composable (List<FloatingNavigationItem>, HazeState) -> Unit = { items, haze ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                FloatingNavigationBar(items = items, hazeState = haze, contentPadding = PaddingValues(bottom = 16.dp))
            }
        }
        val SideDock: @Composable (List<FloatingNavigationItem>, HazeState) -> Unit = { items, haze ->
            FoldDock(items = items, side = FoldDockSide.Right, hazeState = haze, animated = false)
        }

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
