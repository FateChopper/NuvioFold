package com.nuvio.app.foldable

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** Window width classes for fold layouts: Compact < 600 dp, Medium 600–839 dp, Expanded ≥ 840 dp. */
enum class FoldWidthClass {
    Compact,
    Medium,
    Expanded,
    ;

    companion object
}

fun FoldWidthClass.Companion.of(width: Dp): FoldWidthClass = when {
    width < 600.dp -> FoldWidthClass.Compact
    width < 840.dp -> FoldWidthClass.Medium
    else -> FoldWidthClass.Expanded
}

/**
 * Two panes side by side. When a vertical hinge crosses this layout, the start pane ends at the hinge's left
 * edge and the end pane starts at its right edge (mirrored in RTL), so nothing straddles the crease. The crease
 * of a flat inner screen counts too, not only separating (half-opened) hinges. Otherwise the start pane is
 * [fallbackStartWidth] wide.
 */
@Composable
fun HingeSplit(
    modifier: Modifier = Modifier,
    start: @Composable () -> Unit,
    end: @Composable () -> Unit,
    fallbackStartWidth: Dp,
) {
    val hinge = rememberHingeSpan()
    val window = LocalWindowInfo.current
    Layout(
        contents = listOf(start, end),
        modifier = modifier.then(hinge.modifier),
    ) { (startMeasurables, endMeasurables), constraints ->
        val width = constraints.maxWidth
        val span = with(hinge) { verticalIn(width, window.containerSize.width) }
        val startWidth: Int
        val endX: Int
        when {
            span == null -> {
                startWidth = fallbackStartWidth.roundToPx().coerceAtMost(width)
                endX = startWidth
            }
            layoutDirection == LayoutDirection.Ltr -> {
                startWidth = span.first
                endX = span.end
            }
            // placeRelative mirrors x in RTL, so the start pane is the physical right side of the hinge.
            else -> {
                startWidth = width - span.end
                endX = width - span.first
            }
        }
        val startPlaceables = startMeasurables.map { it.measure(constraints.fixedWidth(startWidth)) }
        val endPlaceables = endMeasurables.map { it.measure(constraints.fixedWidth(width - endX)) }
        val height = maxOf(startPlaceables.maxOfOrNull { it.height } ?: 0, endPlaceables.maxOfOrNull { it.height } ?: 0)
        layout(width, height) {
            startPlaceables.forEach { it.placeRelative(0, 0) }
            endPlaceables.forEach { it.placeRelative(endX, 0) }
        }
    }
}

private fun Constraints.fixedWidth(width: Int) = copy(minWidth = width, maxWidth = width)
