package com.nuvio.app.foldable

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.nuvio.app.core.ui.FoldPosture
import com.nuvio.app.core.ui.LocalFoldPosture
import kotlin.math.roundToInt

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
 * In tabletop, caps a modal sheet at the bottom pane's height, so the sheet rising from the bottom edge stops
 * [HingeClearance] below the hinge instead of on it; its content scrolls. No-op otherwise.
 */
@Composable
internal fun Modifier.foldSheetBelowHinge(): Modifier {
    val fold = LocalFoldPosture.current?.toFold() ?: return this
    val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    return heightIn(max = (windowHeight - fold.bottom - HingeClearance).coerceAtLeast(0.dp))
}

/** The properties for a dialog placed by [foldDialogPane]: bent, its window fills the screen so the pane can place it. */
@Composable
@ReadOnlyComposable
internal fun foldDialogProperties(): DialogProperties =
    DialogProperties(usePlatformDefaultWidth = LocalFoldPosture.current?.isHalfOpened != true)

/**
 * Places a dialog's box in one pane while the fold is bent, as [foldPane] does. `DialogSurface` applies it with
 * [foldDialogProperties] by default; a bare `BasicAlertDialog` passes both. The box then reports the whole window, so
 * the window grows to the screen, and a tap outside the placed box calls [onDismissRequest] as a tap outside a dialog
 * does. No-op when flat.
 */
@Composable
internal fun Modifier.foldDialogPane(onDismissRequest: () -> Unit): Modifier {
    if (LocalFoldPosture.current?.isHalfOpened != true) return this
    val dismiss by rememberUpdatedState(onDismissRequest)
    // Written by layout, read only by the tap handler: a plain holder, so layout passes write no snapshot state.
    val box = remember { PlacedBox() }
    return pointerInput(Unit) { detectTapGestures { if (it !in box.bounds) dismiss() } }
        .foldPane(onContentPlaced = { box.bounds = it })
}

/**
 * Centres the content in one pane while the fold is bent, [HingeClearance] clear of the hinge and of the screen
 * edges: the end pane in book posture (as [foldSheetPane]) unless [startPane], the top pane in tabletop. The content may be as large as
 * the pane; the element itself takes the whole space it is given, and [onContentPlaced] gets the content's bounds in it.
 * No-op when flat.
 *
 * The hinge is in the activity's coordinates, which this takes to start at the screen origin (the app draws full
 * screen); it is moved into the element's coordinates by the element's position on screen, so it also works in a
 * dialog's own window.
 */
@Composable
internal fun Modifier.foldPane(startPane: Boolean = false, onContentPlaced: (Rect) -> Unit = {}): Modifier {
    val posture = LocalFoldPosture.current?.takeIf { it.isHalfOpened } ?: return this
    var origin by remember { mutableStateOf(Offset.Zero) }
    return onPlaced { origin = it.positionOnScreen() }
        .layout { measurable, constraints ->
            if (!constraints.hasBoundedWidth || !constraints.hasBoundedHeight) {
                val placeable = measurable.measure(constraints)
                return@layout layout(placeable.width, placeable.height) { placeable.place(0, 0) }
            }
            val (width, height) = constraints.maxWidth to constraints.maxHeight
            val hinge = posture.hinge.toRect().translate(-origin)
            val pane = posture.paneIn(width.toFloat(), height.toFloat(), hinge, HingeClearance.toPx(), layoutDirection, startPane)
            val placeable = measurable.measure(
                Constraints(maxWidth = pane.width.toInt().coerceAtLeast(0), maxHeight = pane.height.toInt().coerceAtLeast(0)),
            )
            val x = (pane.left + (pane.width - placeable.width) / 2).roundToInt()
            val y = (pane.top + (pane.height - placeable.height) / 2).roundToInt()
            onContentPlaced(Rect(x.toFloat(), y.toFloat(), (x + placeable.width).toFloat(), (y + placeable.height).toFloat()))
            layout(width, height) { placeable.place(x, y) }
        }
}

/**
 * The pane of a [width] × [height] element with the [hinge] in its coordinates: the top pane in tabletop, the end pane
 * in book posture, or the start pane with [startPane], [clearance] clear of the hinge and of the element's edges.
 */
private fun FoldPosture.paneIn(
    width: Float,
    height: Float,
    hinge: Rect,
    clearance: Float,
    layoutDirection: LayoutDirection,
    startPane: Boolean = false,
): Rect = when {
    orientation == FoldPosture.Orientation.Horizontal -> Rect(clearance, clearance, width - clearance, hinge.top - clearance)
    (layoutDirection == LayoutDirection.Ltr) != startPane -> Rect(hinge.right + clearance, clearance, width - clearance, height - clearance)
    else -> Rect(clearance, clearance, hinge.left - clearance, height - clearance)
}.intersect(Rect(0f, 0f, width, height))

private class PlacedBox {
    var bounds = Rect.Zero
}
