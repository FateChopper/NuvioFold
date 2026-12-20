package com.nuvio.app.foldable

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.FoldPosture
import com.nuvio.app.core.ui.LocalFoldPosture
import kotlin.math.roundToInt

/**
 * Columns for a grid [width] wide: as many [targetItemWidth] items as fit, within [minColumns]..[maxColumns].
 * With [splitByHinge] an odd count is rounded up, so [FoldGridRow] puts as many columns on each side of the hinge.
 */
fun foldGridColumns(
    width: Dp,
    targetItemWidth: Dp = 168.dp,
    minColumns: Int = 3,
    maxColumns: Int = 8,
    splitByHinge: Boolean = false,
): Int {
    val columns = (width / targetItemWidth).toInt().coerceIn(minColumns, maxColumns)
    return if (splitByHinge && columns % 2 == 1) columns + 1 else columns
}

/**
 * True when the window has a vertical hinge or crease, which [FoldGridRow] keeps between its columns. This checks the
 * window, not the grid: a grid the hinge does not cross still gets an even count, laid out as equal cells.
 */
@Composable
@ReadOnlyComposable
fun hasVerticalHinge(): Boolean = LocalFoldPosture.current?.orientation == FoldPosture.Orientation.Vertical

/**
 * Where the rows of one grid start, shared by all of them. A row that scrolls into a lazy list is measured before it
 * is placed, so it cannot know its own position yet; reading the grid's instead lets it avoid the hinge on its first
 * frame. Every row given the same state must start at the same x.
 */
@Stable
class FoldGridState {
    // Root x of the rows' left edge, NaN until a row is placed. Read only during measure, so rows relayout
    // without recomposing.
    internal var rowX by mutableFloatStateOf(Float.NaN)
}

@Composable
fun rememberFoldGridState(): FoldGridState = remember { FoldGridState() }

/**
 * A grid row of [columns] equal cells, [spacing] apart. [content] emits one child per column, each with the
 * cell modifier it is given. When a vertical hinge crosses the row, the first half of the columns ends before the
 * hinge and the second half ends at the row's end, so no cell straddles the crease and both halves line up with
 * the row's edges. Until [state] knows where the grid starts, the row uses equal cells.
 */
@Composable
fun FoldGridRow(
    columns: Int,
    spacing: Dp,
    state: FoldGridState,
    modifier: Modifier = Modifier,
    content: @Composable (cellModifier: Modifier) -> Unit,
) {
    val hinge = LocalFoldPosture.current?.takeIf { it.orientation == FoldPosture.Orientation.Vertical }?.hinge
    if (hinge == null) {
        Row(
            modifier = modifier,
            horizontalArrangement = Arrangement.spacedBy(spacing),
            verticalAlignment = Alignment.Top,
        ) {
            content(Modifier.weight(1f))
        }
    } else {
        Layout(
            content = { content(Modifier) },
            modifier = modifier.onPlaced { state.rowX = it.positionInRoot().x },
        ) { measurables, constraints ->
            val width = constraints.maxWidth
            val gap = spacing.roundToPx()
            val beforeHinge = columns / 2
            val rowX = state.rowX
            val gutterCellWidth = if (rowX.isNaN()) null else gutterCellWidth(
                width = width,
                columns = columns,
                gap = gap,
                hingeLeft = (hinge.left.toPx() - rowX).roundToInt(),
                hingeRight = (hinge.right.toPx() - rowX).roundToInt(),
            )
            val cellWidth = gutterCellWidth ?: ((width - (columns - 1) * gap) / columns).coerceAtLeast(0)
            val placeables = measurables.take(columns).map {
                it.measure(constraints.copy(minWidth = cellWidth, maxWidth = cellWidth, minHeight = 0))
            }
            layout(width, placeables.maxOfOrNull { it.height } ?: 0) {
                placeables.forEachIndexed { index, placeable ->
                    // Columns count from the physical left, so in RTL the first item takes the right-most column.
                    val column = if (layoutDirection == LayoutDirection.Ltr) index else columns - 1 - index
                    val x = if (gutterCellWidth != null && column >= beforeHinge) {
                        width - (columns - column) * cellWidth - (columns - 1 - column) * gap
                    } else {
                        column * (cellWidth + gap)
                    }
                    placeable.place(x, 0)
                }
            }
        }
    }
}

/**
 * The widest cell that fits half the columns between the row's left edge and the hinge, and the rest between the
 * hinge and the right edge, keeping half a [gap] clear on each side of the hinge. Null when the hinge (row
 * coordinates, px) is outside the row or leaves no room.
 */
private fun gutterCellWidth(width: Int, columns: Int, gap: Int, hingeLeft: Int, hingeRight: Int): Int? {
    val beforeHinge = columns / 2
    val afterHinge = columns - beforeHinge
    if (beforeHinge == 0 || hingeLeft <= 0 || hingeRight >= width) return null
    val fitBefore = (hingeLeft - gap / 2 - (beforeHinge - 1) * gap) / beforeHinge
    val fitAfter = (width - hingeRight - gap / 2 - (afterHinge - 1) * gap) / afterHinge
    return minOf(fitBefore, fitAfter).takeIf { it > 0 }
}
