// SPDX-License-Identifier: GPL-3.0-only
package com.nuvio.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowLayoutInfo
import com.nuvio.app.core.ui.Fold

/** Supply the existing player with window-relative hinge edges in tabletop posture. */
@Composable
internal fun rememberTabletopFold(activity: MainActivity): Fold? {
    val layoutFlow = remember(activity) {
        WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity)
    }
    val layout: WindowLayoutInfo? = layoutFlow.collectAsStateWithLifecycle(initialValue = null).value
    val density = LocalDensity.current
    val hinge = layout?.displayFeatures?.filterIsInstance<FoldingFeature>()?.firstOrNull {
        it.state == FoldingFeature.State.HALF_OPENED &&
            it.orientation == FoldingFeature.Orientation.HORIZONTAL
    } ?: return null

    val edges = hinge.bounds
    val height = activity.window.decorView.height
    if (edges.top <= 0 || (height > 0 && edges.bottom >= height)) return null
    return with(density) { Fold(edges.top.toDp(), edges.bottom.toDp()) }
}
