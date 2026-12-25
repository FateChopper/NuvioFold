package com.nuvio.app.features.player

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.startup.AppInitializer
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthStorage
import com.nuvio.app.core.network.ServerConfigurationStorage
import com.nuvio.app.core.storage.PlatformLocalAccountDataCleaner
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.profiles.ProfileStorage
import com.russhwolf.settings.SettingsInitializer
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** N2: Alpha's Moments are saved per title + episode + profile, on the real player-settings storage. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w800dp-h360dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FoldMomentsTest {
    @get:Rule
    val compose = createComposeRule()

    private val store = FoldMomentsStore.Default
    private val episode1 = foldMomentsKey("tt0001", 1, 1)
    private val episode2 = foldMomentsKey("tt0001", 1, 2)

    @BeforeTest
    fun initialize() {
        val context = RuntimeEnvironment.getApplication()
        PlayerSettingsStorage.initialize(context)
        PlatformLocalAccountDataCleaner.initialize(context)
        ProfileRepository.selectProfile(1)
        PlatformLocalAccountDataCleaner.wipe()
    }

    @AfterTest
    fun reset() {
        PlatformLocalAccountDataCleaner.wipe()
        ProfileRepository.selectProfile(1)
    }

    @Test
    fun `the key is the title, plus season and episode for an episode`() {
        assertEquals("tt9", foldMomentsKey(" tt9 ", null, null))
        assertEquals("tt9:2:5", foldMomentsKey("tt9", 2, 5))
        assertEquals(null, foldMomentsKey("  ", 1, 1))
    }

    @Test
    fun `moments are kept per title, episode and profile`() {
        store.setMarks(episode1, listOf(5_000L, 60_000L))

        assertEquals(listOf(5_000L, 60_000L), store.marks(episode1))
        assertEquals(emptyList(), store.marks(episode2), "another episode starts empty")
        ProfileRepository.selectProfile(2)
        assertEquals(emptyList(), store.marks(episode1), "another profile starts empty")
        store.setMarks(episode1, listOf(1_000L))
        ProfileRepository.selectProfile(1)
        assertEquals(listOf(5_000L, 60_000L), store.marks(episode1))
    }

    @Test
    fun `at most four marks, and the most recently changed titles are kept`() {
        store.setMarks(episode1, listOf(1L, 2L, 3L, 4L, 5L))
        assertEquals(listOf(1L, 2L, 3L, 4L), store.marks(episode1))

        (0..FoldMomentsStore.MaxTitles).forEach { store.setMarks("title$it", listOf(it.toLong())) }
        assertEquals(emptyList(), store.marks(episode1), "the oldest title is dropped past ${FoldMomentsStore.MaxTitles}")
        assertEquals(listOf(FoldMomentsStore.MaxTitles.toLong()), store.marks("title${FoldMomentsStore.MaxTitles}"))
        assertEquals(listOf(1L), store.marks("title1"))
    }

    @Test
    fun `removing every mark forgets the title`() {
        store.setMarks(episode1, listOf(1_000L))
        store.setMarks(episode1, emptyList())
        assertEquals(null, PlayerSettingsStorage.loadFoldMoments())
    }

    @Test
    fun `the sign-out wipe clears them`() {
        store.setMarks(episode1, listOf(1_000L))
        PlatformLocalAccountDataCleaner.wipe()
        assertEquals(emptyList(), store.marks(episode1))
    }

    @Test
    fun `deleting a profile forgets only its moments`() {
        val context = RuntimeEnvironment.getApplication()
        AppInitializer.getInstance(context).initializeComponent(SettingsInitializer::class.java)
        AuthStorage.initialize(context)
        ServerConfigurationStorage.initialize(context)
        ProfileStorage.initialize(context)
        AuthStorage.clearAnonymousUserId()
        AuthRepository.reinitialize()
        AuthRepository.signInAnonymously()
        try {
            store.setMarks(episode1, listOf(1_000L))
            ProfileRepository.selectProfile(2)
            store.setMarks(episode1, listOf(2_000L))

            runBlocking { ProfileRepository.deleteProfile(2) }

            assertEquals(emptyList(), store.marks(episode1), "profile 2's moments")
            ProfileRepository.selectProfile(1)
            assertEquals(listOf(1_000L), store.marks(episode1), "profile 1's moments")
        } finally {
            AuthStorage.clearAnonymousUserId()
            AuthRepository.reinitialize()
            ProfileRepository.clearInMemory()
        }
    }

    @Test
    fun `a saved moment survives the controls being recreated, and the next episode has its own`() {
        var key by mutableStateOf(episode1)
        var shown by mutableStateOf(true)
        compose.setContent { if (shown) FoldControlsAt(key) }

        compose.onNodeWithContentDescription("Open moments").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Save moment").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(listOf(PositionMs), store.marks(episode1))

        shown = false
        compose.waitForIdle()
        shown = true
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Open moments").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Play from moment ${formatPlaybackTime(PositionMs)}").assertExists()

        key = episode2
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Open moments").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Save moment").assertExists()
        compose.onNodeWithContentDescription("Play from moment ${formatPlaybackTime(PositionMs)}").assertDoesNotExist()
        assertEquals(listOf(PositionMs), store.marks(episode1), "episode 1 keeps its moment")
    }

    @androidx.compose.runtime.Composable
    private fun FoldControlsAt(key: String?) {
        NuvioTheme(darkTheme = true) {
            BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
                PlayerControlsShell(
                    title = "The Tabletop Society",
                    streamTitle = "WEB-DL",
                    providerName = "Fold Fixtures",
                    seasonNumber = 1,
                    episodeNumber = if (key == episode1) 1 else 2,
                    episodeTitle = null,
                    playbackSnapshot = PlayerPlaybackSnapshot(
                        isLoading = false, isPlaying = true, durationMs = 48 * 60_000L, positionMs = PositionMs,
                    ),
                    displayedPositionMs = { PositionMs },
                    metrics = PlayerLayoutMetrics.fromWidth(maxWidth),
                    momentsKey = key,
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
                    foldLayout = true,
                )
            }
        }
    }

    private companion object {
        const val PositionMs = 10 * 60_000L
    }
}
