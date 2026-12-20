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
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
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
    fun `a vertical hinge rounds the columns up to an even count`() {
        assertEquals(4, foldGridColumns(360.dp, splitByHinge = true))
        assertEquals(4, foldGridColumns(752.dp, splitByHinge = true))
        assertEquals(6, foldGridColumns(840.dp, splitByHinge = true))
        assertEquals(6, foldGridColumns(900.dp, splitByHinge = true))
    }

    @Test
    fun `without a hinge the cells share the row equally`() {
        showRow()

        val cells = cellBounds()
        assertEquals(104.dp, cells.first().left)
        assertEquals(824.dp, cells.last().right)
        cells.forEach { assertEquals(171.dp, it.width) }
    }

    @Test
    fun `the crease of a flat inner screen falls between the middle columns`() {
        showRow()
        publishHinge(State.FLAT)

        val cells = cellBounds()
        cells.forEach { assertEquals(149.dp, it.width) }
        assertTrue(cells[1].right <= 414.dp, "Left half ends before the crease, was ${cells[1]}")
        assertTrue(cells[2].left >= 426.dp, "Right half starts after the crease, was ${cells[2]}")
        assertEquals(104.dp, cells.first().left)
        assertEquals(824.dp, cells.last().right)
    }

    @Test
    fun `a wide book-posture hinge stays inside the gutter`() {
        showRow()
        publishHinge(State.HALF_OPENED, sizePx = 20)

        val cells = cellBounds()
        assertTrue(cells[1].right <= 410.dp && cells[2].left >= 430.dp, "Gutter must cover 410–430, was $cells")
    }

    @Test
    fun `a horizontal hinge keeps equal cells`() {
        showRow()
        publishHinge(State.HALF_OPENED, Orientation.HORIZONTAL)

        cellBounds().forEach { assertEquals(171.dp, it.width) }
    }

    /** In RTL the 104 dp start padding is on the right, so the row spans 16–736 dp. */
    @Test
    fun `right-to-left rows put the first item on the right of the hinge`() {
        showRow(LayoutDirection.Rtl)
        publishHinge(State.FLAT)

        val cells = cellBounds()
        assertEquals(736.dp, cells.first().right)
        assertTrue(cells[1].left >= 426.dp && cells[2].right <= 414.dp, "Gutter must cover the crease, was $cells")
    }

    /** Rows that scroll into a lazy grid are measured before they are placed, so they must not need their own x. */
    @Test
    fun `a row scrolled into a lazy grid avoids the crease on its first frame`() {
        val listState = LazyListState()
        val firstCellWidths = mutableMapOf<Int, Int>()
        compose.setContent {
            ProvideFoldPosture {
                val gridState = rememberFoldGridState()
                LazyColumn(state = listState, modifier = Modifier.height(300.dp).padding(start = 104.dp, end = 16.dp)) {
                    items(count = 30) { row ->
                        FoldGridRow(columns = COLUMNS, spacing = 12.dp, state = gridState) { cellModifier ->
                            repeat(COLUMNS) { column ->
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
        publishHinge(State.FLAT)

        compose.runOnUiThread { runBlocking { listState.scrollToItem(20) } }
        compose.waitForIdle()

        val newRows = firstCellWidths.filterKeys { it >= 20 }
        assertTrue(newRows.isNotEmpty(), "Scrolling must compose new rows")
        newRows.forEach { (row, width) -> assertEquals(149, width, "First measured cell width of row $row") }
    }

    private fun showRow(layoutDirection: LayoutDirection = LayoutDirection.Ltr) {
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                ProvideFoldPosture {
                    FoldGridRow(
                        columns = COLUMNS,
                        spacing = 12.dp,
                        state = rememberFoldGridState(),
                        modifier = Modifier.padding(start = 104.dp, end = 16.dp),
                    ) { cellModifier ->
                        repeat(COLUMNS) { Box(cellModifier.aspectRatio(0.68f).testTag("cell$it")) }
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

    private fun cellBounds(): List<DpRect> =
        List(COLUMNS) { compose.onNodeWithTag("cell$it").getUnclippedBoundsInRoot() }

    private companion object {
        const val COLUMNS = 4
    }
}
