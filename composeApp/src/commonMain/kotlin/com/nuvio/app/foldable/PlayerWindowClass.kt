package com.nuvio.app.foldable

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** How much of the player's controls the app window has room for. */
internal enum class PlayerWindowClass { Full, Compact, Strip }

/**
 * Narrower windows get the one-row [PlayerWindowClass.Compact] controls. 412 dp, not 480: the Flip's tabletop window
 * (412 dp wide) must keep its full controls, and the full layout keeps every control whole down to 280 dp.
 */
internal val CompactPlayerBelowWidth = 412.dp

/** Shorter windows get the [PlayerWindowClass.Strip]: the full layout squeezes the ⟲10 ⏸ ⟳10 buttons below it. */
internal val StripPlayerBelowHeight = 200.dp

/** The class of an app window [width] × [height]: a split-screen pane, not the device's screen. */
internal fun playerWindowClass(width: Dp, height: Dp): PlayerWindowClass = when {
    height < StripPlayerBelowHeight -> PlayerWindowClass.Strip
    width < CompactPlayerBelowWidth -> PlayerWindowClass.Compact
    else -> PlayerWindowClass.Full
}

/** [playerWindowClass] of the app window this composition draws in. */
@Composable
@ReadOnlyComposable
internal fun currentPlayerWindowClass(): PlayerWindowClass {
    val size = LocalWindowInfo.current.containerSize
    return with(LocalDensity.current) { playerWindowClass(size.width.toDp(), size.height.toDp()) }
}
