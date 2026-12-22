package com.nuvio.app.features.library

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.foldable.ScrollEndFadeTag
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LibraryChipRowTest {
    @get:Rule
    val compose = createComposeRule()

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

    /** A fade-capable row with more content past its end: the state `fadeScrollEnd` draws its fade for. */
    private val fading = hasTestTag(ScrollEndFadeTag) and SemanticsMatcher("can scroll forward") { node ->
        val range = node.config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange)
        range != null && range.value() < range.maxValue()
    }

    private fun showControls(width: Dp) {
        compose.setContent {
            NuvioTheme {
                Box(Modifier.width(width)) {
                    LibrarySavedControls(
                        layoutMode = LibraryLayoutMode.VERTICAL,
                        sourceMode = LibrarySourceMode.LOCAL,
                        sortOption = LibrarySortOption.ADDED_DESC,
                        verticalProjection = LibraryVerticalProjection(
                            availableSections = emptyList(),
                            selectedSectionKey = null,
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
    }
}
