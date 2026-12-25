package com.nuvio.app.foldable.details

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.MutableRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.nuvio.app.core.ui.nuvioHorizontalScrollBleed
import com.nuvio.app.foldable.glass.FoldGlassPill
import com.nuvio.app.foldable.glass.FoldGlassTokens
import com.nuvio.app.foldable.glass.LocalFoldSolidGlass
import com.nuvio.app.foldable.glass.foldGlassPanel
import com.nuvio.app.foldable.glass.foldPressLight
import kotlinx.coroutines.flow.first

private val SegmentHeight = 40.dp
private val BarPadding = 4.dp

/** One season's place on the bar, in px. */
private data class Segment(val left: Float = 0f, val width: Float = 0f)

private class SeasonBead(private val position: State<Float>, private val segments: List<Segment>) : FoldGlassPill(FoldGlassTokens.Bead) {
    override fun Density.place(size: Size, out: MutableRect) {
        val at = position.value.coerceIn(0f, segments.lastIndex.toFloat())
        val from = segments[at.toInt()]
        val to = segments[(at.toInt() + 1).coerceAtMost(segments.lastIndex)]
        val left = lerp(from.left, to.left, at % 1f)
        out.set(left, BarPadding.toPx(), left + lerp(from.width, to.width, at % 1f), size.height - BarPadding.toPx())
    }
}

/** The seasons on one piece of glass, whose bead slides to the selected one, and [trailing] after them. Scrolls when long. */
@Composable
internal fun FoldSeasonBar(
    seasons: List<Int>,
    current: Int,
    label: (Int) -> String,
    horizontalScrollPadding: Dp,
    onSelect: (Int) -> Unit,
    onLongPress: ((Int) -> Unit)?,
    trailing: @Composable () -> Unit,
) {
    val index = seasons.indexOf(current).coerceAtLeast(0)
    val position = animateFloatAsState(index.toFloat(), spring(0.74f, 380f))
    val segments = remember(seasons) { mutableStateListOf(*Array(seasons.size) { Segment() }) }
    val bead = remember(segments, position) { SeasonBead(position, segments) }
    val scroll = rememberScrollState()
    val barPadding = with(LocalDensity.current) { BarPadding.toPx() }
    KeepInView(scroll, segments, index)
    Row(
        Modifier
            .nuvioHorizontalScrollBleed(horizontalScrollPadding)
            .horizontalScroll(scroll)
            .padding(horizontal = horizontalScrollPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .foldGlassPanel(FoldGlassTokens.Button, LocalFoldSolidGlass.current, FoldGlassTokens.Button.alphaFloor, bead).foldPressLight()
                .padding(BarPadding),
        ) {
            seasons.forEachIndexed { place, season ->
                val chosen = season == current
                Box(
                    Modifier
                        .onPlaced { segments[place] = Segment(it.positionInParent().x + barPadding, it.size.width.toFloat()) }
                        .height(SegmentHeight)
                        .clip(CircleShape)
                        .combinedClickable(
                            role = Role.Tab,
                            onClick = { onSelect(season) },
                            onLongClick = onLongPress?.let { press -> { press(season) } },
                        )
                        .semantics { selected = chosen }
                        .padding(horizontal = 22.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label(season),
                        color = if (chosen) Color.White else Color.White.copy(alpha = 0.9f),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
        }
        trailing()
    }
}

/** Scrolls the season at [index] towards the middle: at once when the bar is first shown, smoothly from then on. */
@Composable
private fun KeepInView(scroll: ScrollState, segments: List<Segment>, index: Int) {
    val shown = remember(segments) { booleanArrayOf(false) }
    LaunchedEffect(segments, index) {
        val segment = snapshotFlow { segments[index] }.first { it.width > 0f }
        val target = (segment.left + segment.width / 2 - scroll.viewportSize / 2).toInt()
        if (shown[0]) scroll.animateScrollTo(target) else scroll.scrollTo(target)
        shown[0] = true
    }
}
