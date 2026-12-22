package com.nuvio.app.features.details.components

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.watched.watchedItemKeys
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Backlog #20 part 1 on a 500-episode season: jump to a number, and unwatched-first ordering. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w840dp-h900dp-mdpi")
class EpisodeNavigatorTest {
    @get:Rule
    val compose = createComposeRule()

    private val meta = MetaDetails(
        id = "tt5000500",
        type = "series",
        name = "The Long Runner",
        videos = (1..EPISODES).map { MetaVideo(id = "tt5000500:1:$it", title = "Chapter $it", season = 1, episode = it) },
    )

    /** Every third episode, starting with the first. */
    private val watchedEpisodes = (1..EPISODES step 3).toSet()
    private val watchedKeys = watchedEpisodes.flatMap { watchedItemKeys(meta.type, meta.id, season = 1, episode = it) }.toSet()

    @Test
    fun jumpBringsTheEpisodeFullyOnScreenWithinTwoClicks() {
        showSeason()

        compose.onNodeWithContentDescription("Jump to episode").performClick()
        compose.onNodeWithContentDescription("Episode #").performTextInput("437")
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
        compose.onNodeWithContentDescription("Episode #").performTextInput("999")
        compose.onNodeWithContentDescription("Go to episode").performClick()

        compose.onNodeWithContentDescription("Episode #").assertIsDisplayed()
        compose.onNodeWithText("Chapter 1").assertIsDisplayed()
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

    private fun showSeason() {
        compose.setContent {
            NuvioTheme(darkTheme = true) { DetailSeriesContent(meta = meta, watchedKeys = watchedKeys) }
        }
        compose.waitForIdle()
    }

    private companion object {
        const val EPISODES = 500
    }
}
