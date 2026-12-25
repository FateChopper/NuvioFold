package com.nuvio.app.foldable.motion

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.nuvio.app.foldable.hinge.LocalFoldBend
import com.nuvio.app.foldable.motion.ContainerTransform.ramp
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** The physical screen that shows the app, whatever part of it the app's window takes. */
internal data class DeviceScreen(
    /** As the screen is held now. */
    val size: IntSize,
    val displayId: Int = 0,
    /** Held a quarter turn away from how it is built. */
    val rotated: Boolean = false,
    /** Whether the app fills it. */
    val filled: Boolean = true,
) {
    val shape: Float get() = maxOf(size.width, size.height).toFloat() / minOf(size.width, size.height).coerceAtLeast(1)
    val area: Long get() = size.width.toLong() * size.height
}

internal enum class FoldTurnKind(val millis: Int, val degrees: Float) {
    /** Onto the inner screen. */
    Open(560, 28f),

    /** Onto the cover. */
    Shut(340, 18f),
}

/**
 * Tells a move between the device's two screens from everything else that gives the window another size: rotating keeps
 * the screen's shape, and so do split screen, a freeform window and another resolution.
 */
internal class ScreenMoves {
    private var last: DeviceScreen? = null

    fun to(screen: DeviceScreen): FoldTurnKind? {
        val from = last
        last = screen
        return when {
            from == null || from.displayId != screen.displayId || !screen.filled -> null
            abs(from.shape - screen.shape) < SameShape * from.shape -> null
            screen.area > from.area -> FoldTurnKind.Open
            else -> FoldTurnKind.Shut
        }
    }
}

/**
 * The page turning open from the crease when the device is unfolded onto its inner screen, and shut on the cover. It
 * belongs to the window's FoldBend, which leaves the panes to it until it is done.
 */
@Stable
internal class FoldTurn {
    var kind by mutableStateOf(FoldTurnKind.Open)
        private set

    /** Whether the crease stands upright, as in a book, or lies across, as in a notepad. */
    var upright by mutableStateOf(true)
        private set

    /** Read this and [progress] only while laying out or drawing. */
    var playing by mutableStateOf(false)
        private set
    var progress by mutableFloatStateOf(1f)
        private set
    private var round by mutableIntStateOf(0)

    /** Call it while composing for the new screen, so that the first frame there is the first one of the turn. */
    fun begin(kind: FoldTurnKind, screen: DeviceScreen) {
        this.kind = kind
        val tall = screen.shape > TallShape
        upright = (tall == (kind == FoldTurnKind.Shut)) != screen.rotated
        progress = 0f
        playing = true
        round++
    }

    suspend fun run() = snapshotFlow { round }.collectLatest {
        if (!playing) return@collectLatest
        animate(0f, 1f, animationSpec = tween(kind.millis, easing = TurnEasing)) { value, _ -> progress = value }
        playing = false
    }

    /** The page's elements still take their places for the new screen without a way of their own. */
    val arranges get() = playing && progress < ArrangedBy

    /** How much of what the hinge does by itself shows. */
    val yields get() = if (playing) progress else 1f

    /** How far something at [center] still is from its place in [window]: art stands from the start, the rest comes from the crease. */
    fun GraphicsLayerScope.settleFromCrease(center: Offset, window: IntSize) {
        if (!playing) return
        val left = 1f - ramp(progress, 0.08f, 1f)
        when {
            upright -> translationX += (creaseIn(window.width) - center.x) * SettleShare * left
            else -> translationY += (creaseIn(window.height) - center.y) * SettleShare * left
        }
        alpha *= ramp(progress, 0f, 0.45f)
    }

    /** Where the crease is on a side of [length]: in the middle, or at the edge on the cover. */
    private fun creaseIn(length: Int) = if (kind == FoldTurnKind.Open) length / 2f else 0f
}

/** The whole page turning about the crease, with a light that runs along it. Not while [still], as a video cannot turn. */
@Composable
internal fun Modifier.turnsWithFold(still: Boolean): Modifier {
    val turn = LocalFoldBend.current?.turn ?: return this
    val stays by rememberUpdatedState(still)
    return this then remember(turn) {
        Modifier.drawWithCache {
            val stage = FoldTurnStage(turn, size)
            onDrawWithContent { if (turn.playing && !stays) with(stage) { turnPage() } else drawContent() }
        }
            // One layer, so that turning it does not draw the page again.
            .graphicsLayer()
    }
}

