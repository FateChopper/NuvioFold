package com.nuvio.app.features.player

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioTheme
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The player controls, classic and fold, in the cover screen's landscape player window (800 × 360 dp) unless a test
 * sets another window.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w800dp-h360dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlayerControlsTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `dragging the timeline hides the centre controls until release`() {
        showControls()
        compose.onNodeWithContentDescription(PAUSE).assertIsDisplayed()

        val timeline = compose.onNodeWithContentDescription(TIMELINE)
        timeline.performTouchInput {
            down(centerLeft + Offset(width * 0.3f, 0f))
            moveBy(Offset(width * 0.2f, 0f))
        }
        settle()
        compose.onNodeWithContentDescription(PAUSE).assertDoesNotExist()

        timeline.performTouchInput { up() }
        settle()
        compose.onNodeWithContentDescription(PAUSE).assertIsDisplayed()
    }

    @Test
    fun `dragging the fold timeline fades the transport row and the title until release`() {
        showControls(foldLayout = true)
        compose.onNodeWithContentDescription(PAUSE).assertIsDisplayed()

        val timeline = compose.onNodeWithContentDescription(TIMELINE)
        timeline.performTouchInput {
            down(centerLeft + Offset(width * 0.3f, 0f))
            moveBy(Offset(width * 0.2f, 0f))
        }
        settle()
        assertDrawn(transport = false, title = false)

        timeline.performTouchInput { up() }
        settle()
        assertDrawn(transport = true, title = true)
    }

    @Test
    fun `an open panel hides the centre controls and the title, and closing it brings them back`() =
        panelMakesWay(foldLayout = false)

    @Test
    fun `an open panel fades the fold transport row and the title, and closing it brings them back`() =
        panelMakesWay(foldLayout = true)

    private fun panelMakesWay(foldLayout: Boolean) {
        var modalOpen by mutableStateOf(false)
        showControls(foldLayout = foldLayout, modalOpen = { modalOpen })
        assertDrawn(transport = true, title = true)

        modalOpen = true
        settle()
        assertDrawn(transport = false, title = false)
        assertTrue(drawn(hasContentDescription(LOCK)), "the top bar stays")

        modalOpen = false
        settle()
        assertDrawn(transport = true, title = true)
    }

    private fun assertDrawn(transport: Boolean, title: Boolean) {
        assertEquals(transport, drawn(hasContentDescription(PAUSE)), "play/pause drawn")
        assertEquals(title, drawn(hasText(TITLE)), "title drawn")
    }

    /**
     * Whether a node matching [matcher] draws its white over the black frame. Semantics alone would not do: a node
     * faded to alpha 0 still counts as displayed.
     */
    private fun drawn(matcher: SemanticsMatcher): Boolean {
        val nodes = compose.onAllNodes(matcher)
        if (nodes.fetchSemanticsNodes().isEmpty()) return false
        val pixels = nodes[0].captureToImage().toPixelMap()
        return (0 until pixels.width).any { x -> (0 until pixels.height).any { y -> pixels[x, y].luminance() > 0.5f } }
    }

    @Test
    fun `the sleep timer sits with lock and back`() {
        showControls(sleepTimerLabel = "30 m")

        val sleep = compose.onNodeWithText("30 m").getUnclippedBoundsInRoot()
        val lock = compose.onNodeWithContentDescription(LOCK).getUnclippedBoundsInRoot()
        assertTrue(sleep.right <= lock.left, "the timer ends at ${sleep.right}, the lock starts at ${lock.left}")
        assertTrue(lock.left - sleep.right < 48.dp, "the timer is ${lock.left - sleep.right} away from the lock")
        assertTrue(abs((sleep.top + sleep.bottom - lock.top - lock.bottom).value) <= 2f, "on one row: $sleep, $lock")
    }

    @Test
    @Config(qualifiers = "w280dp-h900dp-mdpi")
    fun `a 280 dp window gets one row of transport controls, each whole and at least 48 dp`() = assertCompactRow()

    @Test
    @Config(qualifiers = "w360dp-h900dp-mdpi")
    fun `a 360 dp window gets one row of transport controls, each whole and at least 48 dp`() = assertCompactRow()

    @Test
    @Config(qualifiers = "w480dp-h900dp-mdpi")
    fun `a 480 dp window keeps the full controls, each whole and at least 48 dp`() {
        showControls()
        assertControlsWholeAndTouchable()
        compose.onNodeWithText(TITLE).assertIsDisplayed()
        compose.onNodeWithContentDescription(LOCK).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h900dp-mdpi")
    fun `the compact overflow menu holds the secondary actions and the top bar`() {
        var subtitlesOpened = false
        showControls(onSubtitleClick = { subtitlesOpened = true })
        compose.onNodeWithText(TITLE).assertDoesNotExist()
        compose.onNodeWithContentDescription(LOCK).assertDoesNotExist()

        compose.onNodeWithContentDescription(MORE).performClick()
        compose.waitForIdle()
        listOf("Subtitles", "Audio", "Sleep timer", LOCK, "Close player").forEach {
            compose.onNodeWithText(it).assertIsDisplayed()
        }
        compose.onNodeWithText("Subtitles").performClick()
        compose.waitForIdle()
        assertTrue(subtitlesOpened, "the Subtitles item opens the subtitle panel")
        compose.onNodeWithText("Audio").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w900dp-h180dp-mdpi")
    fun `a 180 dp tall window shows only the title, play-pause and the progress`() {
        showControls()
        compose.onNodeWithText(TITLE).assertIsDisplayed()
        compose.onNodeWithContentDescription(PAUSE).assertIsDisplayed()
        compose.onNodeWithContentDescription(TIMELINE).assertIsDisplayed()
        val others = hasClickAction() and !hasContentDescription(PAUSE) and !hasContentDescription(TIMELINE)
        compose.onAllNodes(others).assertCountEquals(0)
        val texts = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes()
        assertEquals(listOf(TITLE), texts.map { it.config[SemanticsProperties.Text].joinToString() })
        assertControlsWholeAndTouchable()
    }

    /** ⟲10, ⏸, ⟳10, the timeline and "more" share one row, and nothing else of the full layout is drawn. */
    private fun assertCompactRow() {
        showControls()
        assertControlsWholeAndTouchable()
        val row = listOf(SEEK_BACK, PAUSE, SEEK_FORWARD, TIMELINE, MORE)
            .map { compose.onNodeWithContentDescription(it).getUnclippedBoundsInRoot() }
        // Touch areas side by side, none overlapping the next; each spans the play button's height band.
        row.zipWithNext().forEach { (left, right) -> assertTrue(left.right <= right.left, "overlapping: $left, $right") }
        row.forEach { assertTrue(it.top < row[1].bottom && it.bottom > row[1].top, "off the row: $it") }
        compose.onNodeWithText(TITLE).assertDoesNotExist()
        compose.onNodeWithContentDescription(LOCK).assertDoesNotExist()
    }

    /** Every control lies whole in the window and is at least 48 × 48 dp. */
    private fun assertControlsWholeAndTouchable() {
        val root = compose.onRoot().fetchSemanticsNode().size
        val controls = compose.onAllNodes(hasClickAction(), useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue(controls.isNotEmpty())
        controls.forEach { node ->
            val full = Rect(node.positionInRoot, node.size.toSize())
            assertTrue(node.size.width >= 48 && node.size.height >= 48, "${node.config} is ${node.size}")
            assertEquals(full.size, node.boundsInRoot.size, "${node.config} is cut to ${node.boundsInRoot}")
            assertTrue(full.left >= 0f && full.right <= root.width && full.bottom <= root.height, "${node.config} at $full")
        }
    }

    private fun showControls(
        sleepTimerLabel: String? = null,
        foldLayout: Boolean = false,
        modalOpen: () -> Boolean = { false },
        onSubtitleClick: () -> Unit = {},
    ) {
        compose.setContent {
            NuvioTheme(darkTheme = true) {
                var positionMs by remember { mutableLongStateOf(10 * 60_000L) }
                BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
                    PlayerControlsShell(
                        title = TITLE,
                        streamTitle = "WEB-DL",
                        providerName = "Fold Fixtures",
                        seasonNumber = 1,
                        episodeNumber = 8,
                        episodeTitle = "Chapter 8",
                        playbackSnapshot = PlayerPlaybackSnapshot(
                            isLoading = false,
                            isPlaying = true,
                            durationMs = 48 * 60_000L,
                            positionMs = positionMs,
                        ),
                        displayedPositionMs = positionMs,
                        metrics = PlayerLayoutMetrics.fromWidth(maxWidth),
                        resizeMode = PlayerResizeMode.Fit,
                        isLocked = false,
                        onLockToggle = {},
                        onBack = {},
                        onTogglePlayback = {},
                        onSeekBack = {},
                        onSeekForward = {},
                        onResizeModeClick = {},
                        onSpeedClick = {},
                        onSubtitleClick = onSubtitleClick,
                        onAudioClick = {},
                        onScrubChange = { positionMs = it },
                        onScrubFinished = { positionMs = it },
                        horizontalSafePadding = 0.dp,
                        sleepTimerLabel = sleepTimerLabel,
                        onSleepTimerClick = {},
                        foldLayout = foldLayout,
                        modalOpen = modalOpen(),
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun settle() {
        compose.mainClock.advanceTimeBy(500L)
        compose.waitForIdle()
    }

    private companion object {
        const val TITLE = "The Tabletop Society"
        const val PAUSE = "Pause"
        const val TIMELINE = "Playback position"
        const val LOCK = "Lock player controls"
        const val MORE = "More controls"
        const val SEEK_BACK = "Seek backward 10 seconds"
        const val SEEK_FORWARD = "Seek forward 10 seconds"
    }
}
