package com.nuvio.app.features.friends

import android.app.Application
import com.nuvio.app.foldable.FoldProfileStorage
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DiscordRepositoryTest {
    private val token = "Ab-_".repeat(17)
    private val before = DiscordRepository.client
    private var status = HttpStatusCode.NoContent
    private val sent = mutableListOf<Pair<String, String>>()

    @Before
    fun start() {
        FoldProfileStorage.initialize(RuntimeEnvironment.getApplication())
        DiscordRepository.client = {
            HttpClient(MockEngine { request ->
                sent += request.url.toString() to (request.body as TextContent).text
                respond("", status)
            })
        }
        listOf(1, 2).forEach(DiscordRepository::forgetProfile)
        DiscordRepository.activate(1)
    }

    @After
    fun stop() {
        DiscordRepository.client = before
        DiscordRepository.clearLocalState()
    }

    private suspend fun send() = DiscordRepository.send("Join", "@everyone", "Party code: ABC-DEF", "https://nuvio.tv/party/ABCDEF", null)

    @Test
    fun onlyRealWebhooksConnect() {
        listOf(
            "", "https://discord.com/channels/1/2", "http://discord.com/api/webhooks/123456789012345678/$token",
            "https://discord.com.evil.example/api/webhooks/123456789012345678/$token",
            "https://evil.example/https://discord.com/api/webhooks/123456789012345678/$token",
            "https://discord.com/api/webhooks/123456789012345678/$token?x=1", "https://discord.com@evil.example/api/webhooks/123456789012345678/$token",
        ).forEach { assertFalse(DiscordRepository.connect(it), it) }
        assertFalse(DiscordRepository.connected.value)
        assertTrue(DiscordRepository.connect(" https://ptb.discordapp.com/api/v10/webhooks/123456789012345678/$token\n"))
        assertTrue(DiscordRepository.connected.value)
        DiscordRepository.activate(2)
        assertFalse(DiscordRepository.connected.value, "Another profile has its own channel")
    }

    @Test
    fun sendsAnInviteThatPingsNobody() = runBlocking {
        assertEquals(DiscordResult.Gone, send())
        assertTrue(sent.isEmpty())
        DiscordRepository.connect("https://discord.com/api/webhooks/123456789012345678/$token")
        assertEquals(DiscordResult.Sent, send())
        assertEquals("https://discord.com/api/webhooks/123456789012345678/$token", sent.single().first)
        assertTrue("\"allowed_mentions\":{\"parse\":[]}" in sent.single().second)
        status = HttpStatusCode.NotFound
        assertEquals(DiscordResult.Gone, send())
        status = HttpStatusCode.TooManyRequests
        assertEquals(DiscordResult.Failed, send())
    }
}
