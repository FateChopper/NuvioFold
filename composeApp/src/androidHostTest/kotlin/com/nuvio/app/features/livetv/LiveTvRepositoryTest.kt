package com.nuvio.app.features.livetv

import android.app.Application
import android.net.Uri
import com.nuvio.app.core.storage.ProfileScopedKey
import com.nuvio.app.foldable.FoldProfileStorage
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LiveTvRepositoryTest {
    private val context: Application = RuntimeEnvironment.getApplication()
    private val requests = CopyOnWriteArrayList<RecordedRequest>()
    private var guide: () -> Buffer = { gzip(guideNow()) }
    private var playlist: () -> MockResponse = { MockResponse().setBody(Playlist) }
    private val server = MockWebServer()
    private val files get() = File(context.filesDir, "live_tv").listFiles().orEmpty().toList()

    @Before
    fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/get.php") -> playlist()
                    path.startsWith("/xmltv.php") -> MockResponse().setBody(guide())
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        FoldProfileStorage.initialize(context)
        LiveTvFiles.wipe(context)
        LiveTvRepository.clearLocalState()
        listOf(1, 2).forEach(LiveTvRepository::forgetProfile)
        LiveTvRepository.activate(1)
    }

    @After
    fun stop() {
        LiveTvRepository.clearLocalState()
        server.shutdown()
    }

    private val link get() = server.url("/get.php?username=someuser&password=somepass&type=m3u_plus").toString()
    private val state get() = LiveTvRepository.state.value

    @Test
    fun addsAPlaylistWithItsGuide() = runBlocking {
        assertNull(LiveTvRepository.add(link, name = "", guideUrl = ""))
        assertEquals(listOf("One", "Two"), state.channels.map { it.name })
        assertEquals(server.hostName, state.playlists.single().name)
        waitFor { !state.guide.isEmpty }
        assertEquals("On & now", state.guide.nowOn(state.channels[0], System.currentTimeMillis())?.title)
        assertEquals("After", state.guide.nextOn(state.channels[0], System.currentTimeMillis())?.title)
        assertEquals(LiveTvUserAgent, requests.first().getHeader("User-Agent"))
    }

    @Test
    fun keepsPlaylistsAndFavouritesPerProfile() = runBlocking {
        LiveTvRepository.add(link, "Mine", "")
        val favourite = state.channels[1].id
        LiveTvRepository.toggleFavourite(favourite)
        LiveTvRepository.activate(2)
        assertTrue(state.playlists.isEmpty())
        LiveTvRepository.activate(1)
        assertEquals("Mine", state.playlists.single().name)
        assertTrue(state.channels.isEmpty(), "channels are read when Live TV opens")
        val asked = requests.count { it.path!!.startsWith("/get.php") }
        LiveTvRepository.open()
        waitFor { state.channels.isNotEmpty() }
        LiveTvRepository.show(LiveTvFilter.Favourites)
        assertEquals(listOf("Two"), state.shown().map { it.name })
        assertEquals(asked, requests.count { it.path!!.startsWith("/get.php") }, "a fresh playlist is not downloaded again")
    }

    @Test
    fun failuresSayWhyAndLeaveNothingBehind() = runBlocking {
        playlist = { MockResponse().setResponseCode(403) }
        assertEquals(LiveTvProblem.Refused, LiveTvRepository.add(link, "", ""))
        playlist = { MockResponse().setBody("<html>Hello</html>") }
        assertEquals(LiveTvProblem.NotAPlaylist, LiveTvRepository.add(link, "", ""))
        assertEquals(LiveTvProblem.NotAPlaylist, LiveTvRepository.add("hello", "", ""))
        assertTrue(state.playlists.isEmpty())
        assertTrue(files.isEmpty(), "$files")
    }

    @Test
    fun aFailedUpdateKeepsTheChannels() = runBlocking {
        LiveTvRepository.add(link, "Mine", "")
        playlist = { MockResponse().setResponseCode(500) }
        val id = state.playlists.single().id
        LiveTvRepository.refresh(id)
        waitFor { id in state.problems }
        assertEquals(2, state.channels.size)
        playlist = { MockResponse().setBody(Playlist.replace("Two", "Second")) }
        LiveTvRepository.refresh(id)
        waitFor { state.channels.any { it.name == "Second" } }
        assertTrue(state.problems.isEmpty())
    }

    @Test
    fun removingOrForgettingDeletesEverything() = runBlocking {
        LiveTvRepository.add(link, "Mine", "")
        LiveTvRepository.toggleFavourite(state.channels[0].id)
        assertEquals(1, files.size)
        LiveTvRepository.remove(state.playlists.single().id)
        assertEquals(LiveTvLibrary(), state.library)
        assertTrue(files.isEmpty())

        LiveTvRepository.add(link, "Mine", "")
        LiveTvRepository.forgetProfile(1)
        assertTrue(files.isEmpty())
        assertNull(FoldProfileStorage.load(ProfileScopedKey.of("fold_live_tv", 1)))
    }

    @Test
    fun searchNeedsEveryWord() = runBlocking {
        LiveTvRepository.add(link, "Mine", "")
        assertEquals(listOf("Two"), state.shown("tw").map { it.name })
        assertTrue(state.shown("one two").isEmpty())
        LiveTvRepository.show(LiveTvFilter.Group("News"))
        assertEquals(listOf("One"), state.shown().map { it.name })
    }

    @Test
    fun aLiveLaunchCarriesNoLoginOutsideTheLinkAndIsLiveUntilItEnds() = runBlocking {
        LiveTvRepository.add(link, "", "")
        val channel = state.channels[0]
        val launch = LiveTvPlayback.launch(channel, profileId = 1)
        assertTrue(isLiveTvContent(launch.contentType))
        assertFalse("somepass" in launch.copy(sourceUrl = "").toString())
        LiveTvPlayback.begin(launchId = 1, launch.sourceUrl)
        assertTrue(LiveTvPlayback.isLive(channel.streamUrl))
        LiveTvPlayback.begin(launchId = 2, launch.sourceUrl)
        LiveTvPlayback.end(launchId = 1)
        assertTrue(LiveTvPlayback.isLive(channel.streamUrl), "the old player leaves after the new one started on the same link")
        LiveTvPlayback.end(launchId = 2)
        assertFalse(LiveTvPlayback.isPlaying)
        assertNotNull(LiveTvRepository.channel(channel.id))
        Unit
    }

    @Test
    fun aDamagedFileIsNotAPlaylist() = runBlocking {
        playlist = { MockResponse().setBody(cutOff(Playlist)) }
        assertEquals(LiveTvProblem.NotAPlaylist, LiveTvRepository.add(link, "", ""))

        val picked = Uri.parse("content://files/list.m3u.gz")
        shadowOf(context.contentResolver).registerInputStream(picked, cutOff(Playlist).inputStream())
        assertNull(LiveTvFiles.import(context, picked))
        assertTrue(files.isEmpty(), "$files")
    }

    @Test
    fun aDamagedCopyIsDownloadedAgain() = runBlocking {
        LiveTvRepository.add(link, "Mine", "")
        files.single().writeBytes(cutOff(Playlist).readByteArray())
        LiveTvRepository.clearLocalState()
        LiveTvRepository.activate(1)
        LiveTvRepository.open()
        waitFor { state.channels.size == 2 }
    }

    @Test
    fun aDamagedGuideIsAnOrdinaryFailure() = runBlocking {
        guide = { Buffer().write(byteArrayOf(0x1f, 0x8b.toByte(), 0)) }
        val problem = assertFailsWith<LiveTvException> {
            LiveTvFiles.guide(server.url("/xmltv.php").toString(), emptyList(), nowMs = 0, maxAgeMs = 0)
        }
        assertEquals(LiveTvProblem.NotAPlaylist, problem.problem)
    }

    @Test
    fun aPlaylistCannotFillTheMemory() = runBlocking {
        playlist = {
            val lines = (1..80).joinToString("", prefix = "#EXTM3U\n") { "#EXTINF:-1,${"n".repeat(900_000)}\nhttp://tv.test/$it.ts\n" }
            MockResponse().setBody(gzip(lines))
        }
        assertEquals(LiveTvProblem.TooLarge, LiveTvRepository.add(link, "", ""))
        playlist = { MockResponse().setBody(gzip(Playlist.replace("Two", "2".repeat(2 * 1024 * 1024)))) }
        assertEquals(LiveTvProblem.NotAPlaylist, LiveTvRepository.add(link, "", ""))
    }

    @Test
    fun aPageInsteadOfThePlaylistDoesNotReplaceIt() = runBlocking {
        LiveTvRepository.add(link, "Mine", "")
        playlist = { MockResponse().setBody("<html>Log in</html>") }
        val id = state.playlists.single().id
        LiveTvRepository.refresh(id)
        waitFor { state.problems[id] == LiveTvProblem.NotAPlaylist }

        LiveTvRepository.clearLocalState()
        LiveTvRepository.activate(1)
        LiveTvRepository.open()
        waitFor { state.channels.size == 2 }
    }

    @Test
    fun aGroupThatIsGoneShowsAllChannels() = runBlocking {
        LiveTvRepository.add(link, "Mine", "")
        LiveTvRepository.show(LiveTvFilter.Group("Sport"))
        LiveTvRepository.refresh(state.playlists.single().id)
        waitFor { state.busy.isEmpty() }
        assertEquals(LiveTvFilter.Group("Sport"), state.filter)

        playlist = { MockResponse().setBody(Playlist.replace("Sport", "Games")) }
        LiveTvRepository.refresh(state.playlists.single().id)
        waitFor { "Games" in state.groups }
        assertEquals(listOf("One", "Two"), state.shown().map { it.name })
    }

    @Test
    fun anUpdateDoesNotBringBackAPlaylistThatIsGone() = runBlocking {
        val endings = mapOf<String, (String) -> Unit>(
            "removed" to LiveTvRepository::remove,
            "profile deleted" to { LiveTvRepository.forgetProfile(1) },
            "signed out" to {
                FoldProfileStorage.save(ProfileScopedKey.of("fold_live_tv", 1), null)
                LiveTvFiles.wipe(context)
                LiveTvRepository.clearLocalState()
            },
        )
        endings.forEach { (name, end) ->
            LiveTvRepository.activate(1)
            updateDuring(end)
            assertTrue(files.isEmpty(), "$name: $files")
        }
    }

    @Test
    fun anUpdateKeepsThePlaylistOfTheProfileLeftBehind() = runBlocking {
        updateDuring { LiveTvRepository.activate(2) }
        assertEquals(1, files.size)
    }

    /** Adds a playlist and calls [action] with its id while an update of it waits for the server. */
    private suspend fun updateDuring(action: (String) -> Unit) {
        playlist = { MockResponse().setBody(Playlist) }
        assertNull(LiveTvRepository.add(link, "Mine", ""))
        val asked = CountDownLatch(1)
        val answer = CountDownLatch(1)
        playlist = {
            asked.countDown()
            answer.await()
            MockResponse().setBody(Playlist)
        }
        val id = state.playlists.single().id
        LiveTvRepository.refresh(id)
        assertTrue(asked.await(10, TimeUnit.SECONDS))
        action(id)
        answer.countDown()
        Thread.sleep(1_000) // the download ends unseen
    }

    @Test
    fun theFirstChannelsShowWhileTheRestArrives() = runBlocking {
        val long = longPlaylist(channels = 3_000)
        playlist = { MockResponse().setBody(long).throttleBody(long.length / 4L, 500, TimeUnit.MILLISECONDS) }
        assertNull(LiveTvRepository.add(link, "Mine", ""))
        assertTrue(state.channels.size in 200 until 3_000, "${state.channels.size}")
        assertTrue(state.playlists.single().id in state.busy)
        waitFor { state.busy.isEmpty() }
        assertEquals(3_000, state.channels.size)
        assertEquals(1, files.size)
    }

    @Test
    fun aPlaylistThatBreaksOffKeepsItsFirstChannelsAndIsReadAgain() = runBlocking {
        val long = longPlaylist(channels = 20_000)
        playlist = {
            MockResponse().setBody(long).throttleBody(long.length / 4L, 200, TimeUnit.MILLISECONDS)
                .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
        }
        assertNull(LiveTvRepository.add(link, "Mine", ""))
        waitFor { state.problems.values.singleOrNull() == LiveTvProblem.NoConnection && state.busy.isEmpty() }
        assertTrue(state.channels.isNotEmpty())
        assertTrue(files.isEmpty(), "$files")
        playlist = { MockResponse().setBody(Playlist) }
        LiveTvRepository.activate(2)
        LiveTvRepository.activate(1)
        LiveTvRepository.open()
        waitFor { state.channels.map { it.name } == listOf("One", "Two") }
    }

    @Test
    fun aPlaylistRemovedWhileItArrivesLeavesNothing() = runBlocking {
        val long = longPlaylist(channels = 3_000)
        playlist = { MockResponse().setBody(long).throttleBody(long.length / 4L, 200, TimeUnit.MILLISECONDS) }
        LiveTvRepository.add(link, "Mine", "")
        LiveTvRepository.remove(state.playlists.single().id)
        Thread.sleep(1_500)
        assertEquals(LiveTvLibrary(), state.library)
        assertTrue(state.channels.isEmpty() && state.busy.isEmpty())
        assertTrue(files.isEmpty(), "$files")
    }

    @Test
    fun onlyTheChannelsAreStored() = runBlocking {
        playlist = { MockResponse().setBody(Playlist + "#EXTINF:-1,Film\nhttp://tv.test/movie/someuser/somepass/3.mkv\n") }
        LiveTvRepository.add(link, "Mine", "")
        assertFalse("/movie/" in files.single().readText())
        assertEquals(state.channels, LiveTvFiles.read(state.playlists.single().id).channels)
    }

    @Test
    fun aRestartShowsTheSavedGuideWithoutReadingTheFileAgain() = runBlocking {
        LiveTvRepository.add(link, "Mine", "")
        waitFor { !state.guide.isEmpty }
        val folder = File(context.cacheDir, "live_tv_guide")
        waitFor { folder.listFiles().orEmpty().any { it.name.endsWith(".saved") } }
        folder.listFiles().orEmpty().filterNot { it.name.endsWith(".saved") }.forEach { it.delete() }
        val asked = requests.size
        LiveTvRepository.clearLocalState()
        LiveTvRepository.activate(1)
        LiveTvRepository.open()
        waitFor { !state.guide.isEmpty }
        assertEquals("On & now", state.guide.nowOn(state.channels[0], System.currentTimeMillis())?.title)
        assertEquals("After", state.guide.nextOn(state.channels[0], System.currentTimeMillis())?.title)
        Thread.sleep(300)
        assertEquals(asked, requests.size)
        assertNull(LiveTvFiles.savedGuide(server.url("/xmltv.php?username=someuser&password=somepass").toString(), state.channels.take(1)))
    }

    @Test
    fun loadingWaitsForAChannelThatIsStarting() = runBlocking {
        val channel = LiveTvChannel(id = "livetv:1", name = "One", streamUrl = "http://tv.test/1")
        LiveTvPlayback.begin(1, channel.streamUrl)
        val waiting = async(Dispatchers.Default) { LiveTvPlayback.awaitStarted() }
        delay(200)
        assertFalse(waiting.isCompleted)
        LiveTvPlayback.started()
        withTimeout(1_000) { waiting.await() }
        LiveTvPlayback.begin(2, channel.streamUrl)
        LiveTvPlayback.end(1)
        assertNull(withTimeoutOrNull(200) { LiveTvPlayback.awaitStarted() }, "the old player leaves while the new one starts")
        LiveTvPlayback.end(2)
        withTimeout(1_000) { LiveTvPlayback.awaitStarted() }
    }

    @Test
    fun aLearnedStreamTypeIsUsedForLinksLikeIt() {
        fun type(url: String) = LiveTvPlayback.launch(LiveTvChannel(id = "livetv:1", name = "One", streamUrl = url), 1).streamType
        assertNull(type("http://learn.test/u/p/1"))
        LiveTvPlayback.learnType("http://learn.test/u/p/1", isHls = true)
        assertEquals("hls", type("http://learn.test/u/p/2?x=a.b"))
        assertNull(type("http://learn.test/u/p/2.ts"))
        assertNull(type("http://other.test/u/p/2"))
        LiveTvPlayback.learnType("http://learn.test/u/p/2", isHls = false)
        assertNull(type("http://learn.test/u/p/3"))
    }

    private fun longPlaylist(channels: Int) =
        (1..channels).joinToString("", prefix = "#EXTM3U\n") { "#EXTINF:-1 group-title=\"All\",Channel $it\nhttp://tv.test/live/$it.ts\n" }

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "timed out: $state" }
            Thread.sleep(10)
        }
    }

    private fun guideNow(): String {
        val format = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        fun at(minutes: Int) = format.format(Date(System.currentTimeMillis() + minutes * 60_000L))
        return """<?xml version="1.0" encoding="UTF-8"?><tv>
            <channel id="one.test"><display-name>One</display-name></channel>
            <programme start="${at(-30)}" stop="${at(30)}" channel="one.test"><title lang="en">On &amp; now</title><desc>x</desc></programme>
            <programme start="${at(30)}" stop="${at(60)}" channel="one.test"><title>After</title></programme>
            <programme start="${at(30)}" stop="${at(60)}" channel="else.test"><title>Else</title></programme></tv>"""
    }

    /** A gzip file whose download stopped halfway. */
    private fun cutOff(text: String) = gzip(text).let { Buffer().apply { write(it, it.size / 2) } }

    private fun gzip(text: String) = Buffer().also { buffer -> GZIPOutputStream(buffer.outputStream()).use { it.write(text.toByteArray()) } }

    private companion object {
        const val Playlist = """#EXTM3U
#EXTINF:-1 tvg-id="one.test" group-title="News",One
http://tv.test/live/someuser/somepass/1.ts
#EXTINF:-1 group-title="Sport",Two
http://tv.test/live/someuser/somepass/2.ts
"""
    }
}
