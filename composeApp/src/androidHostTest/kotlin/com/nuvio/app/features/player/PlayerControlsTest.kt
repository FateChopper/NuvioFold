package com.nuvio.app.features.player

import android.app.Application
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioTheme
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/** The classic player controls in the cover screen's landscape player window (800 × 360 dp). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w800dp-h360dp-land-mdpi")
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
    fun `the sleep timer sits with lock and back`() {
        showControls(sleepTimerLabel = "30 m")

        val sleep = compose.onNodeWithText("30 m").getUnclippedBoundsInRoot()
        val lock = compose.onNodeWithContentDescription(LOCK).getUnclippedBoundsInRoot()
        assertTrue(sleep.right <= lock.left, "the timer ends at ${sleep.right}, the lock starts at ${lock.left}")
        assertTrue(lock.left - sleep.right < 48.dp, "the timer is ${lock.left - sleep.right} away from the lock")
        assertTrue(abs((sleep.top + sleep.bottom - lock.top - lock.bottom).value) <= 2f, "on one row: $sleep, $lock")
    }

    private fun showControls(sleepTimerLabel: String? = null) {
        compose.setContent {
            NuvioTheme(darkTheme = true) {
                var positionMs by remember { mutableLongStateOf(10 * 60_000L) }
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    PlayerControlsShell(
                        title = "The Tabletop Society",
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
                        onSubtitleClick = {},
                        onAudioClick = {},
                        onScrubChange = { positionMs = it },
                        onScrubFinished = { positionMs = it },
                        horizontalSafePadding = 0.dp,
                        sleepTimerLabel = sleepTimerLabel,
                        onSleepTimerClick = {},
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
        const val PAUSE = "Pause"
        const val TIMELINE = "Playback position"
        const val LOCK = "Lock player controls"
    }
}
