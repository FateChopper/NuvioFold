package com.nuvio.app.foldable

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.window.layout.FoldingFeature.Orientation
import androidx.window.layout.FoldingFeature.State
import androidx.window.testing.layout.FoldingFeature
import androidx.window.testing.layout.TestWindowLayoutInfo
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * An 840 × 900 dp window at 1x density, so the window-testing hinge sits at x = 420 dp. The row is laid out like
 * the search grid next to the navigation rail: 88 dp rail plus 16 dp padding on the start, 16 dp on the end.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w840dp-h900dp-mdpi")
class FoldGridTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `phones and cover screens keep three columns`() {
        assertEquals(3, foldGridColumns(360.dp))
        assertEquals(3, foldGridColumns(412.dp))
        assertEquals(3, foldGridColumns(599.dp))
    }

    @Test
    fun `inner screens fit columns of the target width`() {
        assertEquals(4, foldGridColumns(752.dp))
        assertEquals(5, foldGridColumns(840.dp))
        assertEquals(5, foldGridColumns(900.dp))
        assertEquals(8, foldGridColumns(2000.dp))
    }

    @Test
    fun `the column counts give both sides of a hinge similar cells`() {
        val density = Density(1f)
        // Fold inner and Pixel Fold inner beside the rail: the start side is the narrower one.
        assertEquals(HingeColumns(before = 2, after = 3), density.hingeColumns(width = 720, hinge = 316 until 316))
        assertEquals(HingeColumns(before = 2, after = 3), density.hingeColumns(width = 780, hinge = 346 until 346))
        // A Z Fold beside the dock: the start side is the wider one.
        assertEquals(HingeColumns(before = 3, after = 2), density.hingeColumns(width = 651, hinge = 375 until 375))
        assertEquals(HingeColumns(before = 1, after = 1), density.hingeColumns(width = 100, hinge = 10 until 20))
    }

    /** The catalog grid, 840 px wide with 16 px at its ends: no cell may lie on a crease at 400 px. */
    @Test
    fun `no cell of a lazy grid lies on the hinge`() {
        for (rtl in listOf(false, true)) {
            val cells = FoldGridCells(fallbackColumns = 5, padding = 16, hinge = 400 until 400, width = 840, rtl, Modifier)
            val sizes = with(cells) { Density(1f).calculateCrossAxisCellSizes(availableSize = 808, spacing = 12) }
            assertEquals(808, sizes.sum() + 12 * (sizes.size - 1))
            val leftToRight = if (rtl) sizes.reversed() else sizes
            val starts = leftToRight.runningFold(16) { x, size -> x + size + 12 }
            leftToRight.forEachIndexed { index, size -> assertTrue(starts[index] >= 400 || starts[index] + size <= 400) }
        }
        val flat = FoldGridCells(fallbackColumns = 5, padding = 16, hinge = null, width = 840, rtl = false, modifier = Modifier)
        assertEquals(5, with(flat) { Density(1f).calculateCrossAxisCellSizes(availableSize = 808, spacing = 12) }.size)
    }

    @Test
    fun `without a hinge the cells share the row equally`() {
        showRow()

        val cells = cellBounds()
        assertEquals(4, cells.size)
        assertEquals(104.dp, cells.first().left)
        assertEquals(824.dp, cells.last().right)
        cells.forEach { assertEquals(171.dp, it.width) }
    }

    @Test
    fun `a flat screen has one even grid`() {
        showRow()
        publishHinge(State.FLAT)

        val cells = cellBounds()
        assertEquals(4, cells.size)
        assertEquals(824.dp, cells.last().right)
        cells.forEach { assertEquals(171.dp, it.width) }
    }

    /** The search grid on a Z Fold inner screen beside the rail: 316 dp left of the crease, 404 dp right of it. */
    @Test
    fun `both sides of a bent crease have cells of one width`() {
        showRow()
        publishHinge(State.HALF_OPENED)

        val cells = cellBounds()
        assertEquals(5, cells.size)
        assertGutter(cells, before = 2, hingeLeft = 420.dp, hingeRight = 420.dp)
        assertEquals(104.dp, cells.first().left)
        cells.forEach { assertEquals(122.dp, it.width) }
    }

    @Test
    @Config(qualifiers = "w900dp-h760dp-mdpi")
    fun `the Pixel Fold crease also gets a gutter without wasted space`() {
        showRow()
        publishHinge(State.HALF_OPENED)

        val cells = cellBounds()
        assertEquals(5, cells.size)
        assertGutter(cells, before = 2, hingeLeft = 450.dp, hingeRight = 450.dp)
    }

    @Test
    fun `a wide book-posture hinge stays inside the gutter`() {
        showRow()
        publishHinge(State.HALF_OPENED, sizePx = 20)

        assertGutter(cellBounds(), before = 2, hingeLeft = 410.dp, hingeRight = 430.dp)
    }

    @Test
    fun `a horizontal hinge keeps equal cells`() {
        showRow()
        publishHinge(State.HALF_OPENED, Orientation.HORIZONTAL)

        val cells = cellBounds()
        assertEquals(4, cells.size)
        cells.forEach { assertEquals(171.dp, it.width) }
    }

    /** In RTL the 104 dp start padding is on the right, so the row spans 16–736 dp and the wider side is the left. */
    @Test
    fun `right-to-left rows put the first item on the right of the hinge`() {
        showRow(LayoutDirection.Rtl)
        publishHinge(State.HALF_OPENED)

        assertGutter(cellBounds().reversed(), before = 3, hingeLeft = 420.dp, hingeRight = 420.dp)
    }

    /** Rows that scroll into a lazy grid are measured before they are placed, so they must not need their own x. */
    @Test
    fun `a row scrolled into a lazy grid avoids the crease on its first frame`() {
        val listState = LazyListState()
        val firstCellWidths = mutableMapOf<Int, Int>()
        val columnHistory = mutableListOf<Int>()
        compose.setContent {
            ProvideFoldPosture {
                val gridState = rememberFoldGridState(752.dp)
                val columns = gridState.columns
                SideEffect { if (columnHistory.lastOrNull() != columns) columnHistory += columns }
                LazyColumn(state = listState, modifier = Modifier.height(300.dp).padding(start = 104.dp, end = 16.dp)) {
                    items(count = 30) { row ->
                        FoldGridRow(columns = columns, spacing = 12.dp, state = gridState) { cellModifier ->
                            repeat(columns) { column ->
                                Box(
                                    cellModifier
                                        .layout { measurable, constraints ->
                                            if (column == 0) firstCellWidths.getOrPut(row) { constraints.maxWidth }
                                            val placeable = measurable.measure(constraints)
                                            layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                                        }
                                        .aspectRatio(0.68f),
                                )
                            }
                        }
                    }
                }
            }
        }
        publishHinge(State.HALF_OPENED)

        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { runBlocking { listState.scrollToItem(20) } }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()

        val newRows = firstCellWidths.filterKeys { it >= 20 }
        assertTrue(newRows.isNotEmpty(), "Scrolling must compose new rows")
        newRows.forEach { (row, width) -> assertEquals(122, width, "First measured cell width of row $row") }
        assertEquals(listOf(4, 5), columnHistory, "Columns settle once, when the first row is placed, and not on scroll")
    }

    /**
     * Cells [0, before) end at least [HingeClearance] before the hinge, the rest start at least that far after it,
     * and all are equally wide.
     */
    private fun assertGutter(cells: List<DpRect>, before: Int, hingeLeft: Dp, hingeRight: Dp) {
        val left = cells[before - 1]
        val right = cells[before]
        assertTrue(left.right <= hingeLeft - HingeClearance, "Left side ends at the gutter: $cells")
        assertTrue(right.left >= hingeRight + HingeClearance && right.left <= hingeRight + 30.dp, "Right side starts at it: $cells")
        assertEquals(1, cells.map { it.width }.distinct().size, "One width: $cells")
    }

    private fun showRow(layoutDirection: LayoutDirection = LayoutDirection.Ltr) {
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                ProvideFoldPosture {
                    val state = rememberFoldGridState(752.dp)
                    val columns = state.columns
                    FoldGridRow(
                        columns = columns,
                        spacing = 12.dp,
                        state = state,
                        modifier = Modifier.padding(start = 104.dp, end = 16.dp),
                    ) { cellModifier ->
                        repeat(columns) { Box(cellModifier.aspectRatio(0.68f).testTag("cell$it")) }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun publishHinge(state: State, orientation: Orientation = Orientation.VERTICAL, sizePx: Int = 0) {
        val feature = FoldingFeature(compose.activity, size = sizePx, state = state, orientation = orientation)
        publisher.overrideWindowLayoutInfo(TestWindowLayoutInfo(listOf(feature)))
        compose.waitForIdle()
    }

    private fun cellBounds(): List<DpRect> = generateSequence(0) { it + 1 }
        .map { "cell$it" }
        .takeWhile { compose.onAllNodesWithTag(it).fetchSemanticsNodes().isNotEmpty() }
        .map { compose.onNodeWithTag(it).getUnclippedBoundsInRoot() }
        .toList()
}
