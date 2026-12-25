package com.nuvio.app.features.home.components

import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.LocalVerticalBarPadding
import com.nuvio.app.foldable.HingeSplit
import com.nuvio.app.foldable.HingeStack

/** Where Home's hero is: the first item above the rows, or a pane of its own beside (book) or above them (tabletop). */
internal enum class HomeHeroPlace { InRows, StartPane, TopPane }

/**
 * Home's hero and rows. Flat, the hero is the rows' first item. On a bent hinge it fills a half of its own and the rows
 * scroll on their own in the other. [hero] is told whether it fills a pane.
 *
 * Both are movable content, so a posture flip moves them instead of recreating them: the hero keeps its page and the
 * rows their scroll. [rows] must put the given hero slot in its first item. The slot stays in the list when bent,
 * empty, because content may only leave a lazy item when that item recomposes, not when it is removed. Its list gap
 * keeps the rows clear of a tabletop hinge.
 */
@Composable
internal fun HomePostureLayout(
    place: HomeHeroPlace,
    width: Dp,
    hero: @Composable (fillPane: Boolean) -> Unit,
    rows: @Composable (heroSlot: @Composable () -> Unit) -> Unit,
) {
    val currentHero by rememberUpdatedState(hero)
    val currentRows by rememberUpdatedState(rows)
    val heroOwnsPane by rememberUpdatedState(place != HomeHeroPlace.InRows)
    val movableHero = remember { movableContentOf { fillPane: Boolean -> currentHero(fillPane) } }
    val movableRows = remember {
        val heroSlot = @Composable { if (!heroOwnsPane) movableHero(false) }
        movableContentOf { currentRows(heroSlot) }
    }
    when (place) {
        HomeHeroPlace.InRows -> movableRows()
        HomeHeroPlace.TopPane -> HingeStack(modifier = Modifier.fillMaxSize(), top = { movableHero(true) }, bottom = movableRows)
        HomeHeroPlace.StartPane -> {
            val bar = LocalVerticalBarPadding.current
            HingeSplit(
                modifier = Modifier.fillMaxSize(),
                start = { CompositionLocalProvider(LocalVerticalBarPadding provides PaneBarPadding(bar, start = true)) { movableHero(true) } },
                end = { CompositionLocalProvider(LocalVerticalBarPadding provides PaneBarPadding(bar, start = false)) { movableRows() } },
                // A hidden Home can hear of the hinge before it has the window's new width. A hero of no width never ends its pages.
                fallbackStartWidth = width / 2,
            )
        }
    }
}

/** The part of [bar] that lies over one half of the window: a dock beside the other half takes no room from this one. */
private class PaneBarPadding(private val bar: PaddingValues, private val start: Boolean) : PaddingValues by bar {
    override fun calculateLeftPadding(layoutDirection: LayoutDirection) =
        if (start == (layoutDirection == LayoutDirection.Ltr)) bar.calculateLeftPadding(layoutDirection) else 0.dp

    override fun calculateRightPadding(layoutDirection: LayoutDirection) =
        if (start == (layoutDirection == LayoutDirection.Ltr)) 0.dp else bar.calculateRightPadding(layoutDirection)
}
