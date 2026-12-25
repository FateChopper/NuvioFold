package com.nuvio.app.foldable

import android.view.Surface
import androidx.media3.common.C
import androidx.media3.exoplayer.ExoPlayer
import com.nuvio.app.features.player.buildWithAssSupportCompat
import com.nuvio.app.features.player.releaseWithAssSupportCompat
import io.mockk.mockk
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VideoFrameRateTest {
    private data class Call(val surface: Surface, val fps: Float, val compatibility: Int, val strategy: Int)

    private val calls = mutableListOf<Call>()
    private val vote = VideoFrameRateVote { surface, fps, compatibility, strategy -> calls += Call(surface, fps, compatibility, strategy) }
    private val surface = mockk<Surface>()

    @Test
    fun theVideoRateIsVotedAsAFixedSourceThatSwitchesOnlyWhenSeamless() {
        vote.attach(surface)
        vote.videoFps(23.976f)
        assertEquals(
            listOf(Call(surface, 23.976f, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE, Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS)),
            calls,
        )
    }

    @Test
    fun stoppingClearsTheVoteOnce() {
        vote.attach(surface)
        vote.videoFps(24f)
        vote.videoFps(Float.NaN)
        vote.videoFps(0f)
        assertEquals(listOf(24f, 0f), calls.map { it.fps })
    }

    @Test
    fun aRateKnownBeforeTheSurfaceIsVotedWhenItArrives() {
        vote.videoFps(25f)
        assertEquals(emptyList(), calls)
        vote.attach(surface)
        vote.detach()
        vote.videoFps(50f)
        val next = mockk<Surface>()
        vote.attach(next)
        assertEquals(listOf(surface to 25f, next to 50f), calls.map { it.surface to it.fps })
    }

    @Test
    fun theSameRateIsNotVotedTwice() {
        vote.attach(surface)
        vote.videoFps(30f)
        vote.videoFps(30f)
        assertEquals(1, calls.size)
    }

    @Test
    @Config(sdk = [29])
    fun belowApi30NothingIsVoted() {
        vote.attach(surface)
        vote.videoFps(24f)
        assertEquals(emptyList(), calls)
    }

    @Test
    fun exoPlayerKeepsMedia3sOnlyIfSeamlessStrategy() {
        val context = RuntimeEnvironment.getApplication()
        val standard = ExoPlayer.Builder(context).build()
        val withAss = ExoPlayer.Builder(context).buildWithAssSupportCompat(context = context)
        try {
            assertEquals(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS, standard.videoChangeFrameRateStrategy)
            assertEquals(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS, withAss.videoChangeFrameRateStrategy)
        } finally {
            standard.release()
            withAss.releaseWithAssSupportCompat()
        }
    }
}
