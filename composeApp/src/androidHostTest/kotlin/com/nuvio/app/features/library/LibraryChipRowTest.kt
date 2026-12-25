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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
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
import com.nuvio.app.foldable.HingeClearance
import com.nuvio.app.foldable.ProvideFoldPosture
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
    fun `chips go on the first line while they fit, and at least one always does`() {
        assertEquals(3, libraryChipsOnFirstLine(listOf(100, 100, 100), gap = 8, width = 316))
        assertEquals(2, libraryChipsOnFirstLine(listOf(100, 100, 100), gap = 8, width = 315))
        assertEquals(1, libraryChipsOnFirstLine(listOf(300, 100), gap = 8, width = 300))
        assertEquals(0, libraryChipsOnFirstLine(emptyList(), gap = 8, width = 300))
    }

    /** The cover (360 dp less the screen's 16 dp sides) and the inner flat (840 dp less the 88 dp rail and sides). */
    @Test
    @Config(qualifiers = "w900dp-h900dp-mdpi")
    fun `on the cover and the inner flat every chip is whole, evenly spaced and nothing fades`() {
        var width by mutableStateOf(328.dp)
        showControls { Box(Modifier.width(width)) { Controls() } }

        listOf(328.dp, 720.dp).forEach { rowWidth ->
            width = rowWidth
            compose.waitForIdle()
            assertWholeAndEven(rowStart = 0.dp, rowEnd = rowWidth)
        }
    }

    @Test
    @Config(qualifiers = "w900dp-h900dp-mdpi")
    fun `the filter row fills the width when its chips fit on one line`() {
        showControls { Box(Modifier.width(720.dp)) { Controls() } }

        assertEquals(720.dp, compose.onNodeWithText("Watched: All").getBoundsInRoot().right)
    }

    @Test
    @Config(qualifiers = "w900dp-h900dp-mdpi")
    fun `only a second line that still overflows scrolls, with the fade, and the first line stays whole`() {
        val rowEnd = 160.dp
        showControls { Box(Modifier.width(rowEnd)) { Controls() } }

        compose.onAllNodes(fading).assertCountEquals(2)
        listOf("Saved", "Genre: All").forEach { firstLine ->
            // The scrolling line composes every chip again and places only its own.
            val chip = compose.onAllNodesWithText(firstLine).fetchSemanticsNodes().single { it.layoutInfo.isPlaced }
            assertTrue(chip.boundsInRoot.left >= 0f && chip.boundsInRoot.right <= rowEnd.value, "$firstLine is cut")
        }
        repeat(2) {
            compose.onAllNodes(fading)[0]
                .performSemanticsAction(SemanticsActions.ScrollBy) { scrollBy -> scrollBy(10_000f, 0f) }
        }
        compose.onAllNodes(fading).assertCountEquals(0)
    }

    /** The cover's controls (360 dp less the screen's 16 dp sides): the two rows stack, further apart than lines. */
    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun `without a hinge the rows stack 12 dp apart`() {
        showControls { Box(Modifier.width(328.dp)) { Controls() } }

        val typeSortBottom = FirstRowChips.maxOf { chip(it).bottom }
        val filterTop = SecondRowChips.minOf { chip(it).top }
        assertEquals(12f, filterTop - typeSortBottom, absoluteTolerance = 1f)
    }

    @Test
    @Config(qualifiers = "w840dp-h900dp-mdpi")
    fun `in book Type and Sort keep to the start pane and the filters to the end pane, top-aligned`() =
        assertRowsSplitAtHinge(State.HALF_OPENED)

    @Test
    @Config(qualifiers = "w840dp-h900dp-mdpi")
    fun `on the inner flat Type and Sort keep to the start pane and the filters to the end pane, top-aligned`() =
        assertRowsSplitAtHinge(State.FLAT)

    /**
     * The Z Fold inner screen (1x density) with a 20 dp hinge at x = 410–430 dp, and the controls after the 88 dp rail.
     * Each row stays [HingeClearance] clear of the hinge, with its chips evenly spaced, and nothing fades.
     */
    private fun assertRowsSplitAtHinge(state: State) {
        var start by mutableStateOf(0.dp)
        showControls {
            ProvideFoldPosture {
                Box(Modifier.padding(start = start)) { Controls() }
            }
        }
        val hinge = FoldingFeature(compose.activity, size = 20, state = state, orientation = Orientation.VERTICAL)
        publisher.overrideWindowLayoutInfo(TestWindowLayoutInfo(listOf(hinge)))

        // 104 dp is the rail plus the Library screen's padding; the steps around it change where the chips wrap.
        (96..168 step 8).map { it.dp }.forEach { inset ->
            start = inset
            compose.waitForIdle()
            compose.onAllNodes(fading).assertCountEquals(0)
            assertEven(FirstRowChips.map(::chip))
            assertEven(SecondRowChips.map(::chip))
            assertTrue(chip(FirstRowChips.first()).left >= inset.value, "At $inset, the first chip is cut")
            FirstRowChips.forEach { text ->
                assertTrue(chip(text).right <= 410f - HingeClearance.value, "At $inset, $text reaches the hinge")
            }
            SecondRowChips.forEach { text ->
                val bounds = chip(text)
                assertTrue(bounds.left >= 430f + HingeClearance.value, "At $inset, $text starts before the hinge")
                assertTrue(bounds.right <= 840f, "At $inset, $text is cut")
            }
            assertEquals(chip(FirstRowChips.first()).top, chip(SecondRowChips.first()).top, absoluteTolerance = 1f)
        }
    }

    private fun chip(text: String) = compose.onNodeWithText(text).getBoundsInRoot().let {
        Rect(it.left.value, it.top.value, it.right.value, it.bottom.value)
    }

    /** Every chip lies inside the row, consecutive chips on a line are 8 dp apart, and no row fades. */
    private fun assertWholeAndEven(rowStart: Dp, rowEnd: Dp) {
        compose.onAllNodes(fading).assertCountEquals(0)
        val chips = compose.onAllNodes(hasClickAction()).fetchSemanticsNodes().map { it.boundsInRoot }
        assertEquals(6, chips.size)
        chips.forEach { chip ->
            val inside = chip.left >= rowStart.value && chip.right <= rowEnd.value
            assertTrue(inside, "In $rowStart–$rowEnd, $chip is cut")
        }
        assertEven(chips)
    }

    /** Consecutive chips on a line are 8 dp apart. */
    private fun assertEven(chips: List<Rect>) {
        chips.groupBy { it.top }.values.forEach { line ->
            line.sortedBy { it.left }.zipWithNext { before, after ->
                assertEquals(8f, after.left - before.right, absoluteTolerance = 1f, message = "Gap in $line")
            }
        }
    }

    /** A fade-capable row with more content past its end: the state `fadeScrollEnd` draws its fade for. */
    private val fading = hasTestTag(ScrollEndFadeTag) and SemanticsMatcher("can scroll forward") { node ->
        val range = node.config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange)
        range != null && range.value() < range.maxValue()
    }

    private fun showControls(content: @Composable () -> Unit) = compose.setContent(content)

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

    private companion object {
        val FirstRowChips = listOf("Saved", "All Types", "Recently Added")
        val SecondRowChips = listOf("Genre: All", "Year: All", "Watched: All")
    }
}
