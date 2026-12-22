package com.nuvio.app.foldable

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.FloatingNavigationItem
import com.nuvio.app.core.ui.LocalFoldPosture
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.accentBrush
import com.nuvio.app.core.ui.gradientMask
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.themePalette
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import org.jetbrains.compose.resources.painterResource

private val RailWidth = 88.dp
private val CapsuleWidth = 64.dp
private val ItemHeight = 60.dp
private val CapsulePadding = 8.dp
private val EdgeGap = 12.dp
private val IndicatorInset = 6.dp
private val IndicatorShape = RoundedCornerShape(20.dp)
private val IconSize = 24.dp
private val CapsuleColor = Color(0xFF1C1C1E)
private const val MOTION_MILLIS = 300

/** True inside tab content while the rail replaces the top floating bar, so headers need no room for that bar. */
internal val LocalFoldNavigationRailShown = staticCompositionLocalOf { false }

/** Start padding that keeps tab content clear of [FoldNavigationRail]. */
@Composable
internal fun foldNavigationRailPadding(): PaddingValues {
    val start = WindowInsets.safeDrawing.only(WindowInsetsSides.Start).asPaddingValues()
        .calculateStartPadding(LocalLayoutDirection.current)
    return PaddingValues(start = start + RailWidth)
}

/**
 * The main tabs as a rail on the start edge, used from Medium width up. [classic] mirrors the flat classic
 * bottom bar; otherwise it is a floating glass capsule (blurred through [hazeState]) with an optional accent glow.
 * In tabletop posture the rail drops below the hinge, onto the half that lies on the table; the classic surface drops
 * with it, leaving the half above the hinge to the content.
 */
@Composable
internal fun FoldNavigationRail(
    items: List<FloatingNavigationItem>,
    classic: Boolean,
    glowEnabled: Boolean,
    hazeState: HazeState?,
    modifier: Modifier = Modifier,
) {
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val tabletopFold = LocalFoldPosture.current?.toFold()
    val paneTop by animateDpAsState(
        targetValue = tabletopFold?.bottom ?: 0.dp,
        animationSpec = tween(MOTION_MILLIS, easing = NuvioTokens.Motion.emphasized),
        label = "fold_rail_pane_top",
    )
    // Animated on its own combined target: deriving it from paneTop would hold it under the status bar for a while.
    val railTop by animateDpAsState(
        targetValue = (tabletopFold?.bottom ?: statusBarTop) + EdgeGap,
        animationSpec = tween(MOTION_MILLIS, easing = NuvioTokens.Motion.emphasized),
        label = "fold_rail_top",
    )
    Box(
        modifier = modifier
            .fillMaxHeight()
            .then(if (classic) Modifier.fromTop { paneTop }.background(MaterialTheme.nuvio.colors.background) else Modifier)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start))
            .width(RailWidth),
    ) {
        if (classic) {
            VerticalDivider(
                modifier = Modifier.align(Alignment.CenterEnd),
                thickness = NuvioTokens.Space.hairline,
                color = MaterialTheme.nuvio.colors.borderDefault,
            )
        }
        RailItems(
            items = items,
            capsule = !classic,
            glowEnabled = glowEnabled,
            hazeState = hazeState,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset { IntOffset(0, (railTop - if (classic) paneTop else 0.dp).roundToPx()) },
        )
    }
}

/** Lays the content out from [top] down to the bottom of its constraints, which stay the size it reports. */
private fun Modifier.fromTop(top: () -> Dp): Modifier = layout { measurable, constraints ->
    val y = top().roundToPx().coerceIn(0, constraints.maxHeight)
    val placeable = measurable.measure(
        constraints.copy(minHeight = (constraints.minHeight - y).coerceAtLeast(0), maxHeight = constraints.maxHeight - y),
    )
    layout(placeable.width, placeable.height + y) { placeable.place(0, y) }
}

@Composable
private fun RailItems(
    items: List<FloatingNavigationItem>,
    capsule: Boolean,
    glowEnabled: Boolean,
    hazeState: HazeState?,
    modifier: Modifier,
) {
    val accent = MaterialTheme.nuvio.colors.accent
    val selectedIndex = items.indexOfFirst { it.selected }
    val indicatorY by animateDpAsState(
        targetValue = ItemHeight * selectedIndex.coerceAtLeast(0),
        animationSpec = tween(MOTION_MILLIS, easing = NuvioTokens.Motion.emphasized),
        label = "fold_rail_indicator",
    )
    val glow by animateFloatAsState(
        targetValue = if (capsule && glowEnabled) 1f else 0f,
        animationSpec = tween(MOTION_MILLIS, easing = NuvioTokens.Motion.standard),
        label = "fold_rail_glow",
    )
    Box(
        modifier = modifier
            .width(CapsuleWidth)
            .then(if (capsule) Modifier.capsuleSurface(hazeState) else Modifier)
            .padding(vertical = CapsulePadding),
    ) {
        if (capsule && selectedIndex >= 0) {
            Box(
                Modifier
                    .offset { IntOffset(0, indicatorY.roundToPx()) }
                    .size(CapsuleWidth, ItemHeight)
                    .padding(horizontal = IndicatorInset)
                    .drawWithCache {
                        val halo = Brush.radialGradient(listOf(accent.copy(alpha = 0.35f), Color.Transparent), radius = size.width)
                        onDrawBehind { if (glow > 0f) drawCircle(halo, radius = size.width, alpha = glow) }
                    }
                    .clip(IndicatorShape)
                    .background(accent.copy(alpha = NuvioTokens.Opacity.selected)),
            )
        }
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.Top) {
            items.forEach { RailItem(it) }
        }
    }
}

private fun Modifier.capsuleSurface(hazeState: HazeState?): Modifier {
    val shape = RoundedCornerShape(NuvioTokens.Radius.full)
    return clip(shape)
        .then(if (hazeState != null) Modifier.hazeEffect(state = hazeState) { blurRadius = 24.dp } else Modifier)
        .background(CapsuleColor.copy(alpha = if (hazeState != null) 0.55f else 0.82f))
        .border(NuvioTokens.Border.thin, Color.White.copy(alpha = 0.06f), shape)
}

@Composable
private fun RailItem(item: FloatingNavigationItem) {
    val tokens = MaterialTheme.nuvio
    val tint = if (item.selected) Color.White else tokens.colors.textMuted
    val accentMask = if (item.selected) Modifier.gradientMask(MaterialTheme.themePalette.accentBrush()) else Modifier
    Column(
        modifier = Modifier
            .size(CapsuleWidth, ItemHeight)
            .selectable(selected = item.selected, role = Role.Tab, onClick = item.onClick)
            .clearAndSetSemantics { contentDescription = item.label },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        val iconModifier = Modifier.size(IconSize).then(accentMask)
        when {
            item.icon != null -> Icon(item.icon, null, iconModifier, tint)
            item.drawable != null -> Icon(painterResource(item.drawable), null, iconModifier, tint)
            else -> Box(Modifier.size(IconSize), contentAlignment = Alignment.Center) { item.content?.invoke(item.onClick) }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = item.label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = NuvioTokens.Type.labelXs,
                lineHeight = NuvioTokens.LineHeight.labelXs,
                fontWeight = if (item.selected) FontWeight.SemiBold else FontWeight.Normal,
            ),
            color = if (item.selected) tokens.colors.accent else tokens.colors.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
