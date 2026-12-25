package com.nuvio.app.foldable.glass

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.player.PlayerSettingsStorage
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

/** Counts compositions per surface tag; a top-level object so the probe lambda captures nothing unstable. */
private object Compositions {
    private val counts = mutableMapOf<String, Int>()
    fun count(tag: String) { counts[tag] = of(tag) + 1 }
    fun of(tag: String) = counts[tag] ?: 0
    fun clear() = counts.clear()
}

/** The engine's live behaviour: budget, environment, shader failure, backdrop host. API 32 unless a test says otherwise. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FoldGlassLayerTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Context get() = RuntimeEnvironment.getApplication()

    @BeforeTest
    fun initialize() {
        PlayerSettingsStorage.initialize(context)
        FoldGlassSettings.setPreference(FoldGlassPreference.Liquid)
        FoldGlassShaderCache.resetForTest()
    }

    @AfterTest
    fun reset() {
        FoldGlassSettings.setPreference(FoldGlassPreference.Liquid)
        PlayerSettingsStorage.saveFoldDeviceSettings("")
        FoldGlassSystemContrast.read = FoldGlassSystemContrast.defaultRead
        FoldGlassSystemContrast.changed()
        FoldGlassShaderFactory.create = FoldGlassShaderFactory.defaultCreate
        FoldGlassShaderFactory.log = FoldGlassShaderFactory.defaultLog
        FoldGlassShaderCache.resetForTest()
    }

    private fun tierOf(tag: String): FoldGlassTier =
        compose.onNodeWithTag(tag).fetchSemanticsNode().config[FoldGlassTierKey]

    @Composable
    private fun Surface(tag: String, hazeState: HazeState?) {
        SideEffect { Compositions.count(tag) }
        val tier = rememberFoldGlassTier(FoldGlassTier.Liquid, hasBackdrop = hazeState != null)
        FoldGlassLayer(tier, FoldGlassTokens.E2, hazeState, Modifier.testTag(tag).size(120.dp, 56.dp))
    }

    @Composable
    private fun Backdrop(content: @Composable (HazeState) -> Unit) {
        val haze = rememberHazeState()
        Box {
            Box(Modifier.size(400.dp).hazeSource(haze).background(Color.White))
            Column { content(haze) }
        }
    }

    @Test
    fun `with a backdrop a surface is Frosted at api 32, without one Tinted`() {
        compose.setContent {
            Backdrop { haze ->
                Surface("with", haze)
                Surface("without", null)
            }
        }

        assertEquals(FoldGlassTier.Frosted, tierOf("with"))
        assertEquals(FoldGlassTier.Tinted, tierOf("without"))
    }

    @Test
    fun `the 4th live surface is Tinted and upgrades when a slot frees, without recomposing the others`() {
        val shown = mutableStateListOf(0, 1, 2, 3)
        Compositions.clear()
        compose.setContent {
            Backdrop { haze -> shown.forEach { index -> key(index) { Surface("g$index", haze) } } }
        }

        assertEquals(listOf(FoldGlassTier.Frosted, FoldGlassTier.Frosted, FoldGlassTier.Frosted, FoldGlassTier.Tinted), (0..3).map { tierOf("g$it") })
        val before = (0..3).map { Compositions.of("g$it") }

        compose.runOnIdle { shown.remove(1) }

        assertEquals(FoldGlassTier.Frosted, tierOf("g3"))
        assertEquals(before[0], Compositions.of("g0"), "surface 0 recomposed")
        assertEquals(before[2], Compositions.of("g2"), "surface 2 recomposed")
    }

    @Test
    fun `preference Solid turns a live surface Solid without leaving it`() {
        compose.setContent { Backdrop { haze -> Surface("g", haze) } }
        assertEquals(FoldGlassTier.Frosted, tierOf("g"))

        compose.runOnIdle { FoldGlassSettings.setPreference(FoldGlassPreference.Solid) }

        assertEquals(FoldGlassTier.Solid, tierOf("g"))
    }

    @Test
    fun `system contrast above standard flips a live surface to Solid`() {
        compose.setContent { Backdrop { haze -> Surface("g", haze) } }
        assertEquals(FoldGlassTier.Frosted, tierOf("g"))

        compose.runOnIdle {
            FoldGlassSystemContrast.read = { true } // stands in for UiModeManager.getContrast() > 0 (API 34+)
            FoldGlassSystemContrast.changed()
        }

        assertEquals(FoldGlassTier.Solid, tierOf("g"))
    }

    @Test
    fun `high-contrast text flips a live surface to Solid through the platform reader`() {
        compose.setContent { Backdrop { haze -> Surface("g", haze) } }
        assertEquals(FoldGlassTier.Frosted, tierOf("g"))

        compose.runOnIdle {
            Settings.Secure.putInt(context.contentResolver, "high_text_contrast_enabled", 1)
            FoldGlassSystemContrast.changed() // the content observer's job on a device
        }

        assertEquals(FoldGlassTier.Solid, tierOf("g"))
        Settings.Secure.putInt(context.contentResolver, "high_text_contrast_enabled", 0)
    }

    @Test
    fun `battery saver turns a live surface Tinted, read live`() {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        compose.setContent { Backdrop { haze -> Surface("g", haze) } }
        assertEquals(FoldGlassTier.Frosted, tierOf("g"))

        compose.runOnIdle {
            shadowOf(powerManager).setIsPowerSaveMode(true)
            context.sendBroadcast(Intent(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        }
        shadowOf(android.os.Looper.getMainLooper()).idle()

        assertEquals(FoldGlassTier.Tinted, tierOf("g"))
        shadowOf(powerManager).setIsPowerSaveMode(false)
    }

    @Test
    @Config(sdk = [34])
    fun `a failing shader draws Frosted and logs once over 2 surfaces`() {
        var logs = 0
        FoldGlassShaderFactory.create = { error("no lens") }
        FoldGlassShaderFactory.log = { _, _ -> logs++ }
        compose.setContent {
            Backdrop { haze ->
                Surface("a", haze)
                Surface("b", haze)
            }
        }

        assertEquals(FoldGlassTier.Frosted, tierOf("a"))
        assertEquals(FoldGlassTier.Frosted, tierOf("b"))
        assertEquals(1, logs)
    }

    /** Robolectric's sdk 34 runtime compiles AGSL only in its older `sample()` spelling; FoldGlassLensTest draws the lens at 36. */
    @Test
    @Config(sdk = [34])
    fun `liquid is granted at api 34, and a lens the platform can't build draws Frosted`() {
        var granted: FoldGlassTier? = null
        var logs = 0
        FoldGlassShaderFactory.log = { _, _ -> logs++ }
        compose.setContent {
            Backdrop { haze ->
                val tier = rememberFoldGlassTier(FoldGlassTier.Liquid, hasBackdrop = true)
                SideEffect { granted = tier }
                FoldGlassLayer(tier, FoldGlassTokens.E2, haze, Modifier.testTag("g").size(120.dp, 56.dp))
            }
        }

        assertEquals(FoldGlassTier.Frosted, tierOf("g"))
        assertEquals(FoldGlassTier.Liquid, granted)
        assertEquals(1, logs)
    }

    @Test
    fun `the second host's dispose doesn't clear the first's backdrop`() {
        val first = HazeState()
        val second = HazeState()
        val showSecond = mutableStateOf(true)
        compose.setContent {
            FoldGlassBackdropHost(first)
            if (showSecond.value) FoldGlassBackdropHost(second)
        }
        compose.runOnIdle { assertSame(second, FoldGlassBackdrop.current.value) }

        compose.runOnIdle { showSecond.value = false }

        compose.runOnIdle { assertSame(first, FoldGlassBackdrop.current.value) }
    }

    @Test
    fun `the first host's dispose leaves the second's backdrop, and none is null`() {
        val first = HazeState()
        val second = HazeState()
        val showFirst = mutableStateOf(true)
        val showSecond = mutableStateOf(true)
        compose.setContent {
            if (showFirst.value) FoldGlassBackdropHost(first)
            if (showSecond.value) FoldGlassBackdropHost(second)
        }

        compose.runOnIdle { showFirst.value = false }
        compose.runOnIdle { assertSame(second, FoldGlassBackdrop.current.value) }

        compose.runOnIdle { showSecond.value = false }
        compose.runOnIdle { assertNull(FoldGlassBackdrop.current.value) }
    }

}
