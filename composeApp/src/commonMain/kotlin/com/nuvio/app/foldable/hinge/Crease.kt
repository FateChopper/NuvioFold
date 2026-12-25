package com.nuvio.app.foldable.hinge

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.dp
import com.nuvio.app.foldable.HingeSpan
import com.nuvio.app.foldable.end

/** How far a pane is from the crease halfway through a fold, and how much smaller. */
private val PartDistance = 10.dp
private const val PartShrink = 0.03f

private val ShadeWidth = 44.dp
private const val ShadeAlpha = 0.34f

/** 0 for an open and for a folded screen, 1 halfway: the panes let go of the crease while it moves and then take their place. */
internal fun parting(bend: Float): Float = 4f * bend * (1f - bend)

/** Moves a pane away from the crease beside it ([across]) or below or above it. [side] is -1 before the crease, 1 after it. */
internal fun GraphicsLayerScope.partFromCrease(bend: FoldBend?, side: Int, across: Boolean) {
    if (bend == null || !bend.moves) return
    val parting = parting(bend.amount) * bend.turn.yields
    val distance = side * PartDistance.toPx() * parting
    if (across) translationX = distance else translationY = distance
    scaleX = 1f - PartShrink * parting
    scaleY = scaleX
    // Shrinks towards the outer edge, which stays filled.
    val outer = if (side < 0) 0f else 1f
    transformOrigin = if (across) TransformOrigin(outer, 0.5f) else TransformOrigin(0.5f, outer)
}

/** The shade that a bent screen has along its crease, as deep as the bend. */
internal fun Modifier.creaseShade(hinge: HingeSpan, bend: FoldBend?): Modifier = if (bend == null) this else drawWithCache {
    val across = with(hinge) { verticalIn(size.width.toInt()) }
    val span = across ?: with(hinge) { horizontalIn(size.height.toInt()) }
    if (span == null) return@drawWithCache onDrawWithContent { drawContent() }
    val width = ShadeWidth.toPx()
    val from = span.first - width
    val length = span.end + width - from
    val middle = (span.first - from) / length to (span.end - from) / length
    val stops = arrayOf(0f to Color.Transparent, middle.first to Color.Black, middle.second to Color.Black, 1f to Color.Transparent)
    val brush = if (across != null) Brush.horizontalGradient(*stops, startX = from, endX = from + length)
    else Brush.verticalGradient(*stops, startY = from, endY = from + length)
    val corner = if (across != null) Offset(from, 0f) else Offset(0f, from)
    val area = if (across != null) Size(length, size.height) else Size(size.width, length)
    onDrawWithContent {
        drawContent()
        val alpha = ShadeAlpha * bend.amount * bend.turn.yields
        if (alpha > 0f) drawRect(brush, corner, area, alpha)
    }
}
