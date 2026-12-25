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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowLayoutInfo
import com.nuvio.app.core.ui.FoldPosture
import com.nuvio.app.core.ui.LocalFold
import com.nuvio.app.core.ui.LocalFoldPosture
import com.nuvio.app.foldable.hinge.FoldBend
import com.nuvio.app.foldable.hinge.FollowHingeAngle
import com.nuvio.app.foldable.hinge.FollowPosture
import com.nuvio.app.foldable.hinge.LocalFoldBend
import com.nuvio.app.foldable.hinge.TurnBetweenScreens
import com.nuvio.app.foldable.hinge.rememberDeviceScreen
import com.nuvio.app.foldable.motion.DeviceScreen
import kotlin.math.abs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.transformLatest

/** Provides [LocalFoldPosture] and [LocalFold] from the activity's window layout while it is started. */
@Composable
internal fun ProvideFoldPosture(screen: DeviceScreen = rememberDeviceScreen(), content: @Composable () -> Unit) {
    val activity = LocalActivity.current
    val bend = remember { FoldBend(bent = false) }
    val layoutInfo by remember(activity) {
        activity?.let { WindowInfoTracker.getOrCreate(it).windowLayoutInfo(it).steadyPosture(bend::angle) } ?: emptyFlow()
    }.collectAsStateWithLifecycle(initialValue = null)
    var origin by remember { mutableStateOf(Offset.Zero) }
    var rootHeightPx by remember { mutableStateOf(0) }
    val density = LocalDensity.current
    val posture = remember(layoutInfo, origin, density) { layoutInfo?.toFoldPosture(origin, density) }
    val rootHeight = with(density) { rootHeightPx.toDp() }
    TurnBetweenScreens(bend, screen)
    FollowPosture(bend, posture?.isHalfOpened)
    FollowHingeAngle(bend, hinged = posture != null)

    CompositionLocalProvider(
        LocalFoldPosture provides posture,
        LocalFoldBend provides bend,
        // Alpha 7's guard (its rememberTabletopFold, merged here): a hinge at or past an edge of this window
        // (split screen on one half) is no tabletop for this window.
        LocalFold provides posture?.toFold()?.takeIf { it.top > 0.dp && (rootHeightPx == 0 || it.bottom < rootHeight) },
    ) {
        Box(
            modifier = Modifier.onGloballyPositioned {
                origin = it.positionInWindow()
                rootHeightPx = it.size.height
            },
            propagateMinConstraints = true,
        ) { content() }
    }
}

/**
 * Near the angle where the system changes its mind, a trembling hinge makes the posture flicker. A change that comes when
 * the hinge has hardly moved since the last one waits until it has lasted a moment.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun Flow<WindowLayoutInfo>.steadyPosture(angle: () -> Float): Flow<WindowLayoutInfo> {
    var shown: FoldingFeature.State? = null
    var changedAt = Float.NaN
    return transformLatest { info ->
        val state = info.displayFeatures.firstNotNullOfOrNull { it as? FoldingFeature }?.state
        if (state != null && shown != null && state != shown) {
            if (abs(angle() - changedAt) < FlickerDegrees) delay(SteadyMillis)
            changedAt = angle()
        }
        shown = state
        emit(info)
    }
}

private const val FlickerDegrees = 5f
private const val SteadyMillis = 300L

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
