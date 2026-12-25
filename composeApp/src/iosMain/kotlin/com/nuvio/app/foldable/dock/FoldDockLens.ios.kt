package com.nuvio.app.foldable.dock

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp

/** iOS draws the dock Frosted, as the rest of Fold's glass. */
@Composable
internal actual fun rememberFoldDockLens(
    geometry: FoldDockGeometry,
    droplet: FoldDockDroplet,
    glow: Color,
    slide: () -> Dp,
): Modifier? = null
