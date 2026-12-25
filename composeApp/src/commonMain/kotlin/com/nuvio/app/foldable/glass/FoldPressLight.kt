package com.nuvio.app.foldable.glass

import androidx.compose.animation.core.Animatable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.IntSize
import com.nuvio.app.foldable.motion.FoldMotion
import kotlinx.coroutines.launch

/** How much white the glass gathers under a finger. */
private const val PressLight = 0.16f

/** Glass that lights up from where a finger presses it. It only watches: the touch goes on to whatever is clickable. */
internal fun Modifier.foldPressLight(): Modifier = this then FoldPressLightElement

private data object FoldPressLightElement : ModifierNodeElement<FoldPressLightNode>() {
    override fun create() = FoldPressLightNode()
    override fun update(node: FoldPressLightNode) = Unit
    override fun InspectorInfo.inspectableProperties() {
        name = "foldPressLight"
    }
}

private class FoldPressLightNode : Modifier.Node(), PointerInputModifierNode, DrawModifierNode {
    private val light = Animatable(0f)
    private var finger = Offset.Zero
    private var pressed = false

    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) {
        if (pass != PointerEventPass.Final) return
        when (pointerEvent.type) {
            PointerEventType.Press -> {
                finger = pointerEvent.changes.first().position
                press(true)
            }
            // A list that scrolls takes the touch away.
            PointerEventType.Move -> if (pointerEvent.changes.any { it.isConsumed }) press(false)
            PointerEventType.Release -> press(false)
        }
    }

    override fun onCancelPointerInput() = press(false)

    private fun press(down: Boolean) {
        if (down == pressed) return
        pressed = down
        coroutineScope.launch { light.animateTo(if (down) 1f else 0f, if (down) FoldMotion.press() else FoldMotion.fade()) }
    }

    override fun ContentDrawScope.draw() {
        val strength = light.value * PressLight
        if (strength > 0f) {
            val glow = listOf(Color.White.copy(alpha = strength), Color.White.copy(alpha = strength * 0.35f))
            drawRect(Brush.radialGradient(glow, finger, size.maxDimension.coerceAtLeast(1f)))
        }
        drawContent()
    }
}
