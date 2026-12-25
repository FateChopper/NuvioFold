package com.nuvio.app.features.player

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.test.TestScope
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A 480 × 270 dp player surface (1x density, so px = dp), one minute into a ten-minute title. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w640dp-h360dp-land")
class PlayerGestureTogglesTest {
    @get:Rule
    val compose = createComposeRule()

    private val seeks = mutableListOf<Long>()
    private val brightness = BrightnessRecorder()
    private val runtime = PlayerScreenRuntime(testPlayerScreenArgs()).apply {
        // Never advanced: keeps feedback timeouts and post-seek progress syncs from running.
        scope = TestScope()
        playerController = RecordingController(seeks)
        playbackSnapshot = PlayerPlaybackSnapshot(isLoading = false, isPlaying = true, positionMs = 60_000L, durationMs = 596_000L)
    }

    @AfterTest
    fun resetSettings() = PlayerSettingsRepository.clearLocalState()

    @Test
    fun `with brightness off a vertical drag on the start side changes nothing`() {
        showSurface(PlayerGestureToggles(brightness = false))
        dragUpOnStartSide()
        assertTrue(brightness.changes.isEmpty(), "Brightness changed to ${brightness.changes}")
    }

    @Test
    fun `with brightness on the same drag changes it`() {
        showSurface(PlayerGestureToggles())
        dragUpOnStartSide()
        assertTrue(brightness.changes.isNotEmpty())
    }

    @Test
    fun `with double-tap seek off a double tap only toggles the controls`() {
        showSurface(PlayerGestureToggles(doubleTapSeek = false))
        doubleTapEndSide()
        compose.runOnIdle {
            assertEquals(emptyList(), seeks)
            assertTrue(runtime.controlsVisible)
        }
    }

    @Test
    fun `with a 30 s step a double tap on the end side seeks 30 s ahead`() {
        showSurface(PlayerGestureToggles(), precisionSeekStepSeconds = 30)
        doubleTapEndSide()
        compose.runOnIdle { assertEquals(listOf(90_000L), seeks) }
    }

    @Test
    fun `the toggles and the step survive a reload`() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("nuvio_player_settings", Context.MODE_PRIVATE).edit().clear().commit()
        PlayerSettingsStorage.initialize(context)
        PlayerSettingsRepository.clearLocalState()
        val toggles = PlayerGestureToggles(brightness = false, doubleTapSeek = false)

        PlayerSettingsRepository.setGestureToggles(toggles)
        PlayerSettingsRepository.setPrecisionSeekStepSeconds(15)
        PlayerSettingsRepository.clearLocalState()
        PlayerSettingsRepository.ensureLoaded()

        val reloaded = PlayerSettingsRepository.uiState.value
        assertEquals(toggles, reloaded.gestureToggles)
        assertEquals(15, reloaded.precisionSeekStepSeconds)
    }

    @Test
    fun `with the master switch off a long press still holds to speed`() {
        showSurface(PlayerGestureToggles(), touchGesturesEnabled = false)
        compose.onNodeWithTag(SURFACE).performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(1_000L)

        compose.runOnIdle { assertTrue(runtime.isHoldToSpeedGestureActive) }
    }

    @Test
    fun `toggles stored with a hold-to-speed key still load`() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("nuvio_player_settings", Context.MODE_PRIVATE).edit().clear().commit()
        PlayerSettingsStorage.initialize(context)
        PlayerSettingsStorage.saveGestureToggles(
            """{"horizontalSeek":true,"brightness":false,"volume":true,"doubleTapSeek":true,"holdToSpeed":false}""",
        )
        PlayerSettingsRepository.clearLocalState()
        PlayerSettingsRepository.ensureLoaded()

        assertEquals(PlayerGestureToggles(brightness = false), PlayerSettingsRepository.uiState.value.gestureToggles)
    }

    private fun showSurface(
        toggles: PlayerGestureToggles,
        precisionSeekStepSeconds: Int = DefaultPrecisionSeekStepSeconds,
        touchGesturesEnabled: Boolean = true,
    ) {
        runtime.playerSettingsUiState = PlayerSettingsUiState(
            touchGesturesEnabled = touchGesturesEnabled,
            gestureToggles = toggles,
            precisionSeekStepSeconds = precisionSeekStepSeconds,
        )
        runtime.layoutSize = IntSize(WIDTH, HEIGHT)
        compose.setContent {
            runtime.hapticFeedback = LocalHapticFeedback.current
            val callbacks = runtime.rememberSurfaceGestureCallbacks()
            Box(
                Modifier.size(WIDTH.dp, HEIGHT.dp)
                    .testTag(SURFACE)
                    .playerSurfaceTapGestures(
                        layoutSize = runtime.layoutSize,
                        playbackGesturesEnabled = true,
                        playerControlsLockedState = callbacks.playerControlsLocked,
                        onSurfaceTap = callbacks.onSurfaceTap,
                        onSurfaceDoubleTap = callbacks.onSurfaceDoubleTap,
                        activateHoldToSpeedState = callbacks.activateHoldToSpeed,
                        deactivateHoldToSpeedState = callbacks.deactivateHoldToSpeed,
                        revealLockedOverlayState = callbacks.revealLockedOverlay,
                    )
                    .playerSurfaceDragGestures(
                        gestureController = brightness,
                        layoutSize = runtime.layoutSize,
                        playbackGesturesEnabled = true,
                        sideGestureSystemEdgeExclusionPx = 0f,
                        playerControlsLockedState = callbacks.playerControlsLocked,
                        gesturesState = callbacks.gestures,
                        isHoldToSpeedGestureActiveState = callbacks.isHoldToSpeedGestureActive,
                        currentPositionMsState = callbacks.currentPositionMs,
                        currentDurationMsState = callbacks.currentDurationMs,
                        deactivateHoldToSpeedState = callbacks.deactivateHoldToSpeed,
                        showHorizontalSeekPreviewState = callbacks.showHorizontalSeekPreview,
                        showBrightnessFeedbackState = callbacks.showBrightnessFeedback,
                        showVolumeFeedbackState = callbacks.showVolumeFeedback,
                        clearLiveGestureFeedbackState = callbacks.clearLiveGestureFeedback,
                        revealLockedOverlayState = callbacks.revealLockedOverlay,
                        commitHorizontalSeekState = callbacks.commitHorizontalSeek,
                    ),
            )
        }
    }

    private fun dragUpOnStartSide() = compose.onNodeWithTag(SURFACE).performTouchInput {
        val start = Offset(width * 0.2f, height * 0.7f)
        down(start)
        repeat(10) { moveBy(Offset(0f, -height * 0.05f)) }
        up()
    }

    private fun doubleTapEndSide() = compose.onNodeWithTag(SURFACE).performTouchInput {
        doubleClick(Offset(width * 0.8f, height / 2f))
    }

    private class BrightnessRecorder : PlayerGestureController {
        val changes = mutableListOf<Float>()
        override fun currentBrightness() = 0.5f
        override fun setBrightness(level: Float): Float = level.also { changes += it }
        override fun currentVolume(): PlayerAudioLevel? = null
        override fun setVolume(level: Float): PlayerAudioLevel? = null
    }

    private companion object {
        const val SURFACE = "surface"
        const val WIDTH = 480
        const val HEIGHT = 270
    }
}
