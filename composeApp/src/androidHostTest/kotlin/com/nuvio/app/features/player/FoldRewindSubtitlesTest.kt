package com.nuvio.app.features.player

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import com.nuvio.app.features.profiles.ProfileRepository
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** One named test per clause of r017 E2 (standing brief 8). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FoldRewindSubtitlesTest {
    @get:Rule
    val compose = createComposeRule()

    private val english = SubtitleTrack(index = 0, id = "en", label = "English", language = "en")
    private val german = SubtitleTrack(index = 1, id = "de", label = "Deutsch", language = "de")

    private var enabled = true
    private var tracks = listOf(english, german)
    private val machine = FoldRewindSubtitlesMachine(enabled = { enabled }, pickTrack = { pickFoldRewindTrack(tracks, listOf("de")) })

    private fun at(positionMs: Long, selected: Int = -1, addon: Boolean = false, source: Any = "a", party: Boolean = false) =
        machine.onSnapshot(FoldRewindInput(positionMs, source, selected, addon, party))

    /** Plays to 60 s, then jumps back by [jumpMs]. */
    private fun rewindBy(jumpMs: Long, selected: Int = -1, addon: Boolean = false, party: Boolean = false): FoldRewindAction {
        at(0)
        at(60_000, selected, addon, party = party)
        return at(60_000 - jumpMs, selected, addon, party = party)
    }

    @BeforeTest
    fun initialize() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("nuvio_player_track_preferences", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        PlayerSettingsStorage.initialize(context)
        PlayerTrackPreferenceStorage.initialize(context)
    }

    @AfterTest
    fun reset() {
        ProfileRepository.selectProfile(1)
        FoldPlaybackMemory.Default.setRewindSubtitles(false)
        ProfileRepository.selectProfile(2)
        FoldPlaybackMemory.Default.setRewindSubtitles(false)
        ProfileRepository.selectProfile(1)
    }

    @Test
    fun `off is a no-op`() {
        enabled = false
        assertEquals(FoldRewindAction.None, rewindBy(10_000))
    }

    @Test
    fun `a 10 s rewind turns the preferred track on and passing the origin turns it off`() {
        assertEquals(FoldRewindAction.TurnOn(german.index), rewindBy(10_000))
        assertEquals(FoldRewindAction.None, at(55_000, selected = german.index))
        assertEquals(FoldRewindAction.TurnOff, at(60_000, selected = german.index))
        assertFalse(machine.windowOpen)
    }

    @Test
    fun `without the preferred language the first embedded track is used`() {
        tracks = listOf(english)
        assertEquals(FoldRewindAction.TurnOn(english.index), rewindBy(10_000))
    }

    @Test
    fun `a rewind under 5 s is a no-op`() = assertEquals(FoldRewindAction.None, rewindBy(4_000))

    @Test
    fun `a 121 s rewind is a no-op`() {
        at(0)
        at(200_000)
        assertEquals(FoldRewindAction.None, at(200_000 - 121_000))
    }

    @Test
    fun `a rewind to 0 is a no-op`() = assertEquals(FoldRewindAction.None, rewindBy(60_000))

    @Test
    fun `subtitles already on is a no-op and they stay on afterwards`() {
        assertEquals(FoldRewindAction.None, rewindBy(10_000, selected = english.index))
        assertEquals(FoldRewindAction.None, at(61_000, selected = english.index))
    }

    @Test
    fun `an addon subtitle already on is a no-op`() = assertEquals(FoldRewindAction.None, rewindBy(10_000, addon = true))

    @Test
    fun `a Watch Party is a no-op`() = assertEquals(FoldRewindAction.None, rewindBy(10_000, party = true))

    @Test
    fun `a manual choice in the window is kept after the origin`() {
        rewindBy(10_000)
        assertEquals(FoldRewindAction.None, at(52_000, selected = english.index))
        assertEquals(FoldRewindAction.None, at(61_000, selected = english.index))
        assertFalse(machine.windowOpen)
    }

    @Test
    fun `a manual choice of the same track, saved in the window, is kept after the origin`() {
        var saved = false
        val sameTrack = FoldRewindSubtitlesMachine(enabled = { true }, pickTrack = { 0 }, manualChoiceSaved = { saved })
        sameTrack.onSnapshot(FoldRewindInput(0, "a", -1, false, false))
        sameTrack.onSnapshot(FoldRewindInput(60_000, "a", -1, false, false))
        sameTrack.onSnapshot(FoldRewindInput(50_000, "a", -1, false, false))
        saved = true

        assertEquals(FoldRewindAction.None, sameTrack.onSnapshot(FoldRewindInput(60_500, "a", 0, false, false)))
    }

    @Test
    fun `a source change ends the window and turns off`() {
        rewindBy(10_000)
        assertEquals(FoldRewindAction.TurnOff, at(0, selected = german.index, source = "b"))
        assertFalse(machine.windowOpen)
    }

    @Test
    fun `no embedded track is a no-op with no addon fetch`() {
        tracks = emptyList()
        assertEquals(FoldRewindAction.None, rewindBy(10_000))
    }

    @Test
    fun `a second rewind in the window moves the origin later, never earlier`() {
        rewindBy(10_000) // window to 60 s
        at(58_000, selected = german.index)
        at(48_000, selected = german.index) // second rewind from 58 s: origin stays 60 s
        assertEquals(FoldRewindAction.None, at(59_000, selected = german.index))
        assertEquals(FoldRewindAction.TurnOff, at(60_000, selected = german.index))
    }

    private class FakePlayer(tracks: List<SubtitleTrack>) : FoldRewindPlayer {
        var position by mutableStateOf(0L)
        var selected by mutableStateOf(-1)
        var saved: String? = "DISABLED"
        val shown = mutableListOf<Int>()
        override val input get() = FoldRewindInput(position, "a", selected, addonSubtitleActive = false, inWatchParty = false)
        override val embeddedTracks = tracks
        override val languageTargets = listOf("de")
        var addonFetches = 0
        override fun savedTrackPreference(): Any? = saved
        override fun showEmbeddedTrack(index: Int) {
            shown += index
            selected = index
        }
    }

    @Test
    fun `the effect turns the track on and off through the player seam`() {
        val player = FakePlayer(listOf(english, german))
        compose.setContent { BindFoldRewindSubtitles(player, enabled = { true }) }

        compose.runOnIdle { player.position = 60_000 }
        compose.runOnIdle { player.position = 50_000 }
        compose.runOnIdle { assertEquals(listOf(german.index), player.shown) }
        compose.runOnIdle { player.position = 60_100 }

        compose.runOnIdle {
            assertEquals(listOf(german.index, -1), player.shown)
        }
    }

    @Test
    fun `the runtime effect with no embedded track shows nothing and fetches nothing`() {
        val player = FakePlayer(emptyList())
        compose.setContent { BindFoldRewindSubtitles(player, enabled = { true }) }

        compose.runOnIdle { player.position = 60_000 }
        compose.runOnIdle { player.position = 50_000 }

        compose.runOnIdle {
            assertTrue(player.shown.isEmpty())
            assertEquals(0, player.addonFetches)
        }
    }

    @Test
    fun `the setting is off by default, survives a reload and is per profile`() {
        ProfileRepository.selectProfile(1)
        assertFalse(FoldPlaybackMemory.Default.rewindSubtitles())

        FoldPlaybackMemory.Default.setRewindSubtitles(true)
        val reloaded = FoldPlaybackMemory(PlayerSettingsStorage::loadFoldPlaybackMemory, PlayerSettingsStorage::saveFoldPlaybackMemory)
        assertTrue(reloaded.rewindSubtitles())

        ProfileRepository.selectProfile(2)
        assertFalse(reloaded.rewindSubtitles())
        ProfileRepository.selectProfile(1)
        assertTrue(reloaded.rewindSubtitles())
    }
    private val disabled = PersistedPlayerTrackPreference(subtitleType = PersistedSubtitleSelectionType.DISABLED)

    /** A real [PlayerScreenRuntime] with subtitles saved off, [english] and [german] embedded, `de` preferred, E2 on. */
    private fun rewindRuntime(): Pair<PlayerScreenRuntime, RecordingController> {
        ProfileRepository.selectProfile(1)
        FoldPlaybackMemory.Default.setRewindSubtitles(true)
        PlayerTrackPreferenceStorage.save(MetaId, disabled)
        val controller = RecordingController()
        val runtime = PlayerScreenRuntime(runtimeArgs()).apply {
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            playerController = controller
            subtitleTracks = listOf(english, german)
            playerSettingsUiState = playerSettingsUiState.copy(preferredSubtitleLanguage = "de")
        }
        compose.setContent { runtime.BindFoldRewindSubtitles() }
        return runtime to controller
    }

    private fun PlayerScreenRuntime.playTo(positionMs: Long) = compose.runOnIdle {
        playbackSnapshot = playbackSnapshot.copy(positionMs = positionMs)
    }

    @Test
    fun `on the real runtime the track goes on and off through the controller and is never persisted or explicit`() {
        val (runtime, controller) = rewindRuntime()
        val appliedBefore = runtime.preferredSubtitleSelectionApplied

        runtime.playTo(60_000)
        runtime.playTo(50_000)
        compose.runOnIdle {
            assertEquals(listOf(german.index), controller.subtitleSelections)
            assertEquals(german.index, runtime.selectedSubtitleIndex)
            assertEquals(disabled, PlayerTrackPreferenceStorage.load(MetaId))
            assertFalse(runtime.isUserExplicitSubtitleSelection)
        }
        runtime.playTo(60_100)

        compose.runOnIdle {
            assertEquals(listOf(german.index, -1), controller.subtitleSelections)
            assertEquals(-1, runtime.selectedSubtitleIndex)
            assertEquals(disabled, PlayerTrackPreferenceStorage.load(MetaId))
            assertFalse(runtime.isUserExplicitSubtitleSelection)
            assertEquals(appliedBefore, runtime.preferredSubtitleSelectionApplied)
        }
    }

    @Test
    fun `an audio choice in the window still turns off at the origin`() {
        val (runtime, controller) = rewindRuntime()

        runtime.playTo(60_000)
        runtime.playTo(50_000)
        compose.runOnIdle { runtime.persistAudioPreference(AudioTrack(index = 1, id = "ja", label = "Japanese", language = "ja")) }
        runtime.playTo(60_100)

        compose.runOnIdle {
            assertEquals(listOf(german.index, -1), controller.subtitleSelections)
            assertEquals(-1, runtime.selectedSubtitleIndex)
            assertEquals(disabled.copy(audioLanguage = "ja", audioName = "Japanese", audioTrackId = "ja"), PlayerTrackPreferenceStorage.load(MetaId))
        }
    }

    @Test
    fun `on the real runtime a subtitle choice saved in the window is kept after the origin`() {
        val (runtime, controller) = rewindRuntime()

        runtime.playTo(60_000)
        runtime.playTo(50_000)
        compose.runOnIdle { runtime.persistInternalSubtitlePreference(german) }
        runtime.playTo(60_100)

        compose.runOnIdle {
            assertEquals(listOf(german.index), controller.subtitleSelections)
            assertEquals(german.index, runtime.selectedSubtitleIndex)
        }
    }

    internal class RecordingController : PlayerEngineController {
        val subtitleSelections = mutableListOf<Int>()
        val subtitleUris = mutableListOf<String>()
        override val playbackEngine: AndroidPlaybackEngine? = AndroidPlaybackEngine.ExoPlayer
        override fun getAudioTracks(): List<AudioTrack> = emptyList()
        override fun getSubtitleTracks(): List<SubtitleTrack> = emptyList()
        override fun applyAudioLanguagePreferences(languages: List<String>) = Unit
        override fun selectAudioTrack(index: Int) = Unit
        override fun selectSubtitleTrack(index: Int) {
            subtitleSelections += index
        }
        override fun play() = Unit
        override fun pause() = Unit
        override fun seekTo(positionMs: Long) = Unit
        override fun seekBy(offsetMs: Long) = Unit
        override fun retry() = Unit
        override fun setPlaybackSpeed(speed: Float) = Unit
        override fun setSubtitleUri(url: String) {
            subtitleUris += url
        }
        override fun clearExternalSubtitle() = Unit
        override fun clearExternalSubtitleAndSelect(trackIndex: Int) = Unit
    }

    internal companion object {
        const val MetaId = "tt7654321"

        fun runtimeArgs() = PlayerScreenArgs(
            profileId = 1,
            title = "Title",
            sourceUrl = "https://example.com/video.mp4",
            sourceAudioUrl = null,
            sourceHeaders = emptyMap(),
            sourceResponseHeaders = emptyMap(),
            streamType = null,
            providerName = "Provider",
            streamTitle = "Source",
            streamSubtitle = null,
            initialBingeGroup = null,
            pauseDescription = null,
            onBack = {},
            onOpenInExternalPlayer = null,
            onOpenExternalUrl = null,
            modifier = Modifier,
            logo = null,
            poster = null,
            background = null,
            seasonNumber = null,
            episodeNumber = null,
            episodeTitle = null,
            episodeThumbnail = null,
            contentType = "movie",
            videoId = MetaId,
            parentMetaId = MetaId,
            parentMetaType = "movie",
            providerAddonId = null,
            torrentInfoHash = null,
            torrentFileIdx = null,
            torrentFilename = null,
            torrentTrackers = emptyList(),
            initialPositionMs = 0L,
            initialProgressFraction = null,
        )
    }
}
