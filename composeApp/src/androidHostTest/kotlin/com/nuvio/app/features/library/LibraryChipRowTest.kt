package com.nuvio.app.features.library

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.window.layout.FoldingFeature.Orientation
import androidx.window.layout.FoldingFeature.State
import androidx.window.testing.layout.FoldingFeature
import androidx.window.testing.layout.TestWindowLayoutInfo
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.foldable.ProvideFoldPosture
import com.nuvio.app.foldable.ScrollEndFadeLength
import com.nuvio.app.foldable.ScrollEndFadeTag
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LibraryChipRowTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `overflowing rows fade at rest, and scrolled to the end they stop a peek before the row end`() {
        val rowEnd = 200.dp
        showControls(width = rowEnd)

        compose.onAllNodes(fading).assertCountEquals(2)
        repeat(2) {
            compose.onAllNodes(fading)[0]
                .performSemanticsAction(SemanticsActions.ScrollBy) { scrollBy -> scrollBy(10_000f, 0f) }
        }

        compose.onAllNodes(fading).assertCountEquals(0)
        listOf("Recently Added", "Watched: All").forEach { lastChip ->
            val chipEnd = compose.onNodeWithText(lastChip).getBoundsInRoot().right
            assertTrue(chipEnd <= rowEnd - 16.dp, "$lastChip ends at $chipEnd, row at $rowEnd")
        }
    }

    @Test
    @Config(qualifiers = "w900dp-h800dp")
    fun `chips that fit get no fade`() {
        showControls(width = 900.dp)

        compose.onAllNodesWithTag(ScrollEndFadeTag).assertCountEquals(2)
        compose.onAllNodes(fading).assertCountEquals(0)
    }

    /** The Z Fold inner screen in book (hinge at x = 420 dp, 1x density), with the controls after the 88 dp rail. */
    @Test
    @Config(qualifiers = "w840dp-h900dp-mdpi")
    fun `in book no chip at rest crosses the start of the end fade`() {
        var start by mutableStateOf(0.dp)
        compose.setContent {
            ProvideFoldPosture {
                Box(Modifier.padding(start = start)) { Controls() }
            }
        }
        val hinge = FoldingFeature(compose.activity, state = State.HALF_OPENED, orientation = Orientation.VERTICAL)
        publisher.overrideWindowLayoutInfo(TestWindowLayoutInfo(listOf(hinge)))

        // 104 dp is the rail plus the Library screen's padding; the steps around it move every chip across the fade.
        (96..168 step 8).map { it.dp }.forEach { inset ->
            start = inset
            compose.waitForIdle()
            val rows = compose.onAllNodesWithTag(ScrollEndFadeTag).fetchSemanticsNodes()
            assertEquals(2, rows.size)
            assertTrue(rows.all { it.boundsInRoot.right <= 420f }, "The rows stay before the hinge")
            compose.onAllNodes(fading).assertCountEquals(2)
            val chips = compose.onAllNodes(hasClickAction()).fetchSemanticsNodes().map { it.boundsInRoot }
            rows.forEach { row ->
                val bandStart = row.boundsInRoot.right - ScrollEndFadeLength.value
                val cut = chips.filter { it.top >= row.boundsInRoot.top && it.bottom <= row.boundsInRoot.bottom }
                    .filter { it.left < bandStart && it.right > bandStart }
                assertTrue(cut.isEmpty(), "At start $inset, chips $cut cross the fade start $bandStart")
            }
        }
    }

    /** A fade-capable row with more content past its end: the state `fadeScrollEnd` draws its fade for. */
    private val fading = hasTestTag(ScrollEndFadeTag) and SemanticsMatcher("can scroll forward") { node ->
        val range = node.config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange)
        range != null && range.value() < range.maxValue()
    }

    private fun showControls(width: Dp) {
        compose.setContent {
            Box(Modifier.width(width)) { Controls() }
        }
    }

    @Composable
    private fun Controls() {
        NuvioTheme {
            LibrarySavedControls(
                layoutMode = LibraryLayoutMode.VERTICAL,
                sourceMode = LibrarySourceMode.LOCAL,
                sortOption = LibrarySortOption.ADDED_DESC,
                verticalProjection = LibraryVerticalProjection(
                    availableSections = listOf("Saved", "Favourites").map { LibrarySection(it, it, emptyList()) },
                    selectedSectionKey = "Saved",
                    availableTypes = listOf("movie", "series"),
                    selectedType = null,
                    entries = emptyList(),
                    availableGenres = listOf(LibraryFilterOption("Drama", 3)),
                    availableYears = listOf(LibraryFilterOption("2024", 2)),
                ),
                watchedFilter = LibraryWatchedFilter.ALL,
                onSectionSelected = {},
                onTypeSelected = {},
                onGenreSelected = {},
                onYearSelected = {},
                onWatchedFilterSelected = {},
                onSortSelected = {},
            )
        }
    }
}
