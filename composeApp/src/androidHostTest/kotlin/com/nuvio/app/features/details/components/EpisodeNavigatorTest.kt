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

/** Backlog #20 on a 500-episode season: jump to a number, filter by title, and unwatched-first ordering. */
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

    @Test
    fun jumpBringsTheEpisodeFullyOnScreenWithinTwoClicks() {
        showSeason()

        compose.onNodeWithContentDescription("Jump to episode").performClick()
        compose.onNodeWithContentDescription(JUMP_FIELD).performTextInput("437")
        compose.onNodeWithContentDescription("Go to episode").performClick()
        compose.waitForIdle()

        val card = compose.onNode(hasClickAction() and hasText("Chapter 437", substring = true))
        card.assertIsDisplayed()
        val bounds = card.getUnclippedBoundsInRoot()
        val root = compose.onRoot().getUnclippedBoundsInRoot()
        assertTrue(bounds.left >= root.left && bounds.right <= root.right, "E437 at $bounds, screen $root")
    }

    @Test
    fun unknownNumberKeepsTheFieldOpen() {
        showSeason()

        compose.onNodeWithContentDescription("Jump to episode").performClick()
        compose.onNodeWithContentDescription(JUMP_FIELD).performTextInput("999")
        compose.onNodeWithContentDescription("Go to episode").performClick()

        compose.onNodeWithContentDescription(JUMP_FIELD).assertIsDisplayed()
        compose.onNodeWithText("Chapter 1").assertIsDisplayed()
    }

    @Test
    fun titleTextFiltersTheSeasonAndClearRestoresIt() {
        assertEquals(LighthouseTitles.keys.toList(), meta.videos.titled(" lightHOUSE ").map { it.episode })
        assertEquals(meta.videos, meta.videos.titled(""))
        showSeason()

        compose.onNodeWithContentDescription("Jump to episode").performClick()
        compose.onNodeWithContentDescription(JUMP_FIELD).performTextInput("lighthouse")
        compose.waitForIdle()

        assertEquals(3, episodeCards("lighthouse").size)
        assertTrue(episodeCards("Chapter").isEmpty())

        compose.onNodeWithContentDescription("Clear and close").performClick()
        compose.waitForIdle()

        compose.onNode(hasScrollToIndexAction() and hasAnyDescendant(hasText("Chapter 1"))).performScrollToIndex(EPISODES - 1)
        compose.onNodeWithText("Chapter $EPISODES").assertIsDisplayed()
    }

    @Test
    fun aTitleFilterFromSeasonOneIsGoneInSeasonTwo() {
        val twoSeasons = meta.copy(
            videos = meta.videos + (1..3).map {
                MetaVideo(id = "tt5000500:2:$it", title = "Second $it", season = 2, episode = it)
            },
        )
        showSeason(details = twoSeasons)
        compose.onNodeWithContentDescription("Jump to episode").performClick()
        compose.onNodeWithContentDescription(JUMP_FIELD).performTextInput("lighthouse")
        compose.waitForIdle()
        assertEquals(3, episodeCards("lighthouse").size)

        compose.onNodeWithText("Season 2").performClick()
        compose.waitForIdle()

        assertEquals(3, episodeCards("Second").size)
    }

    @Test
    fun jumpFocusesTheEpisodeInTheListStyle() {
        showSeason(MetaEpisodeCardStyle.List)

        compose.onNodeWithContentDescription("Jump to episode").performClick()
        compose.onNodeWithContentDescription(JUMP_FIELD).performTextInput("437")
        compose.onNodeWithContentDescription("Go to episode").performClick()
        compose.waitForIdle()

        compose.onNode(hasClickAction() and hasText("Chapter 437", substring = true)).assertIsFocused()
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

    private fun showSeason(style: MetaEpisodeCardStyle = MetaEpisodeCardStyle.Horizontal, details: MetaDetails = meta) {
        compose.setContent {
            NuvioTheme(darkTheme = true) {
                DetailSeriesContent(meta = details, episodeCardStyle = style, watchedKeys = watchedKeys)
            }
        }
        compose.waitForIdle()
    }

    private companion object {
        const val EPISODES = 500
        const val JUMP_FIELD = "Number or title"
        val LighthouseTitles = mapOf(12 to "Lighthouse Keeper", 250 to "Return to the Lighthouse", 333 to "LIGHTHOUSE")
    }
}
