package com.nuvio.app.foldable.dock

import com.nuvio.app.foldable.motion.FoldMotion
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.FloatingNavigationItem
import com.nuvio.app.core.ui.LocalFoldPosture
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.foldable.glass.FoldGlassTier
import com.nuvio.app.foldable.glass.FoldGlassTierKey
import com.nuvio.app.foldable.glass.FoldGlassTokens
import com.nuvio.app.foldable.glass.foldGlassBlur
import com.nuvio.app.foldable.glass.rememberFoldGlassTier
import dev.chrisbanes.haze.HazeState
import org.jetbrains.compose.resources.painterResource
import kotlin.math.abs
import kotlin.math.roundToInt

internal val FoldDockDropletRadius = 27.dp
private val IconSize = 24.dp

/** From the item's centre: the icon rises and the label sits below it once the item is selected. */
private val IconLift = 8.dp
private val LabelDrop = 14.dp
private val LabelInset = 9.dp
private val LabelSize = 10.5.sp
private val MinLabelSize = 8.5.sp

/** Idle icons, and idle labels where they show. */
internal const val FoldDockIdleAlpha = 0.92f

/** The padding that keeps tab content clear of a dock on [side], physical like the side itself. */
@Composable
internal fun foldDockContentPadding(side: FoldDockSide): PaddingValues {
    val safe = WindowInsets.safeDrawing.asPaddingValues()
    return when (side) {
        FoldDockSide.Left -> PaddingValues.Absolute(left = safe.calculateLeftPadding(LayoutDirection.Ltr) + FoldDockGeometry.ReservedWidth)
        FoldDockSide.Right -> PaddingValues.Absolute(right = safe.calculateRightPadding(LayoutDirection.Ltr) + FoldDockGeometry.ReservedWidth)
        FoldDockSide.Bottom -> PaddingValues()
    }
}

/**
 * The main tabs on an open fold: a slim glass dock on the [side] of the hand that holds the phone, a little below the
 * middle, where the thumb is. The last item sits apart in its own bubble. Tap an item, or slide along the dock and let go.
 * A tabletop fold moves it onto the half that lies on the table. Changing [side] sends it out through one edge and in
 * through the other. It fills its parent and takes no touches outside the dock.
 */
@Composable
internal fun FoldDock(
    items: List<FloatingNavigationItem>,
    side: FoldDockSide,
    hazeState: HazeState?,
    modifier: Modifier = Modifier,
    solid: Boolean = false,
    glowEnabled: Boolean = true,
    labelsAlways: Boolean = false,
    animated: Boolean = true,
) {
    val safe = WindowInsets.safeDrawing.asPaddingValues()
    val crease = LocalFoldPosture.current?.toFold()
    var shownSide by remember { mutableStateOf(side) }
    // It slides in when it first shows, not each time a page above the tabs closes: then it is uncovered where it was.
    var arrived by rememberSaveable { mutableStateOf(false) }
    val away = remember { Animatable(if (animated && !arrived) 1f else 0f) }
    LaunchedEffect(side, animated) {
        if (!animated) {
            shownSide = side
            away.snapTo(0f)
            arrived = true
            return@LaunchedEffect
        }
        if (shownSide != side) {
            away.animateTo(1f, FoldMotion.fade())
            shownSide = side
        }
        arrived = true
        away.animateTo(0f, FoldMotion.lively())
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val areaTop = (crease?.bottom ?: safe.calculateTopPadding()) + FoldDockGeometry.EdgeGap
        val areaBottom = maxHeight - safe.calculateBottomPadding() - FoldDockGeometry.EdgeGap
        val geometry = FoldDockGeometry.fitting(items.size, areaBottom - areaTop)
        val top by animateDpAsState(
            targetValue = foldDockTop(areaTop, areaBottom, geometry.height),
            animationSpec = spring(dampingRatio = 0.8f, stiffness = 300f),
        )
        val onLeft = shownSide == FoldDockSide.Left
        val edge = FoldDockGeometry.EdgeGap +
            if (onLeft) safe.calculateLeftPadding(LayoutDirection.Ltr) else safe.calculateRightPadding(LayoutDirection.Ltr)
        Dock(
            items = items,
            geometry = geometry,
            hazeState = hazeState,
            solid = solid,
            glowEnabled = glowEnabled,
            labelsAlways = labelsAlways,
            animated = animated,
            sliding = away.isRunning,
            slide = { (edge + FoldDockGeometry.Width + ShadowReach) * if (onLeft) -away.value else away.value },
            modifier = Modifier
                .align(if (onLeft) AbsoluteAlignment.TopLeft else AbsoluteAlignment.TopRight)
                .absoluteOffset { IntOffset(if (onLeft) edge.roundToPx() else -edge.roundToPx(), top.roundToPx()) },
        )
    }
}

