package com.nuvio.app.foldable.hinge

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot

/**
 * Hands the row at the top over between a page's [flat] list, whose first item is the hero, and the list of its [pane],
 * whose first item is empty. A flat list that still shows its hero stays as it is while the pane has not been scrolled.
 */
@Composable
internal fun KeepRowWhenBent(bent: Boolean, flat: LazyListState, pane: LazyListState) {
    val before = remember { booleanArrayOf(bent) }
    if (before[0] == bent) return
    before[0] = bent
    Snapshot.withoutReadObservation {
        val from = if (bent) flat else pane
        val to = if (bent) pane else flat
        val scrolled = from.firstVisibleItemIndex > 0
        if (scrolled) to.requestScrollToItem(from.firstVisibleItemIndex, from.firstVisibleItemScrollOffset)
        else if (bent) to.requestScrollToItem(0)
    }
}

/**
 * Keeps the first poster in view when a grid gets another number of [columns] (rows are then other posters) or when its
 * list gets another number of items before the first row, its [header].
 */
@Composable
internal fun KeepRowInColumns(state: LazyListState, columns: Int, header: Int) {
    val before = remember { intArrayOf(columns, header) }
    val (oldColumns, oldHeader) = before
    if (oldColumns == columns && oldHeader == header) return
    before[0] = columns
    before[1] = header
    Snapshot.withoutReadObservation {
        val row = state.firstVisibleItemIndex - oldHeader
        if (row >= 0 && state.firstVisibleItemIndex > 0) state.requestScrollToItem(header + row * oldColumns / columns)
    }
}
