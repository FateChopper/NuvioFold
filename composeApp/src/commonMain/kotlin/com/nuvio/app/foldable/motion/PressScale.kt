package com.nuvio.app.foldable.motion

import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * Presses its content in under the finger, by the same few dp whatever its size, and outlines it while a keyboard or a
 * remote has it in focus. Only draws, and as a node factory it costs nothing until the first touch or focus.
 */
internal object PressScale : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = PressScaleNode(interactionSource, outlined = true)
    override fun equals(other: Any?) = other === this
    override fun hashCode() = -1
}

/** Presses in everything from here on, background included, while [source] is pressed. The click's own indication shows focus. */
internal fun Modifier.pressScale(source: InteractionSource): Modifier = indication(source, PressOnly)

private object PressOnly : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = PressScaleNode(interactionSource, outlined = false)
    override fun equals(other: Any?) = other === this
    override fun hashCode() = -2
}

private class PressScaleNode(
    private val interactionSource: InteractionSource,
    private val outlined: Boolean,
) : Modifier.Node(), DrawModifierNode {
    private val pressed = Animatable(0f)
    private var focused by mutableStateOf(false)

    override fun onAttach() {
        coroutineScope.launch {
            val presses = mutableListOf<PressInteraction.Press>()
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is FocusInteraction.Focus -> {
                        focused = outlined
                        return@collect
                    }
                    is FocusInteraction.Unfocus -> {
                        focused = false
                        return@collect
                    }
                    is PressInteraction.Press -> presses += interaction
                    is PressInteraction.Release -> presses -= interaction.press
                    is PressInteraction.Cancel -> presses -= interaction.press
                    else -> return@collect
                }
                launch { pressed.animateTo(if (presses.isEmpty()) 0f else 1f, if (presses.isEmpty()) FoldMotion.lively() else FoldMotion.press()) }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        val depth = PressDepth.toPx() * pressed.value
        if (depth == 0f || size.minDimension <= 0f) drawContent()
        else scale((1f - depth / size.maxDimension).coerceAtLeast(MinScale)) { this@draw.drawContent() }
        if (focused) {
            outline(Color.Black, OutlineWidth * 2)
            outline(Color.White, OutlineWidth)
        }
    }

    /** Along the inside of the edge, where a clip cannot cut it off. */
    private fun ContentDrawScope.outline(color: Color, width: Dp) {
        val stroke = width.toPx()
        drawRoundRect(
            color,
            topLeft = Offset(stroke / 2, stroke / 2),
            size = Size(size.width - stroke, size.height - stroke),
            cornerRadius = CornerRadius(OutlineRadius.toPx()),
            style = Stroke(stroke),
        )
    }
}

private val PressDepth = 10.dp
private const val MinScale = 0.955f

/** White, with as much black inside it, so that it shows on any poster. */
private val OutlineWidth = 2.dp
private val OutlineRadius = 20.dp
