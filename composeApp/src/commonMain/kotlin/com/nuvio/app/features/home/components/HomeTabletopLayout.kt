package com.nuvio.app.features.home.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.app.foldable.HingeStack

/**
 * Tabletop Home: [hero] fills the half above the hinge, given that half's height, and [rows] scroll on their own
 * below it, a little clear of the hinge.
 */
@Composable
internal fun HomeTabletopLayout(hero: @Composable (paneHeight: Dp) -> Unit, rows: @Composable () -> Unit) {
    HingeStack(
        modifier = Modifier.fillMaxSize(),
        top = { BoxWithConstraints { hero(maxHeight) } },
        bottom = { Box(Modifier.padding(top = RowsTopGap)) { rows() } },
    )
}

private val RowsTopGap = 12.dp
