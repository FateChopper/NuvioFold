package com.nuvio.app.foldable.screens

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.features.livetv.LiveTvPlayback
import com.nuvio.app.features.livetv.LiveTvRepository
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.livetv.LocalPlayerLiveChannels
import com.nuvio.app.features.player.PlayerControlsShell
import com.nuvio.app.features.player.PlayerLaunchStore
import com.nuvio.app.features.player.PlayerLayoutMetrics
import com.nuvio.app.features.player.PlayerPlaybackSnapshot
import com.nuvio.app.features.player.PlayerResizeMode
import com.nuvio.app.navigation.LiveTvPlaylistsRoute
import com.nuvio.app.navigation.PlayerRoute
import androidx.window.layout.FoldingFeature.Orientation
import androidx.window.layout.FoldingFeature.State
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Live TV on every window: the tab, its playlists page and the player with its channel list. Made-up channels only. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FoldLiveTvMatrixTest(private val device: FoldDevice) {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    private val liveTv = FixtureLiveTv()

    @Before
    fun start() {
        liveTv.start()
    }

    @After
    fun stop() {
        liveTv.stop()
    }

    private fun onDevice(window: DeviceWindow = device.window, block: FoldWindow.() -> Unit) =
        FoldWindow(compose, publisher, device, window).use(block)

    @Test
    fun tab() {
        onDevice {
            showApp()
            assertFalse(compose.onAllNodes(hasContentDescription(LiveTv)).fetchSemanticsNodes().isNotEmpty(), "no tab without a playlist")
        }
        liveTv.addPlaylist()
        onDevice {
            showApp(tab = LiveTv)
            capture("live-tv")
            // One column scrolls over a hinge across the window, as every list does.
            if (device.window.hinge == Orientation.VERTICAL) {
                assertClearOfHinge("Harbour News", "Northlight Two", "Morning harbour report")
            }
            compose.onAllNodes(hasSetTextAction())[0].performTextInput("north")
            advance(500)
            assertTrue(hasText("Northlight One"))
            assertFalse(hasText("Harbour News"))
            capture("live-tv-search")
        }
    }

    @Test
    fun playlists() = onDevice {
        showApp(route = LiveTvPlaylistsRoute())
        capture("live-tv-playlists-empty")
        liveTv.addPlaylist()
        advance(500)
        assertTrue(hasText("8 channels"))
        capture("live-tv-playlists")
        // Under Robolectric any text field in a dialog on a narrow flat window, even a bare one, lays out for ever.
        if (device.posture.state != State.HALF_OPENED && device.widthDp < 700) return@onDevice
        tapText("Add a link")
        capture("live-tv-add-link")
        assertClearOfHinge(hasSetTextAction())
    }

    @Test
    fun player() {
        liveTv.addPlaylist()
        val channel = LiveTvRepository.state.value.channels[1]
        onDevice(device.playerWindow) {
            val launchId = PlayerLaunchStore.put(LiveTvPlayback.launch(channel, ProfileRepository.activeProfileId))
            showApp(route = PlayerRoute(launchId = launchId, title = channel.name))
            capture("live-tv-player")
            if (device.posture == Posture.Tabletop) {
                assertFalse(compose.onAllNodes(hasContentDescription("Seek forward 10 seconds")).fetchSemanticsNodes().isNotEmpty())
                tap("Channels")
                advance(500)
                assertTrue(hasText("Harbour News"))
                capture("live-tv-player-channels")
            }
        }
    }

    /** As when the system changes to dark mode: the activity goes and a new one restores the launch. */
    @Test
    fun aRestoredPlayerIsStillLive() {
        assumeTrue(device == FoldDevice.FoldInnerFlat)
        liveTv.addPlaylist()
        val channel = LiveTvRepository.state.value.channels[1]
        val launchId = PlayerLaunchStore.put(LiveTvPlayback.launch(channel, ProfileRepository.activeProfileId))
        repeat(2) {
            onDevice(device.playerWindow) {
                showApp(route = PlayerRoute(launchId = launchId, title = channel.name))
                assertTrue(LiveTvPlayback.isLive(channel.streamUrl))
            }
            assertFalse(LiveTvPlayback.isPlaying)
        }
    }

    @Test
    fun controls() = onDevice(device.playerWindow) {
        val snapshot = PlayerPlaybackSnapshot(isLoading = false, isPlaying = true, positionMs = 60_000L)
        show {
            CompositionLocalProvider(LocalPlayerLiveChannels provides {}) {
                BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xFF34506B))) {
                    PlayerControlsShell(
                        title = "Northlight One",
                        streamTitle = "",
                        providerName = "",
                        seasonNumber = null,
                        episodeNumber = null,
                        episodeTitle = null,
                        playbackSnapshot = snapshot,
                        displayedPositionMs = { snapshot.positionMs },
                        metrics = PlayerLayoutMetrics.fromWidth(maxWidth),
                        resizeMode = PlayerResizeMode.Fit,
                        isLocked = false,
                        onLockToggle = {},
                        onBack = {},
                        onTogglePlayback = {},
                        onSeekBack = {},
                        onSeekForward = {},
                        onResizeModeClick = {},
                        onSpeedClick = {},
                        onSubtitleClick = {},
                        onAudioClick = {},
                        onScrubChange = {},
                        onScrubFinished = {},
                        horizontalSafePadding = 0.dp,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        advance(1_000)
        capture("live-tv-controls")
        assertTrue(hasText("Live"))
        assertFalse(hasText("0:00"))
    }

    companion object {
        private const val LiveTv = "Live TV"

        @JvmStatic
        @Parameters(name = "{0}")
        fun devices(): List<Array<Any>> = (FoldDevice.matrix - listOf(FoldDevice.FoldInnerPortraitMedium)).map { arrayOf(it) }
    }
}
