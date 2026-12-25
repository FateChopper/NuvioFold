package com.nuvio.app.foldable.dock

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.App
import com.nuvio.app.FoldOptions
import com.nuvio.app.core.ui.FloatingNavigationItem
import com.nuvio.app.features.player.PlayerSettingsStorage
import com.nuvio.app.features.updater.AndroidAppUpdaterPlatform
import com.nuvio.app.foldable.glass.FoldGlassPreference
import com.nuvio.app.foldable.glass.FoldGlassSettings
import com.nuvio.app.foldable.glass.FoldGlassTier
import com.nuvio.app.foldable.glass.FoldGlassTierKey
import com.nuvio.app.foldable.screens.FoldDevice
import com.nuvio.app.foldable.screens.FoldWindow
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The dock with the options a phone starts with: [FoldOptions] attached to an empty store, as MainActivity attaches it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
class FoldDockTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    private val stored = mutableMapOf<String, Boolean>()
    private val tapped = mutableListOf<String>()

    @BeforeTest
    fun startLikeAPhone() {
        PlayerSettingsStorage.initialize(RuntimeEnvironment.getApplication())
        FoldGlassSettings.setPreference(FoldGlassPreference.Liquid)
        attach()
    }

    @AfterTest
    fun reset() {
        FoldOptions.reduced = false
        stored.clear()
        stored["dockChosen"] = true
        stored["motion"] = false
        attach()
    }

    private fun attach() = FoldOptions.attach(read = { key, initial -> stored[key] ?: initial }, write = { key, value -> stored[key] = value })

    @Test
    fun unfoldingMovesTheTabsFromTheBottomToTheRightHand() = FoldWindow(compose, publisher, FoldDevice.FoldInnerFlat).use {
        stored["dockChosen"] = true
        // What Alpha 8 left behind on phones: its bottom bar was on by default.
        stored["bottom"] = true
        attach()
        AndroidAppUpdaterPlatform.initialize(RuntimeEnvironment.getApplication())
        var width by mutableStateOf(360.dp)
        it.show { Box(Modifier.fillMaxHeight().width(width)) { App(bypassAppGate = true) } }
        it.advance(SETTLE_MS)
        it.tap(SEARCH)
        it.advance(SETTLE_MS)
        val search = compose.onNodeWithContentDescription(SEARCH)
        search.assertIsSelected()
        assertTrue(search.getBoundsInRoot().top > 700.dp, "Folded, the tabs are at the bottom")

        width = 840.dp
        it.advance(SETTLE_MS)

        search.assertIsSelected()
        val open = search.getBoundsInRoot()
        assertTrue(open.left >= 750.dp && open.top in 300.dp..600.dp, "Open, the dock is by the right thumb, was $open")

        FoldOptions.chooseDockSide(FoldDockSide.Left)
        it.advance(SETTLE_MS)
        assertTrue(search.getBoundsInRoot().right <= 90.dp, "Left-handed, it is on the left")
        FoldOptions.chooseDockSide(FoldDockSide.Bottom)
        it.advance(SETTLE_MS)
        assertTrue(search.getBoundsInRoot().top > 780.dp, "The bottom stays available")
    }

    @Test
    fun theFirstOpenFoldAsksForTheHandOnce() = FoldWindow(compose, publisher, FoldDevice.FoldInnerFlat).use {
        AndroidAppUpdaterPlatform.initialize(RuntimeEnvironment.getApplication())
        it.show { App(bypassAppGate = true) }
        it.advance(SETTLE_MS)
        assertTrue(it.hasText(ASK))

        compose.onNodeWithText("Left hand").performClick()
        it.advance(SETTLE_MS)
        // Behind the question the dock is left out of what a screen reader finds, so look for it in the unmerged tree.
        val search = compose.onNodeWithContentDescription(SEARCH, useUnmergedTree = true)
        assertTrue(search.getBoundsInRoot().right <= 90.dp, "The dock moves at once")
        compose.onNodeWithText("Done").performClick()
        it.advance(SETTLE_MS)
        assertFalse(it.hasText(ASK))

        attach() // the next start reads what this one stored
        assertEquals(FoldDockSide.Left, FoldOptions.dockSide)
        assertFalse(FoldOptions.askForHand)
    }

    @Test
    fun missedFramesLeaveTheDockGlass() = dock(FoldDevice.FoldInnerFlat) {
        FoldOptions.reduced = true
        advance(SETTLE_MS)
        assertEquals(FoldGlassTier.Frosted, glassNode().config[FoldGlassTierKey])
        assertFalse(FoldOptions.opaqueDock)
    }

    @Test
    fun solidKeepsTheDockAndItsTabsInPlace() = dock(FoldDevice.FoldInnerFlat) {
        val glass = glassNode().boundsInWindow
        val tab = tab(SEARCH)
        FoldGlassSettings.setPreference(FoldGlassPreference.Solid)
        advance(SETTLE_MS)
        assertEquals(FoldGlassTier.Solid, glassNode().config[FoldGlassTierKey])
        assertEquals(glass, glassNode().boundsInWindow)
        assertEquals(tab, tab(SEARCH))
    }

    @Test
    fun inTabletopTheDockSitsWhollyBelowTheCrease() = dock(FoldDevice.FoldInnerTabletop) {
        val hinge = checkNotNull(bentHinge)
        assertTrue(glassNode().boundsInWindow.top >= hinge.bottom, "dock ${glassNode().boundsInWindow}, crease $hinge")
    }

    @Test
    fun aHandDoesNotMirrorWithTheLanguage() = dock(FoldDevice.FoldInnerBook, LayoutDirection.Rtl) {
        val hinge = checkNotNull(bentHinge)
        assertTrue(glassNode().boundsInWindow.left > hinge.right, "right stays right in Arabic")
    }

    @Test
    fun slidingAlongTheDockPicksTheTabUnderTheFinger() = dock(FoldDevice.FoldInnerFlat) {
        val from = tab("Home").center
        val to = tab("Profile").center
        compose.onRoot().performTouchInput {
            down(from)
            repeat(8) { step -> moveTo(from + (to - from) * ((step + 1) / 8f)) }
        }
        advance(300)
        assertEquals(emptyList(), tapped, "nothing opens before the finger lifts")
        compose.onRoot().performTouchInput { up() }
        advance(SETTLE_MS)
        assertEquals(listOf("Profile"), tapped)
    }

    @Test
    fun aFingerThatRestsFirstCanStillSlide() = dock(FoldDevice.FoldInnerFlat) {
        val from = tab("Home").center
        val to = tab("Library").center
        compose.onRoot().performTouchInput {
            down(from)
            advanceEventTime(900)
            repeat(8) { step -> moveTo(from + (to - from) * ((step + 1) / 8f)) }
            up()
        }
        advance(SETTLE_MS)
        assertEquals(listOf("Library"), tapped)
    }

    @Test
    fun aTapOpensItsTabOnce() = dock(FoldDevice.FoldInnerFlat) {
        tap(SEARCH)
        advance(SETTLE_MS)
        assertEquals(listOf(SEARCH), tapped)
    }

    private fun dock(device: FoldDevice, direction: LayoutDirection = LayoutDirection.Ltr, block: FoldWindow.() -> Unit) =
        FoldWindow(compose, publisher, device).use {
            it.show { Dock(direction) }
            it.advance(SETTLE_MS)
            it.block()
        }

    @Composable
    private fun Dock(direction: LayoutDirection) = CompositionLocalProvider(LocalLayoutDirection provides direction) {
        val haze = rememberHazeState()
        Box(Modifier.fillMaxSize().hazeSource(haze))
        FoldDock(
            items = listOf("Home", SEARCH, "Library", "Profile").mapIndexed { index, label ->
                FloatingNavigationItem(selected = index == 0, onClick = { tapped += label }, icon = Icons.Filled.Home, label = label)
            },
            side = FoldDockSide.Right,
            hazeState = haze,
        )
    }

    private fun tab(label: String): Rect = compose.onNodeWithContentDescription(label).fetchSemanticsNode().boundsInWindow

    private fun glassNode() = compose.onNode(SemanticsMatcher.keyIsDefined(FoldGlassTierKey)).fetchSemanticsNode()

    private companion object {
        const val SEARCH = "Search"
        const val ASK = "Which hand do you use?"
        const val SETTLE_MS = 2_000L
    }
}
