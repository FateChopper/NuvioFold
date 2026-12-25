package com.nuvio.app.foldable.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.app.FoldOptions
import com.nuvio.app.core.ui.LocalFold
import com.nuvio.app.features.player.bookPostureOrNull
import com.nuvio.app.foldable.dock.FoldDockSide

/** A player at least this large on both sides is held open in two hands, too wide for a thumb to reach its middle. */
private val HandMinSide = 600.dp

/** The edge the player's controls keep to in [width] × [height], as [dock] does; Bottom keeps them centred. */
internal fun foldPlayerHand(width: Dp, height: Dp, bent: Boolean, dock: FoldDockSide): FoldDockSide =
    if (!bent && minOf(width, height) >= HandMinSide) dock else FoldDockSide.Bottom

@Composable
@ReadOnlyComposable
internal fun foldPlayerHand(width: Dp, height: Dp): FoldDockSide =
    foldPlayerHand(width, height, bent = LocalFold.current != null || bookPostureOrNull() != null, FoldOptions.dockSide)

/**
 * Where the transport column starts, in a player [height] tall whose bar starts at [barTop]: centred on [line], the height
 * the thumb rests at, but clear of [top] and of the Skip and next-episode row above the bar.
 */
internal fun foldPlayerColumnTop(height: Dp, column: Dp, line: Float, top: Dp, barTop: Dp): Dp =
    (height * line - column / 2).coerceAtMost(barTop - FoldPlayerPromptRow - column).coerceAtLeast(top)

/** The room Skip Intro and the next-episode card take above the bar, with their gaps. */
internal val FoldPlayerPromptRow = 104.dp