/** How far past the dock its shadow shows, so a dock that slid away leaves nothing behind. */
private val ShadowReach = 24.dp

@Composable
private fun Dock(
    items: List<FloatingNavigationItem>,
    geometry: FoldDockGeometry,
    hazeState: HazeState?,
    solid: Boolean,
    glowEnabled: Boolean,
    labelsAlways: Boolean,
    animated: Boolean,
    sliding: Boolean,
    slide: () -> Dp,
    modifier: Modifier,
) {
    val selectedIndex = items.indexOfFirst { it.selected }.coerceAtLeast(0)
    val droplet = rememberFoldDockDroplet(selectedIndex, animated)
    val currentItems by rememberUpdatedState(items)
    val haptics = LocalHapticFeedback.current
    Box(
        modifier
            .size(FoldDockGeometry.Width, geometry.height)
            .pointerInput(geometry) {
                var over = 0
                slideToSelect(
                    // An item with content of its own answers to a long press: the profile opens its switcher.
                    keepsLongPress = { y -> currentItems.getOrNull(geometry.positionAt(y.toDp()).roundToInt())?.content != null },
                    onHold = {
                        droplet.held = it
                        if (it) over = droplet.target.roundToInt()
                    },
                    onSlide = { y ->
                        val at = geometry.positionAt(y.toDp())
                        droplet.lead(at)
                        if (at.roundToInt() != over) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        over = at.roundToInt()
                    },
                    onRelease = {
                        droplet.letGo(over.toFloat())
                        currentItems.getOrNull(over)?.onClick?.invoke()
                    },
                    onCancel = { droplet.letGo(currentItems.indexOfFirst { it.selected }.coerceAtLeast(0).toFloat()) },
                )
            }
            .selectableGroup(),
    ) {
        FoldDockGlass(
            geometry = geometry,
            droplet = droplet,
            hazeState = hazeState,
            requested = if (solid) FoldGlassTier.Solid else FoldGlassTier.Liquid,
            glow = if (glowEnabled) MaterialTheme.nuvio.colors.accent else Color.Transparent,
            sliding = sliding,
            slide = slide,
            modifier = Modifier.matchParentSize(),
        )
        // The lens swells and slides the glass itself. Doing either from outside would move its backdrop, which then has to be
        // blurred anew on every frame.
        Box(
            Modifier.matchParentSize().graphicsLayer {
                scaleX = 1f + FoldDockPressGrowth * droplet.press
                scaleY = scaleX
                translationX = slide().toPx()
            },
        ) {
            items.forEachIndexed { index, item ->
                DockItem(
                    item = item,
                    height = geometry.itemHeight,
                    labelAlways = labelsAlways,
                    selection = { droplet.selection(index) },
                    modifier = Modifier.offset {
                        IntOffset(0, (geometry.centerOf(index.toFloat()) - geometry.itemHeight / 2).roundToPx())
                    },
                )
            }
        }
    }
}

/** How much a held dock swells, as a share of its size. */
internal const val FoldDockPressGrowth = 0.035f

/**
 * A press that moves along the dock past the touch slop becomes a slide, and the items stop seeing it, also when the finger
 * rested first. A plain tap belongs to the item, and so does a long press where [keepsLongPress] says so.
 */
