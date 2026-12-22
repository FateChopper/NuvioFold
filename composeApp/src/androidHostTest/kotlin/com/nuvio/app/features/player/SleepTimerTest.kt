package com.nuvio.app.features.player

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.Fold
import com.nuvio.app.core.ui.LocalFold
import com.nuvio.app.core.ui.NuvioTheme
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SleepTimerTest {
    @get:Rule
    val compose = createComposeRule()

    private var nowMs = 0L
    private var pauses = 0
    private val timer = SleepTimer { nowMs }
    private val volume = FakeVolume()
    private val gain = FakeGainController()

    @Test
    fun `remaining time counts down from the start, or to the end of the episode`() {
        assertEquals(60_000L, sleepTimerRemainingMs(SleepTimerChoice.Minutes(15), 0L, 14 * Minute, 0L, 0L))
        assertEquals(300_000L, sleepTimerRemainingMs(SleepTimerChoice.EndOfEpisode, 0L, 0L, 40 * Minute, 45 * Minute))
        assertNull(sleepTimerRemainingMs(SleepTimerChoice.Off, 0L, 5 * Minute, 0L, 45 * Minute))
    }

    @Test
    fun `the fade starts 10 seconds before the end`() {
        assertEquals(0.5f, sleepTimerFadeFactor(5_000L))
        assertEquals(1f, sleepTimerFadeFactor(20_000L))
        assertEquals(0f, sleepTimerFadeFactor(0L))
        assertEquals(1f, sleepTimerFadeFactor(null))
    }

    @Test
    fun `after 15 minutes playback pauses once and the button shows the icon again`() {
        showPlayer()
        select(SleepTimerChoice.Minutes(15))
        compose.onNodeWithText("15 m").assertExists()

        advanceTo(15 * Minute - 20_000L)
        repeat(21) { advanceBy(1_000L) }

        assertEquals(1, pauses)
        compose.onNodeWithText("Paused by sleep timer").assertExists()
        compose.onNodeWithContentDescription("Sleep timer").assertExists()
        assertEquals(SleepTimerChoice.Off, timer.choice)
        assertEquals(volume.initial, volume.level, "the volume is back once playback is paused")
    }

    @Test
    fun `a touch during the fade adds five minutes and restores the volume`() {
        showPlayer()
        select(SleepTimerChoice.Minutes(15))
        advanceTo(15 * Minute - 5_000L)
        assertTrue(volume.level < volume.initial, "the volume fades")

        compose.onRoot().performTouchInput { click(center) }
        advanceBy(1_000L)

        assertEquals(volume.initial, volume.level)
        assertTrue(timer.remainingMs!! > 4 * Minute, "remaining ${timer.remainingMs}")
        compose.onAllNodesWithText("Paused by sleep timer").assertCountEquals(0)
        assertEquals(0, pauses)
    }

    @Test
    fun `the moon stays beside the countdown`() {
        showPlayer()
        select(SleepTimerChoice.Minutes(15))

        compose.onNodeWithText("15 m").assertExists()
        compose.onNodeWithContentDescription("Sleep timer").assertExists()
    }

    @Test
    fun `in tabletop only the video pane dims and takes the touch that extends the timer`() {
        showPlayer(fold = Fold(top = 300.dp, bottom = 320.dp))
        select(SleepTimerChoice.Minutes(15))
        advanceTo(15 * Minute - 5_000L)

        compose.onRoot().performTouchInput { click(bottomCenter - Offset(0f, 10f)) }
        advanceBy(1_000L)
        assertTrue(timer.remainingMs!! < 5_000L, "a touch on the controls pane leaves the timer at ${timer.remainingMs}")

        compose.onRoot().performTouchInput { click(Offset(centerX, 10f)) }
        advanceBy(1_000L)
        assertTrue(timer.remainingMs!! > 4 * Minute, "a touch on the video adds five minutes: ${timer.remainingMs}")
    }

    @Test
    fun `the last minute counts down in seconds`() {
        showPlayer()
        select(SleepTimerChoice.Minutes(15))
        advanceTo(15 * Minute - 61_000L)
        compose.onNodeWithText("2 m").assertExists()

        advanceTo(15 * Minute - 5_000L)
        compose.onNodeWithText("0:05").assertExists()
    }

    @Test
    fun `a fade that cannot read the volume never sets it, and the last seconds still count down`() {
        volume.readable = false
        showPlayer()
        select(SleepTimerChoice.Minutes(15))
        advanceTo(15 * Minute - 5_000L)
        compose.onNodeWithText("0:05").assertExists()

        compose.onRoot().performTouchInput { click(center) }
        advanceBy(1_000L)

        assertEquals(0, volume.writes, "no level was read, so none is restored")
    }

    @Test
    fun `a player with an output gain fades it and leaves the system volume alone`() {
        showPlayer(controller = gain)
        select(SleepTimerChoice.Minutes(15))
        advanceTo(15 * Minute - 5_000L)
        assertEquals(0.5f, gain.gains.last())

        compose.onRoot().performTouchInput { click(center) }
        advanceBy(1_000L)

        assertEquals(1f, gain.gains.last(), "a touch restores the gain")
        assertEquals(0, volume.writes, "the system volume is never set")
    }

    @Test
    fun `leaving the player during the fade restores the output gain`() {
        var shown by mutableStateOf(true)
        showPlayer(controller = gain, shown = { shown })
        select(SleepTimerChoice.Minutes(15))
        advanceTo(15 * Minute - 5_000L)
        assertEquals(0.5f, gain.gains.last())

        compose.runOnIdle { shown = false }
        tick()

        assertEquals(1f, gain.gains.last())
        assertEquals(0, volume.writes)
    }

    @Test
    fun `a timer turned off or left before its fade touches neither the gain nor the volume`() {
        var shown by mutableStateOf(true)
        showPlayer(controller = gain, shown = { shown })
        select(SleepTimerChoice.Minutes(15))
        advanceTo(5 * Minute)
        select(SleepTimerChoice.Off)
        compose.runOnIdle { shown = false }
        tick()

        assertEquals(emptyList<Float>(), gain.gains)
        assertEquals(0, volume.writes)
    }

    @Test
    fun `end of episode pauses once the next episode would start playing`() {
        var autoPlayStarting = false
        showPlayer(durationMs = 45 * Minute, autoPlayStarting = { autoPlayStarting })
        select(SleepTimerChoice.EndOfEpisode)
        compose.onNodeWithText("Ep end").assertExists()

        autoPlayStarting = true
        advanceBy(1_000L)

        assertEquals(1, pauses)
    }

    @Test
    fun `end of episode holds auto-play of a downloaded next episode and pauses at the end`() {
        // Mirrors the runtime: at the threshold a downloaded next episode switches at once unless the card is dismissed.
        var dismissed by mutableStateOf(false)
        var atThreshold by mutableStateOf(false)
        var position by mutableStateOf(40 * Minute)
        var switched = false
        var pausedBeforeSwitch = false
        compose.mainClock.autoAdvance = false
        compose.setContent {
            HoldAutoPlayForEndOfEpisode(timer = timer, held = dismissed) { dismissed = true }
            LaunchedEffect(atThreshold, dismissed) {
                if (atThreshold && !dismissed) switched = true
            }
            SleepTimerHost(
                timer = timer,
                positionMs = { position },
                durationMs = { 45 * Minute },
                autoPlayStarting = { false },
                volume = volume,
                pause = {
                    pauses++
                    pausedBeforeSwitch = !switched
                },
            )
        }
        tick()
        select(SleepTimerChoice.EndOfEpisode)
        assertTrue(dismissed, "auto-play is held once End of episode is selected")

        compose.runOnIdle {
            atThreshold = true
            dismissed = false // the player resets this, e.g. when the network changes
            Snapshot.sendApplyNotifications()
        }
        tick()
        assertFalse(switched, "the next episode never starts")
        assertTrue(dismissed)

        compose.runOnIdle { position = 45 * Minute - 500L }
        advanceBy(1_000L)
        assertEquals(1, pauses)
        assertTrue(pausedBeforeSwitch)
        assertFalse(switched)
    }

    private fun showPlayer(
        durationMs: Long = 0L,
        autoPlayStarting: () -> Boolean = { false },
        controller: PlayerEngineController? = null,
        shown: () -> Boolean = { true },
        fold: Fold? = null,
    ) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            NuvioTheme(darkTheme = true) {
                CompositionLocalProvider(LocalFold provides fold) {
                    Box(Modifier.fillMaxSize()) {
                        SleepTimerButton(label = sleepTimerLabel(timer), onClick = {}, size = 48.dp, iconSize = 24.dp)
                        if (shown()) {
                            SleepTimerHost(
                                timer = timer,
                                positionMs = { 10 * Minute },
                                durationMs = { durationMs },
                                autoPlayStarting = autoPlayStarting,
                                volume = volume,
                                pause = { pauses++ },
                                controller = controller,
                            )
                        }
                    }
                }
            }
        }
        tick()
    }

    private fun select(choice: SleepTimerChoice) {
        compose.runOnIdle {
            timer.select(choice)
            Snapshot.sendApplyNotifications()
        }
        tick()
    }

    /** Moves the timer's clock and the compose clock together. */
    private fun advanceBy(ms: Long) {
        nowMs += ms
        runFrames(ms)
    }

    /** Sets the timer's clock, then lets the next tick read it. */
    private fun advanceTo(ms: Long) {
        nowMs = ms
        tick()
    }

    private fun tick() = runFrames(1_000L)

    private fun runFrames(ms: Long) {
        compose.mainClock.advanceTimeBy(ms)
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    private class FakeVolume : PlayerGestureController {
        val initial = 0.6f
        var level = initial
        var writes = 0
        var readable = true

        override fun currentBrightness(): Float? = null
        override fun setBrightness(level: Float): Float? = null
        override fun currentVolume() = PlayerAudioLevel(fraction = level, isMuted = false).takeIf { readable }
        override fun setVolume(level: Float): PlayerAudioLevel {
            writes++
            this.level = level
            return PlayerAudioLevel(fraction = level, isMuted = false)
        }
    }

    /** An engine that scales its own output: records every gain it is given. */
    private class FakeGainController : PlayerEngineController {
        val gains = mutableListOf<Float>()
        override val supportsOutputGain = true
        override fun setOutputGain(gain: Float) {
            gains += gain
        }

        override fun play() = Unit
        override fun pause() = Unit
        override fun seekTo(positionMs: Long) = Unit
        override fun seekBy(offsetMs: Long) = Unit
        override fun retry() = Unit
        override fun setPlaybackSpeed(speed: Float) = Unit
        override fun getAudioTracks() = emptyList<AudioTrack>()
        override fun getSubtitleTracks() = emptyList<SubtitleTrack>()
        override fun applyAudioLanguagePreferences(languages: List<String>) = Unit
        override fun selectAudioTrack(index: Int) = Unit
        override fun selectSubtitleTrack(index: Int) = Unit
        override fun setSubtitleUri(url: String) = Unit
        override fun clearExternalSubtitle() = Unit
        override fun clearExternalSubtitleAndSelect(trackIndex: Int) = Unit
    }

    private companion object {
        const val Minute = 60_000L
    }
}
