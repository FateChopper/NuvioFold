package com.nuvio.app.features.player

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.settings.NightModeScheduleDialog
import com.nuvio.app.features.settings.NightScheduleDialog
import com.nuvio.app.features.player.FoldRewindSubtitlesTest.Companion.runtimeArgs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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

/** N8: night mode turned on by the clock, and a choice in the player that holds for the session. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NightModeScheduleTest {
    @get:Rule
    val compose = createComposeRule()

    @BeforeTest
    fun initialize() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("nuvio_player_settings", Context.MODE_PRIVATE).edit().clear().commit()
        PlayerSettingsStorage.initialize(context)
        PlayerSettingsRepository.clearLocalState()
    }

    @AfterTest
    fun clearState() = PlayerSettingsRepository.clearLocalState()

    @Test
    fun `an overnight window covers 22 00 to 06 59 and nothing when it is off or empty`() {
        val night = NightModeSchedule(enabled = true, startMinute = 22 * 60, endMinute = 7 * 60)
        assertFalse(night.covers(21 * 60 + 59))
        assertTrue(night.covers(22 * 60))
        assertTrue(night.covers(0))
        assertTrue(night.covers(6 * 60 + 59))
        assertFalse(night.covers(7 * 60))
        assertFalse(night.covers(12 * 60))

        val afternoon = NightModeSchedule(enabled = true, startMinute = 13 * 60, endMinute = 15 * 60)
        assertTrue(afternoon.covers(14 * 60))
        assertFalse(afternoon.covers(15 * 60))
        assertFalse(afternoon.covers(23 * 60))

        assertFalse(night.copy(enabled = false).covers(23 * 60), "off by default and when switched off")
        assertFalse(night.copy(endMinute = 22 * 60).covers(22 * 60), "a window that starts where it ends")
        assertFalse(NightModeSchedule().enabled)
    }

    @Test
    fun `a start equal to the end is refused with a message, not saved as a window that never runs`() {
        var schedule by mutableStateOf(NightModeSchedule(enabled = true, startMinute = 22 * 60, endMinute = 7 * 60))
        val changes = mutableListOf<NightModeSchedule>()
        var dialog by mutableStateOf<NightScheduleDialog?>(NightScheduleDialog.START)
        compose.setContent {
            NuvioTheme(darkTheme = true) {
                dialog?.let {
                    NightModeScheduleDialog(
                        dialog = it,
                        schedule = schedule,
                        onChange = { changed -> changes += changed; schedule = changed },
                        onDismiss = { dialog = null },
                    )
                }
            }
        }
        val message = "The schedule cannot start and end at the same time, or it would never run. Pick another time."
        compose.onAllNodesWithText(message).assertCountEquals(0)

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("07:00"))
        compose.onNodeWithText("Same as the end time").assertExists()
        compose.onNodeWithText("07:00").performClick()
        compose.waitForIdle()
        assertTrue(changes.isEmpty(), "nothing is saved")
        assertEquals(NightScheduleDialog.START, dialog, "the dialog stays open")
        compose.onNodeWithText(message).assertExists()

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("21:00"))
        compose.onNodeWithText("21:00").performClick()
        compose.waitForIdle()
        assertEquals(listOf(schedule), changes)
        assertEquals(21 * 60, schedule.startMinute)
        assertEquals(null, dialog)

        // The same for the end: it cannot be set to the start.
        dialog = NightScheduleDialog.END
        compose.waitForIdle()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("21:00"))
        compose.onNodeWithText("Same as the start time").assertExists()
        compose.onNodeWithText("21:00").performClick()
        compose.waitForIdle()
        assertEquals(1, changes.size)
        compose.onNodeWithText(message).assertExists()

        assertEquals(null, schedule.withStart(schedule.endMinute))
        assertEquals(null, schedule.withEnd(schedule.startMinute))
        assertEquals(6 * 60, schedule.withEnd(6 * 60)?.endMinute)
    }

    @Test
    fun `the schedule lifts only an Off night mode, and a session choice beats it`() {
        val night = NightModeSchedule(enabled = true, level = NightMode.STRONG)
        val late = 23 * 60
        val noon = 12 * 60
        assertEquals(NightMode.STRONG, effectiveNightMode(NightMode.OFF, night, late, sessionOverride = null))
        assertEquals(NightMode.OFF, effectiveNightMode(NightMode.OFF, night, noon, sessionOverride = null))
        assertEquals(NightMode.LIGHT, effectiveNightMode(NightMode.LIGHT, night, late, sessionOverride = null))
        assertEquals(NightMode.OFF, effectiveNightMode(NightMode.OFF, night, late, sessionOverride = NightMode.OFF))
        assertEquals(NightMode.MEDIUM, effectiveNightMode(NightMode.OFF, night, noon, sessionOverride = NightMode.MEDIUM))
    }

    @Test
    fun `the schedule is saved per device and survives a reload, and a bad value falls back to off`() {
        PlayerSettingsRepository.ensureLoaded()
        assertEquals(NightModeSchedule(), PlayerSettingsRepository.uiState.value.nightModeSchedule)
        val schedule = NightModeSchedule(enabled = true, startMinute = 21 * 60 + 30, endMinute = 6 * 60, level = NightMode.LIGHT)
        PlayerSettingsRepository.setNightModeSchedule(schedule)
        PlayerSettingsRepository.onProfileChanged()
        assertEquals(schedule, PlayerSettingsRepository.uiState.value.nightModeSchedule)

        assertEquals(schedule, NightModeSchedule.decode(schedule.encode()))
        listOf(null, "", "1;x;420;medium", "1;1320;2000;medium", "1;1320").forEach {
            assertEquals(NightModeSchedule(), NightModeSchedule.decode(it), "'$it' decodes to the default")
        }
        assertEquals(NightMode.MEDIUM, NightModeSchedule.decode("1;1320;420;off").level, "the window never runs at Off")
        assertEquals("07:05", formatMinuteOfDay(7 * 60 + 5))
    }

    @Test
    fun `inside the window the player runs the scheduled level until a choice in the player overrides it`() {
        val clock = FakeClock(hour = 22, minute = 30)
        val schedule = NightModeSchedule(enabled = true, startMinute = 22 * 60, endMinute = 7 * 60, level = NightMode.MEDIUM)
        PlayerSettingsRepository.setNightModeSchedule(schedule)
        val controller = NightController()
        val runtime = PlayerScreenRuntime(runtimeArgs(), nightModeClock = clock).apply {
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            playerController = controller
            playerSettingsUiState = PlayerSettingsRepository.uiState.value
        }
        // The clock is driven by hand: the schedule's minute ticker is an endless delay loop.
        compose.mainClock.autoAdvance = false
        compose.setContent { runtime.BindNightModeEffects() }
        settle()
        assertEquals(NightMode.MEDIUM, controller.modes.last(), "the window turns night mode on")
        assertEquals(NightMode.MEDIUM, runtime.activeNightMode, "the audio panel shows the running level")

        compose.runOnIdle { runtime.setNightMode(NightMode.OFF) }
        settle()
        assertEquals(NightMode.OFF, controller.modes.last())
        assertEquals(NightMode.OFF, runtime.activeNightMode, "the player's choice holds inside the window")
        assertEquals(NightMode.OFF, PlayerSettingsRepository.uiState.value.nightMode)
        assertEquals(NightMode.OFF, PlayerSettingsStorage.loadNightMode()?.let(NightMode::fromSettingValue) ?: NightMode.OFF)

        compose.runOnIdle { runtime.setNightMode(NightMode.STRONG) }
        settle()
        assertEquals(NightMode.OFF, PlayerSettingsRepository.uiState.value.nightMode, "with a schedule, a player choice is not saved")
        assertEquals(NightMode.STRONG, runtime.activeNightMode)
    }

    @Test
    fun `the minute ticker turns night mode on and off at the window's edges and runs through midnight`() {
        val clock = FakeClock(hour = 21, minute = 59, second = 30)
        PlayerSettingsRepository.setNightModeSchedule(
            NightModeSchedule(enabled = true, startMinute = 22 * 60, endMinute = 7 * 60, level = NightMode.STRONG),
        )
        val (runtime, controller) = tickingRuntime(clock)
        assertEquals(NightMode.OFF, runtime.activeNightMode, "21:59 is before the window")

        tick(clock, 30_000) // 22:00
        assertEquals(22 * 60, runtime.nightModeMinute)
        assertEquals(NightMode.STRONG, controller.modes.last(), "the window opens mid-film at 22:00")

        clock.set(hour = 23, minute = 59, second = 30)
        tick(clock, 30_000) // 00:00
        assertEquals(0, runtime.nightModeMinute)
        assertEquals(NightMode.STRONG, runtime.activeNightMode, "an overnight window runs through midnight")
        assertTrue(NightMode.OFF !in controller.modes.drop(1), "no blip to Off at midnight: ${controller.modes}")

        clock.set(hour = 6, minute = 59, second = 0)
        tick(clock, 60_000) // 07:00
        assertEquals(7 * 60, runtime.nightModeMinute)
        assertEquals(NightMode.OFF, controller.modes.last(), "the window closes at 07:00, back to Off")
        assertEquals(NightMode.OFF, runtime.activeNightMode)
    }

    @Test
    fun `a window that ends at midnight closes at 00 00, and one that starts at midnight opens then`() {
        val clock = FakeClock(hour = 23, minute = 59)
        PlayerSettingsRepository.setNightModeSchedule(NightModeSchedule(enabled = true, startMinute = 20 * 60, endMinute = 0))
        val (runtime, controller) = tickingRuntime(clock)
        assertEquals(NightMode.MEDIUM, runtime.activeNightMode)
        tick(clock, 60_000)
        assertEquals(NightMode.OFF, controller.modes.last(), "20:00-00:00 ends at midnight")

        PlayerSettingsRepository.setNightModeSchedule(NightModeSchedule(enabled = true, startMinute = 0, endMinute = 6 * 60))
        compose.runOnIdle { runtime.playerSettingsUiState = PlayerSettingsRepository.uiState.value }
        settle()
        assertEquals(NightMode.MEDIUM, runtime.activeNightMode, "00:00-06:00 is open at 00:00")
        clock.set(hour = 5, minute = 59)
        tick(clock, 60_000)
        assertEquals(NightMode.OFF, controller.modes.last(), "and closed at 06:00")
    }

    private fun tickingRuntime(clock: FakeClock): Pair<PlayerScreenRuntime, NightController> {
        val controller = NightController()
        val runtime = PlayerScreenRuntime(runtimeArgs(), nightModeClock = clock).apply {
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            playerController = controller
            playerSettingsUiState = PlayerSettingsRepository.uiState.value
        }
        compose.mainClock.autoAdvance = false
        compose.setContent { runtime.BindNightModeEffects() }
        settle()
        return runtime to controller
    }

    /**
     * Moves the wall clock on by [ms] to the next minute, and the composition's clock by just over a minute: the
     * ticker's pending delay (at most a minute) ends once, and it reads the new minute.
     */
    private fun tick(clock: FakeClock, ms: Long) {
        clock.nowMs += ms
        compose.mainClock.advanceTimeBy(60_100)
        compose.waitForIdle()
    }

    /** A wall clock set by hand, in local milliseconds since midnight. */
    private class FakeClock(hour: Int, minute: Int, second: Int = 0) : NightModeClock {
        var nowMs = 0L

        init {
            set(hour, minute, second)
        }

        fun set(hour: Int, minute: Int, second: Int = 0) {
            nowMs = ((hour * 60L + minute) * 60L + second) * 1_000L
        }

        override fun minuteOfDay(): Int = ((nowMs / 60_000L) % MinutesPerDay).toInt()

        override fun millisToNextMinute(): Long = 60_000L - (nowMs % 60_000L)
    }

    @Test
    fun `without a schedule a choice in the player is saved, as before`() {
        val controller = NightController()
        val runtime = PlayerScreenRuntime(runtimeArgs()).apply {
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            playerController = controller
        }
        runtime.setNightMode(NightMode.LIGHT)
        assertEquals(NightMode.LIGHT, PlayerSettingsRepository.uiState.value.nightMode)
        assertEquals(NightMode.LIGHT, controller.modes.last())
    }

    private fun settle() {
        compose.mainClock.advanceTimeBy(100)
        compose.waitForIdle()
    }

    private class NightController : PlayerEngineController {
        val modes = mutableListOf<NightMode>()
        override val playbackEngine: AndroidPlaybackEngine? = AndroidPlaybackEngine.ExoPlayer
        override fun getAudioTracks(): List<AudioTrack> = emptyList()
        override fun getSubtitleTracks(): List<SubtitleTrack> = emptyList()
        override fun applyAudioLanguagePreferences(languages: List<String>) = Unit
        override fun selectAudioTrack(index: Int) = Unit
        override fun selectSubtitleTrack(index: Int) = Unit
        override fun play() = Unit
        override fun pause() = Unit
        override fun seekTo(positionMs: Long) = Unit
        override fun seekBy(offsetMs: Long) = Unit
        override fun retry() = Unit
        override fun setPlaybackSpeed(speed: Float) = Unit
        override fun setSubtitleUri(url: String) = Unit
        override fun clearExternalSubtitle() = Unit
        override fun clearExternalSubtitleAndSelect(trackIndex: Int) = Unit
        override fun setNightMode(mode: NightMode) {
            modes += mode
        }
    }
}
