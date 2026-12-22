package com.nuvio.app.foldable

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints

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
    Layout(
        contents = listOf(top, bottom),
        modifier = modifier.then(hinge.modifier),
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
            topPlaceables.forEach { it.placeRelative(0, 0) }
            bottomPlaceables.forEach { it.placeRelative(0, bottomY) }
        }
    }
}

private fun Constraints.fixedHeight(height: Int) = copy(minHeight = height, maxHeight = height)
