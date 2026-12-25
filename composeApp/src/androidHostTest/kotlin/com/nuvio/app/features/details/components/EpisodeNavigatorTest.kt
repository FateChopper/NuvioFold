package com.nuvio.app.features.details.components

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaEpisodeCardStyle
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.watched.watchedItemKeys
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Backlog #20 on a 500-episode season: find by number/title/code (Alpha's finder) and unwatched-first ordering. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w840dp-h900dp-mdpi")
class EpisodeNavigatorTest {
    @get:Rule
    val compose = createComposeRule()

    private val meta = MetaDetails(
        id = "tt5000500",
        type = "series",
        name = "The Long Runner",
        videos = (1..EPISODES).map {
            MetaVideo(id = "tt5000500:1:$it", title = LighthouseTitles[it] ?: "Chapter $it", season = 1, episode = it)
        },
    )

    /** Every third episode, starting with the first. */
    private val watchedEpisodes = (1..EPISODES step 3).toSet()
    private val watchedKeys = watchedEpisodes.flatMap { watchedItemKeys(meta.type, meta.id, season = 1, episode = it) }.toSet()

    // Alpha 8 port: our in-season Jump field was a duplicate of Alpha's FoldEpisodeFinder, which now is the one search.
    // These cover the same needs (find by number, by title, across seasons, and play it) through the finder.

    @Test
    fun finderFindsAnEpisodeByNumberAmongFiveHundredAndPlaysIt() {
        var played: MetaVideo? = null
        showSeason(onPlay = { played = it })

        compose.onNodeWithContentDescription("Find episodes").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("437")
        compose.waitForIdle()

        compose.onNodeWithText("Chapter 437").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(437, played?.episode)
    }

    @Test
    fun finderTitleSearchMatchesEveryCaseAndNoOtherEpisode() {
        showSeason(onPlay = {})

        compose.onNodeWithContentDescription("Find episodes").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("lighthouse")
        compose.waitForIdle()

        compose.onNodeWithText("Lighthouse Keeper").assertIsDisplayed()
        compose.onNodeWithText("Return to the Lighthouse").assertIsDisplayed()
        compose.onNodeWithText("LIGHTHOUSE").assertIsDisplayed()
        val inFinder = androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.isDialog())
        assertTrue(compose.onAllNodes(inFinder and hasText("Chapter", substring = true)).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun finderSearchesOtherSeasonsBySeasonEpisodeCode() {
        val twoSeasons = meta.copy(
            videos = meta.videos + (1..3).map {
                MetaVideo(id = "tt5000500:2:$it", title = "Second $it", season = 2, episode = it)
            },
        )
        showSeason(details = twoSeasons, onPlay = {})

        compose.onNodeWithContentDescription("Find episodes").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("S2E3")
        compose.waitForIdle()

        compose.onNodeWithText("Second 3").assertIsDisplayed()
        val inFinder = androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.isDialog())
        assertTrue(compose.onAllNodes(inFinder and hasText("Chapter 3")).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun noFinderWithoutAWayToPlay() {
        showSeason()
        assertTrue(compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Find episodes")).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun unwatchedFirstPutsEveryUnwatchedEpisodeBeforeTheWatchedOnes() {
        val ordered = meta.videos.inOrder(EpisodeOrder.UnwatchedFirst) {
            it.isWatched(meta.type, meta.id, emptyMap(), watchedKeys)
        }

        val firstWatched = ordered.indexOfFirst { it.episode in watchedEpisodes }
        assertEquals(EPISODES - watchedEpisodes.size, firstWatched)
        assertTrue(ordered.drop(firstWatched).all { it.episode in watchedEpisodes })
        assertEquals(ordered.take(firstWatched).map { it.episode }, (1..EPISODES).filterNot { it in watchedEpisodes })
        assertEquals(meta.videos, meta.videos.inOrder(EpisodeOrder.Default) { true })
    }

    @Test
    fun sortToggleReordersTheRowAndBack() {
        showSeason()
        compose.onNodeWithText("Chapter 1").assertIsDisplayed()

        compose.onNodeWithText("Unwatched first").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Chapter 2").assertIsDisplayed()
        assertTrue(compose.onAllNodes(hasText("Chapter 1")).fetchSemanticsNodes().isEmpty())

        compose.onNodeWithText("Unwatched first").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Chapter 1").assertIsDisplayed()
    }

    private fun episodeCards(title: String) = compose
        .onAllNodes(hasClickAction() and !hasSetTextAction() and hasText(title, substring = true, ignoreCase = true))
        .fetchSemanticsNodes()

    private fun showSeason(
        style: MetaEpisodeCardStyle = MetaEpisodeCardStyle.Horizontal,
        details: MetaDetails = meta,
        onPlay: ((MetaVideo) -> Unit)? = null,
    ) {
        compose.setContent {
            NuvioTheme(darkTheme = true) {
                DetailSeriesContent(meta = details, episodeCardStyle = style, watchedKeys = watchedKeys, onEpisodeClick = onPlay)
            }
        }
        compose.waitForIdle()
    }

    private companion object {
        const val EPISODES = 500
        val LighthouseTitles = mapOf(12 to "Lighthouse Keeper", 250 to "Return to the Lighthouse", 333 to "LIGHTHOUSE")
    }
}
