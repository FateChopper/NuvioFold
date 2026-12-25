package com.nuvio.app.foldable.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker1D
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Lets a small card be swiped off the screen: [offset] follows the finger. Far enough or fast enough, the card flies on
 * while [onAway] closes it; otherwise, or if the gesture is taken away, it springs back. Both keep the finger's speed.
 */
@Composable
internal fun Modifier.swipeAway(
    offset: Animatable<Float, AnimationVector1D>,
    orientation: Orientation,
    enabled: Boolean = true,
    onAway: () -> Unit,
): Modifier {
    val scope = rememberCoroutineScope()
    val currentOnAway by rememberUpdatedState(onAway)
    if (!enabled) return this
    return pointerInput(offset, orientation) {
        val speed = VelocityTracker1D(isDataDifferential = true)
        fun drag(change: PointerInputChange, delta: Float) {
            change.consume()
            speed.addDataPoint(change.uptimeMillis, delta)
            // Undispatched, so that the last move is in before the finger's release is judged.
            scope.launch(start = CoroutineStart.UNDISPATCHED) { offset.snapTo(offset.value + delta) }
        }
        fun returnHome(velocity: Float) {
            scope.launch { offset.animateTo(0f, FoldMotion.settle(), velocity) }
        }
        fun release() {
            val velocity = speed.calculateVelocity()
            val fast = abs(velocity) > AwaySpeed.toPx()
            val outward = velocity * offset.value > 0f
            if (if (fast) outward else abs(offset.value) > AwayDistance.toPx()) {
                currentOnAway()
                scope.launch { offset.animateDecay(velocity, exponentialDecay()) }
            } else {
                returnHome(velocity)
            }
        }
        val onStart = { _: Offset -> speed.resetTracking() }
        if (orientation == Orientation.Horizontal) {
            detectHorizontalDragGestures(onStart, ::release, { returnHome(0f) }, ::drag)
        } else {
            detectVerticalDragGestures(onStart, ::release, { returnHome(0f) }, ::drag)
        }
    }
}

private val AwayDistance = 60.dp

/** Per second. */
private val AwaySpeed = 600.dp
