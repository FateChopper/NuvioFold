package com.nuvio.app.features.player

import android.app.Application
import android.content.Context
import com.nuvio.app.features.livetv.LiveTvContentType
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import com.nuvio.app.features.watchprogress.WatchProgressStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A live channel in the player has no length and leaves nothing to resume; the same stream as a film does. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PlayerLiveTvTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val url = "http://tv.test/live/1.m3u8"
    private val halfAnHourIn = PlayerPlaybackSnapshot(
        isLoading = false, isPlaying = true, positionMs = 30 * 60_000L, durationMs = 60 * 60_000L,
    )

    @Before
    fun initialize() {
        val context = RuntimeEnvironment.getApplication()
        listOf("nuvio_watch_progress", "nuvio_player_settings").forEach {
            context.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit()
        }
        PlayerSettingsStorage.initialize(context)
        WatchProgressStorage.initialize(context)
        WatchProgressRepository.clearLocalState()
    }

    @After
    fun cleanup() {
        scope.cancel()
        WatchProgressRepository.clearLocalState()
    }

    @Test
    fun theRewindWindowIsNotALength() {
        assertEquals(0L, runtime(LiveTvContentType).played().playbackSnapshot.durationMs)
        assertEquals(halfAnHourIn.durationMs, runtime("movie").played().playbackSnapshot.durationMs)
    }

    @Test
    fun aChannelIsNotSomethingToContinueWatching() {
        runtime(LiveTvContentType).played().flushWatchProgress()
        assertTrue(WatchProgressRepository.uiState.value.entries.isEmpty())
        runtime("movie").played().flushWatchProgress()
        assertEquals(1, WatchProgressRepository.uiState.value.entries.size)
    }

    private fun PlayerScreenRuntime.played() = apply { updatePlaybackSnapshot(halfAnHourIn) }

    private fun runtime(contentType: String) = PlayerScreenRuntime(
        playerScreenArgs(contentType, url),
    ).apply {
        scope = this@PlayerLiveTvTest.scope
    }
}
