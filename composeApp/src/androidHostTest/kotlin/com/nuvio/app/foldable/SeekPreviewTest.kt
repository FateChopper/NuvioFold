package com.nuvio.app.foldable

import android.app.Application
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import com.nuvio.app.core.ui.Fold
import com.nuvio.app.core.ui.LocalFold
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.player.PlayerPlaybackSnapshot
import com.nuvio.app.features.player.PlayerTimeline
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SeekPreviewTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `buckets are a 200th of the duration, between 2 and 10 seconds`() {
        assertEquals(0L, seekPreviewBucketMs(0L, TWO_HOURS))
        assertEquals(60_000L, seekPreviewBucketMs(61_000L, TWO_HOURS))
        assertEquals(9_000L, seekPreviewBucketMs(10_000L, TEN_MINUTES))
        assertEquals(4_000L, seekPreviewBucketMs(5_000L, 0L))
    }

    @Test
    fun `only remote progressive files get previews`() {
        assertTrue(canPreviewFramesOf("https://cdn.example.test/movie.mkv?token=a"))
        assertFalse(canPreviewFramesOf("https://cdn.example.test/master.m3u8"))
        assertFalse(canPreviewFramesOf("https://cdn.example.test/live/MASTER.M3U8?token=a"))
        assertFalse(canPreviewFramesOf("https://cdn.example.test/manifest.mpd"))
        assertFalse(canPreviewFramesOf("magnet:?xt=urn:btih:abc"))
        assertFalse(canPreviewFramesOf("http://127.0.0.1:8090/stream/0"))
        assertFalse(canPreviewFramesOf("http://[::1]/stream"))
    }

    @Test
    fun `no frame is asked for until the user scrubs`() {
        val frames = CountingFrames()
        showTimeline(frames)

        compose.waitForIdle()
        assertEquals(0, frames.calls.size)
        compose.onNodeWithTag(SeekPreviewTag).assertDoesNotExist()
    }

    @Test
    fun `scrubbing shows the frame and asks once per bucket at a time`() {
        val frames = CountingFrames()
        showTimeline(frames)

        compose.onNodeWithContentDescription("Playback position").performTouchInput {
            down(centerLeft + Offset(4f, 0f))
            repeat(8) { moveBy(Offset(width / 20f, 0f)) }
        }
        compose.mainClock.advanceTimeBy(100)
        compose.waitForIdle()

        compose.onNodeWithTag(SeekPreviewTag).assertExists()
        assertTrue(frames.calls.isNotEmpty())
        assertTrue(frames.calls.all { it == seekPreviewBucketMs(it, TEN_MINUTES) }, "Not bucket starts: ${frames.calls}")
        assertEquals(1, frames.maxInFlightPerBucket)

        compose.onNodeWithContentDescription("Playback position").performTouchInput { up() }
        compose.waitForIdle()
        compose.onNodeWithTag(SeekPreviewTag).assertDoesNotExist()
    }

    @Test
    fun `without a provider scrubbing shows the time only`() {
        showTimeline(frames = null)

        compose.onNodeWithContentDescription("Playback position").performTouchInput {
            down(center)
            moveBy(Offset(width / 10f, 0f))
        }
        compose.waitForIdle()

        compose.onNodeWithText(":", substring = true).assertExists()
        compose.onNodeWithTag(SeekPreviewTag).assertDoesNotExist()
        compose.onNodeWithContentDescription("Playback position").performTouchInput { up() }
    }

    @Test
    fun `the bubble stays inside the track and below a tabletop hinge`() {
        val bubble = IntSize(200, 120)
        val window = IntSize(900, 840)
        val track = IntRect(left = 100, top = 440, right = 800, bottom = 488)

        val start = SeekPreviewBubblePosition(fraction = 0f, hingeBottomPx = null)
            .calculatePosition(track, window, LayoutDirection.Ltr, bubble)
        assertEquals(100, start.x)
        assertEquals(440 - 120, start.y)

        val end = SeekPreviewBubblePosition(fraction = 1f, hingeBottomPx = null)
            .calculatePosition(track, window, LayoutDirection.Ltr, bubble)
        assertEquals(800 - 200, end.x)

        val tabletop = SeekPreviewBubblePosition(fraction = 0.5f, hingeBottomPx = 430)
            .calculatePosition(track, window, LayoutDirection.Ltr, bubble)
        assertTrue(tabletop.y >= 430, "The bubble crosses the hinge: y = ${tabletop.y}")

        val roomAbove = SeekPreviewBubblePosition(fraction = 0.5f, hingeBottomPx = 430)
            .calculatePosition(track.translate(0, 200), window, LayoutDirection.Ltr, bubble)
        assertEquals(640 - 120, roomAbove.y)
    }

    @Test
    fun `in tabletop the frame is large in the top pane and the bubble keeps the time`() {
        showTimeline(CountingFrames(), fold = Fold(top = 400.dp, bottom = 420.dp))

        compose.onNodeWithContentDescription("Playback position").performTouchInput {
            down(center)
            moveBy(Offset(width / 10f, 0f))
        }
        compose.mainClock.advanceTimeBy(100)
        compose.waitForIdle()

        val frame = compose.onNodeWithTag(SeekPreviewTag).getBoundsInRoot()
        assertTrue(frame.width > SeekPreviewFrameWidth, "The tabletop frame is not large: ${frame.width}")
        compose.onNodeWithText(":", substring = true).assertExists()
        compose.onNodeWithContentDescription("Playback position").performTouchInput { up() }
    }

    /** Alpha's tabletop tile already shows the scrub time: our bubble drops it, the large top-pane frame stays. */
    @Test
    fun `in Alpha's tabletop controls the time shows once and the frame stays`() {
        showTimeline(CountingFrames(), fold = Fold(top = 400.dp, bottom = 420.dp), showScrubTime = false)

        compose.onNodeWithContentDescription("Playback position").performTouchInput {
            down(center)
            moveBy(Offset(width / 10f, 0f))
        }
        compose.mainClock.advanceTimeBy(100)
        compose.waitForIdle()

        compose.onNodeWithTag(SeekPreviewTag).assertExists()
        assertEquals(0, compose.onAllNodesWithText(":", substring = true).fetchSemanticsNodes().size, "no second scrub time")
        compose.onNodeWithContentDescription("Playback position").performTouchInput { up() }
    }

    @Test
    fun `in tabletop frames are decoded for the top pane, at most twice the bubble`() {
        val flat = seekPreviewFrameSize(fold = null, windowWidth = 900.dp)
        assertEquals(DpSize(SeekPreviewFrameWidth, SeekPreviewFrameHeight), flat)

        val tabletop = seekPreviewFrameSize(Fold(top = 400.dp, bottom = 420.dp), windowWidth = 900.dp)
        assertTrue(tabletop.width > SeekPreviewFrameWidth, "The tabletop request is ${tabletop.width} wide")
        assertEquals(DpSize(SeekPreviewFrameWidth * 2, SeekPreviewFrameHeight * 2), tabletop)

        // A short top pane (Flip tabletop): the 16:9 frame that fits above the hinge, never below the bubble.
        val flip = seekPreviewFrameSize(Fold(top = 160.dp, bottom = 180.dp), windowWidth = 412.dp)
        assertEquals(136f, flip.height.value, 0.01f)
        assertEquals(SeekPreviewFrameWidth, seekPreviewFrameSize(Fold(top = 20.dp, bottom = 40.dp), 412.dp).width)
    }

    @Test
    fun `the large frame is centred in the top pane, clear of the hinge`() {
        val frame = IntSize(640, 360)
        val window = IntSize(900, 840)
        val position = TopPaneFramePosition(hingeTopPx = 400)
            .calculatePosition(IntRect(0, 600, 900, 648), window, LayoutDirection.Ltr, frame)

        assertEquals(IntOffset(130, 20), position)
    }

    @Test
    fun `the retriever opens on the first frame and is released on close`() = runBlocking {
        var opened = 0
        var released = 0
        val frames = RetrieverSeekPreviewFrames(widthPx = 160, heightPx = 90) {
            opened += 1
            object : MediaMetadataRetriever() {
                override fun release() {
                    released += 1
                    super.release()
                }
            }
        }
        assertEquals(0, opened, "Nothing may connect before the user scrubs")

        frames.frameAt(30_000L)
        frames.frameAt(60_000L)
        assertEquals(1, opened)

        frames.close().join()
        assertEquals(1, released)
        assertNull(frames.frameAt(30_000L))
        assertEquals(1, opened, "A closed provider never reopens")
    }

    @Test
    fun `two positions in one bucket fetch one frame at the position received`() = runBlocking {
        val fetchedUs = mutableListOf<Long>()
        val frames = RetrieverSeekPreviewFrames(widthPx = 160, heightPx = 90) {
            object : MediaMetadataRetriever() {
                override fun getScaledFrameAtTime(timeUs: Long, option: Int, dstWidth: Int, dstHeight: Int): Bitmap {
                    fetchedUs += timeUs
                    return Bitmap.createBitmap(dstWidth, dstHeight, Bitmap.Config.ARGB_8888)
                }
            }
        }

        val first = frames.frameAt(seekPreviewBucketMs(61_000L, TWO_HOURS))
        val second = frames.frameAt(seekPreviewBucketMs(65_000L, TWO_HOURS))

        assertEquals(listOf(60_000_000L), fetchedUs)
        assertSame(first, second)
        frames.frameAt(61_000L)
        assertEquals(61_000_000L, fetchedUs.last(), "The provider must not re-bucket the position it is given")
    }

    @Test
    fun `a source that cannot be opened gives no frames and is not retried`() = runBlocking {
        var opened = 0
        val frames = RetrieverSeekPreviewFrames(widthPx = 160, heightPx = 90) {
            opened += 1
            throw IllegalArgumentException("unsupported")
        }

        assertNull(frames.frameAt(0L))
        assertNull(frames.frameAt(10_000L))
        assertEquals(1, opened)
    }

    private fun showTimeline(frames: SeekPreviewFrames?, fold: Fold? = null, showScrubTime: Boolean = true) {
        compose.setContent {
            var positionMs by remember { mutableLongStateOf(0L) }
            NuvioTheme {
                CompositionLocalProvider(LocalSeekPreviewFrames provides frames, LocalFold provides fold) {
                    PlayerTimeline(
                        durationMs = TEN_MINUTES,
                        displayedPositionMs = { positionMs },
                        onScrubChange = { positionMs = it },
                        onScrubFinished = { positionMs = it },
                        modifier = Modifier.fillMaxWidth().padding(top = 200.dp),
                        showScrubTime = showScrubTime,
                    )
                }
            }
        }
    }

    private class CountingFrames : SeekPreviewFrames {
        val calls = mutableListOf<Long>()
        private val inFlight = mutableMapOf<Long, Int>()
        var maxInFlightPerBucket = 0

        override suspend fun frameAt(positionMs: Long): ImageBitmap? {
            calls += positionMs
            val count = (inFlight[positionMs] ?: 0) + 1
            inFlight[positionMs] = count
            maxInFlightPerBucket = maxOf(maxInFlightPerBucket, count)
            try {
                delay(50)
                return Bitmap.createBitmap(16, 9, Bitmap.Config.ARGB_8888).asImageBitmap()
            } finally {
                inFlight[positionMs] = inFlight.getValue(positionMs) - 1
            }
        }
    }

    private companion object {
        const val TWO_HOURS = 7_200_000L
        const val TEN_MINUTES = 600_000L
    }
}
