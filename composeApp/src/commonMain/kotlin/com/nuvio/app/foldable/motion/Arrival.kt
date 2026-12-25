package com.nuvio.app.foldable.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** The progress of an element that arrives once, when it is first shown; staggered by [delayMillis]. */
@Composable
internal fun rememberArrival(delayMillis: Int, spec: FiniteAnimationSpec<Float> = FoldMotion.arrive()): State<Float> {
    val arrival = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(delayMillis.toLong())
        arrival.animateTo(1f, spec)
    }
    return arrival.asState()
}

/** Rises into place and fades in with [arrival]; fades out and shrinks as [staying] drops to 0. */
internal fun Modifier.arriving(arrival: State<Float>, staying: () -> Float = { 1f }): Modifier = graphicsLayer {
    val stays = staying()
    alpha = arrival.value.coerceIn(0f, 1f) * stays
    translationY = ArrivalRise.toPx() * (1f - arrival.value)
    val scale = 1f - LeavingShrink * (1f - stays)
    scaleX = scale
    scaleY = scale
}

/** Pops up from half its size with [arrival]; shrinks and fades as [staying] drops to 0. */
internal fun Modifier.popping(arrival: State<Float>, staying: () -> Float = { 1f }): Modifier = graphicsLayer {
    val stays = staying()
    alpha = arrival.value.coerceIn(0f, 1f) * stays
    val scale = (1f + arrival.value) / 2 * (1f - PoppingShrink * (1f - stays))
    scaleX = scale
    scaleY = scale
}

private val ArrivalRise = 30.dp
private const val LeavingShrink = 0.05f
private const val PoppingShrink = 0.22f
