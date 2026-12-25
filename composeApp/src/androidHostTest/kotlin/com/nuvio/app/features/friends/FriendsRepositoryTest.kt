package com.nuvio.app.features.friends

import android.app.Application
import com.nuvio.app.core.storage.ProfileScopedKey
import com.nuvio.app.features.party.PartyMedia
import com.nuvio.app.foldable.FoldProfileStorage
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FriendsRepositoryTest {
    private val calls = CopyOnWriteArrayList<Pair<String, JsonObject>>()
    private val headers = CopyOnWriteArrayList<Map<String, List<String>>>()
    private var sharing = false
    private var answer: suspend (String) -> Pair<Int, String> = { 200 to snapshot() }
    private val before = FriendsRepository.api
    private val state get() = FriendsRepository.state.value
    private val names get() = calls.map { it.first }

    private fun snapshot(friend: String = "Mara") = """{"me":{"id":"m","name":"Nuvio","avatar_url":null,"avatar_color":null,"code":"ABCD2345","sharing":$sharing},
        "friends":[{"id":"f","name":"$friend","avatar_url":null,"avatar_color":null,"sharing":true,"parties":2,"seen_ago":12,
        "activity":[{"type":"series","id":"tt1","title":"Show","poster":null,"season":2,"episode":4,"finished":false,"ago":30}]}],
        "received":[],"sent":[],"blocked":[],"invites":[],"added_later":1}"""

    @Before
    fun start() {
        FoldProfileStorage.initialize(RuntimeEnvironment.getApplication())
        listOf(1, 2).forEach { FoldProfileStorage.save(ProfileScopedKey.of("fold_friends_token", it), null) }
        FriendsRepository.clearLocalState()
        FriendsRepository.api = FriendsApi("https://friends.test", "public-key") {
            HttpClient(MockEngine { request ->
                val function = request.url.encodedPath.removePrefix("/rest/v1/rpc/friends_")
                calls += function to Json.parseToJsonElement((request.body as TextContent).text).jsonObject
                headers += request.headers.entries().associate { it.key to it.value }
                if (function == "set_sharing") sharing = calls.last().second.getValue("p_sharing").jsonPrimitive.content == "true"
                val (status, body) = answer(function)
                respond(body, HttpStatusCode.fromValue(status), headersOf(HttpHeaders.ContentType, "application/json"))
            })
        }
        FriendsRepository.activate(1)
    }

    @After
    fun stop() {
        FriendsRepository.clearLocalState()
        FriendsRepository.api = before
    }

    private val media = PartyMedia(type = "movie", metaId = "tt0111161", metaType = "movie", title = "Film")

    @Test
    fun joiningMakesATokenAndSharesNothingUntilAsked() = runBlocking {
        assertFalse(state.joined)
        assertNull(FriendsRepository.join(sharing = false))
        assertEquals(listOf("start"), names)
        val token = calls.single().second.getValue("p_token").jsonPrimitive.content
        assertTrue(Regex("[0-9a-f]{64}").matches(token))
        assertEquals(token, FriendsRepository.key)
        assertEquals("public-key", headers.single().getValue("apikey").single())
        assertFalse(HttpHeaders.Authorization in headers.single())
        assertEquals(4, state.snapshot?.friends?.single()?.activity?.single()?.episode)

        assertFalse(FriendsRepository.report(media, finished = false))
        assertEquals(1, calls.size, "Nothing about playback is sent while sharing is off")
        assertNull(FriendsRepository.setSharing(true))
        answer = { 200 to """{"ok":true}""" }
        assertTrue(FriendsRepository.report(media, finished = false))
        assertFalse(FriendsRepository.report(media.copy(metaId = "m3u:7"), finished = false))
        assertEquals(listOf("start", "set_sharing", "watching"), names)
    }

    @Test
    fun eachProfileIsItsOwnPerson() = runBlocking {
        FriendsRepository.join(sharing = false)
        val first = FriendsRepository.key
        FriendsRepository.activate(2)
        assertFalse(state.joined)
        assertNull(state.snapshot)
        FriendsRepository.join(sharing = false)
        assertNotEquals(first, FriendsRepository.key)
        FriendsRepository.activate(1)
        assertTrue(state.joined)
        assertEquals(first, FriendsRepository.key)
    }

    @Test
    fun anAnswerForAnotherProfileIsDropped() = runBlocking {
        FriendsRepository.join(sharing = false)
        answer = {
            FriendsRepository.activate(2)
            200 to snapshot(friend = "Late")
        }
        FriendsRepository.refresh()
        assertEquals(2, state.profileId)
        assertNull(state.snapshot)
    }

    @Test
    fun aLostConnectionKeepsWhatWasLoaded() = runBlocking {
        FriendsRepository.join(sharing = false)
        listOf(503 to "down", 200 to "<html>paused</html>", 200 to "[]").forEach { reply ->
            answer = { reply }
            assertEquals(FriendsProblem.Network, FriendsRepository.refresh())
            assertEquals("Mara", state.snapshot?.friends?.single()?.name)
            assertEquals(FriendsProblem.Network, state.problem)
        }
        answer = { 200 to snapshot() }
        assertNull(FriendsRepository.refresh())
        assertNull(state.problem)
    }

    @Test
    fun aProfileDeletedElsewhereStartsOver() = runBlocking {
        FriendsRepository.join(sharing = false)
        answer = { 200 to """{"error":"unknown"}""" }
        assertEquals(FriendsProblem.Unknown, FriendsRepository.refresh())
        assertFalse(state.joined)
        assertNull(FriendsRepository.key)
    }

    @Test
    fun aWrongKeyChangesNothingAndARightOneMovesTheProfile() = runBlocking {
        assertEquals(FriendsProblem.Invalid, FriendsRepository.join(sharing = false, key = "nope"))
        assertTrue(calls.isEmpty())
        answer = { 200 to """{"error":"unknown"}""" }
        assertEquals(FriendsProblem.Unknown, FriendsRepository.join(sharing = false, key = "a".repeat(64)))
        assertFalse(state.joined)
        answer = { 200 to snapshot() }
        assertNull(FriendsRepository.join(sharing = false, key = " " + "A".repeat(64) + "\n"))
        assertEquals("a".repeat(64), FriendsRepository.key)
        assertFalse("start" in names, "Moving in must not make a new person")
    }

    @Test
    fun invitesRememberWhoGotOne() = runBlocking {
        FriendsRepository.join(sharing = false)
        answer = { 200 to """{"invited":["f"]}""" }
        assertNull(FriendsRepository.invite("f", "PARTY1", media))
        assertEquals(setOf("f"), state.invited["PARTY1"])
        answer = { 200 to """{"invited":[]}""" }
        assertEquals(FriendsProblem.NotFound, FriendsRepository.invite("g", "PARTY1", media))
        assertEquals(setOf("f"), state.invited["PARTY1"])
    }

    @Test
    fun leavingDeletesOnTheServerFirst() = runBlocking {
        FriendsRepository.join(sharing = false)
        answer = { 503 to "" }
        assertEquals(FriendsProblem.Network, FriendsRepository.leave())
        assertNotNull(FriendsRepository.key, "Without the token the profile could never be deleted")
        answer = { 200 to """{"ok":true}""" }
        assertNull(FriendsRepository.leave())
        assertNull(FriendsRepository.key)
        assertFalse(state.joined)
    }
}
