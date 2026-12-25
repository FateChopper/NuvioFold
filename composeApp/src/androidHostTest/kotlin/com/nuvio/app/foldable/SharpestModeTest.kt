package com.nuvio.app.foldable

import android.app.Application
import android.view.Display
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDisplayManager.ModeBuilder.modeBuilder
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SharpestModeTest {
    @Test
    fun `a Galaxy Fold is at its best on both screens`() {
        assertKept(at = 1, Triple(1856, 2160, 60f), Triple(1856, 2160, 120f))
        assertKept(at = 1, Triple(968, 2376, 60f), Triple(968, 2376, 120f))
    }

    @Test
    fun `a Pixel Fold is at its best on both screens`() {
        assertKept(at = 0, Triple(2208, 1840, 60f), Triple(2208, 1840, 120f))
        assertKept(at = 0, Triple(1080, 2092, 60f), Triple(1080, 2092, 120f))
    }

    @Test
    fun `a 1440p phone set to 1080p goes to 1440p at 120 Hz`() =
        assertChosen(3, at = 1, Triple(1080, 2340, 60f), Triple(1080, 2340, 120f), Triple(1440, 3120, 60f), Triple(1440, 3120, 120f))

    @Test
    fun `a 1440p screen that is only fast at 1080p stays there`() {
        assertKept(at = 1, Triple(1080, 2400, 60f), Triple(1080, 2400, 120f), Triple(1440, 3200, 60f))
        assertKept(at = 2, Triple(1080, 2400, 60f), Triple(1080, 2400, 120f), Triple(1440, 3200, 60f))
    }

    @Test
    fun `a 4K phone goes to 4K when that is as fast`() {
        assertChosen(1, at = 0, Triple(1096, 2560, 120f), Triple(1644, 3840, 120f))
        assertKept(at = 0, Triple(1096, 2560, 120f), Triple(1644, 3840, 60f))
    }

    @Test
    fun `a screen beyond 4K stops at 4K`() =
        assertChosen(1, at = 0, Triple(1920, 1080, 60f), Triple(3840, 2160, 59.94f), Triple(7680, 4320, 60f))

    @Test
    fun `a monitor keeps its shape`() = assertKept(at = 0, Triple(1920, 1080, 60f), Triple(1920, 1200, 60f))

    @Test
    fun `one mode leaves nothing to choose`() = assertKept(at = 0, Triple(1080, 2400, 60f))

    private fun assertKept(at: Int, vararg modes: Triple<Int, Int, Float>) = assertEquals(null, choose(at, modes))

    private fun assertChosen(index: Int, at: Int, vararg modes: Triple<Int, Int, Float>) = assertEquals(index + 1, choose(at, modes))

    private fun choose(at: Int, sizes: Array<out Triple<Int, Int, Float>>): Int? {
        val modes: Array<Display.Mode> = Array(sizes.size) { index ->
            val (width, height, rate) = sizes[index]
            modeBuilder(index + 1).setWidth(width).setHeight(height).setRefreshRate(rate).build()
        }
        return sharpestMode(modes[at], modes)?.modeId
    }
}
