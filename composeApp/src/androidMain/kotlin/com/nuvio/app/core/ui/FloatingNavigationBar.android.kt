package com.nuvio.app.core.ui

import com.nuvio.app.FoldOptions
import androidx.compose.foundation.background

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.jelly.JellyMotion
import com.nuvio.app.core.ui.jelly.JellyTabRow
import com.nuvio.app.core.ui.jelly.JellyTabTargets
import com.nuvio.app.core.ui.jelly.drawJellyGlow
import com.nuvio.app.core.ui.jelly.drawInJellyPill
import com.nuvio.app.core.ui.jelly.JellyPill
import com.nuvio.app.core.ui.jelly.JellyLens
import com.nuvio.app.core.ui.jelly.jellyTabLabelHeight
import com.nuvio.app.foldable.glass.FoldGlassSurface
import com.nuvio.app.foldable.glass.FoldGlassTier
import com.nuvio.app.foldable.glass.FoldGlassTokens
import dev.chrisbanes.haze.HazeState
import kotlin.math.abs
import kotlin.math.max

/** Settings' "Clear rim" off: the selected tab magnifies its centre instead of bending light at its edge. */
private val MagnifyingPill = FoldGlassTokens.Pill.copy(lens = 4.dp, magnification = 0.12f)

internal actual val floatingNavigationGlowSupported: Boolean
    get() = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU

@Composable
internal actual fun FloatingNavigationBar(
    items: List<FloatingNavigationItem>,
    modifier: Modifier,
    scrollState: NuvioNavBarScrollState?,
    hazeState: HazeState?,
    contentPadding: PaddingValues,
    compactSize: Boolean,
    glowEnabled: Boolean,
) {
    if (items.isEmpty()) return
    val simple = FoldOptions.simpleDock
    val solid = FoldOptions.opaqueDock
    val showGlow = !solid && (!floatingNavigationGlowSupported || glowEnabled)
    val glowStrength by animateFloatAsState(
        targetValue = if (showGlow) 1f else 0f,
        animationSpec = tween(if (FoldOptions.animateTabs) 240 else 0, easing = NuvioTokens.Motion.standard),
        label = "nav_glow_strength",
    )
    val tokens = MaterialTheme.nuvio
    val accentColor = tokens.colors.accent
    val labelFraction by animateFloatAsState(
        targetValue = if (simple || FoldOptions.fixedLabels) 1f else scrollState?.labelVisibility ?: 1f,
        animationSpec = tween(if (FoldOptions.animateTabs) 180 else 0, easing = NuvioTokens.Motion.standard),
        label = "jelly_labels",
    )
    val layoutDirection = LocalLayoutDirection.current
    val isRtl = layoutDirection == LayoutDirection.Rtl
    val selectedIndex = items.indexOfFirst { it.selected }
    val visualSelectedIndex = visualNavIndex(selectedIndex, items.size, isRtl)
    // Compose handles the system duration scale for standard transitions.
    // The custom spring uses frame timestamps, so opt it out explicitly too.
    val animated = FoldOptions.animateTabs && (android.os.Build.VERSION.SDK_INT < 26 ||
        android.animation.ValueAnimator.areAnimatorsEnabled())
    val motion = remember(items.size, isRtl, animated) {
        JellyMotion(visualSelectedIndex, items.size, animated)
    }
    // onSizeChanged may not fire when a policy change replaces the spring.
    val measured = remember { intArrayOf(0, 0) }
    val currentItems by rememberUpdatedState(items)
    val currentIsRtl by rememberUpdatedState(isRtl)
    val density = LocalDensity.current
    val lens = remember(motion, accentColor, density) { JellyLens(accentColor, density.density) }
    val clearRim = FoldOptions.clearRim
    val pill = remember(motion, items.size, clearRim) {
        JellyPill(if (clearRim) FoldGlassTokens.Pill else MagnifyingPill, motion, items.size)
    }
    val iconSize = if (compactSize) 24.dp else 28.dp
    val labelHeight = jellyTabLabelHeight(items, compactSize)
    val trackHeight = maxOf(
        48.dp + (if (compactSize) 8.dp else 16.dp) * labelFraction,
        iconSize + labelHeight * labelFraction + 16.dp,
    )
    val horizontalPadding = 58.dp - 30.dp * labelFraction

    LaunchedEffect(motion, density, items.size) {
        if (measured[0] > 0) motion.resize(measured[0] / density.density, measured[1] / density.density, items.size)
    }
    LaunchedEffect(motion, visualSelectedIndex) {
        motion.select(visualSelectedIndex)
    }
    LaunchedEffect(motion, motion.running) {
        if (!motion.running) return@LaunchedEffect
        var previous = withFrameNanos { it }
        while (motion.running) {
            withFrameNanos { now ->
                motion.advance((now - previous) / 1_000_000_000.0)
                previous = now
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(contentPadding)
            .padding(horizontal = horizontalPadding),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 400.dp)
                .fillMaxWidth()
                .height(trackHeight)
                .onSizeChanged {
                    measured[0] = it.width
                    measured[1] = it.height
                    motion.resize(it.width / density.density, it.height / density.density, items.size)
                }
                .pointerInput(motion, density, items.size, isRtl) {
                    detectJellyTabGestures(motion, density.density, { currentItems }, { currentIsRtl })
                },
        ) {
            if (simple) {
                val surface = MaterialTheme.colorScheme.surfaceContainerHigh
                val highlight = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                val mark = MaterialTheme.colorScheme.primary
                Box(Modifier.matchParentSize()
                    .background(surface, RoundedCornerShape(50))
                    .drawWithContent {
                        if (selectedIndex >= 0) {
                            val gap = 4.dp.toPx()
                            val cell = (size.width - gap * 2).coerceAtLeast(0f) / items.size
                            val height = (size.height - gap * 2).coerceAtLeast(0f)
                            val x = gap + cell * motion.frame.position
                            drawRoundRect(highlight, androidx.compose.ui.geometry.Offset(x, gap),
                                androidx.compose.ui.geometry.Size(cell, height),
                                androidx.compose.ui.geometry.CornerRadius(height / 2f))
                            val width = minOf(16.dp.toPx(), cell / 2f)
                            drawRoundRect(mark, androidx.compose.ui.geometry.Offset(x + (cell - width) / 2f, gap),
                                androidx.compose.ui.geometry.Size(width, 2.dp.toPx()),
                                androidx.compose.ui.geometry.CornerRadius(1.dp.toPx()))
                        }
                        drawContent()
                    }) {
                    JellyTabRow(
                        items, labelHeight, labelFraction, motion, active = false,
                        iconSize = iconSize, compactSize = compactSize, modifier = Modifier.matchParentSize(),
                    )
                    JellyTabTargets(items, labelHeight, labelFraction, motion, compactSize, Modifier.matchParentSize())
                }
            } else Box(
                modifier = Modifier.matchParentSize().graphicsLayer {
                    val frame = motion.frame
                    val scale = frame.trackScale
                    val stretch = frame.trackScaleX
                    val pivot = frame.originX * density.density - size.width * 0.5f
                    scaleX = scale * stretch
                    scaleY = scale
                    translationX = scale * (stretch * frame.panelOffset * density.density +
                        (1f - stretch) * pivot)
                    translationY = scale * frame.trackOffsetY * density.density
                },
            ) {
                FoldGlassSurface(
                    FoldGlassTokens.E2, hazeState, Modifier.matchParentSize(),
                    requested = if (solid) FoldGlassTier.Solid else FoldGlassTier.Liquid,
                    pill = pill.takeIf { selectedIndex >= 0 },
                ) {
                    Spacer(Modifier.matchParentSize().drawBehind { if (!solid) drawJellyGlow(motion.frame, lens, glowStrength) })
                }
                Box(
                    Modifier.matchParentSize().drawWithContent {
                        if (selectedIndex >= 0) {
                            clipPath(lens.path(motion.frame, size, items.size, density.density), ClipOp.Difference) {
                                this@drawWithContent.drawContent()
                            }
                        } else {
                            drawContent()
                        }
                    },
                ) {
                    JellyTabRow(
                        items, labelHeight, labelFraction, motion, active = false,
                        iconSize = iconSize, compactSize = compactSize, modifier = Modifier.matchParentSize(),
                    )
                }
                if (selectedIndex >= 0) {
                    Box(
                        Modifier.matchParentSize()
                            .clearAndSetSemantics {}
                            .drawWithContent {
                                drawInJellyPill(motion.frame, items.size, lens) { drawContent() }
                            },
                    ) {
                        JellyTabRow(
                            items, labelHeight, labelFraction, motion, active = true,
                            iconSize = iconSize, compactSize = compactSize, modifier = Modifier.matchParentSize(),
                        )
                    }
                }
                JellyTabTargets(items, labelHeight, labelFraction, motion, compactSize, Modifier.matchParentSize())
            }
        }
    }
}

