package com.nuvio.app.foldable

import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.roundToInt
import com.nuvio.app.core.ui.FoldPosture
import com.nuvio.app.core.ui.LocalFoldPosture

/** Book posture: a half-opened vertical hinge. Flat creases and tabletop keep the centred sheet. */
@Composable
@ReadOnlyComposable
private fun inBookPosture(): Boolean = LocalFoldPosture.current
    ?.let { it.isHalfOpened && it.orientation == FoldPosture.Orientation.Vertical } == true

/** A modal sheet's max width: the whole window in book posture, so [foldSheetPane] can place the sheet column. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
@ReadOnlyComposable
internal fun foldSheetMaxWidth(): Dp = if (inBookPosture()) Dp.Unspecified else BottomSheetDefaults.SheetMaxWidth

/**
 * In book posture, moves a sheet's content column into the end pane (the physical left pane in RTL), [HingeClearance]
 * clear of the hinge and of the window edge. A hinge that misses the sheet leaves it centred, at most
 * [BottomSheetDefaults.SheetMaxWidth] wide. No-op otherwise.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Modifier.foldSheetPane(): Modifier {
    if (!inBookPosture()) return this
    val hinge = rememberHingeSpan(halfOpenedOnly = true)
    val windowWidth = LocalWindowInfo.current.containerSize.width
    return then(hinge.modifier).layout { measurable, constraints ->
        if (!constraints.hasBoundedWidth) {
            val placeable = measurable.measure(constraints)
            return@layout layout(placeable.width, placeable.height) { placeable.place(0, 0) }
        }
        val width = constraints.maxWidth
        val span = with(hinge) { verticalIn(width, windowWidth) }
        val clearance = HingeClearance.roundToPx()
        val ltr = layoutDirection == LayoutDirection.Ltr
        val paneWidth = when {
            span == null -> BottomSheetDefaults.SheetMaxWidth.roundToPx().coerceAtMost(width)
            ltr -> width - span.end - 2 * clearance
            else -> span.first - 2 * clearance
        }.coerceAtLeast(0)
        val x = when {
            span == null -> (width - paneWidth) / 2
            ltr -> span.end + clearance
            else -> clearance
        }
        val placeable = measurable.measure(constraints.copy(minWidth = paneWidth, maxWidth = paneWidth))
        layout(width, placeable.height) { placeable.place(x, 0) }
    }
}

/**
 * Moves a dialog's surface into the top pane in tabletop posture, [HingeClearance] clear of the hinge and of the
 * screen edges. Put it first on the surface's modifier. No-op otherwise: in book posture the dialog's box is capped
 * at 560dp around the screen centre, which never reaches far enough into a pane.
 *
 * The surface reports the full available height so the window grows to the screen, then sits inside the pane.
 */
@Composable
fun Modifier.foldDialogPane(): Modifier {
    val posture = LocalFoldPosture.current
        ?.takeIf { it.isHalfOpened && it.orientation == FoldPosture.Orientation.Horizontal } ?: return this
    val screen = LocalWindowInfo.current.containerSize
    var origin by remember { mutableStateOf<Offset?>(null) }
    return onPlaced { origin = it.positionOnScreen() }.layout { measurable, constraints ->
        if (!constraints.hasBoundedHeight) {
            val placeable = measurable.measure(constraints)
            return@layout layout(placeable.width, placeable.height) { placeable.place(0, 0) }
        }
        val (width, height) = constraints.maxWidth to constraints.maxHeight
        val clearance = HingeClearance.toPx()
        val pane = Rect(clearance, clearance, screen.width - clearance, posture.hinge.top.toPx() - clearance)
        // Until placed, the window is where the platform centres it.
        val at = origin ?: Offset((screen.width - width) / 2f, (screen.height - height) / 2f)
        val local = pane.translate(-at).intersect(Rect(0f, 0f, width.toFloat(), height.toFloat()))
        val placeable = measurable.measure(
            Constraints(maxWidth = local.width.toInt().coerceAtLeast(0), maxHeight = local.height.toInt().coerceAtLeast(0)),
        )
        layout(width, height) {
            placeable.place(
                (local.left + (local.width - placeable.width) / 2).roundToInt(),
                (local.top + (local.height - placeable.height) / 2).roundToInt(),
            )
        }
    }
}
