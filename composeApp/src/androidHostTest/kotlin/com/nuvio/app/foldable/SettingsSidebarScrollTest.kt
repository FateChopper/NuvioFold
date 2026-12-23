package com.nuvio.app.foldable

import android.app.Application
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.App
import com.nuvio.app.features.updater.AndroidAppUpdaterPlatform
import com.nuvio.app.foldable.screens.DeviceWindow
import com.nuvio.app.foldable.screens.FoldDevice
import com.nuvio.app.foldable.screens.FoldWindow
import com.nuvio.app.foldable.screens.fixtureMiniPlayerItem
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
 * so the safe bottom inset is 0 dp unless the mini player docks and adds its height to it.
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

    /** The docked mini player adds its height to the safe bottom inset; System scrolls above that inset, not under it. */
    @Test
    fun `at 640 x 360 the sidebar scrolls System above the mini player's bottom inset`() {
        MiniPlayerSession.forgetAccount()
        MiniPlayerSession.show(fixtureMiniPlayerItem())
        try {
            assertSystemReachable(DeviceWindow(640, 360, hinge = null), "settings-sidebar-end-mini-player") { windowBottom ->
                // The card sits its gap above the window's bottom, so the inset (card + gap) ends at the card's top.
                val inset = windowBottom - compose.onNodeWithTag(FoldMiniPlayerTag).fetchSemanticsNode().boundsInRoot.top
                assertTrue(inset > 0f, "no mini player inset")
                inset
            }
        } finally {
            MiniPlayerSession.dismiss()
        }
    }

    /**
     * Saves the scrolled Settings as `<screen>_phone-landscape.png` and checks System ends above the window's bottom less
     * [bottomInset] px.
     */
    private fun assertSystemReachable(
        size: DeviceWindow,
        screen: String,
        bottomInset: (windowBottom: Float) -> Float = { 0f },
    ) = FoldWindow(compose, publisher, FoldDevice.PhoneLandscape, size).use { window ->
        AndroidAppUpdaterPlatform.initialize(RuntimeEnvironment.getApplication())
        window.show { App(bypassAppGate = true) }
        window.advance(SETTLE_MS)
        window.tap("Profile")
        window.advance(SETTLE_MS)

        window.scrollTo(SYSTEM)
        // Scrolling System into view stops at the viewport's end; the user can scroll on through the bottom padding.
        val sidebar = compose.onAllNodes(hasScrollAction() and hasAnyDescendant(hasText(SYSTEM))).fetchSemanticsNodes()
            .minBy { it.boundsInRoot.left }.id
        compose.mainClock.autoAdvance = true
        compose.onNode(SemanticsMatcher("the sidebar") { it.id == sidebar })
            .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 10_000f) }
        compose.mainClock.autoAdvance = false
        window.advance(SETTLE_MS)
        window.capture(screen)
        val system = compose.onAllNodesWithText(SYSTEM).fetchSemanticsNodes().minBy { it.boundsInRoot.left }.boundsInRoot
        val windowBottom = compose.onRoot().fetchSemanticsNode().size.height.toFloat()
        val inset = bottomInset(windowBottom)
        assertTrue(system.top >= 0f && system.bottom <= windowBottom - inset, "\"$SYSTEM\" at $system, window bottom $windowBottom px, inset $inset px")
    }

    private companion object {
        const val SYSTEM = "System"
        const val SETTLE_MS = 2_000L
    }
}
