package com.nuvio.app.foldable.screens

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText as showsText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.window.layout.FoldingFeature.State
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.FoldOptions
import com.nuvio.app.core.ui.LocalFold
import com.nuvio.app.features.player.BookPostureSplit
import com.nuvio.app.features.player.TabletopPostureSplit
import com.nuvio.app.navigation.DetailRoute
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The app from the cover to the inner screen, into a bent posture and back: what the user was doing is still there. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FoldContinuityTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    @Before
    fun motion() = FoldOptions.attach(read = { key, initial -> if (key == "dockChosen" || key == "stillHome") true else initial }, write = { _, _ -> })

    @Test
    fun `Home stays at the shelf that was on top`() = onCover {
        scrollTo("Popular Series")
        compose.onAllNodes(hasScrollToNodeAction())[0].performScrollToIndex(2)
        advance(300)
        fun assertKept(where: String) {
            val shelfAbove = compose.onAllNodes(showsText("Popular Movies")).fetchSemanticsNodes().firstOrNull()?.boundsInRoot
            assertTrue(shelfAbove == null || shelfAbove.bottom <= 0f, "$where: back at the first shelf, $shelfAbove")
            assertTrue(hasText("Popular Series"), where)
        }
        assertKept("cover")
        toInner()
        advance(1_000)
        assertKept("inner screen")
        fold(State.HALF_OPENED)
        advance(1_000)
        assertKept("book posture")
        toCover()
        advance(1_000)
        assertKept("cover again")
    }

    @Test
    fun `Home's hero title moves from its old place to its new one`() = onCover {
        FoldOptions.change("unfolding", false) // else the page opens from the crease, which FoldTurnTest covers
        val titles = listOf("Undertow Signal", "Hinge of Dawn", "Paper Harbor", "The Quiet Crease")
        val title = titles.first { hasText(it) }
        val old = bounds(title)
        toInner()
        repeat(2) { compose.mainClock.advanceTimeByFrame() }
        val first = bounds(title)
        assertTrue(abs(first.top - old.top) < 40f, "It was at $old and is first seen at $first")
        advance(100)
        val between = bounds(title)
        advance(1_500)
        val rest = bounds(title)
        assertTrue(between.top in minOf(first.top, rest.top)..maxOf(first.top, rest.top), "$first, $between, $rest")
        assertTrue(rest.top != first.top)
    }

    @Test
    fun `Settings keeps its page and its scroll`() = onCover(tab = "Profile") {
        tapSettingsPage(category = "Look", page = "Appearance")
        compose.onAllNodes(hasScrollToNodeAction())[0].performScrollToIndex(2)
        advance(300)
        fun assertKept(where: String) {
            assertTrue(hasText("Animate tab changes"), "$where: another page")
            assertTrue(bounds("Animate tab changes").top < 500f, "$where: ${bounds("Animate tab changes")}")
        }
        assertKept("cover")
        toInner()
        advance(1_000)
        assertKept("inner screen")
        toCover()
        advance(1_000)
        assertKept("cover again")
    }

    @Test
    fun `a search keeps what is typed and the field its focus`() = onCover(tab = "Search") {
        compose.onNode(hasSetTextAction()).performClick().performTextInput("hinge")
        advance(1_000)
        for (move in listOf<() -> Unit>({ toInner() }, { fold(State.HALF_OPENED) }, { toCover() })) {
            move()
            advance(1_000)
            val field = compose.onNode(hasSetTextAction()).fetchSemanticsNode().config
            assertEquals("hinge", field[SemanticsProperties.EditableText].text)
            assertEquals(true, field[SemanticsProperties.Focused])
        }
    }

    @Test
    fun `the page under a Settings back swipe shows while the finger moves`() = onCover(tab = "Profile") {
        tapSettingsPage(category = "Look", page = "Appearance")
        fun title() = compose.onRoot().captureToImage().toPixelMap().let { page ->
            (40..320).sumOf { x -> (40..90).count { y -> page[x, y].luminance() > 0.7f } }
        }
        swipeBack(from = 0f, to = 0.5f)
        val uncovered = title()
        assertTrue(hasText("Smooth browsing"), "The page has left before the finger")
        releaseSwipe()
        assertTrue(!hasText("Smooth browsing"))
        assertTrue(uncovered > 1_000 && abs(uncovered - title()) < 100, "Uncovered: $uncovered, at rest: ${title()}")
    }

    @Test
    fun `the title page shows its art in the first frame on the other screen`() {
        FoldWindow(compose, publisher, FoldDevice.FoldInnerFlat).use { window ->
            window.showApp(route = DetailRoute(type = "series", id = "fx-s1"), posture = State.FLAT)
            window.toCover()
            window.advance(1_500)
            window.toInner()
            repeat(2) { compose.mainClock.advanceTimeByFrame() }
            val first = skyPixel()
            window.advance(1_500)
            val rest = skyPixel()
            assertTrue(abs(first.blue - rest.blue) < 0.1f, "The art starts as $first and ends as $rest")
        }
    }

    @Test
    fun `the player's surface outlives every change of screen and posture`() {
        var created = 0
        var disposed = 0
        FoldWindow(compose, publisher, FoldDevice.FoldInnerBook).use { window ->
            window.show(posture = State.FLAT) {
                val book = remember { BookPostureSplit() }
                val tabletop = remember { TabletopPostureSplit() }
                tabletop.Follow(LocalFold.current)
                Box(Modifier.fillMaxSize().then(book.playerModifier)) {
                    Box(tabletop.videoModifier) {
                        DisposableEffect(Unit) {
                            created++
                            onDispose { disposed++ }
                        }
                    }
                }
                book.SidePane {}
            }
            for (move in listOf(window::toCover, window::toInner, { window.fold(State.HALF_OPENED) }, window::toCover)) {
                move()
                window.advance(600)
            }
            assertEquals(1 to 0, created to disposed)
        }
    }

    private fun skyPixel(): Color = compose.onRoot().captureToImage().toPixelMap()[400, 200]

    private fun bounds(text: String): Rect = compose.onAllNodes(showsText(text))[0].fetchSemanticsNode().boundsInRoot

    private fun onCover(tab: String? = null, block: FoldWindow.() -> Unit) = FoldWindow(compose, publisher, FoldDevice.FoldInnerFlat).use {
        it.showApp(posture = State.FLAT)
        it.toCover()
        it.advance(1_000)
        if (tab != null) {
            it.tap(tab)
            it.advance(1_500)
        }
        it.block()
    }
}
