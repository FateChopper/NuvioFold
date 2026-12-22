package com.nuvio.app.foldable

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.FoldPosture
import com.nuvio.app.core.ui.LocalFoldPosture
import kotlin.math.roundToInt

/** Columns for a grid [width] wide: as many [targetItemWidth] items as fit, within [minColumns]..[maxColumns]. */
fun foldGridColumns(
    width: Dp,
    targetItemWidth: Dp = 168.dp,
    minColumns: Int = 3,
    maxColumns: Int = 8,
): Int = (width / targetItemWidth).toInt().coerceIn(minColumns, maxColumns)

/** How far poster grid cells stay clear of a hinge. A chip row above that ends this far before it lines up. */
val PosterGridHingeGap = HingeClearance

/** Target cell width on each side of a hinge. Smaller than [foldGridColumns]' default, as each side is narrower. */
private val HingeSideItemWidth = 150.dp

/** True when the window has a vertical hinge or crease. This checks the window, not whether it crosses a layout. */
@Composable
@ReadOnlyComposable
fun hasVerticalHinge(): Boolean = LocalFoldPosture.current?.orientation == FoldPosture.Orientation.Vertical

/** Column counts on the physical left ([before]) and right ([after]) of a vertical hinge. */
internal data class HingeColumns(val before: Int, val after: Int) {
    val total: Int get() = before + after
}

/** Sizes each side of [hinge] (row px) on its own, so neither side is left with a wide empty strip. */
internal fun Density.hingeColumns(width: Int, hinge: IntRange): HingeColumns {
    val target = HingeSideItemWidth.toPx()
    fun columns(side: Int) = (side / target).roundToInt().coerceAtLeast(1)
    return HingeColumns(before = columns(hinge.first), after = columns(width - hinge.end))
}

/**
 * The column count and hinge position shared by all rows of one grid. A row that scrolls into a lazy list is
 * measured before it is placed, so it cannot know its own position yet; reading the grid's instead lets it avoid
 * the hinge on its first frame. Every row given the same state must start at the same x and be as wide.
 */
@Stable
class FoldGridState internal constructor(
    private val hinge: HingeSpan,
    private val density: Density,
    private val fallbackColumns: Int,
) {
    private var rowWidth by mutableIntStateOf(0)

    /** Applied to every row. They all record the same x and width. */
    internal val rowModifier: Modifier = hinge.sharedRowModifier.onSizeChanged { rowWidth = it.width }

    /**
     * Columns per row, to chunk the items by. Once a row has been placed across a vertical hinge, this is the sum of
     * the counts chosen for each side; until then, and without such a hinge, it is [foldGridColumns] of the grid
     * width. So it can change once, after the grid is first shown, and stays put while scrolling.
     */
    val columns: Int by derivedStateOf {
        with(density) { hingeIn(rowWidth)?.let { hingeColumns(rowWidth, it).total } } ?: fallbackColumns
    }

    internal fun Density.hingeIn(width: Int): IntRange? = with(hinge) { verticalIn(width) }
}

/** A [FoldGridState] for a grid in a container [width] wide, used for the column count until a row is placed. */
@Composable
fun rememberFoldGridState(width: Dp): FoldGridState {
    val hinge = rememberHingeSpan()
    val density = LocalDensity.current
    val fallbackColumns = foldGridColumns(width)
    return remember(hinge, density, fallbackColumns) { FoldGridState(hinge, density, fallbackColumns) }
}

/**
 * A grid row of [columns] cells, [spacing] apart. [content] emits one child per column, each with the cell
 * modifier it is given. When a vertical hinge crosses the row and [columns] is [FoldGridState.columns], each side
 * of the hinge gets its own count of equal cells that fill it from the row's edge to [HingeClearance] before the
 * hinge, so no cell straddles the crease and no side is left with an empty strip. Otherwise the cells are equal.
 */
@Composable
fun FoldGridRow(
    columns: Int,
    spacing: Dp,
    state: FoldGridState,
    modifier: Modifier = Modifier,
    content: @Composable (cellModifier: Modifier) -> Unit,
) {
    if (!hasVerticalHinge()) {
        Row(
            modifier = modifier,
            horizontalArrangement = Arrangement.spacedBy(spacing),
            verticalAlignment = Alignment.Top,
        ) {
            content(Modifier.weight(1f))
        }
        return
    }
    Layout(
        content = { content(Modifier) },
        modifier = modifier.then(state.rowModifier),
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val gap = spacing.roundToPx()
        val clearance = HingeClearance.roundToPx()
        val hinge = with(state) { hingeIn(width) }
        val sides = hinge?.let { hingeColumns(width, it) }?.takeIf { it.total == columns }
        // Physical columns, left to right: x and width of each cell. Rounding slack goes next to the hinge.
        val cells = if (hinge == null || sides == null) {
            equalCells(start = 0, end = width, count = columns, gap = gap)
        } else {
            equalCells(start = 0, end = hinge.first - clearance, count = sides.before, gap = gap) +
                equalCells(start = hinge.end + clearance, end = width, count = sides.after, gap = gap, alignEnd = true)
        }
        val placeables = measurables.take(columns).mapIndexed { index, measurable ->
            // Columns count from the physical left, so in RTL the first item takes the right-most column.
            val column = if (layoutDirection == LayoutDirection.Ltr) index else columns - 1 - index
            val cellWidth = cells[column].second
            measurable.measure(constraints.copy(minWidth = cellWidth, maxWidth = cellWidth, minHeight = 0))
        }
        layout(width, placeables.maxOfOrNull { it.height } ?: 0) {
            placeables.forEachIndexed { index, placeable ->
                val column = if (layoutDirection == LayoutDirection.Ltr) index else columns - 1 - index
                placeable.place(cells[column].first, 0)
            }
        }
    }
}

/** [count] cells of equal width as (x, width) between [start] and [end] px, [gap] apart, flush with one end. */
private fun equalCells(start: Int, end: Int, count: Int, gap: Int, alignEnd: Boolean = false): List<Pair<Int, Int>> {
    val cellWidth = ((end - start - (count - 1) * gap) / count).coerceAtLeast(0)
    val first = if (alignEnd) end - count * cellWidth - (count - 1) * gap else start
    return List(count) { index -> first + index * (cellWidth + gap) to cellWidth }
}