private suspend fun PointerInputScope.slideToSelect(
    keepsLongPress: Density.(Float) -> Boolean,
    onHold: (Boolean) -> Unit,
    onSlide: Density.(Float) -> Unit,
    onRelease: () -> Unit,
    onCancel: () -> Unit,
) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
    val keepsLongPress = keepsLongPress(down.position.y)
    var sliding = false
    var released = false
    onHold(true)
    try {
        while (true) {
            val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
            if (!sliding) {
                if (!change.pressed) break
                if (keepsLongPress && change.uptimeMillis - down.uptimeMillis > viewConfiguration.longPressTimeoutMillis) break
                sliding = abs(change.position.y - down.position.y) > viewConfiguration.touchSlop
            }
            if (!sliding) continue
            change.consume()
            onSlide(change.position.y)
            if (!change.pressed) {
                released = true
                onRelease()
                break
            }
        }
    } finally {
        if (sliding && !released) onCancel()
        onHold(false)
    }
}

/** The glass itself: one pass of the liquid lens where the device draws it, else blur, tint or a solid fill in the same shape. */
@Composable
private fun FoldDockGlass(
    geometry: FoldDockGeometry,
    droplet: FoldDockDroplet,
    hazeState: HazeState?,
    requested: FoldGlassTier,
    glow: Color,
    sliding: Boolean,
    slide: () -> Dp,
    modifier: Modifier,
) {
    val tier = rememberFoldGlassTier(requested, hasBackdrop = hazeState != null)
    val lens = if (tier == FoldGlassTier.Liquid) rememberFoldDockLens(geometry, droplet, glow, slide) else null
    val drawn = when {
        lens != null || tier == FoldGlassTier.Tinted || tier == FoldGlassTier.Solid -> tier
        // Only the lens can slide with a live blur; moved from outside, the blur would show black.
        sliding -> FoldGlassTier.Tinted
        else -> FoldGlassTier.Frosted
    }
    val semantics = modifier.semantics { this[FoldGlassTierKey] = drawn }
    if (lens != null && hazeState != null) {
        Box(semantics.then(lens).foldGlassBlur(LensBlur, hazeState))
        return
    }
    val shape = remember(geometry) { dockShape(geometry) }
    Box(
        semantics
            .graphicsLayer { translationX = slide().toPx() }
            .clip(shape)
            .then(if (drawn == FoldGlassTier.Frosted && hazeState != null) Modifier.foldGlassBlur(FrostedBlur, hazeState) else Modifier)
            .plainGlass(geometry, droplet, drawn, glow),
    )
}

/** Less than other glass: shapes behind the dock have to stay recognisable for their bending to show. */
private val LensBlur = 4.dp

/** Without the lens nothing darkens busy art pixel by pixel, so it is blurred until no shape competes with a label. */
private val FrostedBlur = 24.dp

/**
 * The dock as one liquid lens over what is drawn after it, or null when this device can't draw it (below API 33, iOS, or a
 * shader failure). It reads [droplet]
 * and [slide], how far the dock is from its place, in the layer phase only.
 */
@Composable
internal expect fun rememberFoldDockLens(
    geometry: FoldDockGeometry,
    droplet: FoldDockDroplet,
    glow: Color,
    slide: () -> Dp,
): Modifier?

private fun dockShape(geometry: FoldDockGeometry) = GenericShape { size, _ ->
    val capsule = geometry.capsuleHeight / geometry.height * size.height
    addRoundRect(RoundRect(Rect(0f, 0f, size.width, capsule), CornerRadius(size.width / 2)))
    addOval(Rect(0f, size.height - size.width, size.width, size.height))
}