internal fun visualNavIndex(logicalIndex: Int, count: Int, isRtl: Boolean): Int =
    if (logicalIndex in 0 until count && isRtl) count - 1 - logicalIndex else logicalIndex

internal fun logicalNavIndex(visualIndex: Int, count: Int, isRtl: Boolean): Int =
    if (visualIndex in 0 until count && isRtl) count - 1 - visualIndex else visualIndex

internal suspend fun PointerInputScope.detectJellyTabGestures(
    motion: JellyMotion,
    density: Float,
    currentItems: () -> List<FloatingNavigationItem>,
    isRtl: () -> Boolean,
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        motion.begin(down.position.x / density, down.position.y / density)
        var claimed = false
        var finished = false
        try {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (!motion.dragging) {
                    finished = true
                    break
                }
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (event.changes.count { it.pressed } > 1) break
                val delta = change.position - down.position
                if (max(abs(delta.x), abs(delta.y)) > viewConfiguration.touchSlop) claimed = true
                if (claimed) change.consume()
                awaitPointerEvent(PointerEventPass.Main)
                if (!motion.dragging) {
                    finished = true
                    break
                }
                if (change.isConsumed && !claimed) break
                motion.drag(delta.x / density, delta.y / density)
                if (!change.pressed) {
                    val visualIndex = motion.finish()
                    val items = currentItems()
                    val logicalIndex = logicalNavIndex(visualIndex, items.size, isRtl())
                    finished = true
                    items.getOrNull(logicalIndex)?.onClick?.invoke()
                    change.consume()
                    break
                }
            }
        } finally {
            if (!finished) {
                val items = currentItems()
                val selectedIndex = items.indexOfFirst { it.selected }
                motion.cancel(visualNavIndex(selectedIndex, items.size, isRtl()))
            }
        }
    }
}
