package com.nuvio.app.foldable.player

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

internal val FoldLevelWidth = 52.dp

/** The screen's brightness or the volume as an upright capsule filled to its level: tap or drag anywhere on it. */
@Composable
internal fun FoldLevelCapsule(
    icon: (Float) -> ImageVector,
    label: String,
    glass: FoldPlayerGlass,
    /** False while the controls are dimmed: the level is not read then. */
    active: Boolean,
    read: () -> Float?,
    write: (Float) -> Float?,
    onInteraction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var level by remember { mutableStateOf(read()) }
    var adjusting by remember { mutableStateOf(false) }
    LaunchedEffect(adjusting, active) {
        if (!active || adjusting) return@LaunchedEffect
        level = read()
        while (true) {
            delay(1000)
            level = read()
        }
    }
    val fraction = level?.coerceIn(0f, 1f) ?: 0f
    val update by rememberUpdatedState { value: Float -> level = write(value.coerceIn(0f, 1f)) ?: level }
    Column(
        modifier.width(FoldLevelWidth).foldPlayerGlass(glass)
            .drawBehind {
                // The empty part is sunk rather than the full one lit, so the figure on it stays readable.
                val surface = size.height * (1f - fraction)
                drawRect(Color.Black.copy(alpha = 0.3f), size = Size(size.width, surface))
                drawLine(Color.White.copy(alpha = if (adjusting) 1f else 0.7f), Offset(0f, surface), Offset(size.width, surface), 2.dp.toPx())
            }
            .pointerInput(Unit) { detectTapGestures { update(1f - it.y / size.height) } }
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragStart = { adjusting = true },
                    onDragEnd = { adjusting = false },
                    onDragCancel = { adjusting = false },
                ) { change, _ ->
                    change.consume()
                    update(1f - change.position.y / size.height)
                }
            }
            .semantics {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                if (level != null) {
                    setProgress { value ->
                        val applied = value.takeIf { it.isFinite() }?.let { write(it.coerceIn(0f, 1f)) } ?: return@setProgress false
                        level = applied
                        onInteraction()
                        true
                    }
                }
            }
            .padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        FoldTimeText("${(fraction * 100).roundToInt()}%", Modifier.clearAndSetSemantics { })
        Spacer(Modifier.weight(1f))
        Icon(icon(fraction), null, Modifier.size(22.dp), Color.White)
    }
}
