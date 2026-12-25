package com.nuvio.app.foldable.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/**
 * How pages that replace each other in place move: a step from the side they are on, and back out of the way under a back
 * swipe, where the page before takes over with the rest of the step. They are fainter on the way, each thing on the page by
 * itself: a fade of the whole page costs an offscreen pass.
 *
 * [order] says which side a page comes from. [swipe] must be a new one for each [page]; unless this [follows] it, the page
 * only takes over from where it ended.
 */
@Composable
internal fun rememberPageStep(page: Any?, order: Int, swipe: BackSwipe?, animated: Boolean = true, follows: Boolean = true): Modifier {
    val previous = remember { PreviousPage(order, swipe) }
    val arrival = remember(page) {
        Animatable(
            when {
                !animated || order == previous.order -> 0f
                order > previous.order -> 1f
                else -> (previous.swipe?.let { Snapshot.withoutReadObservation { it.progress } } ?: 0f) - 1f
            },
        )
    }
    SideEffect {
        previous.order = order
        previous.swipe = swipe
    }
    LaunchedEffect(arrival, animated) {
        if (animated) arrival.animateTo(0f, FoldMotion.settle()) else arrival.snapTo(0f)
    }
    val sign = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    return Modifier.graphicsLayer {
        val offset = arrival.value + (swipe?.progress?.takeIf { animated && follows } ?: 0f)
        translationX = sign * StepDistance.toPx() * offset
        alpha = 1f - StepFade * abs(offset).coerceAtMost(1f)
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }
}

/** [rememberPageStep] for a page whose back goes to the page before. */
@Composable
internal fun rememberPageStep(page: Any?, order: Int, backEnabled: Boolean, onBack: () -> Unit): Modifier =
    rememberPageStep(page, order, rememberBackSwipe(backEnabled, onBack, key = page))

private class PreviousPage(var order: Int, var swipe: BackSwipe?)

private val StepDistance = 48.dp
private const val StepFade = 0.6f
