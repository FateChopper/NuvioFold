package com.nuvio.app.foldable

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.storage.AccountDefaultsWipeKeys
import com.nuvio.app.core.storage.PlatformLocalAccountDataCleaner
import com.nuvio.app.core.ui.NuvioContinueWatchingActionSheet
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.player.PlayerPlaybackSnapshot
import com.nuvio.app.features.profiles.MAX_PROFILES
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.watched.WatchedItem
import com.nuvio.app.features.watched.WatchedRepository
import com.nuvio.app.features.watched.WatchedStorage
import com.nuvio.app.features.watchprogress.ContinueWatchingItem
import com.nuvio.app.features.watchprogress.WatchProgressPlaybackSession
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import com.nuvio.app.features.watchprogress.WatchProgressStorage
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** N5: "Hide this episode" and "Drop show", per profile on this device, with undo, on the real storage. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class UpNextHidesTest {
    @get:Rule
    val compose = createComposeRule()

    private val nextUp = card(season = 2, episode = 5, isNextUp = true)
    private val laterNextUp = card(season = 2, episode = 6, isNextUp = true)
    private val inProgress = card(season = 2, episode = 4, isNextUp = false)
    private val otherShow = card(season = 1, episode = 1, isNextUp = true, id = "tt2")
    private val movie = ContinueWatchingItem(
        parentMetaId = "tt9", parentMetaType = "movie", videoId = "tt9", title = "Film", subtitle = "", imageUrl = null,
        resumePositionMs = 0L, durationMs = 0L, progressFraction = 0.3f,
    )

    @BeforeTest
    fun initialize() {
        val context = RuntimeEnvironment.getApplication()
        FoldProfileStorage.initialize(context)
        PlatformLocalAccountDataCleaner.initialize(context)
        ProfileRepository.selectProfile(1)
        wipe()
    }

    @AfterTest
    fun reset() {
        wipe()
        ProfileRepository.selectProfile(1)
    }

    @Test
    fun `hiding an episode hides only that next-up card until another episode is next up`() {
        UpNextHideRepository.hideEpisode(nextUp)
        val hides = UpNextHideRepository.hidesFor(1)
        assertEquals(listOf(inProgress, laterNextUp, otherShow), hides.visible(listOf(nextUp, inProgress, laterNextUp, otherShow)))
    }

    @Test
    fun `dropping a show hides all its cards until it is watched again`() {
        UpNextHideRepository.dropShow(inProgress)
        assertEquals(listOf(otherShow), UpNextHideRepository.hidesFor(1).visible(listOf(nextUp, inProgress, otherShow)))

        UpNextHideRepository.onWatched("tt1", 2, 4)
        assertTrue(UpNextHideRepository.hidesFor(1).visible(listOf(nextUp, inProgress)).size == 2, "watching it brings it back")
    }

    @Test
    fun `watching an earlier episode keeps the hidden one hidden, watching it or a later one ends the hide`() {
        UpNextHideRepository.hideEpisode(nextUp)
        UpNextHideRepository.onWatched("tt1", 2, 4)
        assertTrue(UpNextHideRepository.hidesFor(1).hides(nextUp))
        UpNextHideRepository.onWatched("tt1", 2, 5)
        assertFalse(UpNextHideRepository.hidesFor(1).hides(nextUp))
    }

    @Test
    fun `playing an episode and marking one watched both reach the hides`() {
        val context = RuntimeEnvironment.getApplication()
        WatchProgressStorage.initialize(context)
        WatchedStorage.initialize(context)
        WatchProgressRepository.clearLocalState()
        WatchedRepository.clearLocalState()
        try {
            UpNextHideRepository.dropShow(nextUp)
            val session = WatchProgressPlaybackSession(
                profileId = 1, contentType = "series", parentMetaId = "tt1", parentMetaType = "series",
                videoId = "tt1:2:4", title = "Show", seasonNumber = 2, episodeNumber = 4,
            )
            WatchProgressRepository.upsertPlaybackProgress(
                session = session,
                snapshot = PlayerPlaybackSnapshot(isLoading = false, positionMs = 600_000L, durationMs = 3_000_000L),
                syncRemote = false,
            )
            assertFalse(UpNextHideRepository.hidesFor(1).hides(nextUp), "playing the show undrops it")

            UpNextHideRepository.hideEpisode(nextUp)
            WatchedRepository.markWatched(WatchedItem(id = "tt1", type = "series", name = "Show", season = 2, episode = 5, markedAtEpochMs = 0L))
            assertFalse(UpNextHideRepository.hidesFor(1).hides(nextUp), "marking the hidden episode watched ends its hide")
        } finally {
            WatchProgressRepository.clearLocalState()
            WatchedRepository.clearLocalState()
        }
    }

    @Test
    fun `undo takes back the last hide`() {
        UpNextHideRepository.dropShow(nextUp)
        assertEquals(UpNextHideKind.Show, UpNextHideRepository.undo.value?.kind)
        UpNextHideRepository.undo()
        assertNull(UpNextHideRepository.undo.value)
        assertEquals(UpNextHides(), UpNextHideRepository.hidesFor(1))
        assertNull(stored(1), "an empty set of hides is not stored")
    }

    @Test
    fun `hides are kept per profile and survive a restart`() {
        UpNextHideRepository.hideEpisode(nextUp)
        ProfileRepository.selectProfile(2)
        assertFalse(UpNextHideRepository.hidesFor(2).hides(nextUp), "another profile starts with none")
        UpNextHideRepository.dropShow(otherShow)

        UpNextHideRepository.clearLocalState() // memory only: a restart reads them back
        assertTrue(UpNextHideRepository.hidesFor(1).hides(nextUp))
        assertFalse(UpNextHideRepository.hidesFor(1).hides(otherShow))
        assertTrue(UpNextHideRepository.hidesFor(2).hides(otherShow))
    }

    @Test
    fun `deleting a profile and signing out clear its hides`() {
        UpNextHideRepository.hideEpisode(nextUp)
        ProfileRepository.selectProfile(2)
        UpNextHideRepository.dropShow(otherShow)

        UpNextHideRepository.forgetProfile(2)
        assertNull(stored(2))
        assertEquals(UpNextHides(), UpNextHideRepository.hidesFor(2))
        assertNull(UpNextHideRepository.undo.value, "the deleted profile's undo goes too")
        assertTrue(UpNextHideRepository.hidesFor(1).hides(nextUp), "other profiles keep theirs")

        wipe()
        assertNull(stored(1))
        assertEquals(UpNextHides(), UpNextHideRepository.hidesFor(1))
        assertTrue((1..MAX_PROFILES).all { "fold_up_next_hides_$it" in AccountDefaultsWipeKeys.keys(MAX_PROFILES) }, "iOS wipes them")
    }

    @Test
    fun `the menu offers hide for a next-up card, drop for any series card and neither for a film`() {
        assertTrue(nextUp.canHideUpNextEpisode && nextUp.canDropShow)
        assertTrue(!inProgress.canHideUpNextEpisode && inProgress.canDropShow)
        assertTrue(!movie.canHideUpNextEpisode && !movie.canDropShow)
    }

    @Test
    fun `the long-press sheet hides the episode, and the undo bar brings it back`() {
        var dismissed = false
        compose.setContent {
            NuvioTheme(darkTheme = true) {
                Box(Modifier.fillMaxSize()) {
                    NuvioContinueWatchingActionSheet(
                        item = nextUp.takeUnless { dismissed },
                        showManualPlayOption = false,
                        onDismiss = { dismissed = true },
                        onOpenDetails = {},
                        extraActions = upNextHideActions(nextUp),
                        onRemove = {},
                    )
                    UpNextUndoBar(bottomBarHeight = 0.dp, modifier = Modifier.align(Alignment.BottomCenter))
                }
            }
        }
        compose.onNodeWithText("Drop show").assertExists()
        compose.onNodeWithText("Hide this episode").performClick()
        compose.waitForIdle()
        assertTrue(UpNextHideRepository.hidesFor(1).hides(nextUp))
        compose.onNodeWithText("This episode of Show is hidden. The next one will show up.").assertExists()

        compose.onNodeWithText("Undo").performClick()
        compose.waitForIdle()
        assertFalse(UpNextHideRepository.hidesFor(1).hides(nextUp))
        compose.onNodeWithText("Undo").assertDoesNotExist()
    }

    @Test
    fun `the undo bar goes by itself`() {
        compose.mainClock.autoAdvance = false
        compose.setContent { NuvioTheme(darkTheme = true) { UpNextUndoBar(bottomBarHeight = 0.dp) } }
        UpNextHideRepository.dropShow(nextUp)
        compose.mainClock.advanceTimeBy(1_000L)
        compose.onNodeWithText("Show is dropped until you watch it again.").assertExists()
        compose.mainClock.advanceTimeBy(UpNextUndoMillis)
        compose.onNodeWithText("Undo").assertDoesNotExist()
        assertTrue(UpNextHideRepository.hidesFor(1).hides(nextUp), "the drop holds once the bar is gone")
    }

    private fun card(season: Int, episode: Int, isNextUp: Boolean, id: String = "tt1") = ContinueWatchingItem(
        parentMetaId = id, parentMetaType = "series", videoId = "$id:$season:$episode", title = "Show", subtitle = "",
        imageUrl = null, seasonNumber = season, episodeNumber = episode, isNextUp = isNextUp,
        resumePositionMs = 0L, durationMs = 0L, progressFraction = 0f,
    )

    private fun stored(profile: Int): String? = RuntimeEnvironment.getApplication()
        .getSharedPreferences(FoldProfileStorage.PreferencesName, Context.MODE_PRIVATE)
        .getString("fold_up_next_hides_$profile", null)

    /** Sign-out's two steps for these hides: the platform wipe and the repository's memory. */
    private fun wipe() {
        PlatformLocalAccountDataCleaner.wipe()
        UpNextHideRepository.clearLocalState()
    }
}
