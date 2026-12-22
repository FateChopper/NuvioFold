package com.nuvio.app.foldable

import com.nuvio.app.features.player.PlayerLaunch
import com.nuvio.app.features.player.PlayerLaunchStore
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class MiniPlayerSessionTest {
    private val launch = PlayerLaunch(
        profileId = 1,
        title = "Example Show",
        sourceUrl = "https://example.invalid/video.mkv",
        streamTitle = "1080p",
        providerName = "Example",
        parentMetaId = "tt0000001",
        parentMetaType = "series",
        videoId = "tt0000001:1:2",
        initialPositionMs = 30_000L,
    )

    private fun progress(positionMs: Long, durationMs: Long) = WatchProgressEntry(
        contentType = "series",
        parentMetaId = launch.parentMetaId,
        parentMetaType = launch.parentMetaType,
        videoId = launch.videoId!!,
        title = launch.title,
        lastPositionMs = positionMs,
        durationMs = durationMs,
        lastUpdatedEpochMs = 0L,
    )

    @AfterTest
    fun clearSession() {
        MiniPlayerSession.dismiss()
        MiniPlayerSession.forgetAccount()
    }

    @Test
    fun restoreStoresTheLaunchAtThePositionReturnsItsRouteAndClearsTheItem() {
        MiniPlayerSession.show(MiniPlayerItem(launch, positionMs = 120_000L, durationMs = 600_000L))

        val route = assertNotNull(MiniPlayerSession.restore())

        assertEquals(launch.title, route.title)
        assertEquals(120_000L, assertNotNull(PlayerLaunchStore.get(route.launchId)).initialPositionMs)
        assertNull(MiniPlayerSession.item.value)
    }

    @Test
    fun restoreIsNullWhenEmpty() {
        assertNull(MiniPlayerSession.restore())
    }

    @Test
    fun dismissClearsTheItem() {
        MiniPlayerSession.show(MiniPlayerItem(launch, positionMs = 120_000L, durationMs = null))

        MiniPlayerSession.dismiss()

        assertNull(MiniPlayerSession.item.value)
    }

    @Test
    fun itemOnExitUsesTheProgressPositionOverTheLaunchPosition() {
        val item = assertNotNull(miniPlayerItemOnExit(launch, progress(positionMs = 200_000L, durationMs = 600_000L)))

        assertEquals(200_000L, item.positionMs)
        assertEquals(600_000L, item.durationMs)
    }

    @Test
    fun itemOnExitFallsBackToTheLaunchPositionWithAnUnknownDuration() {
        val item = assertNotNull(miniPlayerItemOnExit(launch, progress = null))

        assertEquals(30_000L, item.positionMs)
        assertNull(item.durationMs)
    }

    @Test
    fun itemOnExitIsNullBelowTenSeconds() {
        assertNull(miniPlayerItemOnExit(launch, progress(positionMs = 9_000L, durationMs = 600_000L)))
        assertNotNull(miniPlayerItemOnExit(launch, progress(positionMs = 10_000L, durationMs = 600_000L)))
    }

    @Test
    fun itemOnExitIsNullAtNinetyFivePercent() {
        assertNull(miniPlayerItemOnExit(launch, progress(positionMs = 570_000L, durationMs = 600_000L)))
        assertNotNull(miniPlayerItemOnExit(launch, progress(positionMs = 569_000L, durationMs = 600_000L)))
    }

    @Test
    fun itemOnExitIsNullWhenTheEntryIsMarkedCompleted() {
        assertNull(miniPlayerItemOnExit(launch, progress(positionMs = 552_000L, durationMs = 600_000L).copy(isCompleted = true)))
    }

    /** Autoplay or the episodes panel switched to S1E3 in place; the player wrote that live launch back on dispose. */
    @Test
    fun playerExitAfterAUserBackOffersTheLiveLaunchNotTheRoutesOriginal() {
        val launchId = PlayerLaunchStore.put(launch)
        val nextEpisode = launch.copy(videoId = "tt0000001:1:3", episodeNumber = 3, sourceUrl = "https://example.invalid/e3.mkv")
        PlayerLaunchStore.update(launchId) { nextEpisode }
        val asked = mutableListOf<String?>()

        MiniPlayerSession.markUserBack(launchId)
        MiniPlayerSession.onPlayerExit(launchId) { live ->
            asked += live.videoId
            progress(positionMs = 200_000L, durationMs = 600_000L).copy(videoId = live.videoId!!)
        }

        val item = assertNotNull(MiniPlayerSession.item.value)
        assertEquals(listOf<String?>("tt0000001:1:3"), asked)
        assertEquals(nextEpisode, item.launch)
        assertEquals(200_000L, item.positionMs)
    }

    @Test
    fun playerExitWithoutAUserBackShowsNothing() {
        val launchId = PlayerLaunchStore.put(launch)

        MiniPlayerSession.onPlayerExit(launchId) { progress(positionMs = 200_000L, durationMs = 600_000L) }

        assertNull(MiniPlayerSession.item.value)
    }

    /** The error dialog's dismiss goes through the same back, then calls dismiss() before the player is disposed. */
    @Test
    fun playerExitAfterAnErrorDismissShowsNothing() {
        val launchId = PlayerLaunchStore.put(launch)

        MiniPlayerSession.markUserBack(launchId)
        MiniPlayerSession.dismiss()
        MiniPlayerSession.onPlayerExit(launchId) { progress(positionMs = 200_000L, durationMs = 600_000L) }

        assertNull(MiniPlayerSession.item.value)
    }

    @Test
    fun activeProfileChangeDismissesACardOfAnotherProfile() {
        MiniPlayerSession.show(MiniPlayerItem(launch, positionMs = 120_000L, durationMs = null))

        MiniPlayerSession.onActiveProfile(2)

        assertNull(MiniPlayerSession.item.value)
    }

    @Test
    fun activeProfileOfTheCardKeepsIt() {
        val item = MiniPlayerItem(launch, positionMs = 120_000L, durationMs = null)
        MiniPlayerSession.show(item)

        MiniPlayerSession.onActiveProfile(1)

        assertEquals(item, MiniPlayerSession.item.value)
    }

    /** The profile switched while the player was still closing from the user's back. */
    @Test
    fun activeProfileChangeDropsAPendingBackOfAnotherProfile() {
        val launchId = PlayerLaunchStore.put(launch)

        MiniPlayerSession.markUserBack(launchId)
        MiniPlayerSession.onActiveProfile(2)
        MiniPlayerSession.onPlayerExit(launchId) { progress(positionMs = 200_000L, durationMs = 600_000L) }

        assertNull(MiniPlayerSession.item.value)
    }

    @Test
    fun activeProfileOfAPendingBackKeepsIt() {
        val launchId = PlayerLaunchStore.put(launch)

        MiniPlayerSession.markUserBack(launchId)
        MiniPlayerSession.onActiveProfile(1)
        MiniPlayerSession.onPlayerExit(launchId) { progress(positionMs = 200_000L, durationMs = 600_000L) }

        assertNotNull(MiniPlayerSession.item.value)
    }

    @Test
    fun activeProfileOnAnEmptySessionLeavesItEmpty() {
        MiniPlayerSession.onActiveProfile(2)

        assertNull(MiniPlayerSession.item.value)
    }

    @Test
    fun theSameAccountAgainKeepsTheCard() {
        val item = MiniPlayerItem(launch, positionMs = 120_000L, durationMs = null)
        MiniPlayerSession.onAccount("a")
        MiniPlayerSession.show(item)

        MiniPlayerSession.onAccount("a")

        assertEquals(item, MiniPlayerSession.item.value)
    }

    @Test
    fun anotherAccountDismissesTheCard() {
        MiniPlayerSession.onAccount("a")
        MiniPlayerSession.show(MiniPlayerItem(launch, positionMs = 120_000L, durationMs = null))

        MiniPlayerSession.onAccount("b")

        assertNull(MiniPlayerSession.item.value)
    }

    @Test
    fun signingOutDismissesTheCard() {
        MiniPlayerSession.onAccount("a")
        MiniPlayerSession.show(MiniPlayerItem(launch, positionMs = 120_000L, durationMs = null))

        MiniPlayerSession.onAccount(null)

        assertNull(MiniPlayerSession.item.value)
    }

    /** The first value is the account the app started with, signed in or not. */
    @Test
    fun theFirstAccountOnlyRecordsIt() {
        val item = MiniPlayerItem(launch, positionMs = 120_000L, durationMs = null)
        MiniPlayerSession.show(item)
        MiniPlayerSession.onAccount("b")
        assertEquals(item, MiniPlayerSession.item.value)

        MiniPlayerSession.forgetAccount()
        MiniPlayerSession.onAccount(null)
        assertEquals(item, MiniPlayerSession.item.value)
    }

    /** The account changed while the player was still closing from the user's back. */
    @Test
    fun anAccountChangeDropsAPendingBack() {
        val launchId = PlayerLaunchStore.put(launch)
        MiniPlayerSession.onAccount("a")

        MiniPlayerSession.markUserBack(launchId)
        MiniPlayerSession.onAccount("b")
        MiniPlayerSession.onPlayerExit(launchId) { progress(positionMs = 200_000L, durationMs = 600_000L) }

        assertNull(MiniPlayerSession.item.value)
    }
}
