package com.nuvio.app.foldable.screens

import android.app.Application
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText as showsText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.features.player.AndroidPlaybackEngine
import com.nuvio.app.features.player.PlayerSettingsRepository
import com.nuvio.app.features.tracking.TrackingAuthProvider
import com.nuvio.app.features.tracking.TrackingMediaReference
import com.nuvio.app.features.tracking.TrackingProviderRegistry
import com.nuvio.app.features.tracking.TrackingScrobbleAction
import com.nuvio.app.features.tracking.TrackingScrobbleEvent
import com.nuvio.app.features.tracking.TrackingScrobbler
import com.nuvio.app.features.trakt.TraktAuthRepository
import com.nuvio.app.features.trakt.TraktScrobbleRepository
import com.nuvio.app.navigation.DetailRoute
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog
import kotlin.test.assertTrue

/** What stands between a tap and the engine opening the source, in the whole app. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlaybackStartTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    @Before
    fun engine() {
        PlayerSettingsRepository.ensureLoaded()
        PlayerSettingsRepository.setAndroidPlaybackEngine(AndroidPlaybackEngine.ExoPlayer) // libmpv is not here
        PlayerSettingsRepository.setAutoSwitchPlaybackEngineOnError(false)
    }

    private fun opened() = ShadowLog.getLogsForTag("NuvioPlayerDiag").any { it.msg.startsWith("prepare begin") }

    private fun onCover(block: FoldWindow.() -> Unit) = FoldWindow(compose, publisher, FoldDevice.FoldCover).use(block)

    @Test
    fun `the engine opens the source while the picture is still on its way`() = onCover {
        showApp(route = DetailRoute(type = "series", id = "fx-s1"))
        openStreams()
        ShadowLog.clear()
        compose.onAllNodes(showsText("Fixture", substring = true) and hasClickAction()).onLast().performClick()
        var frames = 0
        advanceUntil { frames++; opened() }
        assertTrue(frames <= 6, "The source was opened after $frames frames")
    }

    @Test
    fun `a tracker that takes its time does not keep the source closed`() = onCover {
        showApp(route = DetailRoute(type = "series", id = "fx-s1"))
        openStreams()
        TrackingProviderRegistry.register(SlowTracker)
        TrackingProviderRegistry.registerScrobbler(SlowTracker)
        try {
            ShadowLog.clear()
            compose.onAllNodes(showsText("Fixture", substring = true) and hasClickAction()).onLast().performClick()
            advanceUntil { SlowTracker.asked }
            advanceUntil { opened() }
        } finally {
            TrackingProviderRegistry.register(TraktAuthRepository)
            TrackingProviderRegistry.registerScrobbler(TraktScrobbleRepository)
        }
    }

    /** Takes the place of the real one, which registers itself only once. */
    private object SlowTracker : TrackingAuthProvider by TraktAuthRepository, TrackingScrobbler {
        var asked = false
        override val providerId get() = descriptor.id
        override val isAuthenticated = MutableStateFlow(true)
        override fun ensureLoaded() = Unit
        override suspend fun scrobble(profileId: Int, action: TrackingScrobbleAction, event: TrackingScrobbleEvent) = Unit
        override suspend fun preparePlayback(media: TrackingMediaReference, progressPercent: Double) {
            asked = true
            awaitCancellation()
        }
    }

    private fun FoldWindow.openStreams() {
        compose.onAllNodes(showsText("Play", substring = true) and hasClickAction())[0].performClick()
        advanceUntil { hasText("Fixture") }
        advance(1_000)
    }
}
