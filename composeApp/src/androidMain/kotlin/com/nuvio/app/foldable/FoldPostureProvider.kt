package com.nuvio.app.foldable

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowLayoutInfo
import com.nuvio.app.core.ui.FoldPosture
import com.nuvio.app.core.ui.LocalFold
import com.nuvio.app.core.ui.LocalFoldPosture
import kotlinx.coroutines.flow.emptyFlow

/** Provides [LocalFoldPosture] and [LocalFold] from the activity's window layout while it is started. */
@Composable
fun ProvideFoldPosture(content: @Composable () -> Unit) {
    val activity = LocalActivity.current
    val layoutInfo by remember(activity) {
        activity?.let { WindowInfoTracker.getOrCreate(it).windowLayoutInfo(it) } ?: emptyFlow()
    }.collectAsStateWithLifecycle(initialValue = null)
    var origin by remember { mutableStateOf(Offset.Zero) }
    val density = LocalDensity.current
    val posture = remember(layoutInfo, origin, density) { layoutInfo?.toFoldPosture(origin, density) }

    CompositionLocalProvider(
        LocalFoldPosture provides posture,
        LocalFold provides posture?.toFold(),
    ) {
        Box(
            modifier = Modifier.onGloballyPositioned { origin = it.positionInWindow() },
            propagateMinConstraints = true,
        ) { content() }
    }
}

/** Maps the first folding feature to a [FoldPosture] relative to a root placed at [origin] (window px). */
internal fun WindowLayoutInfo.toFoldPosture(origin: Offset, density: Density): FoldPosture? =
    displayFeatures.firstNotNullOfOrNull { it as? FoldingFeature }?.toFoldPosture(origin, density)

internal fun FoldingFeature.toFoldPosture(origin: Offset, density: Density): FoldPosture = with(density) {
    FoldPosture(
        state = if (state == FoldingFeature.State.HALF_OPENED) FoldPosture.State.HalfOpened else FoldPosture.State.Flat,
        orientation = if (orientation == FoldingFeature.Orientation.HORIZONTAL) {
            FoldPosture.Orientation.Horizontal
        } else {
            FoldPosture.Orientation.Vertical
        },
        hinge = DpRect(
            left = (bounds.left - origin.x).toDp(),
            top = (bounds.top - origin.y).toDp(),
            right = (bounds.right - origin.x).toDp(),
            bottom = (bounds.bottom - origin.y).toDp(),
        ),
        isSeparating = isSeparating,
        isOccluding = occlusionType == FoldingFeature.OcclusionType.FULL,
    )
}
