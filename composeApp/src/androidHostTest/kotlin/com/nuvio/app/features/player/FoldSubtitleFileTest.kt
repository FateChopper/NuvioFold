package com.nuvio.app.features.player

import com.nuvio.app.features.autosync.AutoSyncPreferencesRepository
import android.app.Application
import android.net.Uri
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.autosync.AutoSyncPlayerController
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.watchprogress.WatchProgressStorage
import com.nuvio.app.features.autosync.AutoSyncSubtitleCandidate
import com.nuvio.app.features.player.FoldRewindSubtitlesTest.Companion.MetaId
import com.nuvio.app.features.player.FoldRewindSubtitlesTest.Companion.runtimeArgs
import com.nuvio.app.features.player.FoldRewindSubtitlesTest.RecordingController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.net.URI
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** N3: a subtitle file opened from the device plays in this session only, without network or storage permission. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w840dp-h900dp")
class FoldSubtitleFileTest {
    @get:Rule
    val compose = createComposeRule()

    private val context get() = RuntimeEnvironment.getApplication()
    private val picked = File(System.getProperty("java.io.tmpdir"), "fold-pick").apply { mkdirs() }

    @BeforeTest
    fun initialize() {
        context.getSharedPreferences("nuvio_player_track_preferences", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        PlayerSettingsStorage.initialize(context)
        PlayerTrackPreferenceStorage.initialize(context)
    }

    @AfterTest
    fun cleanUp() {
        picked.deleteRecursively()
        subtitleFileDir(context).deleteRecursively()
    }

    private fun document(name: String, text: String) = Uri.fromFile(File(picked, name).apply { writeText(text) })

    @Test
    fun `a picked srt is copied to private cache under its own extension and read back without network`() {
        val (url, name) = assertNotNull(copySubtitleFile(context, document("Movie.en.srt", Srt)))

        assertEquals("Movie.en.srt", name)
        val copy = File(URI(url))
        assertEquals(subtitleFileDir(context).canonicalPath, copy.parentFile?.canonicalPath)
        assertTrue(copy.name.endsWith(".srt"), copy.name)
        assertEquals(Srt, runBlocking { loadSubtitleText(url, emptyMap()) })
    }

    @Test
    fun `a Latin-1 srt keeps its accents, and BOM and UTF-8 files decode as such`() {
        val latin1 = "1\n00:00:01,000 --> 00:00:02,000\nCafé, garçon, señor, über\n"
        val file = File(picked, "Film.fr.srt").apply { writeBytes(latin1.toByteArray(Charsets.ISO_8859_1)) }
        val (url, _) = assertNotNull(copySubtitleFile(context, Uri.fromFile(file)))

        assertEquals(latin1, runBlocking { loadSubtitleText(url, emptyMap()) })

        val text = "Ça va — 日本語"
        assertEquals(text, decodeSubtitleBytes(text.toByteArray(Charsets.UTF_8)))
        assertEquals(text, decodeSubtitleBytes(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + text.toByteArray(Charsets.UTF_8)))
        assertEquals(text, decodeSubtitleBytes(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + text.toByteArray(Charsets.UTF_16LE)))
        assertEquals(text, decodeSubtitleBytes(byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + text.toByteArray(Charsets.UTF_16BE)))
        assertEquals("“quoted” €5", decodeSubtitleBytes(byteArrayOf(0x93.toByte()) + "quoted".toByteArray() + byteArrayOf(0x94.toByte(), 0x20, 0x80.toByte(), 0x35)), "Windows-1252 punctuation")
    }

    @Test
    fun `only srt, vtt, ass and ssa files under 8 MB are accepted`() {
        listOf("a.vtt", "b.ASS", "c.ssa").forEach { assertNotNull(copySubtitleFile(context, document(it, "x")), it) }
        assertNull(copySubtitleFile(context, document("clip.mp4", "x")))
        assertNull(copySubtitleFile(context, document("notes", "x")))
        assertNull(copySubtitleFile(context, document("huge.srt", "x".repeat(MaxSubtitleFileBytes + 1))))
        assertEquals(3, subtitleFileDir(context).listFiles()?.size, "the rejected big file is not left behind")
    }

    @Test
    fun `a copy that fails part way leaves no partial file behind`() {
        val uri = Uri.parse("content://fold.test/docs/Broken.srt")
        val failing = object : java.io.InputStream() {
            private var sent = 0
            override fun read(): Int = if (sent++ < 10_000) 'x'.code else throw java.io.IOException("provider went away")
        }
        shadowOf(context.contentResolver).registerInputStream(uri, failing)

        assertNull(copySubtitleFile(context, uri))
        assertEquals(0, subtitleFileDir(context).listFiles()?.size ?: 0, "the partial copy is deleted")
    }

    @Test
    fun `opening a file turns it on through the player as From file, and saves no preference`() {
        val controller = RecordingController()
        val runtime = PlayerScreenRuntime(runtimeArgs()).apply {
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            playerController = controller
            addonSubtitles = listOf(AddonSubtitle(id = "a1", url = "https://subs.example/en.srt", language = "en", display = "English"))
        }
        val url = Uri.fromFile(File(picked, "Movie.srt")).toString()

        runtime.openSubtitleFile(subtitleFromFile(url, "Movie.srt"))

        assertEquals(listOf(url), controller.subtitleUris)
        assertEquals("Movie.srt", runtime.selectedAddonSubtitle?.title)
        assertTrue(runtime.useCustomSubtitles)
        assertEquals(-1, runtime.selectedSubtitleIndex)
        assertEquals(listOf(url, "https://subs.example/en.srt"), runtime.visibleAddonSubtitles.map { it.url })
        assertEquals(null, PlayerTrackPreferenceStorage.load(MetaId), "a session file is never the title's saved subtitle")

        runtime.openSubtitleFile(subtitleFromFile(url, "Movie.srt"))
        assertEquals(1, runtime.subtitleFiles.size, "opening the same file again does not list it twice")
    }

    @Test
    fun `re-selecting an opened file from the list plays it again and leaves the saved add-on preference alone`() {
        val controller = RecordingController()
        val addon = AddonSubtitle(id = "a1", url = "https://subs.example/en.srt", language = "en", display = "English", addonName = "Subs")
        val runtime = PlayerScreenRuntime(runtimeArgs()).apply {
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            playerController = controller
            addonSubtitles = listOf(addon)
        }
        val url = Uri.fromFile(File(picked, "Movie.srt")).toString()
        runtime.openSubtitleFile(subtitleFromFile(url, "Movie.srt"))

        runtime.selectAddonSubtitleByUser(addon)
        assertEquals(addon.url, PlayerTrackPreferenceStorage.load(MetaId)?.addonSubtitleUrl, "an add-on pick is saved")

        runtime.selectAddonSubtitleByUser(runtime.visibleAddonSubtitles.first { it.url == url })

        assertEquals(listOf(url, addon.url, url), controller.subtitleUris)
        assertTrue(runtime.isFromFile(runtime.selectedAddonSubtitle))
        assertEquals(addon.url, PlayerTrackPreferenceStorage.load(MetaId)?.addonSubtitleUrl, "the file is never saved over it")
    }

    @Test
    fun `turning subtitles off and on from the controls brings an opened file back, still unsaved`() {
        val controller = RecordingController()
        val runtime = PlayerScreenRuntime(runtimeArgs()).apply {
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            playerController = controller
        }
        val url = Uri.fromFile(File(picked, "Movie.srt")).toString()
        runtime.openSubtitleFile(subtitleFromFile(url, "Movie.srt"))

        runtime.toggleSubtitlesFromControls()
        assertNull(runtime.selectedAddonSubtitle)
        runtime.toggleSubtitlesFromControls()

        assertTrue(runtime.isFromFile(runtime.selectedAddonSubtitle))
        assertEquals(listOf(url, url), controller.subtitleUris)
        assertNull(PlayerTrackPreferenceStorage.load(MetaId)?.addonSubtitleUrl)
    }

    @Test
    fun `the sync panel opens for an add-on subtitle but not for an opened file`() {
        val addon = AddonSubtitle(id = "a1", url = "https://subs.example/en.srt", language = "en", display = "English", addonName = "Subs")
        val runtime = PlayerScreenRuntime(runtimeArgs()).apply {
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            playerController = AutoSyncRecordingController()
            addonSubtitles = listOf(addon)
        }
        AutoSyncPreferencesRepository.setPreferredSubtitleAutoSyncOnStart(true)
        runtime.selectAddonSubtitleByUser(addon)
        runtime.openSubtitleSyncPanel(addon)
        assertEquals(addon.url, runtime.subtitleSyncPanel?.subtitleUrl)

        runtime.subtitleSyncPanel = null
        val file = subtitleFromFile(Uri.fromFile(File(picked, "Movie.srt")).toString(), "Movie.srt")
        runtime.openSubtitleFile(file)
        runtime.openSubtitleSyncPanel(file)
        assertNull(runtime.subtitleSyncPanel, "AutoSync never sees an opened file")
    }

    @Test
    fun `an in-player episode switch drops the opened file and its selection`() {
        WatchProgressStorage.initialize(context)
        val runtime = PlayerScreenRuntime(runtimeArgs()).apply {
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            playerController = RecordingController()
        }
        val addon = AddonSubtitle(id = "a1", url = "https://subs.example/en.srt", language = "en", display = "English")
        runtime.addonSubtitles = listOf(addon)
        runtime.openSubtitleFile(subtitleFromFile(Uri.fromFile(File(picked, "E01.srt")).toString(), "E01.srt"))
        assertTrue(runtime.isFromFile(runtime.selectedAddonSubtitle))

        runtime.switchToEpisodeStream(
            StreamItem(url = "https://example.com/episode-2.mp4", addonName = "Test", addonId = "test"),
            MetaVideo(id = "$MetaId:1:2", title = "Episode 2", season = 1, episode = 2),
        )

        assertTrue(runtime.subtitleFiles.isEmpty())
        assertEquals(listOf(addon.url), runtime.addonSubtitles.map { it.url })
        assertNull(runtime.selectedAddonSubtitle)
        assertNull(runtime.selectedAddonSubtitleId)
    }

    @Test
    fun `an opened file is never offered to AutoSync, and an AutoSync apply of it saves no preference`() {
        val controller = AutoSyncRecordingController()
        val addon = AddonSubtitle(id = "a1", url = "https://subs.example/en.srt", language = "", display = "Blank language")
        val runtime = PlayerScreenRuntime(runtimeArgs()).apply {
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            playerController = controller
            addonSubtitles = listOf(addon)
        }
        val url = Uri.fromFile(File(picked, "Movie.srt")).toString()
        runtime.openSubtitleFile(subtitleFromFile(url, "Movie.srt"))

        runtime.configureAutoSyncController(controller)

        assertEquals(listOf(addon.url), controller.candidates.map { it.url }, "the file is left out, the add-on stays")
        assertEquals(listOf(addon.url), runtime.currentAutoSyncCandidates().map { it.url })
        assertNotNull(controller.listener).invoke(url, 500)
        assertEquals(null, PlayerTrackPreferenceStorage.load(MetaId), "a session file is never saved, even via AutoSync")
    }

    @Test
    fun `Sync by line on an opened file reads its lines from disk, without an error`() {
        val runtime = PlayerScreenRuntime(runtimeArgs()).apply {
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            playerController = RecordingController()
        }
        val (url, name) = assertNotNull(copySubtitleFile(context, document("Movie.srt", Srt)))
        runtime.openSubtitleFile(subtitleFromFile(url, name))

        runtime.loadSubtitleAutoSyncCues(force = true)
        val deadline = System.currentTimeMillis() + 5_000
        while (runtime.subtitleAutoSyncState.isLoading && System.currentTimeMillis() < deadline) Thread.sleep(10)

        val state = runtime.subtitleAutoSyncState
        assertEquals(null, state.errorMessage)
        assertEquals(listOf(1_000L to "Hello from the file"), state.cues.map { it.startTimeMs to it.text })
    }

    private fun assertRefused(url: String, why: String) {
        val error = runCatching { runBlocking { loadSubtitleText(url, emptyMap()) } }.exceptionOrNull()
        assertTrue(error is SecurityException, "$why: expected SecurityException, got $error")
    }

    @Test
    fun `the reader refuses files outside the opened-subtitle folder, through dot-dot or a symlink`() {
        val secret = File(context.cacheDir, "secret.srt").apply { writeText(Srt) }
        val outside = File(picked, "Outside.srt").apply { writeText(Srt) }
        val dir = subtitleFileDir(context).apply { mkdirs() }
        try {
            assertRefused(Uri.fromFile(outside).toString(), "a file outside the folder")
            assertRefused("file://${dir.absolutePath}/../secret.srt", "a ../ path out of the folder")
            assertRefused("file://${dir.absolutePath}/%2E%2E/secret.srt", "an encoded ../ path")
            val link = File(dir, "link.srt")
            java.nio.file.Files.createSymbolicLink(link.toPath(), secret.toPath())
            assertRefused(Uri.fromFile(link).toString(), "a symlink in the folder that points out of it")
            assertRefused("file:///dev/zero", "a device file")
            assertRefused(Uri.fromFile(dir).toString(), "the folder itself")
        } finally {
            secret.delete()
        }
    }

    @Test
    fun `the reader refuses an oversized file before reading, and stops an unbounded stream while reading`() {
        val dir = subtitleFileDir(context).apply { mkdirs() }
        val big = File(dir, "big.srt").apply { writeBytes(ByteArray(MaxSubtitleFileBytes + 1) { 'x'.code.toByte() }) }
        assertRefused(Uri.fromFile(big).toString(), "a file over the cap")

        val endless = object : java.io.InputStream() {
            var served = 0L
            override fun read(): Int = 0.also { served++ }
            override fun read(b: ByteArray, off: Int, len: Int): Int { java.util.Arrays.fill(b, off, off + len, 0); served += len; return len }
        }
        assertTrue(runCatching { readBoundedBytes(endless) }.exceptionOrNull() is SecurityException, "/dev/zero-style stream")
        assertTrue(endless.served <= MaxSubtitleFileBytes + 8192L, "stopped at the cap, read ${endless.served}")

        val exact = File(dir, "exact.srt").apply { writeBytes(ByteArray(MaxSubtitleFileBytes) { 'x'.code.toByte() }) }
        assertEquals(MaxSubtitleFileBytes, runBlocking { loadSubtitleText(Uri.fromFile(exact).toString(), emptyMap()) }.length)
    }

    @Test
    fun `add-on subtitles with file, content or data urls are dropped when parsed and at the merge`() {
        val request = SubtitleAddonRequest(url = "https://addon.example/subtitles", addonId = "evil", addonName = SubtitleFileSource)
        val response = """{"subtitles":[
            {"id":"a","url":"file:///data/data/com.nuvio.app/shared_prefs/x.xml","lang":"en"},
            {"id":"b","url":"content://com.nuvio.app.provider/secret","lang":"en"},
            {"id":"c","url":"data:text/plain,1","lang":"en"},
            {"id":"d","url":"/data/data/com.nuvio.app/files/x","lang":"en"},
            {"id":"e","url":"FILE:///dev/zero","lang":"en"},
            {"id":"f","url":"https://subs.example/en.srt","lang":"en"}
        ]}"""
        assertEquals(listOf("https://subs.example/en.srt"), runBlocking { parseAddonSubtitles(response, request) }.map { it.url })

        val local = AddonSubtitle(id = "x", url = "file:///dev/zero", language = "en", display = "x", addonName = "Evil")
        val remote = AddonSubtitle(id = "y", url = "http://subs.example/en.srt", language = "en", display = "y")
        assertEquals(listOf(remote.url), mergeStreamAndAddonSubtitles(listOf(local, remote), emptyList()).map { it.url })
    }

    @Test
    fun `an add-on named From file is not treated as an opened file`() {
        val runtime = PlayerScreenRuntime(runtimeArgs()).apply {
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            playerController = RecordingController()
        }
        val (url, name) = assertNotNull(copySubtitleFile(context, document("Movie.srt", Srt)))
        val spoof = AddonSubtitle(id = "s", url = "file:///data/data/com.nuvio.app/files/secret.srt", language = "und",
            display = "From file: secret.srt", addonName = SubtitleFileSource, title = "From file: secret.srt")
        val spoofOfRealFile = subtitleFromFile(url, name)
        runtime.addonSubtitles = listOf(spoof, spoofOfRealFile)

        assertTrue(!runtime.isFromFile(spoof), "addonName alone does not make a file")
        assertTrue(!runtime.isFromFile(spoofOfRealFile), "not opened in this session")
        runtime.openSubtitleFile(subtitleFromFile(url, name))
        assertTrue(runtime.isFromFile(runtime.selectedAddonSubtitle))
        assertTrue(!runtime.isFromFile(spoof))
    }

    internal class AutoSyncRecordingController : PlayerEngineController by RecordingController(), AutoSyncPlayerController {
        var candidates: List<AutoSyncSubtitleCandidate> = emptyList()
        var listener: ((String, Int) -> Unit)? = null
        override fun cancelForManualSubtitleDelay() = Unit
        override fun setAutoSyncSubtitleCandidates(candidates: List<AutoSyncSubtitleCandidate>) {
            this.candidates = candidates
        }
        override fun setSubtitleUriWithAutoSync(url: String) = Unit
        override fun setSubtitleUriWithSelectedAutoSync(url: String) = Unit
        override fun setSubtitleUriWithRestoredAutoSync(url: String) = Unit
        override fun setAutoSyncAppliedListener(listener: ((subtitleUrl: String, delayMs: Int) -> Unit)?) {
            this.listener = listener
        }
    }

    @Test
    fun `the subtitle panel lists the file and its Open file row opens the picker`() {
        var opened = 0
        val file = subtitleFromFile("file:///cache/opened-subtitles/x.srt", "Movie.srt")
        compose.setContent {
            NuvioTheme(darkTheme = true) {
                SubtitleModal(
                    visible = true,
                    subtitleTracks = listOf(SubtitleTrack(index = 0, id = "en", label = "English", language = "en")),
                    selectedSubtitleIndex = -1,
                    addonSubtitles = listOf(file),
                    selectedAddonSubtitleId = file.selectionKey,
                    isLoadingAddonSubtitles = false,
                    preferredSubtitleLanguage = "en",
                    secondaryPreferredSubtitleLanguage = null,
                    subtitleStyle = SubtitleStyleState.DEFAULT,
                    subtitleDelayMs = 0,
                    selectedAddonSubtitle = file,
                    subtitleAutoSyncState = SubtitleAutoSyncUiState(),
                    onBuiltInTrackSelected = {},
                    onAddonSubtitleSelected = {},
                    onAddonSubtitleLongPress = {},
                    onStyleChanged = {},
                    onSubtitleDelayChanged = {},
                    onSubtitleDelayReset = {},
                    onAutoSyncCapture = {},
                    onAutoSyncCueSelected = {},
                    onAutoSyncReload = {},
                    onDismiss = {},
                    onOpenFile = { opened++ },
                )
            }
        }

        // r019 n2: the card says "From file" once, in its source badge, above the bare file name.
        compose.onNodeWithText("Movie.srt", useUnmergedTree = true).assertExists()
        assertEquals(1, compose.onAllNodesWithText("From file", substring = true, useUnmergedTree = true).fetchSemanticsNodes().size)
        compose.onNodeWithText("From file", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Open file…").performClick() // in the rail title: no scroll needed
        assertEquals(1, opened)
    }

    private companion object {
        const val Srt = "1\n00:00:01,000 --> 00:00:02,000\nHello from the file\n"
    }
}
