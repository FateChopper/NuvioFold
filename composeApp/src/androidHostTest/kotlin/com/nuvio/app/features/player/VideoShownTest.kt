package com.nuvio.app.features.player

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The picture stays until the first frame of the video is there, or it is clear that there will be none. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class VideoShownTest {
    @get:Rule
    val compose = createComposeRule()

    private var shown = false

    private fun start(): PlayerScreenRuntime {
        PlayerSettingsStorage.initialize(org.robolectric.RuntimeEnvironment.getApplication())
        val runtime = PlayerScreenRuntime(playerScreenArgs())
        compose.mainClock.autoAdvance = false
        compose.setContent { shown = runtime.rememberVideoShown() }
        return runtime
    }

    private fun PlayerScreenRuntime.report(loading: Boolean, width: Int) {
        compose.runOnUiThread {
            playbackSnapshot = PlayerPlaybackSnapshot(isLoading = loading, videoWidth = width)
            if (!loading) initialLoadCompleted = true
        }
        compose.waitForIdle()
        repeat(4) { compose.mainClock.advanceTimeByFrame() }
    }

    @Test
    fun `it stays while the source buffers and goes with the first frame`() {
        val runtime = start()
        runtime.report(loading = true, width = 1920)
        compose.mainClock.advanceTimeBy(5_000)
        assertFalse(shown, "The size is known before there is a frame")
        runtime.report(loading = false, width = 1920)
        assertTrue(shown)
        runtime.report(loading = true, width = 0)
        assertTrue(shown, "The picture came back over the video")
    }

    @Test
    fun `a ready source without a size is only taken for sound after a moment`() {
        val runtime = start()
        runtime.report(loading = false, width = 0)
        assertFalse(shown)
        compose.mainClock.advanceTimeBy(1_200)
        compose.waitForIdle()
        assertTrue(shown)
    }
}
