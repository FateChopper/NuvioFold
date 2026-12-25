package com.nuvio.app.features.collection.builtin

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import com.nuvio.app.foldable.motion.FoldMotion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max

private const val MaxDegrees = 9f
private const val SheenAlpha = 0.28f

/** Which way a card leans, from -1 to 1 on both axes: towards the finger while it is touched, level otherwise. */
@Stable
internal class CardTilt(private val scope: CoroutineScope) {
    private val lean = Animatable(Offset.Zero, Offset.VectorConverter)

    val value: Offset get() = lean.value

    fun towards(target: Offset) {
        scope.launch { lean.animateTo(target, FoldMotion.settle()) }
    }

    fun release() {
        if (lean.targetValue == Offset.Zero) return
        scope.launch { lean.animateTo(Offset.Zero, FoldMotion.lively()) }
    }
}

@Composable
internal fun rememberCardTilt(): CardTilt {
    val scope = rememberCoroutineScope()
    return remember(scope) { CardTilt(scope) }
}

/**
 * Leans the card towards the finger, or towards a hovering pen or mouse, with a soft light under it. It only watches:
 * taps, long presses and the row's scrolling work as before, and a scroll lets the card go. Costs nothing at rest.
 */
internal fun Modifier.leansToTouch(tilt: CardTilt): Modifier = this
    .pointerInput(tilt) {
        awaitEachGesture {
            do {
                val event = awaitPointerEvent(PointerEventPass.Final)
                val change = event.changes.first()
                val touching = change.pressed || event.type == PointerEventType.Enter || event.type == PointerEventType.Move
                val scrolling = change.pressed && event.type == PointerEventType.Move && change.isConsumed
                if (touching && !scrolling && event.type != PointerEventType.Exit) {
                    tilt.towards(
                        Offset(
                            (change.position.x / size.width * 2 - 1).coerceIn(-1f, 1f),
                            (change.position.y / size.height * 2 - 1).coerceIn(-1f, 1f),
                        ),
                    )
                } else {
                    tilt.release()
                }
            } while (event.changes.any { it.pressed })
        }
    }
    .graphicsLayer {
        val lean = tilt.value
        rotationY = lean.x * MaxDegrees
        rotationX = -lean.y * MaxDegrees
        cameraDistance = 14f
    }

/** The light that follows the finger across a leaning card. Goes inside the card's clip. */
internal fun Modifier.sheen(tilt: CardTilt): Modifier = drawWithContent {
    drawContent()
    val lean = tilt.value
    if (lean == Offset.Zero) return@drawWithContent
    val center = Offset((lean.x + 1) / 2 * size.width, (lean.y + 1) / 2 * size.height)
    val strength = max(abs(lean.x), abs(lean.y)).coerceIn(0f, 1f)
    drawRect(Brush.radialGradient(listOf(Color.White.copy(alpha = SheenAlpha * strength), Color.Transparent), center, size.maxDimension * 0.7f))
}
