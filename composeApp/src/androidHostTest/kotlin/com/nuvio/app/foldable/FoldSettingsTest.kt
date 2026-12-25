package com.nuvio.app.foldable

import android.app.Application
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.App
import com.nuvio.app.features.updater.AndroidAppUpdaterPlatform
import com.nuvio.app.foldable.screens.DeviceWindow
import com.nuvio.app.foldable.screens.FoldDevice
import com.nuvio.app.foldable.screens.FoldWindow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.math.abs
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
class FoldSettingsTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    /**
     * A Z Fold inner screen in portrait split view: the rail leaves Settings only 585 dp, still a compact width.
     * FoldCover is used only for its Posture.None, since a split-view window reports no folding feature.
     */
    @Test
    fun settingsBesideTheRailUsesTwoPanesWithAlignedTitles() =
        FoldWindow(compose, publisher, FoldDevice.FoldCover, DeviceWindow(673, 841, hinge = null)).use {
            AndroidAppUpdaterPlatform.initialize(RuntimeEnvironment.getApplication())
            it.show { App(bypassAppGate = true) }
            it.advance(SETTLE_MS)
            it.tap(PROFILE)
            it.advance(SETTLE_MS)

            val sidebarTitle = compose.onNodeWithText(SETTINGS).getBoundsInRoot()
            val looks = compose.onAllNodesWithText(LOOK)
            val paneTitle = List(looks.fetchSemanticsNodes().size) { index -> looks[index].getBoundsInRoot() }
                .maxBy { bounds -> bounds.left }
            assertTrue(paneTitle.left >= sidebarTitle.right, "Pane title must sit right of the sidebar")
            assertTrue(abs((paneTitle.top - sidebarTitle.top).value) <= 2f, "Titles must share a top edge")
        }

    /** Without a hinge the list pane is capped at min(205 dp, 35 %), so the content pane keeps the larger share. */
    @Test
    fun settingsListPaneLeavesTheContentPaneRoomToRead() =
        FoldWindow(compose, publisher, FoldDevice.FoldCover, DeviceWindow(673, 841, hinge = null)).use {
            AndroidAppUpdaterPlatform.initialize(RuntimeEnvironment.getApplication())
            it.show { App(bypassAppGate = true) }
            it.advance(SETTLE_MS)
            it.tap(PROFILE)
            it.advance(SETTLE_MS)

            val sidebarTitle = compose.onNodeWithText(SETTINGS).getBoundsInRoot()
            val subtitle = compose.onNodeWithText(APPEARANCE_SUBTITLE)
            val subtitleLeft = subtitle.getBoundsInRoot().left
            assertTrue(
                subtitleLeft - sidebarTitle.left <= 205.dp + 120.dp,
                "Content pane must start within 205 dp of the list pane, subtitle at $subtitleLeft",
            )
            assertTrue(subtitle.lineCount() <= 2, "\"$APPEARANCE_SUBTITLE\" must fit on two lines")
        }

    /** Beside the dock on a flat inner screen the rows get what the list and the dock leave, not half the screen less the dock. */
    @Test
    fun settingsUseTheRoomBesideTheDockOfAFlatInnerScreen() =
        FoldWindow(compose, publisher, FoldDevice.FoldInnerFlat).use {
            AndroidAppUpdaterPlatform.initialize(RuntimeEnvironment.getApplication())
            it.show { App(bypassAppGate = true) }
            it.advance(SETTLE_MS)
            it.tap(PROFILE)
            it.advance(SETTLE_MS)

            val subtitle = compose.onNodeWithText(APPEARANCE_SUBTITLE)
            val left = subtitle.getBoundsInRoot().left
            assertTrue(left < 420.dp - 80.dp, "The content pane still starts at the crease, subtitle at $left")
            assertTrue(subtitle.lineCount() == 1, "\"$APPEARANCE_SUBTITLE\" must fit on one line")
        }

    private fun SemanticsNodeInteraction.lineCount(): Int {
        val layouts = mutableListOf<TextLayoutResult>()
        fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        return layouts.single().lineCount
    }

    private companion object {
        const val PROFILE = "Profile"
        const val SETTINGS = "Settings"
        const val LOOK = "Look"
        const val APPEARANCE_SUBTITLE = "Themes, app icon, and language"
        const val SETTLE_MS = 2_000L
    }
}
