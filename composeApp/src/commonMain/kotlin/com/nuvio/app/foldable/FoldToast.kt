package com.nuvio.app.foldable

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import com.nuvio.app.core.ui.FoldPosture
import com.nuvio.app.core.ui.LocalFoldPosture

/**
 * Keeps a toast host (which spans its parent's width) off a bent hinge. In book posture the toast is centred in the
 * end pane, [HingeClearance] clear of the hinge and of the edge, as [foldSheetPane] places sheets. In tabletop it is
 * kept in the top pane, [HingeClearance] above the hinge. No-op otherwise.
 */
@Composable
internal fun Modifier.foldToastPane(): Modifier {
    val posture = LocalFoldPosture.current?.takeIf { it.isHalfOpened } ?: return this
    if (posture.orientation == FoldPosture.Orientation.Vertical) return foldSheetPane()
    val hinge = rememberHingeSpan(halfOpenedOnly = true)
    return then(hinge.modifier).layout { measurable, constraints ->
        // Measured against the space below the host's top, which the hinge crosses even though the toast is short.
        val span = if (constraints.hasBoundedHeight) with(hinge) { horizontalIn(constraints.maxHeight) } else null
        val maxHeight = span?.let { (it.first - HingeClearance.roundToPx()).coerceIn(0, constraints.maxHeight) }
        val placeable = measurable.measure(
            if (maxHeight == null) constraints else constraints.copy(minHeight = 0, maxHeight = maxHeight),
        )
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }
}
