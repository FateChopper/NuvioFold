package com.nuvio.app.foldable

import android.app.Application
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.App
import com.nuvio.app.features.updater.AndroidAppUpdaterPlatform
import com.nuvio.app.foldable.screens.DeviceWindow
import com.nuvio.app.foldable.screens.FoldDevice
import com.nuvio.app.foldable.screens.FoldWindow
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Tablet Settings on a 360 dp tall window (a phone or the Fold cover turned landscape): the category sidebar scrolls,
 * so its last category, "System", comes wholly into view above the window's bottom. Host windows have no system bars,
 * so the safe bottom inset is 0 dp here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsSidebarScrollTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun `at 640 x 360 the sidebar scrolls System wholly into view`() =
        assertSystemReachable(DeviceWindow(640, 360, hinge = null), "settings-sidebar-end")

    @Test
    fun `at 800 x 360 the sidebar scrolls System wholly into view`() =
        assertSystemReachable(DeviceWindow(800, 360, hinge = null), "settings-sidebar-end-800x360")

    /** Saves the scrolled Settings as `<screen>_phone-landscape.png`. */
    private fun assertSystemReachable(size: DeviceWindow, screen: String) = FoldWindow(compose, publisher, FoldDevice.PhoneLandscape, size).use { window ->
        AndroidAppUpdaterPlatform.initialize(RuntimeEnvironment.getApplication())
        window.show { App(bypassAppGate = true) }
        window.advance(SETTLE_MS)
        window.tap("Profile")
        window.advance(SETTLE_MS)

        window.scrollTo(SYSTEM)
        window.capture(screen)
        val system = compose.onAllNodesWithText(SYSTEM).fetchSemanticsNodes().minBy { it.boundsInRoot.left }.boundsInRoot
        val windowBottom = compose.onRoot().fetchSemanticsNode().size.height
        assertTrue(system.top >= 0f && system.bottom <= windowBottom, "\"$SYSTEM\" at $system, window bottom $windowBottom px")
    }

    private companion object {
        const val SYSTEM = "System"
        const val SETTLE_MS = 2_000L
    }
}
