package com.nuvio.app.foldable.screens

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.AppEnvironment
import com.nuvio.app.features.friends.DiscordRepository
import com.nuvio.app.features.friends.Friend
import com.nuvio.app.features.friends.FriendInvite
import com.nuvio.app.features.friends.FriendMedia
import com.nuvio.app.features.friends.FriendsApi
import com.nuvio.app.features.friends.FriendsContent
import com.nuvio.app.features.friends.FriendsMe
import com.nuvio.app.features.friends.FriendsRepository
import com.nuvio.app.features.friends.FriendsSnapshot
import com.nuvio.app.features.friends.FriendsUiState
import com.nuvio.app.features.party.ActiveParty
import com.nuvio.app.features.party.PartyContent
import com.nuvio.app.features.party.PartyMedia
import com.nuvio.app.features.party.PartyMember
import com.nuvio.app.features.party.PartyPage
import com.nuvio.app.foldable.FoldProfileStorage
import com.nuvio.app.foldable.glass.FoldPageGlass
import com.nuvio.app.core.storage.ProfileScopedKey
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals

/** The friends page and the invites inside a watch party. Writes `all-friends*_<device>.png`. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FoldFriendsTest(private val device: FoldDevice) {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    private val api = FriendsRepository.api

    @After
    fun reset() {
        DiscordRepository.forgetProfile(1)
        FriendsRepository.clearLocalState()
        FriendsRepository.api = api
    }

    @Test
    fun friendsPage() = page("friends", check = {
        compose.onNodeWithText("Watching The Bear S2 E4").assertExists()
        compose.onNodeWithText("Mara and Theo").assertExists()
        compose.onNodeWithText("K7MP-2QXR").assertExists()
    }) { FriendsContent(FriendsUiState(1, joined = true, snapshot = FixtureFriends), emptySet(), "", {}, { _, _, _, _ -> }, {}) }

    @Test
    fun intro() = page("friends-intro", check = { compose.onNodeWithText("Get started").assertExists() }) {
        FriendsContent(FriendsUiState(1), emptySet(), "", {}, { _, _, _, _ -> }, {})
    }

    @Test
    fun partySuggestsFriendsAndInvitesThem() {
        val sent = CopyOnWriteArrayList<String>()
        FriendsRepository.api = FriendsApi("https://friends.test", "key") {
            HttpClient(MockEngine { request ->
                val function = request.url.encodedPath.substringAfterLast("friends_")
                sent += function
                respond(if (function == "invite") """{"invited":["1"]}""" else Json.encodeToString(FixtureFriends))
            })
        }
        page("friends-party", before = {
            FoldProfileStorage.initialize(RuntimeEnvironment.getApplication())
            FoldProfileStorage.save(ProfileScopedKey.of("fold_friends_token", 1), null)
            FriendsRepository.activate(1)
            runBlocking { FriendsRepository.join(sharing = false) }
            DiscordRepository.connect("https://discord.com/api/webhooks/123456789012345678/" + "a".repeat(68))
        }, check = {
            assertEquals(3, compose.onAllNodesWithText("Invite").fetchSemanticsNodes().size)
            compose.onNodeWithText("Watching this too").assertExists()
            compose.onNodeWithText("Send invite to Discord").assertExists()
            compose.onAllNodesWithText("Invite")[0].performScrollTo()
            advance(700)
            compose.onAllNodesWithText("Invite")[0].performClick()
            repeat(40) {
                advance(100)
                if (compose.onAllNodesWithText("Invited").fetchSemanticsNodes().isEmpty()) Thread.sleep(50)
            }
            assertEquals("invite", sent.last())
            compose.onNodeWithText("Invited").assertExists()
        }) {
            val media = PartyMedia("series", "tt14452776", "series", season = 2, episode = 5, title = "The Bear")
            val members = listOf(PartyMember(id = "0", displayName = "Costa"))
            PartyPage({}) {
                Box(Modifier.verticalScroll(rememberScrollState())) { PartyContent(ActiveParty("p", "FOLD26", "0", "0", members, emptyMap(), media, 3, true), {}) }
            }
        }
    }

    private fun page(screen: String, before: () -> Unit = {}, check: FoldWindow.() -> Unit, content: @Composable () -> Unit) =
        FoldWindow(compose, publisher, device).use { window ->
            window.warmUpGraphics()
            initializeAppPlatforms()
            before()
            window.show { AppEnvironment { FoldPageGlass { Box(Modifier.fillMaxSize()) { content() } } } }
            window.advance(1_500)
            window.capture("all-$screen")
            window.check()
        }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun devices() = listOf(FoldDevice.FoldInnerFlat, FoldDevice.FoldCover, FoldDevice.FoldInnerBook)
    }
}

private const val Hour = 60 * 60L
private val Friends = listOf(
    Friend(
        "1", "Mara", avatarColor = "#7A4DD8", sharing = true, parties = 3, seenAgo = 20,
        activity = listOf(
            FriendMedia("series", "tt14452776", "The Bear", season = 2, episode = 4, ago = 60),
            FriendMedia("movie", "tt15239678", "Dune: Part Two", finished = true, ago = 30 * Hour),
        ),
    ),
    Friend(
        "2", "Theo", avatarColor = "#1E8E6E", sharing = true, seenAgo = 4 * Hour,
        activity = listOf(
            FriendMedia("movie", "tt15239678", "Dune: Part Two", finished = true, ago = 5 * Hour),
            FriendMedia("movie", "tt6710474", "Everything Everywhere All at Once", finished = true, ago = 80 * Hour),
        ),
    ),
    Friend("3", "Ines", avatarColor = "#C2553B"),
)
internal val FixtureFriends = FriendsSnapshot(
    me = FriendsMe("0", "Costa", code = "K7MP2QXR", sharing = true),
    friends = Friends,
    received = listOf(Friend("4", "Jonah", avatarColor = "#356AC3")),
    invites = listOf(FriendInvite("i", Friends[0], "FOLD26", "series", "tt14452776", "The Bear", season = 2, episode = 5)),
)
