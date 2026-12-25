package com.nuvio.app.foldable.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.nuvio.app.foldable.glass.FoldGlassTokens
import com.nuvio.app.foldable.glass.foldGlassPanel
import com.nuvio.app.foldable.glass.foldPressLight
import com.nuvio.app.foldable.motion.pressScale
import kotlin.math.abs
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.fold_hero_more
import nuvio.composeapp.generated.resources.fold_hero_next
import nuvio.composeapp.generated.resources.fold_hero_previous
import nuvio.composeapp.generated.resources.home_view_details
import org.jetbrains.compose.resources.stringResource

private val ControlHeight = 52.dp
private val ControlGap = 12.dp
/** The one filled button of a hero, and the text on it. */
internal val FoldActionInk = Color(0xFF0C0A12)
internal val FoldActionFill = Brush.verticalGradient(listOf(Color.White, Color(0xFFE9E7F2)))

/** The titles before and after the one a hero shows, and how to go there. */
internal class FoldHeroSteps(val previous: String, val next: String, val go: (Int) -> Unit)

/**
 * The hero's controls in one row. [wide] keeps the pager at the end, away from the title's own buttons; a narrow hero has room
 * for "next" only, and swiping goes both ways.
 */
@Composable
internal fun FoldHeroControls(
    title: String,
    pager: PagerState,
    count: Int,
    steps: FoldHeroSteps?,
    wide: Boolean,
    solid: Boolean,
    onDetails: (() -> Unit)?,
    onMore: (() -> Unit)?,
) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val labelled = LocalDensity.current.fontScale <= 1.5f && maxWidth >= 284.dp
    Row(horizontalArrangement = Arrangement.spacedBy(ControlGap), verticalAlignment = Alignment.CenterVertically) {
        if (onDetails != null) DetailsButton(labelled, if (wide || !labelled) Modifier else Modifier.weight(1f), onDetails)
        if (onMore != null) {
            FoldGlassButton(Icons.Rounded.MoreVert, stringResource(Res.string.fold_hero_more, title), solid, onClick = onMore)
        }
        if (steps != null) {
            if (wide) {
                Spacer(Modifier.weight(1f))
                HeroPager(pager, count, steps, solid)
            } else {
                FoldGlassButton(Icons.AutoMirrored.Rounded.KeyboardArrowRight, stringResource(Res.string.fold_hero_next, steps.next), solid) { steps.go(1) }
            }
        }
    }
}

@Composable
private fun DetailsButton(labelled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val label = stringResource(Res.string.home_view_details)
    val press = remember { MutableInteractionSource() }
    Box(
        modifier.pressScale(press).height(ControlHeight).clip(CircleShape).background(FoldActionFill)
            .clickable(press, LocalIndication.current, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (labelled) {
            Text(
                label,
                Modifier.widthIn(max = 220.dp).padding(horizontal = 26.dp),
                color = FoldActionInk,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            Icon(Icons.Rounded.Info, label, Modifier.size(ControlHeight).padding(14.dp), FoldActionInk)
        }
    }
}

/** A round button on glass, white while [active]. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FoldGlassButton(
    icon: ImageVector,
    label: String,
    solid: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = ControlHeight,
    active: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val press = remember { MutableInteractionSource() }
    val face = if (active) {
        Modifier.clip(CircleShape).background(FoldActionFill)
    } else {
        Modifier.foldGlassPanel(FoldGlassTokens.Button, solid, FoldGlassTokens.Button.alphaFloor).foldPressLight()
    }
    Box(
        modifier.pressScale(press).size(size).then(face)
            .combinedClickable(press, LocalIndication.current, role = Role.Button, onLongClick = onLongClick, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, Modifier.size(size / 2), if (active) FoldActionInk else Color.White)
    }
}

/** Back, where we are, and on, in one piece of glass. */
@Composable
private fun HeroPager(pager: PagerState, count: Int, steps: FoldHeroSteps, solid: Boolean) = Row(
    Modifier.height(ControlHeight).foldGlassPanel(FoldGlassTokens.Button, solid, FoldGlassTokens.Button.alphaFloor).foldPressLight(),
    verticalAlignment = Alignment.CenterVertically,
) {
    PagerStep(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, stringResource(Res.string.fold_hero_previous, steps.previous)) { steps.go(-1) }
    HeroDots(pager, count)
    PagerStep(Icons.AutoMirrored.Rounded.KeyboardArrowRight, stringResource(Res.string.fold_hero_next, steps.next)) { steps.go(1) }
}

@Composable
private fun PagerStep(icon: ImageVector, label: String, onClick: () -> Unit) {
    Icon(icon, label, Modifier.size(48.dp, ControlHeight).clickable(role = Role.Button, onClick = onClick).padding(11.dp), Color.White)
}

private const val MaxDots = 5
private val DotSize = 5.dp
private val DotGap = 5.dp
private val DotStretch = 11.dp

/** At most [MaxDots] dots; the long one is as far along them as the title is among all titles. Dragging only redraws. */
@Composable
private fun HeroDots(pager: PagerState, count: Int) {
    val dots = minOf(count, MaxDots)
    Canvas(Modifier.size((DotSize + DotGap) * dots - DotGap + DotStretch, DotSize)) {
        // Clamped: crossing the wrap point never sweeps through unrelated titles.
        val title = (pager.currentPage % count + pager.currentPageOffsetFraction).coerceIn(0f, count - 1f)
        val slot = title * (dots - 1) / (count - 1)
        var start = 0f
        repeat(dots) { index ->
            val nearness = (1 - abs(slot - index)).coerceAtLeast(0f)
            val width = (DotSize + DotStretch * nearness).toPx()
            drawRoundRect(
                Color.White,
                topLeft = Offset(if (layoutDirection == LayoutDirection.Ltr) start else size.width - start - width, 0f),
                size = Size(width, size.height),
                cornerRadius = CornerRadius(size.height / 2),
                alpha = 0.6f + 0.4f * nearness,
            )
            start += width + DotGap.toPx()
        }
    }
}
