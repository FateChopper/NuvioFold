package com.nuvio.app.foldable

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import com.nuvio.app.foldable.hinge.LocalFoldBend
import com.nuvio.app.foldable.hinge.creaseShade
import com.nuvio.app.foldable.hinge.partFromCrease

/**
 * Horizontal-hinge twin of [HingeSplit]. With a horizontal hinge crossing it (tabletop, or the crease of a flat
 * clamshell screen), the top pane fills [0, hingeTop) and the bottom pane fills [hingeBottom, height). Without one,
 * the top pane is measured at its own height and the bottom pane gets the rest. Needs bounded height.
 */
@Composable
fun HingeStack(
    modifier: Modifier = Modifier,
    top: @Composable () -> Unit,
    bottom: @Composable () -> Unit,
) {
    val hinge = rememberHingeSpan()
    val bend = LocalFoldBend.current
    Layout(
        contents = listOf(top, bottom),
        modifier = modifier.then(hinge.modifier).creaseShade(hinge, bend),
    ) { (topMeasurables, bottomMeasurables), constraints ->
        val height = constraints.maxHeight
        val span = with(hinge) { horizontalIn(height) }
        val topPlaceables = topMeasurables.map {
            it.measure(if (span != null) constraints.fixedHeight(span.first) else constraints.copy(minHeight = 0))
        }
        val bottomY = span?.end ?: topPlaceables.maxOfOrNull { it.height } ?: 0
        val bottomPlaceables = bottomMeasurables.map { it.measure(constraints.fixedHeight(height - bottomY)) }
        val width = (topPlaceables + bottomPlaceables).maxOfOrNull { it.width } ?: constraints.minWidth
        layout(width, height) {
            val moving = bend.takeIf { span != null }
            topPlaceables.forEach { it.placeRelativeWithLayer(0, 0) { partFromCrease(moving, -1, across = false) } }
            bottomPlaceables.forEach { it.placeRelativeWithLayer(0, bottomY) { partFromCrease(moving, 1, across = false) } }
        }
    }
}

private fun Constraints.fixedHeight(height: Int) = copy(minHeight = height, maxHeight = height)
