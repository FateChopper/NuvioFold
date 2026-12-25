package com.nuvio.app.features.friends

import com.nuvio.app.features.party.PartyMedia
import com.nuvio.app.features.party.PartySource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FriendsModelsTest {
    private fun movie(id: String, ago: Long = 0, finished: Boolean = false) = FriendMedia("movie", id, id, ago = ago, finished = finished)

    private fun friend(name: String, vararg activity: FriendMedia, seenAgo: Long? = null, parties: Int = 0) =
        Friend(id = name, name = name, sharing = true, seenAgo = seenAgo, parties = parties, activity = activity.toList())

    private fun media(id: String, type: String = "movie", poster: String? = null) =
        PartyMedia(type = type, metaId = id, metaType = type, title = "Title", poster = poster)

    @Test
    fun onlyPublicCatalogueTitlesLeaveTheDevice() {
        assertEquals("movie", media("tt0111161").toFriendMedia()?.type)
        assertEquals("series", media("tmdb:1399", "series").toFriendMedia()?.type)
        listOf("m3u:channel-1", "plex:12/34", "file:///movie.mkv", "tt12", "tt0111161/../x", "http://tt0111161", "")
            .forEach { assertNull(media(it).toFriendMedia(), it) }
        assertNull(media("tt0111161", "tv").toFriendMedia())
        assertNull(media("tt0111161").copy(title = " ").toFriendMedia())
    }

    @Test
    fun hiddenAndAdultTitlesStayPrivate() {
        val adult = listOf("https://adult.example/manifest.json")
        val film = media("tt0111161")
        assertFalse(isPrivateTitle(film, emptySet(), adult))
        assertTrue(isPrivateTitle(film, setOf("tt0111161"), adult))
        assertTrue(isPrivateTitle(film.copy(source = PartySource(addonId = "addon:x:https://adult.example/manifest.json")), emptySet(), adult))
        assertFalse(isPrivateTitle(film.copy(source = PartySource(addonId = "addon:x:https://other.example/manifest.json")), emptySet(), adult))
    }

    @Test
    fun postersNeverCarryKeysOrReachOtherServers() {
        assertEquals("https://image.tmdb.org/t/p/w500/a.jpg", publicPoster("https://image.tmdb.org/t/p/w500/a.jpg"))
        listOf(
            "https://image.tmdb.org/a.jpg?api_key=secret", "http://image.tmdb.org/a.jpg", "https://posters.example/key/a.jpg",
            "https://image.tmdb.org.evil.example/a.jpg", "https://image.tmdb.org@evil.example/a.jpg", "https://image.tmdb.org\\@evil.example/a.jpg",
            "https://image.tmdb.org:81/a.jpg", null,
        ).forEach { assertNull(publicPoster(it), it) }
        assertEquals("https://images.metahub.space/poster/medium/tt0111161/img", posterOf("tt0111161", "https://evil.example/a.jpg"))
        assertNull(posterOf("tmdb:5", null))
    }

    @Test
    fun recommendsWhatSeveralFriendsWatchedLatelyAndSkipsWhatWasSeen() {
        val day = 24 * 60 * 60L
        val picks = pickFromFriends(
            listOf(
                friend("Mara", movie("both", 2 * day), movie("seen", 0), movie("old", 25 * day)),
                friend("Theo", movie("both", day), movie("new", 60)),
            ),
            seen = setOf("seen"),
        )
        assertEquals(listOf("both", "new", "old"), picks.map { it.media.id })
        assertEquals(listOf("Mara", "Theo"), picks.first().friends.map { it.name })
    }

    @Test
    fun aFriendWithTheSameTasteCountsForMore() {
        val picks = pickFromFriends(
            listOf(friend("Stranger", movie("a", 0)), friend("Twin", movie("b", 0), movie("x", 0), movie("y", 0))),
            seen = setOf("x", "y"),
        )
        assertEquals(listOf("b", "a"), picks.map { it.media.id })
    }

    @Test
    fun suggestsFriendsWhoAreHereAndFollowTheTitle() {
        val suggestions = suggestForParty(
            listOf(
                friend("Quiet"),
                friend("Together", parties = 3),
                friend("Online", seenAgo = 10),
                friend("Following", movie("tt1", ago = 9000), seenAgo = 10),
                friend("Finished", movie("tt1", ago = 9000, finished = true)),
            ),
            mediaId = "tt1",
        )
        assertEquals(listOf("Following", "Online", "Together", "Quiet", "Finished"), suggestions.map { it.friend.name })
        assertEquals(
            listOf(PartyReason.WatchingThis, PartyReason.Online, PartyReason.WatchedTogether, PartyReason.None, PartyReason.None),
            suggestions.map { it.reason },
        )
    }

    @Test
    fun readsACodeFromWhatWasTypedOrPasted() {
        assertEquals("ABCD-2345", formatTyped("abcd 2345"))
        assertEquals("ABCD-2345", formatTyped("Add me. My friend code is ABCD-2345: ${friendLink("ABCD2345")}"))
        assertEquals("ABC", formatTyped("abc"))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun reportsRealWatchingAndTheEndOnce() = runTest {
        var moment = PlaybackMoment(playing = false, positionMs = 0, durationMs = 6_000_000)
        val reports = mutableListOf<Boolean>()
        var works = false
        val job = launch { followPlayback({ moment }) { finished -> reports += finished; works } }

        advanceTimeBy(600_000)
        assertTrue(reports.isEmpty(), "Paused time isn't watching")

        moment = moment.copy(playing = true)
        advanceTimeBy(121_000)
        assertEquals(listOf(false), reports)
        works = true
        advanceTimeBy(60_000)
        assertEquals(listOf(false, false), reports, "A failed report is tried again after a minute")
        advanceTimeBy(290_000)
        assertEquals(2, reports.size)
        advanceTimeBy(15_000)
        assertEquals(3, reports.size)

        moment = moment.copy(positionMs = 5_500_000)
        advanceTimeBy(600_000)
        assertEquals(listOf(false, false, false, true), reports)
        assertFalse(job.isActive)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun skippingToTheEndIsNotWatching() = runTest {
        val reports = mutableListOf<Boolean>()
        val job = launch { followPlayback({ PlaybackMoment(true, 5_990_000, 6_000_000) }) { reports += it; true } }
        advanceTimeBy(100_000)
        assertTrue(reports.isEmpty())
        job.cancel()
    }
}
