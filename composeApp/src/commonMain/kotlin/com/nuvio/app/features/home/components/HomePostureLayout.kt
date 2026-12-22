package com.nuvio.app.features.home.components

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import com.nuvio.app.foldable.HingeStack

/**
 * Home's hero and rows. Flat, the hero is the rows' first item. With [heroInTopPane] (tabletop), the hero fills the
 * half above the hinge and the rows scroll on their own below it. [hero] is told whether it fills a pane.
 *
 * Both are movable content, so a posture flip moves them instead of recreating them: the hero keeps its page and the
 * rows their scroll. [rows] must put the given hero slot in its first item. The slot stays in the list in tabletop,
 * empty, because content may only leave a lazy item when that item recomposes, not when it is removed. Its list gap
 * keeps the rows clear of the hinge.
 */
@Composable
internal fun HomePostureLayout(
    heroInTopPane: Boolean,
    hero: @Composable (fillPane: Boolean) -> Unit,
    rows: @Composable (heroSlot: @Composable () -> Unit) -> Unit,
) {
    val currentHero by rememberUpdatedState(hero)
    val currentRows by rememberUpdatedState(rows)
    val heroOwnsPane by rememberUpdatedState(heroInTopPane)
    val movableHero = remember { movableContentOf { fillPane: Boolean -> currentHero(fillPane) } }
    val movableRows = remember {
        val heroSlot = @Composable { if (!heroOwnsPane) movableHero(false) }
        movableContentOf { currentRows(heroSlot) }
    }
    if (heroInTopPane) {
        HingeStack(modifier = Modifier.fillMaxSize(), top = { movableHero(true) }, bottom = movableRows)
    } else {
        movableRows()
    }
}
