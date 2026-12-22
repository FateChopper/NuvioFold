package com.nuvio.app.foldable.screens

import android.app.Application
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.features.settings.NavBarStyle
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * [FoldScreenMatrixTest]'s Home and Settings with the classic (opaque) navigation style: the bottom bar on narrow
 * windows, the rail on wide ones. Kept apart because the classic bottom bar has aborted a cold test JVM while
 * native graphics initialised (JniConstants "Class not found: java/nio/...Buffer"), so each test first draws one
 * plain frame.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FoldClassicNavMatrixTest(private val device: FoldDevice) {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun home() = classicNav(screen = "home-classic")

    @Test
    fun settings() = classicNav(screen = "settings-classic", tab = "Profile")

    private fun classicNav(screen: String, tab: String? = null) = FoldWindow(compose, publisher, device).use {
        it.warmUpGraphics()
        it.showApp(tab = tab, navBarStyle = NavBarStyle.CLASSIC)
        it.capture(screen)
    }

    companion object {
        @JvmStatic
        @Parameters(name = "{0}")
        fun devices(): List<FoldDevice> = FoldDevice.entries
    }
}
