package com.nuvio.app.foldable.dock

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

/**
 * The selection: a drop of glass that runs to the chosen item. Its two ends move on their own springs, the leading one
 * faster, so it stretches on the way and gathers itself on arrival. Under a finger there is no spring between the two: the
 * drop's centre is where the finger is, and only its length answers to the speed. Read it only while drawing or placing: it
 * changes on every frame of a move, and nothing runs at rest.
 */
@Stable
internal class FoldDockDroplet(initial: Float) {
    private val head = Animatable(initial)
    private val tail = Animatable(initial)
    private val pressure = Animatable(0f)

    /** The item position the drop runs to when no finger leads it. */
    var target by mutableStateOf(initial)
    var held by mutableStateOf(false)

    /** Whether a finger leads the drop. */
    private var led by mutableStateOf(false)

    /** Whether [finger] places the drop, not its springs. It outlasts [led] until the springs have taken over. */
    private var onFinger by mutableStateOf(false)
    private var finger by mutableFloatStateOf(initial)

    /** What the drop still had to go when the finger took it; gone within a few frames. */
    private var behind by mutableFloatStateOf(0f)

    /** The finger's speed in items per second, smoothed; positive downwards. It gives the drop its length. */
    private var speed by mutableFloatStateOf(0f)

    val position: Float get() = if (onFinger) finger + behind else (head.value + tail.value) / 2

    /** A finger leads the drop to [at]: the next frame shows it there, however fast the calls come. */
    fun lead(at: Float) {
        if (!led) {
            behind = position - at
            speed = 0f
        }
        finger = at
        onFinger = true
        led = true
    }

    /** The finger let go: the drop runs on to [to]. */
    fun letGo(to: Float) {
        target = to
        led = false
    }

    /** 0 at rest, 1 while a finger holds the dock. */
    val press: Float get() = pressure.value

    /** How much the item at [index] is selected right now, 0–1. */
    fun selection(index: Int): Float = (1f - abs(position - index)).coerceIn(0f, 1f)

    /** 0–1 while the drop crosses from the capsule to the bubble: the two reach for each other. */
    fun crossing(count: Int): Float = sin((position - (count - 2)).coerceIn(0f, 1f) * PI.toFloat())

    /** How far apart [speed] pulls the drop's ends, in items. */
    private val pull: Float get() = (speed * PullPerSpeed).coerceIn(-MaxPull, MaxPull)

    fun bounds(geometry: FoldDockGeometry, density: Density): FoldDropletBounds = with(density) {
        val itemHeight = geometry.itemHeight.toPx()
        val center: Float
        val stretch: Float
        if (onFinger) {
            center = geometry.centerOf(position).toPx()
            // Never longer than leaves both ends inside the dock.
            val room = minOf(
                center - geometry.centerOf(0f).toPx(),
                geometry.centerOf(geometry.count - 1f).toPx() - center,
            ).coerceAtLeast(0f)
            stretch = minOf(abs(pull) * itemHeight, room * 2)
        } else {
            val a = geometry.centerOf(head.value).toPx()
            val b = geometry.centerOf(tail.value).toPx()
            center = (a + b) / 2
            stretch = abs(a - b)
        }
        // The drop keeps its volume: the longer it gets, the thinner.
        val thinning = 1f - MaxThinning * stretch / (stretch + itemHeight)
        val halfWidth = (FoldDockGeometry.Width / 2 - FoldDockGeometry.Inset).toPx()
        FoldDropletBounds(
            centerY = center,
            halfWidth = halfWidth * thinning,
            halfHeight = (stretch + itemHeight) / 2 - DropletMargin.toPx(),
        )
    }

    suspend fun run(animated: Boolean) = coroutineScope {
        launch {
            snapshotFlow { if (led) null else target }.collectLatest { to -> if (to == null) follow(animated) else settle(to, animated) }
        }
        launch {
            snapshotFlow { held }.collectLatest { pressed ->
                val to = if (pressed && animated) 1f else 0f
                pressure.animateTo(to, PressSpring)
            }
        }
    }

    /** Closes the gap to the finger and measures its speed, frame by frame. The finger itself moves the drop, in [lead]. */
    private suspend fun follow(animated: Boolean) {
        if (!animated) behind = 0f
        var last = finger
        var before = withFrameNanos { it }
        while (animated) {
            withFrameNanos { now ->
                val seconds = ((now - before) / 1_000_000_000f).coerceIn(0.001f, 0.064f)
                before = now
                behind *= exp(-seconds / CatchUpSeconds)
                if (abs(behind) < 0.001f) behind = 0f
                speed += ((finger - last) / seconds - speed) * (1f - exp(-seconds / SpeedSeconds))
                if (abs(speed) < 0.01f) speed = 0f
                last = finger
            }
        }
    }

    private suspend fun settle(to: Float, animated: Boolean) {
        val velocity = if (onFinger) speed else null
        if (onFinger) {
            val center = position
            head.snapTo(center + pull / 2)
            tail.snapTo(center - pull / 2)
            onFinger = false
        }
        if (!animated) {
            head.snapTo(to)
            tail.snapTo(to)
            return
        }
        coroutineScope {
            launch { head.animateTo(to, HeadFree, velocity ?: head.velocity) }
            launch { tail.animateTo(to, TailFree, velocity ?: tail.velocity) }
        }
    }

    private companion object {
        const val MaxThinning = 0.34f

        /** The time constants for reaching the finger and for smoothing its speed. */
        const val CatchUpSeconds = 0.028f
        const val SpeedSeconds = 0.045f
        const val PullPerSpeed = 0.055f
        const val MaxPull = 0.6f
        val HeadFree = spring<Float>(dampingRatio = 0.74f, stiffness = 620f)
        val TailFree = spring<Float>(dampingRatio = 0.82f, stiffness = 210f)
        val PressSpring = spring<Float>(dampingRatio = 0.6f, stiffness = 420f)
    }
}

private val DropletMargin = 1.dp

/** The drop in px, from the dock's top; it is centred on the dock's width. */
internal data class FoldDropletBounds(val centerY: Float, val halfWidth: Float, val halfHeight: Float)

/** A droplet that follows [selectedIndex]; with [animated] false it jumps. */
@Composable
internal fun rememberFoldDockDroplet(selectedIndex: Int, animated: Boolean): FoldDockDroplet {
    val droplet = remember { FoldDockDroplet(selectedIndex.toFloat()) }
    LaunchedEffect(droplet, selectedIndex) { droplet.target = selectedIndex.toFloat() }
    LaunchedEffect(droplet, animated) { droplet.run(animated) }
    return droplet
}
