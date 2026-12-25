package com.nuvio.app.foldable

import android.app.Application
import android.content.Context
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.nuvio.app.core.ui.NuvioTheme
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import okio.ByteString.Companion.decodeBase64
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlin.time.TimeSource

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SecureDnsTest {
    @get:Rule
    val compose = createComposeRule()

    private val server = MockWebServer()
    private val systemAsked = mutableListOf<String>()
    private val system = Dns { hostname ->
        systemAsked += hostname
        listOf(InetAddress.getByAddress(hostname, byteArrayOf(10, 0, 0, 1)))
    }

    @Before
    fun start() = server.start()

    @After
    fun stop() {
        server.shutdown()
        SecureDnsSettings.set(SecureDns.Off)
    }

    @Test
    fun `off asks the system and never the resolver`() {
        val lookup = SecureDnsLookup(choice = { SecureDns.Off }, resolverFor = { error("no resolver while off") }, system)

        assertEquals("10.0.0.1", lookup.lookup("media.example.com").single().hostAddress)
        assertEquals(listOf("media.example.com"), systemAsked)
    }

    @Test
    fun `a chosen resolver answers over https and the system is not asked`() {
        server.dispatcher = dnsAnswering(byteArrayOf(93, -72, -40, 34))
        val lookup = SecureDnsLookup(choice = { SecureDns.Cloudflare }, resolverFor = { dohAt(server) }, system)

        assertEquals(listOf("93.184.216.34"), lookup.lookup("media.example.com").map { it.hostAddress })
        assertTrue(systemAsked.isEmpty())
        assertTrue(server.requestCount > 0)
    }

    @Test
    fun `a resolver that fails falls back to the system`() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(503)
        }
        val lookup = SecureDnsLookup(choice = { SecureDns.Quad9 }, resolverFor = { dohAt(server) }, system)

        assertEquals("10.0.0.1", lookup.lookup("media.example.com").single().hostAddress)
        assertEquals(listOf("media.example.com"), systemAsked)
    }

    @Test
    fun `a name only the local network knows comes back unknown and goes to the system`() {
        server.dispatcher = dnsAnswering(address = null)
        val lookup = SecureDnsLookup(choice = { SecureDns.Google }, resolverFor = { dohAt(server) }, system)

        assertEquals("10.0.0.1", lookup.lookup("jellyfin.lan").single().hostAddress)
        assertEquals(listOf("jellyfin.lan"), systemAsked)
        val asked = server.requestCount
        assertTrue(asked > 0)

        lookup.lookup("plex.lan")
        assertTrue("an unknown name is an answer, so the resolver is asked again", server.requestCount > asked)
    }

    @Test
    fun `a resolver that never answers is given up on within the timeout`() {
        ServerSocket(0, 50, InetAddress.getLoopbackAddress()).use { silent ->
            val resolver = dnsOverHttps(dohClient(), "http://127.0.0.1:${silent.localPort}/dns-query".toHttpUrl())
            val lookup = SecureDnsLookup(choice = { SecureDns.Cloudflare }, resolverFor = { resolver }, system)

            val started = TimeSource.Monotonic.markNow()
            assertEquals("10.0.0.1", lookup.lookup("media.example.com").single().hostAddress)

            val elapsed = started.elapsedNow()
            assertTrue("fell back after $elapsed", elapsed < DohCallTimeout + 2.seconds)
            assertEquals(listOf("media.example.com"), systemAsked)

            // The real timeout arrives in the shape the back-off expects, so the next lookup skips the resolver.
            val again = TimeSource.Monotonic.markNow()
            lookup.lookup("posters.example.com")
            assertTrue("second lookup took ${again.elapsedNow()}", again.elapsedNow() < 500.milliseconds)
            assertEquals(listOf("media.example.com", "posters.example.com"), systemAsked)
        }
    }

    @Test
    fun `after the resolver could not be reached the system answers until the back-off ends`() {
        val time = TestTimeSource()
        var resolverAsked = 0
        val unreachable = Dns { hostname ->
            resolverAsked++
            throw UnknownHostException(hostname).apply { initCause(SocketTimeoutException("timeout")) }
        }
        val lookup = SecureDnsLookup(choice = { SecureDns.Cloudflare }, resolverFor = { unreachable }, system, time)

        lookup.lookup("a.example.com")
        time += DohBackOff - 1.seconds
        lookup.lookup("b.example.com")
        assertEquals(1, resolverAsked)

        time += 1.seconds
        lookup.lookup("c.example.com")
        assertEquals(2, resolverAsked)
        assertEquals(listOf("a.example.com", "b.example.com", "c.example.com"), systemAsked)
    }

    @Test
    fun `the app's lookups follow the setting as it changes`() {
        SecureDnsStorage.initialize(RuntimeEnvironment.getApplication())
        val resolverAsked = mutableListOf<String>()
        val dns = appDns(
            resolverFor = { choice ->
                Dns { hostname ->
                    resolverAsked += "$choice $hostname"
                    listOf(InetAddress.getByAddress(hostname, byteArrayOf(10, 0, 0, 2)))
                }
            },
            system = system,
        )

        dns.lookup("a.example.com")
        SecureDnsSettings.set(SecureDns.Google)
        dns.lookup("b.example.com")
        SecureDnsSettings.set(SecureDns.Off)
        dns.lookup("c.example.com")

        assertEquals(listOf("a.example.com", "c.example.com"), systemAsked)
        assertEquals(listOf("Google b.example.com"), resolverAsked)
    }

    @Test
    fun `each provider is reached at its own endpoint through fixed addresses with short timeouts`() {
        val expected = mapOf(
            SecureDns.Cloudflare to ("https://cloudflare-dns.com/dns-query" to "1.1.1.1"),
            SecureDns.Google to ("https://dns.google/dns-query" to "8.8.8.8"),
            SecureDns.Quad9 to ("https://dns.quad9.net/dns-query" to "9.9.9.9"),
        )
        expected.forEach { (choice, endpoint) ->
            val resolver = DohResolvers.get(choice) as DnsOverHttps
            assertEquals(endpoint.first, resolver.url.toString())
            assertEquals(endpoint.second, resolver.client.dns.lookup(resolver.url.host).first().hostAddress)
            assertEquals(DohConnectTimeout.inWholeMilliseconds, resolver.client.connectTimeoutMillis.toLong())
            assertEquals(DohCallTimeout.inWholeMilliseconds, resolver.client.callTimeoutMillis.toLong())
        }
    }

    @Test
    fun `the system's own failure still reaches the caller`() {
        val failing = Dns { throw UnknownHostException("no such host") }
        val lookup = SecureDnsLookup(choice = { SecureDns.Cloudflare }, resolverFor = { failing }, failing)

        val error = runCatching { lookup.lookup("missing.example.com") }.exceptionOrNull()
        assertTrue(error is UnknownHostException)
    }

    @Test
    fun `the choice is kept on the device and off clears it`() {
        val context = RuntimeEnvironment.getApplication()
        SecureDnsStorage.initialize(context)
        SecureDnsSettings.set(SecureDns.Quad9)
        assertEquals("Quad9", preferences(context).getString("secure_dns", null))

        SecureDnsStorage.initialize(context)
        assertEquals(SecureDns.Quad9, SecureDnsSettings.state.value)

        SecureDnsSettings.set(SecureDns.Off)
        assertNull(preferences(context).getString("secure_dns", null))
    }

    @Test
    fun `settings show the choice and change it`() {
        SecureDnsStorage.initialize(RuntimeEnvironment.getApplication())
        compose.setContent {
            NuvioTheme { LazyColumn { secureDnsSection(isTablet = false) } }
        }

        compose.onNodeWithText("NETWORK").assertIsDisplayed()
        compose.onNodeWithText("Secure DNS").performClick()
        compose.onNodeWithText("The device's DNS, including its Private DNS setting.").assertIsDisplayed()
        compose.onAllNodesWithText("encrypted lookups for the app's web requests", substring = true).assertCountEquals(1)
        compose.onNodeWithText("Cloudflare").performClick()

        assertEquals(SecureDns.Cloudflare, SecureDnsSettings.state.value)
        compose.onNodeWithText("Secure DNS").assertIsDisplayed()
        compose.onNodeWithText("Cloudflare").assertIsDisplayed()
    }

    private fun preferences(context: Context) = context.getSharedPreferences("nuvio_fold_network", Context.MODE_PRIVATE)

    private fun dohAt(server: MockWebServer): Dns = dnsOverHttps(OkHttpClient(), server.url("/dns-query"))

    /**
     * A DNS-over-HTTPS endpoint (RFC 8484, GET) that answers A queries with [address], AAAA queries with nothing, and
     * every query with "no such name" (NXDOMAIN) when [address] is null.
     */
    private fun dnsAnswering(address: ByteArray?) = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val query = checkNotNull(request.requestUrl?.queryParameter("dns")?.decodeBase64()).toByteArray()
            val type = ((query[query.size - 4].toInt() and 0xFF) shl 8) or (query[query.size - 3].toInt() and 0xFF)
            val record = address?.takeIf { type == TYPE_A }
            val message = Buffer()
                .write(query, 0, 2) // the query's id
                .writeShort(if (address == null) 0x8183 else 0x8180) // a response; NXDOMAIN or no error
                .writeShort(1).writeShort(if (record != null) 1 else 0).writeShort(0).writeShort(0)
                .write(query, 12, query.size - 12) // the question
            if (record != null) {
                message.writeShort(0xC00C) // the name, pointing at the question's
                    .writeShort(TYPE_A).writeShort(1).writeInt(60).writeShort(record.size)
                    .write(record)
            }
            return MockResponse().setHeader("Content-Type", "application/dns-message").setBody(message)
        }
    }

    private companion object {
        const val TYPE_A = 1
    }
}
