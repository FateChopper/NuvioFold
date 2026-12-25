package com.nuvio.app.foldable

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.player.PlayerMediaInfo
import com.nuvio.app.features.player.StreamInfoOverlay
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FrameRateReadoutTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun aFrameIsLateOnlyPastItsDeadline() {
        val counter = LateFrameCounter()
        counter.frame(durationNs = 8_000_000, deadlineNs = 8_333_333)
        counter.frame(durationNs = 8_333_333, deadlineNs = 8_333_333)
        counter.frame(durationNs = 12_000_000, deadlineNs = 8_333_333)
        assertEquals(3, counter.frames)
        assertEquals(1, counter.late)
    }

    /** The overlay's tap-to-close merges its text into one node, so the texts are found in the unmerged tree. */
    @Test
    fun theReadoutIsHiddenUntilALongPressAndATapStillCloses() {
        var dismissed = false
        compose.setContent {
            NuvioTheme {
                StreamInfoOverlay(
                    visible = true,
                    addonName = "Addon",
                    addonLogo = null,
                    streamName = "Stream",
                    streamDescription = null,
                    playbackEngine = null,
                    serverPlayback = null,
                    mediaInfo = PlayerMediaInfo(),
                    audioTrack = null,
                    subtitleTrack = null,
                    addonSubtitle = null,
                    onDismiss = { dismissed = true },
                )
            }
        }
        compose.onNodeWithText("DISPLAY", useUnmergedTree = true).assertDoesNotExist()

        compose.onNodeWithText("Addon", useUnmergedTree = true).performTouchInput { longClick() }
        compose.onNodeWithText("DISPLAY", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("60 Hz", useUnmergedTree = true).assertIsDisplayed()

        compose.onNodeWithText("Addon", useUnmergedTree = true).performTouchInput { longClick() }
        compose.onNodeWithText("DISPLAY", useUnmergedTree = true).assertDoesNotExist()

        compose.onNodeWithText("Addon", useUnmergedTree = true).performClick()
        assertTrue(dismissed)
    }
}
