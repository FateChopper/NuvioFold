package com.nuvio.app.foldable.motion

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
import com.nuvio.app.features.player.PlayerLaunch
import com.nuvio.app.features.player.PlayerLaunchStore
import com.nuvio.app.features.streams.StreamLaunch
import com.nuvio.app.features.streams.StreamLaunchStore
import com.nuvio.app.navigation.AppRoute
import com.nuvio.app.navigation.NuvioNavigator
import com.nuvio.app.navigation.PlayerRoute
import com.nuvio.app.navigation.PosterNavigationState
import com.nuvio.app.navigation.StreamRoute
import com.nuvio.app.navigation.TabsRoute
import com.nuvio.app.navigation.posterNavigationEntry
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
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** A red episode card at (40, 60), 160 x 90 dp on a white page, that opens a player whose video is green, at 1x density. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlaybackFlightTest {
    @get:Rule
    val compose = createComposeRule()

    private val motion = PosterNavigationState()
    private lateinit var navigator: NuvioNavigator
    private lateinit var backDispatcher: OnBackPressedDispatcher
    private lateinit var view: View
    private var card: PosterLiftSource? = null
    private var cardLeft by mutableStateOf(40.dp)
    private var playerCompositions = 0

    private val player = PlayerRoute(
        PlayerLaunchStore.put(
            PlayerLaunch(
                profileId = 1, title = "A film", sourceUrl = "http://film.test/1.mp4", streamTitle = "", providerName = "",
                parentMetaId = "film", parentMetaType = "movie", background = "http://film.test/art.png",
            ),
        ),
        "A film",
    )
    private var opens: AppRoute = player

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
                        posterNavigationEntry(
                            key,
                            NavEntry(key) {
                                when (key) {
                                    TabsRoute -> Shelf()
                                    is StreamRoute -> Box(Modifier.fillMaxSize().background(Color.Blue))
                                    else -> Player()
                                }
                            },
                            motion,
                        )
                    },
                    onBack = { navigator.popBackStack() },
                    onBackStart = { motion.swipeBack(navigator.currentRoute) },
                    onBackCancel = { motion.swipeCancelled(navigator.currentRoute) },
                    isOpening = { motion.playback.active?.returning == false },
                    transitionSpec = { withPicture(motion.playback, FoldMotion.dissolve()) },
                    popTransitionSpec = { withPicture(motion.playback, FoldMotion.dissolve()) },
                    swipeTransitionSpec = { withPicture(motion.playback, FoldMotion.swipe(scale = false)) },
                )
            }
        }
        compose.mainClock.advanceTimeByFrame()
        pixels()
    }

    @Composable
    private fun Shelf() = Box(Modifier.fillMaxSize().background(Color.White)) {
        val source = rememberPosterLiftSource("card", artwork = null)
        SideEffect {
            source.artLoaded = true
            card = source
        }
        Box(Modifier.offset(cardLeft, 60.dp)) {
            Box(
                Modifier.size(160.dp, 90.dp).background(Color.Red)
                    .posterCardClickable({ navigator.navigate(opens) }, onLongClick = null, source = source)
                    .testTag("card"),
            )
        }
    }

    @Composable
    private fun Player() {
        SideEffect { playerCompositions++ }
        Box(Modifier.fillMaxSize().background(Color.Green))
    }

    private fun pixels(): Bitmap {
        compose.waitForIdle()
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnIdle { view.draw(Canvas(bitmap)) }
        return bitmap
    }

    private fun advance(millis: Long) = repeat((millis / FRAME_MS).toInt()) {
        compose.mainClock.advanceTimeByFrame()
        pixels()
    }

    /** The width of the red picture through the middle of the card's place. */
    private fun pictureWidth(): Int {
        val row = pixels()
        return (0 until row.width).count { row.getPixel(it, 105) == android.graphics.Color.RED }
    }

    private fun play() = compose.onNodeWithTag("card").performClick()
    private fun back() = compose.runOnIdle { backDispatcher.onBackPressed() }

    private fun assertPlays() {
        val end = pixels()
        listOf(10 to 10, 120 to 105, 350 to 630).forEach { (x, y) -> assertEquals(android.graphics.Color.GREEN, end.getPixel(x, y)) }
        assertNull(motion.playback.active)
    }

    private fun assertRestsOnShelf() {
        val end = pixels()
        assertEquals(android.graphics.Color.WHITE, end.getPixel(10, 10))
        assertEquals(android.graphics.Color.WHITE, end.getPixel(350, 630))
        assertEquals(160, pictureWidth())
        assertNull(motion.playback.active)
        assertFalse(assertNotNull(card).isLifted, "The card is still lifted")
    }

    @Test
    fun `the tapped picture grows into the window, and the player shows once it fills it`() {
        setContent()
        play()
        repeat(5) {
            assertTrue(pictureWidth() in 158..200, "The card is gone in frame $it: ${pictureWidth()}")
            advance(16)
        }
        var last = 0
        var composedAt = 0
        repeat(60) {
            val width = pictureWidth()
            val flight = motion.playback.active
            if (flight != null && !flight.landed) {
                assertTrue(width >= last, "It shrank from $last to $width")
                val corner = pixels().getPixel(350, 630)
                assertTrue(corner != android.graphics.Color.GREEN, "The video showed at ${flight.opened}")
                assertEquals(255, android.graphics.Color.alpha(corner), "A gap at ${flight.opened}")
                last = width
            }
            if (it == 3) composedAt = playerCompositions
            advance(16)
        }
        assertTrue(last > 355, "It never filled the window: $last")
        assertEquals(composedAt, playerCompositions, "The player was composed again on the way")
        assertPlays()
    }

    @Test
    fun `the player is there from the first frame, long before its picture`() {
        setContent()
        play()
        advance(64)
        assertEquals(1, playerCompositions)
        assertTrue(assertNotNull(motion.playback.active).opened < 0.2f)
    }

    @Test
    fun `back shrinks the picture into the card`() {
        setContent()
        play()
        advance(1_500)
        assertPlays()
        back()
        advance(144)
        val middle = pictureWidth()
        assertTrue(middle in 165..355, "$middle")
        advance(1_500)
        assertRestsOnShelf()
    }

    @Test
    fun `back finds the card where it is now`() {
        setContent()
        play()
        advance(1_500)
        compose.runOnIdle { cardLeft = 180.dp }
        back()
        advance(1_500)
        assertRestsOnShelf()
        assertEquals(android.graphics.Color.RED, pixels().getPixel(330, 105))
    }

    @Test
    fun `back on the way in turns round from where it is`() {
        setContent()
        play()
        advance(112)
        val reached = pictureWidth()
        assertTrue(reached in 165..359, "$reached")
        back()
        advance(16)
        assertTrue(abs(pictureWidth() - reached) < 60, "It jumped from $reached to ${pictureWidth()}")
        advance(1_500)
        assertRestsOnShelf()
    }

    @Test
    fun `a back swipe holds the picture on its way and lets it go home`() {
        setContent()
        play()
        advance(1_500)
        compose.runOnIdle { backDispatcher.startSwipe() }
        compose.runOnIdle { backDispatcher.moveSwipe(0.5f) }
        advance(600)
        val held = pictureWidth()
        assertTrue(held in 165..359, "$held")
        advance(200)
        assertEquals(held, pictureWidth(), "It moves without the finger")
        compose.runOnIdle { backDispatcher.commitSwipe() }
        advance(1_500)
        assertRestsOnShelf()
    }

    @Test
    fun `a cancelled back swipe leaves the video as it was`() {
        setContent()
        play()
        advance(1_500)
        compose.runOnIdle { backDispatcher.startSwipe() }
        compose.runOnIdle { backDispatcher.moveSwipe(0.5f) }
        advance(300)
        assertTrue(pictureWidth() > 0)
        compose.runOnIdle { backDispatcher.cancelSwipe() }
        advance(1_500)
        assertPlays()
        back()
        advance(1_500)
        assertRestsOnShelf()
    }

    @Test
    fun `streams that are looked up first pass the same picture on to the player`() {
        opens = StreamRoute(StreamLaunchStore.put(StreamLaunch(profileId = 1, type = "movie", videoId = "film", title = "A film", background = "http://film.test/art.png")))
        setContent()
        play()
        advance(144)
        val reached = pictureWidth()
        assertTrue(reached > 180, "$reached")
        val flight = assertNotNull(motion.playback.active)
        compose.runOnIdle { navigator.navigate(player) { popUpTo<StreamRoute> { inclusive = true } } }
        advance(64)
        assertSame(flight, motion.playback.to(player))
        assertTrue(pictureWidth() > reached, "The picture started again")
        advance(1_500)
        assertPlays()
        back()
        advance(1_500)
        assertRestsOnShelf()
    }

    private companion object {
        const val FRAME_MS = 16L
    }
}
