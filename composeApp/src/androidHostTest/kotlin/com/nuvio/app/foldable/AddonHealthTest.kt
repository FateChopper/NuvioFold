package com.nuvio.app.foldable

import android.app.Application
import android.content.Context
import com.nuvio.app.core.storage.AccountDefaultsWipeKeys
import com.nuvio.app.core.storage.PlatformLocalAccountDataCleaner
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.AddonStorage
import com.nuvio.app.features.addons.fetchAddonResponseText
import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.profiles.MAX_PROFILES
import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException

/** N10: per-addon timeouts and the session's addon health, in virtual time and against a MockWebServer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AddonHealthTest {
    @BeforeTest
    fun initialize() {
        val context = RuntimeEnvironment.getApplication()
        FoldProfileStorage.initialize(context)
        PlatformLocalAccountDataCleaner.initialize(context)
        ProfileRepository.selectProfile(1)
        reset()
    }

    @AfterTest
    fun reset() {
        PlatformLocalAccountDataCleaner.wipe()
        AddonTimeouts.clearLocalState()
        AddonHealth.clearLocalState()
        AddonHealth.timeSource = TimeSource.Monotonic
        ProfileRepository.selectProfile(1)
    }

    @Test
    fun `the default timeout keeps today's behaviour and only marks a long answer slow`() = virtualTime {
        assertEquals("ok", AddonHealth.trackAddon("a") { delay(40_000); "ok" })
        assertEquals(listOf(AddonRequestOutcome(40_000, failed = false)), AddonHealth.outcomes.value["a"])
        assertEquals(AddonHealthStatus.Slow(40_000), addonHealthStatus(AddonHealth.outcomes.value["a"]!!, AddonTimeout.Default))
    }

    @Test
    fun `an addon's timeout cuts it short and never holds back another addon`() = virtualTime {
        AddonTimeouts.set("slow", AddonTimeout.Seconds10)
        val slow = async { runCatching { AddonHealth.trackAddon("slow") { delay(12_000); "late" } } }
        val fast = async { AddonHealth.trackAddon("fast") { delay(2_000); "fast" }.also { assertEquals(2_000, currentTime) } }

        assertEquals("fast", fast.await())
        val error = slow.await().exceptionOrNull()
        assertTrue(error is AddonTimeoutException, "a timeout is an addon failure, not a cancellation: $error")
        assertEquals("No answer within 10 s.", error.message)
        assertEquals(10_000, currentTime)
        assertEquals(listOf(AddonRequestOutcome(10_000, failed = true)), AddonHealth.outcomes.value["slow"])
    }

    @Test
    fun `a request past its timeout is cancelled and its connection closed`() = runBlocking {
        silentServer { url, _, closed ->
            AddonTimeouts.set("silent", AddonTimeout.Seconds5)
            val started = TimeSource.Monotonic.markNow()
            assertFailsWith<AddonTimeoutException> { AddonHealth.trackAddon("silent") { httpGetText(url) } }
            withTimeout(2_000) { closed.await() }
            assertTrue(started.elapsedNow() < 7.seconds, "closed ${started.elapsedNow()} after the start, not at the client's 60 s")
            assertTrue(AddonHealth.outcomes.value["silent"]!!.single().failed)
        }
    }

    @Test
    fun `cancelling the caller cancels its request, closes the connection and counts nothing`() = runBlocking {
        silentServer { url, accepted, closed ->
            val caller = launch(Dispatchers.Default) { AddonHealth.trackAddon("silent") { httpGetText(url) } }
            withTimeout(5_000) { accepted.await() }
            withTimeout(2_000) {
                caller.cancelAndJoin()
                closed.await()
            }
            assertTrue(AddonHealth.outcomes.value.isEmpty())
        }
    }

    @Test
    fun `cancelled and untracked requests are not counted, and only the last five are kept`() = virtualTime {
        val cancelled = launch { AddonHealth.trackAddon("a") { delay(5_000); "never" } }
        delay(1_000)
        cancelled.cancel()
        assertEquals("plain", AddonHealth.trackAddon(null) { "plain" })
        advanceUntilIdle()
        assertTrue(AddonHealth.outcomes.value.isEmpty())

        repeat(7) { i -> AddonHealth.trackAddon("a") { delay(i * 1_000L); "ok" } }
        assertEquals((2..6).map { AddonRequestOutcome(it * 1_000L, failed = false) }, AddonHealth.outcomes.value["a"])
    }

    @Test
    fun `failing beats slow, and a fine addon shows nothing`() {
        val ok = AddonRequestOutcome(1_000, failed = false)
        val slow = AddonRequestOutcome(9_000, failed = false)
        val failed = AddonRequestOutcome(500, failed = true)
        assertEquals(AddonHealthStatus.Failing(2, 3), addonHealthStatus(listOf(failed, ok, failed), AddonTimeout.Seconds10))
        assertNull(addonHealthStatus(listOf(failed, ok), AddonTimeout.Seconds10), "half failed is not failing")
        assertEquals(AddonHealthStatus.Slow(9_000), addonHealthStatus(listOf(slow, slow, ok), AddonTimeout.Seconds15))
        assertNull(addonHealthStatus(listOf(slow, ok, ok), AddonTimeout.Seconds15))
        assertNull(addonHealthStatus(listOf(slow, slow), AddonTimeout.Seconds30), "9 s is not slow for 30 s")
        assertNull(addonHealthStatus(emptyList(), AddonTimeout.Default))
    }

    @Test
    fun `timeouts are kept per profile and go with the profile and at sign-out`() {
        AddonTimeouts.set("a", AddonTimeout.Seconds15)
        ProfileRepository.selectProfile(2)
        assertEquals(AddonTimeout.Default, AddonTimeouts.timeoutFor(2, "a"))
        AddonTimeouts.set("a", AddonTimeout.Seconds5)
        AddonTimeouts.clearLocalState()
        assertEquals(AddonTimeout.Seconds15, AddonTimeouts.timeoutFor(1, "a"), "read back from storage")
        assertEquals("""{"a":5}""", stored(2), "only addon ids and seconds are stored")

        AddonTimeouts.set("a", AddonTimeout.Default)
        assertNull(stored(2), "Default stores nothing")
        AddonTimeouts.forgetProfile(1)
        assertNull(stored(1))
        assertEquals(AddonTimeout.Default, AddonTimeouts.timeoutFor(1, "a"))
        assertTrue("fold_addon_timeouts_$MAX_PROFILES" in AccountDefaultsWipeKeys.keys(MAX_PROFILES), "iOS wipes them")
    }

    @Test
    fun `addon requests are counted under their addon, and nothing about the request is kept`() = runBlocking {
        MockWebServer().use { server ->
            server.dispatcher = TwoAddons()
            server.start()
            val good = server.url("/good/token123/manifest.json").toString()
            val bad = server.url("/bad/manifest.json").toString()
            val context = RuntimeEnvironment.getApplication()
            context.getSharedPreferences("nuvio_addons", Context.MODE_PRIVATE).edit().clear().commit()
            AddonStorage.initialize(context)
            AddonRepository.clearLocalState()
            AddonStorage.saveInstalledAddonUrls(ProfileRepository.activeProfileId, listOf(good, bad))
            AddonRepository.initialize()
            withTimeout(5_000) { AddonRepository.uiState.first { state -> state.addons.size == 2 && state.addons.all { it.manifest != null } } }
            AddonHealth.clearLocalState()
            try {
                val goodStreams = server.url("/good/token123/stream/movie/tt1.json?secret=1").toString()
                assertEquals("""{"streams":[]}""", fetchAddonResponseText(goodStreams))
                assertFailsWith<IllegalStateException> { fetchAddonResponseText(server.url("/bad/stream/movie/tt1.json").toString()) }
                fetchAddonResponseText(server.url("/elsewhere/x.json").toString())

                val health = AddonHealth.outcomes.value
                assertEquals(setOf("good", "bad"), health.keys, "unknown hosts are not counted")
                assertFalse(health["good"]!!.single().failed)
                assertTrue(health["bad"]!!.single().failed)
                assertFalse(health.toString().contains("token123") || health.toString().contains("secret"))
            } finally {
                AddonRepository.clearLocalState()
            }
        }
    }

    /** Runs [test] on virtual time, with addon health on the same clock. */
    private fun virtualTime(test: suspend TestScope.() -> Unit) = runTest {
        AddonHealth.timeSource = testScheduler.timeSource
        test()
    }

    /** Runs [test] against a server that takes one request and never answers; `closed` completes when the client hangs up. */
    private suspend fun silentServer(
        test: suspend (url: String, accepted: CompletableDeferred<Unit>, closed: CompletableDeferred<Unit>) -> Unit,
    ) {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            val accepted = CompletableDeferred<Unit>()
            val closed = CompletableDeferred<Unit>()
            thread(isDaemon = true) {
                server.accept().use { socket ->
                    socket.soTimeout = 15_000
                    accepted.complete(Unit)
                    val read = runCatching { while (socket.getInputStream().read() != -1) Unit }
                    if (read.exceptionOrNull() !is SocketTimeoutException) closed.complete(Unit)
                }
            }
            test("http://127.0.0.1:${server.localPort}/stream/movie/tt1.json", accepted, closed)
        }
    }

    private fun stored(profile: Int): String? = RuntimeEnvironment.getApplication()
        .getSharedPreferences(FoldProfileStorage.PreferencesName, Context.MODE_PRIVATE)
        .getString("fold_addon_timeouts_$profile", null)

    /** "good" answers every stream request, "bad" fails them; anything else is a stranger's 200. */
    private class TwoAddons : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.requestUrl?.encodedPath.orEmpty()
            val id = path.substringAfter("/").substringBefore("/")
            return when {
                path.endsWith("/manifest.json") -> json(
                    """{"id":"$id","name":"$id","description":"","version":"1","resources":["stream"],"types":["movie"]}""",
                )
                id == "bad" -> MockResponse().setResponseCode(500).setHeader("Cache-Control", "no-store")
                else -> json("""{"streams":[]}""")
            }
        }

        private fun json(body: String) = MockResponse()
            .setHeader("Content-Type", "application/json")
            .setHeader("Cache-Control", "no-store")
            .setBody(body)
    }
}
