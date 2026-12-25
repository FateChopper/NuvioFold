package com.nuvio.app.features.player

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.window.layout.FoldingFeature.Orientation
import androidx.window.layout.FoldingFeature.State
import androidx.window.testing.layout.FoldingFeature
import androidx.window.testing.layout.TestWindowLayoutInfo
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.FoldOptions
import com.nuvio.app.foldable.ProvideFoldPosture
import com.nuvio.app.foldable.dock.FoldDockSide
import org.junit.After
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** An 840 × 900 dp window at 1x density; a 20 px window-testing hinge spans x = 410–430 dp. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w840dp-h900dp-mdpi")
class BookPosturePlayerControlsTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `book posture moves play-pause off the hinge`() {
        showControls()
        publishHinge(State.HALF_OPENED)

        val pause = pauseBounds()
        assertTrue(pause.right <= 410.dp || pause.left >= 430.dp, "Play/pause overlaps the hinge at 410–430 dp: $pause")
    }

    @Test
    fun `a flat crease keeps play-pause centred for a bottom dock`() {
        dockSide(FoldDockSide.Bottom)
        showControls()
        publishHinge(State.FLAT)

        val pause = pauseBounds()
        assertEquals(420.dp, (pause.left + pause.right) / 2)
    }

    @Test
    fun `flat play-pause and skips stand by the dock's hand and change sides with it`() {
        dockSide(FoldDockSide.Right)
        showControls()
        publishHinge(State.FLAT)

        val right = transportBounds()
        assertTrue(right.all { it.left > 700.dp && it.right <= 840.dp }, "Not by the right hand: $right")
        assertTrue(right.all { it.bottom - it.top >= 48.dp && it.right - it.left >= 48.dp }, "Under 48 dp: $right")

        compose.runOnIdle { FoldOptions.chooseDockSide(FoldDockSide.Left) }
        val left = transportBounds()
        right.zip(left).forEach { (r, l) ->
            assertEquals((840.dp - r.right).value, l.left.value, absoluteTolerance = 1f)
            assertEquals(r.top, l.top)
        }
    }

    private fun dockSide(side: FoldDockSide) {
        FoldOptions.attach(read = { _, initial -> initial }, write = { _, _ -> })
        FoldOptions.chooseDockSide(side)
    }

    @After
    fun resetOptions() = FoldOptions.attach(read = { _, initial -> initial }, write = { _, _ -> })

    private fun transportBounds() = listOf("Seek backward 10 seconds", "Pause", "Seek forward 10 seconds")
        .map { compose.onNodeWithContentDescription(it).getUnclippedBoundsInRoot() }

    private fun showControls() {
        compose.setContent {
            ProvideFoldPosture {
                PlayerControlsShell(
                    title = "Title",
                    streamTitle = "Stream",
                    providerName = "Provider",
                    seasonNumber = null,
                    episodeNumber = null,
                    episodeTitle = null,
                    playbackSnapshot = PlayerPlaybackSnapshot(isLoading = false, isPlaying = true, durationMs = 60_000L),
                    displayedPositionMs = { 0L },
                    metrics = PlayerLayoutMetrics.fromWidth(840.dp),
                    resizeMode = PlayerResizeMode.Fit,
                    isLocked = false,
                    onLockToggle = {},
                    onBack = {},
                    onTogglePlayback = {},
                    onSeekBack = {},
                    onSeekForward = {},
                    onResizeModeClick = {},
                    onSpeedClick = {},
                    onSubtitleClick = {},
                    onAudioClick = {},
                    onScrubChange = {},
                    onScrubFinished = {},
                    horizontalSafePadding = 0.dp,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        compose.waitForIdle()
    }

    private fun publishHinge(state: State) {
        val feature = FoldingFeature(compose.activity, size = 20, state = state, orientation = Orientation.VERTICAL)
        publisher.overrideWindowLayoutInfo(TestWindowLayoutInfo(listOf(feature)))
        compose.waitForIdle()
    }

    private fun pauseBounds(): DpRect = compose.onNodeWithContentDescription("Pause").getUnclippedBoundsInRoot()
}
