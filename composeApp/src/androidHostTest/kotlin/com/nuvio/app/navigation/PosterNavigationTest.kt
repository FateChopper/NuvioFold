package com.nuvio.app.navigation

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import com.nuvio.app.core.ui.LocalPosterSources
import com.nuvio.app.core.ui.PosterLiftSource
import com.nuvio.app.core.ui.posterCardClickable
import com.nuvio.app.core.ui.rememberPosterLiftSource
import com.nuvio.app.foldable.motion.BackSwipeNavDisplay
import com.nuvio.app.foldable.motion.FoldMotion
import com.nuvio.app.foldable.motion.LOADING_POSTER_TAG
import com.nuvio.app.foldable.motion.LocalPosterLanding
import com.nuvio.app.foldable.motion.cancelSwipe
import com.nuvio.app.foldable.motion.commitSwipe
import com.nuvio.app.foldable.motion.moveSwipe
import com.nuvio.app.foldable.motion.posterLanding
import com.nuvio.app.foldable.motion.startSwipe
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A red poster at (40, 60), 120 x 180 dp, that opens a blue title page with a green hero on top, at 1x density. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PosterNavigationTest {
    private var durationScale = 1f

    @get:Rule
    val compose = createComposeRule(effectContext = object : MotionDurationScale {
        override val scaleFactor get() = durationScale
    })
    private val motion = PosterNavigationState()
    private lateinit var navigator: NuvioNavigator
    private lateinit var backDispatcher: OnBackPressedDispatcher
    private lateinit var view: View
    private var posterShown by mutableStateOf(true)
    private var posterLeft by mutableStateOf(40.dp)
    private var artLoaded = true
    private var pageReady by mutableStateOf(true)
    private var pageCompositions = 0
    private var shelfCompositions = 0
    private var source: PosterLiftSource? = null

    private fun setContent() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            view = LocalView.current
            backDispatcher = assertNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            val stack = remember { NavBackStack<NavKey>(TabsRoute) }
            navigator = remember { NuvioNavigator(stack, onLocalNavigate = motion::navigate, onLocalPop = motion::pop) }
            CompositionLocalProvider(LocalPosterSources provides motion) {
                BackSwipeNavDisplay(
                    entries = rememberDecoratedNavEntries(stack) { key ->
                        posterNavigationEntry(key, NavEntry(key) { if (key == TabsRoute) Shelf() else Page() }, motion)
                    },
                    onBack = { navigator.popBackStack() },
                    onBackStart = { motion.swipeBack(navigator.currentRoute) },
                    onBackCancel = { motion.swipeCancelled(navigator.currentRoute) },
                    isOpening = { motion.active?.returning == false },
                    transitionSpec = { with(FoldMotion) { if (motion.active != null) held() else push() } },
                    popTransitionSpec = { with(FoldMotion) { if (motion.active != null) held() else pop() } },
                    swipeTransitionSpec = { with(FoldMotion) { if (motion.active != null) held() else swipe() } },
                )
            }
        }
        compose.mainClock.advanceTimeByFrame()
        pixels()
    }

    @Composable
    private fun Shelf() {
        SideEffect { shelfCompositions++ }
        Box(Modifier.fillMaxSize().background(Color.White)) {
            if (!posterShown) return@Box
            val poster = rememberPosterLiftSource("poster.png", 12.dp)
            SideEffect {
                poster.artLoaded = artLoaded
                source = poster
            }
            Box(Modifier.offset(posterLeft, 60.dp)) {
                Box(
                    Modifier.size(120.dp, 180.dp).background(Color.Red)
                        .posterCardClickable({ navigator.navigate(ROUTE) }, onLongClick = null, source = poster)
                        .testTag("poster"),
                )
            }
        }
    }

    @Composable
    private fun Page() {
        val landing = LocalPosterLanding.current
        SideEffect {
            pageCompositions++
            landing?.ready = pageReady
        }
        Box(Modifier.fillMaxSize().background(Color.Blue)) {
            Box(Modifier.size(360.dp, 400.dp).posterLanding().background(Color.Green))
        }
    }

    private fun pixels(): Bitmap {
        compose.waitForIdle()
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnIdle { view.draw(Canvas(bitmap)) }
        return bitmap
    }

    /** Draws every frame, as a phone does: a card can only be lifted once it has been drawn. */
    private fun advance(millis: Long) {
        repeat((millis / FRAME_MS).toInt()) {
            compose.mainClock.advanceTimeByFrame()
            pixels()
        }
    }

    private fun open() = compose.onNodeWithTag("poster").performClick()
    private fun back() = compose.runOnIdle { backDispatcher.onBackPressed() }
    private val progress get() = motion.flightTo(ROUTE)?.progress?.value

    private fun assertRestsOnPage() {
        val end = pixels()
        assertEquals(android.graphics.Color.GREEN, end.getPixel(10, 10))
        assertEquals(android.graphics.Color.GREEN, end.getPixel(100, 150))
        assertEquals(android.graphics.Color.BLUE, end.getPixel(350, 630))
        assertNull(motion.active)
    }

    private fun assertRestsOnShelf() {
        val end = pixels()
        assertEquals(android.graphics.Color.WHITE, end.getPixel(10, 10))
        assertEquals(android.graphics.Color.WHITE, end.getPixel(350, 630))
        if (posterShown) assertEquals(android.graphics.Color.RED, end.getPixel(100, 150))
        assertNull(motion.active)
        assertFalse(source?.isLifted == true, "The poster is still lifted")
        assertEquals(TabsRoute, navigator.currentRoute)
    }

    @Test
    fun `the page grows out of the poster and settles over the shelf`() {
        setContent()
        open()
        advance(64)
        assertEquals(android.graphics.Color.RED, pixels().getPixel(100, 150), "The first frame is not the poster")
        assertTrue(assertNotNull(source).isLifted)
        advance(80)
        val middle = assertNotNull(progress)
        assertTrue(middle in 0.1f..0.9f, "progress $middle")
        assertEquals(255, pixels().getPixel(350, 630).let(android.graphics.Color::alpha))
        advance(1_000)
        assertRestsOnPage()
        assertTrue(assertNotNull(source).layer.isReleased, "The shelf's poster is still held")
    }

    @Test
    fun `the page shrinks back into the same poster`() {
        setContent()
        open()
        advance(1_000)
        back()
        advance(100)
        assertTrue(assertNotNull(source).isLifted, "The page is not on its way to the poster")
        assertTrue(assertNotNull(progress) in 0.1f..0.95f)
        advance(1_000)
        assertRestsOnShelf()
    }

    @Test
    fun `a page without its poster fades and shrinks in place`() {
        setContent()
        open()
        advance(1_000)
        posterShown = false
        back()
        advance(100)
        assertNull(motion.active?.poster)
        advance(1_000)
        assertRestsOnShelf()
    }

    @Test
    fun `a poster whose art has not loaded opens with the plain push`() {
        artLoaded = false
        setContent()
        open()
        compose.runOnIdle { assertNull(motion.active) }
        advance(64)
        assertFalse(assertNotNull(source).isLifted)
        advance(1_000)
        assertRestsOnPage()
    }

    @Test
    fun `back during the opening turns round without a jump`() {
        setContent()
        open()
        advance(130)
        val before = assertNotNull(progress)
        back()
        var last = before
        repeat(60) {
            compose.mainClock.advanceTimeByFrame()
            val now = compose.runOnIdle { progress } ?: return@repeat
            assertTrue(abs(now - last) < 0.3f, "Jumped from $last to $now")
            last = now
        }
        assertTrue(before > 0.1f)
        advance(500)
        assertRestsOnShelf()
        open()
        advance(1_000)
        assertRestsOnPage()
    }

    @Test
    fun `back before the page is composed leaves nothing behind`() {
        setContent()
        open()
        compose.runOnIdle { navigator.popBackStack() }
        advance(700)
        assertRestsOnShelf()
    }

    @Test
    fun `opening again on the way back turns round`() {
        setContent()
        open()
        advance(1_000)
        back()
        advance(100)
        compose.runOnIdle { navigator.navigate(ROUTE) }
        advance(1_200)
        assertRestsOnPage()
    }

    @Test
    fun `the poster stays over a page that is still loading, for a while`() {
        pageReady = false
        setContent()
        open()
        advance(1_000)
        compose.onNodeWithTag(LOADING_POSTER_TAG).assertExists()
        advance(1_500)
        compose.onNodeWithTag(LOADING_POSTER_TAG).assertDoesNotExist()
        assertRestsOnPage()
    }

    @Test
    fun `a page covered before it settled is not opened again`() {
        setContent()
        open()
        advance(64)
        compose.runOnIdle { navigator.navigate(DetailRoute("movie", "above")) }
        advance(1_000)
        back()
        advance(32)
        assertEquals(1f, progress)
        advance(1_000)
        assertRestsOnPage()
    }

    @Test
    fun `no page recomposes while it moves`() {
        setContent()
        open()
        advance(48)
        val page = pageCompositions
        val shelf = shelfCompositions
        advance(250)
        assertEquals(page, pageCompositions)
        assertEquals(shelf, shelfCompositions)
    }

    @Test
    fun `without animations the page is simply there`() {
        durationScale = 0f
        setContent()
        open()
        advance(64)
        assertRestsOnPage()
        back()
        advance(64)
        assertRestsOnShelf()
    }

    /** Moves the finger evenly to [to] over [frames] frames, with one event in each. */
    private fun swipe(from: Float = 0f, to: Float, frames: Int) = repeat(frames) { frame ->
        compose.runOnIdle { backDispatcher.moveSwipe(from + (to - from) * (frame + 1) / frames) }
        advance(FRAME_MS)
    }

    /** The left edge of the page over the shelf, which is grey while dimmed, on a row through the poster. */
    private fun pageLeft(): Int {
        val frame = pixels()
        return (0 until frame.width).first { x ->
            val pixel = frame.getPixel(x, 150)
            android.graphics.Color.red(pixel) != android.graphics.Color.green(pixel)
        }
    }

    @Test
    fun `the page follows the finger back to its poster`() {
        setContent()
        open()
        advance(1_000)
        compose.runOnIdle { backDispatcher.startSwipe() }
        advance(4 * FRAME_MS)
        var from = 0f
        for (finger in listOf(0.25f, 0.5f, 0.75f, 1f)) {
            swipe(from, finger, frames = 4)
            advance(2 * FRAME_MS)
            assertEquals(1f - finger, assertNotNull(progress), 0.02f)
            // The container goes evenly from the window to the poster's 40 px.
            assertEquals(40f * finger, pageLeft().toFloat(), 3f, "at $finger")
            from = finger
        }
        assertEquals(ROUTE, navigator.currentRoute, "The page left before the finger did")
        assertTrue(assertNotNull(source).isLifted)
        compose.runOnIdle { backDispatcher.commitSwipe() }
        advance(1_000)
        assertRestsOnShelf()
    }

    @Test
    fun `a fast release goes on at the finger's speed`() {
        fun releasedAfter(frames: Int): Float {
            compose.runOnIdle { backDispatcher.startSwipe() }
            advance(FRAME_MS)
            swipe(to = 0.4f, frames = frames)
            compose.runOnIdle { backDispatcher.commitSwipe() }
            advance(3 * FRAME_MS)
            return 0.6f - (progress ?: 0f)
        }
        setContent()
        open()
        advance(1_000)
        val fast = releasedAfter(frames = 5)
        advance(1_000)
        assertRestsOnShelf()
        open()
        advance(1_000)
        val slow = releasedAfter(frames = 60)
        assertTrue(fast > slow * 1.4f, "went on by $fast after a fast swipe and $slow after a slow one")
    }

    @Test
    fun `a cancelled swipe brings the page back`() {
        setContent()
        open()
        advance(1_000)
        compose.runOnIdle { backDispatcher.startSwipe() }
        swipe(to = 0.5f, frames = 8)
        compose.runOnIdle { backDispatcher.cancelSwipe() }
        var last = assertNotNull(progress)
        repeat(60) {
            advance(FRAME_MS)
            val now = compose.runOnIdle { progress } ?: 1f
            assertTrue(abs(now - last) < 0.2f, "Jumped from $last to $now")
            last = now
        }
        assertRestsOnPage()
        assertFalse(assertNotNull(source).isLifted)
        back()
        advance(100)
        assertTrue(assertNotNull(source).isLifted, "The next back did not find the poster")
        advance(1_000)
        assertRestsOnShelf()
    }

    @Test
    fun `a swipe during the opening takes over from where the page is`() {
        setContent()
        open()
        advance(130)
        val opening = assertNotNull(progress)
        compose.runOnIdle { backDispatcher.startSwipe() }
        advance(FRAME_MS)
        assertTrue(assertNotNull(progress) >= opening - 0.02f, "Jumped from $opening to $progress")
        swipe(to = 0.6f, frames = 10)
        compose.runOnIdle { backDispatcher.commitSwipe() }
        advance(1_000)
        assertRestsOnShelf()
    }

    @Test
    fun `back during the opening keeps the speed it had`() {
        setContent()
        open()
        advance(96)
        val earlier = assertNotNull(progress)
        advance(FRAME_MS)
        val speed = assertNotNull(progress) - earlier
        back()
        advance(FRAME_MS)
        advance(FRAME_MS)
        val after = assertNotNull(progress)
        assertTrue(after > earlier + speed, "Stopped dead: $after after ${earlier + speed}")
        advance(1_000)
        assertRestsOnShelf()
    }

    @Test
    fun `back again while the page is still leaving is not lost or doubled`() {
        setContent()
        open()
        advance(1_000)
        compose.runOnIdle { navigator.navigate(DetailRoute("movie", "above")) }
        advance(1_000)
        compose.runOnIdle { backDispatcher.startSwipe() }
        swipe(to = 0.3f, frames = 6)
        compose.runOnIdle { backDispatcher.commitSwipe() }
        advance(48)
        back()
        advance(1_000)
        assertRestsOnShelf()
    }

    @Test
    fun `a swipe goes to the same poster after the shelf has moved`() {
        setContent()
        open()
        advance(1_000)
        posterLeft = 200.dp
        compose.runOnIdle { backDispatcher.startSwipe() }
        swipe(to = 1f, frames = 10)
        advance(2 * FRAME_MS)
        assertEquals(200f, pageLeft().toFloat(), 3f)
        compose.runOnIdle { backDispatcher.commitSwipe() }
        advance(1_000)
        assertNull(motion.active)
        assertEquals(android.graphics.Color.RED, pixels().getPixel(260, 150))
    }

    @Test
    fun `a finger that is quicker than the page below still finds the poster`() {
        setContent()
        open()
        advance(1_000)
        compose.runOnIdle {
            backDispatcher.startSwipe()
            backDispatcher.moveSwipe(0.5f)
        }
        advance(FRAME_MS)
        swipe(from = 0.5f, to = 0.6f, frames = 3)
        assertTrue(assertNotNull(source).isLifted, "The page fades instead")
        compose.runOnIdle { backDispatcher.commitSwipe() }
        advance(1_000)
        assertRestsOnShelf()
    }

    @Test
    fun `a swipe without animations only goes back`() {
        durationScale = 0f
        setContent()
        open()
        advance(64)
        compose.runOnIdle { backDispatcher.startSwipe() }
        swipe(to = 0.5f, frames = 4)
        assertEquals(android.graphics.Color.GREEN, pixels().getPixel(10, 10))
        compose.runOnIdle { backDispatcher.commitSwipe() }
        advance(64)
        assertRestsOnShelf()
    }

    private companion object {
        const val FRAME_MS = 16L
        val ROUTE = DetailRoute("movie", "test")
    }
}