private fun Modifier.plainGlass(
    geometry: FoldDockGeometry,
    droplet: FoldDockDroplet,
    tier: FoldGlassTier,
    glow: Color,
): Modifier = drawWithCache {
    val fill = FoldGlassTokens.Tint.copy(alpha = if (tier == FoldGlassTier.Solid) 1f else FoldGlassTokens.FallbackAlpha)
    val rim = Brush.linearGradient(
        0f to Color.White.copy(alpha = 0.42f),
        0.45f to Color.White.copy(alpha = 0.08f),
        1f to Color.White.copy(alpha = 0.22f),
        start = Offset.Zero,
        end = Offset(size.width, size.height),
    )
    // Clipped to the dock's shape, so half of the stroke shows.
    val outline = Path().apply {
        addRoundRect(RoundRect(Rect(0f, 0f, size.width, geometry.capsuleHeight.toPx()), CornerRadius(size.width / 2)))
        addOval(Rect(0f, size.height - size.width, size.width, size.height))
    }
    val stroke = Stroke(2.dp.toPx())
    val hairline = Stroke(1.dp.toPx())
    val radius = CornerRadius(FoldDockDropletRadius.toPx())
    onDrawBehind {
        drawRect(fill)
        val drop = droplet.bounds(geometry, this)
        val topLeft = Offset(size.width / 2 - drop.halfWidth, drop.centerY - drop.halfHeight)
        val dropSize = Size(drop.halfWidth * 2, drop.halfHeight * 2)
        drawRoundRect(Color.White.copy(alpha = 0.10f), topLeft, dropSize, radius)
        // Behind the icon only: over white art the label below has no contrast to spare.
        val halo = Brush.verticalGradient(
            listOf(glow.copy(alpha = glow.alpha * 0.18f), Color.Transparent),
            startY = topLeft.y,
            endY = topLeft.y + dropSize.height * 0.55f,
        )
        drawRoundRect(halo, topLeft, dropSize, radius)
        drawRoundRect(rim, topLeft, dropSize, radius, style = hairline)
        drawPath(outline, rim, style = stroke)
    }
}

/** An icon that lifts to make room for its label as the drop reaches it. All of it moves in the layer phase. */
@Composable
private fun DockItem(
    item: FloatingNavigationItem,
    height: Dp,
    labelAlways: Boolean,
    selection: () -> Float,
    modifier: Modifier,
) {
    val interactions = remember { MutableInteractionSource() }
    val focused by interactions.collectIsFocusedAsState()
    val shown = { if (labelAlways) 1f else selection() }
    Box(
        modifier = modifier
            .size(FoldDockGeometry.Width, height)
            .selectable(
                selected = item.selected,
                interactionSource = interactions,
                indication = null,
                role = Role.Tab,
                onClick = item.onClick,
            )
            .clearAndSetSemantics { contentDescription = item.label }
            .then(if (focused) Modifier.border(2.dp, Color.White, RoundedCornerShape(FoldDockDropletRadius)) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .graphicsLayer {
                    translationY = -IconLift.toPx() * shown()
                    alpha = FoldDockIdleAlpha + (1f - FoldDockIdleAlpha) * selection()
                    val scale = 1f + 0.06f * selection()
                    scaleX = scale
                    scaleY = scale
                }
                .size(IconSize),
            contentAlignment = Alignment.Center,
        ) {
            when {
                item.icon != null -> Icon(item.icon, null, Modifier.size(IconSize), Color.White)
                item.drawable != null -> Icon(painterResource(item.drawable), null, Modifier.size(IconSize), Color.White)
                else -> CompositionLocalProvider(LocalContentColor provides Color.White) { item.content?.invoke(item.onClick) }
            }
        }
        Text(
            text = item.label,
            modifier = Modifier
                .graphicsLayer {
                    translationY = LabelDrop.toPx() + 4.dp.toPx() * (1f - shown())
                    alpha = shown() * if (labelAlways) FoldDockIdleAlpha + (1f - FoldDockIdleAlpha) * selection() else 1f
                }
                .width(FoldDockGeometry.Width - (FoldDockGeometry.Inset + LabelInset) * 2),
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            ),
            color = Color.White,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            autoSize = TextAutoSize.StepBased(minFontSize = MinLabelSize, maxFontSize = LabelSize, stepSize = 0.5.sp),
        )
    }
}