/** Something at the edge of the page, on its [side] of it (-1 or 1), that arrives from the crease as the page opens. */
@Composable
internal fun Modifier.arrivesWithFold(side: Int = 0, distance: Dp = ArrivalDistance): Modifier {
    val turn = LocalFoldBend.current?.turn ?: return this
    return graphicsLayer {
        if (!turn.playing) return@graphicsLayer
        val left = 1f - ramp(turn.progress, 0.1f, 1f)
        translationX = -side * distance.toPx() * left
        if (side != 0) return@graphicsLayer
        alpha = ramp(turn.progress, 0.1f, 0.6f)
        val scale = 1f - (1f - FoldMotion.RecedeScale) * left
        scaleX = scale
        scaleY = scale
    }
}

/** Draws one turn in a window of [size]. The page is taken as drawn upright; a crease that lies across swaps the axes. */
private class FoldTurnStage(private val turn: FoldTurn, size: Size) {
    private val opens = turn.kind == FoldTurnKind.Open
    private val upright = turn.upright
    private val along = if (upright) size.height else size.width
    private val across = if (upright) size.width else size.height
    private val crease = if (opens) across / 2 else 0f
    private val reach = across - crease
    private val pivot = at(crease, along / 2)
    private val far = area(crease, 0f, across, along)
    private val near = area(0f, 0f, crease, along)
    private val matrix = Matrix()

    private val shadeStops = arrayOf(0f to Color.Black, 0.12f to Color.Black.copy(alpha = 0.62f), 0.6f to Color.Black.copy(alpha = 0.2f), 1f to Color.Black.copy(alpha = 0.1f))
    private val farShade = gradient(crease, across)
    private val nearShade = gradient(crease, 0f)
    private val glow = Brush.radialGradient(
        0f to Color.White, 0.35f to Color.White.copy(alpha = 0.38f), 1f to Color.Transparent,
        center = Offset.Zero, radius = along * GlowLength,
    )
    private val glowArea = Rect(Offset.Zero, along * GlowLength)

    fun ContentDrawScope.turnPage() {
        val progress = turn.progress
        val left = 1f - progress
        val angle = turn.kind.degrees * left * DegreesToRadians
        turnHalf(far, 1, angle, farShade, left)
        if (opens) turnHalf(near, -1, angle, nearShade, left)
        drawLight(progress)
    }

    private fun ContentDrawScope.turnHalf(half: Rect, side: Int, angle: Float, shade: Brush, left: Float) {
        // The outer edge starts nearer to the eye, so the page is never smaller than the window.
        val depth = -side * sin(angle) / (reach * EyeDistance)
        matrix.reset()
        if (upright) {
            matrix[0, 0] = cos(angle)
            matrix[0, 3] = depth
        } else {
            matrix[1, 1] = cos(angle)
            matrix[1, 3] = depth
        }
        withTransform({
            translate(pivot.x, pivot.y)
            transform(matrix)
            translate(-pivot.x, -pivot.y)
            clipRect(half.left, half.top, half.right, half.bottom)
        }) {
            this@turnHalf.drawContent()
            drawRect(shade, half.topLeft, half.size, alpha = ShadeAlpha * left)
        }
    }

    private fun DrawScope.drawLight(progress: Float) {
        val alpha = LightAlpha * sin(PI.toFloat() * ramp(progress, 0f, 0.96f))
        if (alpha <= 0f) return
        val position = at(crease, along * (-0.15f + 1.3f * progress))
        withTransform({
            translate(position.x, position.y)
            if (upright) scale(GlowWidth, 1f, Offset.Zero) else scale(1f, GlowWidth, Offset.Zero)
        }) { drawRect(glow, glowArea.topLeft, glowArea.size, alpha, blendMode = BlendMode.Plus) }
    }

    private fun at(across: Float, along: Float) = if (upright) Offset(across, along) else Offset(along, across)

    private fun area(from: Float, top: Float, to: Float, bottom: Float) =
        if (upright) Rect(from, top, to, bottom) else Rect(top, from, bottom, to)

    private fun gradient(from: Float, to: Float) = Brush.linearGradient(*shadeStops, start = at(from, 0f), end = at(to, 0f))
}

/** Eases off the crease, then a long way into rest. */
private val TurnEasing = CubicBezierEasing(0.3f, 0.25f, 0.15f, 1f)

private val ArrivalDistance = 56.dp
private const val SameShape = 0.1f

/** Longer than this is a phone's screen, shorter the inner screen of a book-like fold or the cover of a flip. */
private const val TallShape = 1.6f
private const val ArrangedBy = 0.3f
private const val SettleShare = 0.16f
private const val EyeDistance = 2.6f
private const val DegreesToRadians = (PI / 180).toFloat()
private const val ShadeAlpha = 0.62f
private const val LightAlpha = 0.5f
private const val GlowLength = 0.6f
private const val GlowWidth = 0.1f
