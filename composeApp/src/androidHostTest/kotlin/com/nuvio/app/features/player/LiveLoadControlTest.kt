package com.nuvio.app.features.player

import android.app.Application
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import org.junit.After
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

/** How much must arrive before the picture starts, which on a live channel is how long the user waits. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LiveLoadControlTest {
    private val context: Application = RuntimeEnvironment.getApplication()

    @After
    fun reset() {
        NuvioExoPlayerPerformanceHelper.enabled = false
    }

    @Test
    fun aChannelStartsAfterHalfASecondWhateverTheBufferSettings() {
        val custom = PlaybackBufferSettings(enabled = true, bufferForPlaybackMs = 10_000, bufferForPlaybackAfterRebufferMs = 20_000)
        for (native in listOf(false, true)) for (settings in listOf(PlaybackBufferSettings(), custom)) {
            NuvioExoPlayerPerformanceHelper.enabled = native
            assertEquals(500, neededMs(settings, live = true), "native=$native $settings")
            assertEquals(2_000, neededMs(settings, live = true, rebuffering = true), "native=$native $settings")
        }
        assertEquals(10_000, neededMs(custom, live = false))
    }

    private fun neededMs(settings: PlaybackBufferSettings, live: Boolean, rebuffering: Boolean = false): Int {
        val control = NuvioExoPlayerPerformanceHelper.buildLoadControl(context, settings, live = live)
        control.onPrepared(PlayerId.UNSET)
        return (0..60_000 step 100).first { bufferedMs ->
            control.shouldStartPlayback(
                LoadControl.Parameters(
                    PlayerId.UNSET, Timeline.EMPTY, MediaPeriodId(Any()), 0L, bufferedMs * 1_000L, 1f, true, rebuffering, C.TIME_UNSET, C.TIME_UNSET,
                ),
            )
        }
    }
}
