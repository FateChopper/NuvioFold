package com.nuvio.app.foldable.hinge

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.MotionDurationScale
import com.nuvio.app.FoldOptions
import com.nuvio.app.foldable.motion.FoldTurn
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.exp
import kotlinx.coroutines.channels.Channel

/** From this angle on the screen counts as open; by [BentAngle] everything is in its half. */
internal const val OpenAngle = 172f
internal const val BentAngle = 100f

/** A hinge that moves less than this is only trembling. */
private const val TrembleDegrees = 2f

/** A hinge that has stayed within [TrembleDegrees] for this long has come to rest. */
private const val RestNanos = 250_000_000L

/** How closely the bend follows, in 1/s: the hand, and a posture it comes to rest in. Both are springs without bounce. */
private const val HandPull = 40f
private const val RestPull = 30f

private const val Settled = 0.001f
private const val OpenedAt = 0.04f
private const val LongestFrame = 0.05f

/**
 * How far the screen is folded, from 0 (open) to 1 (in book or tabletop posture). While the hinge moves it goes with the
 * angle, up and down from wherever it was; once the hinge rests it ends at the posture the system reports, so nothing
 * stays halfway. Without an angle it glides from posture to posture.
 */
@Stable
internal class FoldBend(bent: Boolean) {
    /** Read it only while laying out or drawing. */
    var amount by mutableFloatStateOf(if (bent) 1f else 0f)
        private set

    /** True from shortly after the fold begins until it is all the way back, so nothing flickers in between. */
    var begun by mutableStateOf(bent)
        private set

    /** False while the system's animations are off. */
    val animates get() = scale?.scaleFactor != 0f
    private var scale: MotionDurationScale? = null

    /** Whether things move with the hinge at all: the user can turn that off in the app too. */
    val moves get() = animates && FoldOptions.motion

    /** The opening and shutting of the device. While it plays, the panes are its own. */
    val turn = FoldTurn()

    /** The hinge's angle as last reported, NaN if it is not known. */
    var angle = Float.NaN
        private set

    private var rest = if (bent) 1f else 0f
    private var speed = 0f
    private var lastFrame = 0L

    // Where the hinge last counted as moved, and the bend and angle it started to move from.
    private var mark = Float.NaN
    private var markedAt = 0L
    private var moving = false
    private var startAngle = 0f
    private var startAmount = 0f

    private val wake = Channel<Unit>(Channel.CONFLATED)

    /** The system's posture, which the bend rests in. */
    fun restAt(bent: Boolean) {
        val target = if (bent) 1f else 0f
        if (rest == target) return
        rest = target
        if (animates) wake.trySend(Unit) else moveTo(target)
    }

    /** Takes the posture without moving there, for a window that has only now got this hinge. */
    fun startAt(bent: Boolean) {
        rest = if (bent) 1f else 0f
        moving = false
        speed = 0f
        moveTo(rest)
    }

    /** The hinge's angle in degrees, 180 when open. NaN when it is no longer known. */
    fun onAngle(degrees: Float) {
        angle = degrees
        if (degrees.isNaN() || mark.isNaN()) mark = degrees
        if (degrees.isNaN()) moving = false else wake.trySend(Unit)
    }

    suspend fun run() {
        scale = coroutineContext[MotionDurationScale]
        while (true) {
            wake.receive()
            if (!animates) continue
            lastFrame = withFrameNanos { it }
            do {
                val busy = withFrameNanos(onFrame)
            } while (busy)
        }
    }

    private val onFrame: (Long) -> Boolean = ::step

    private fun step(frame: Long): Boolean {
        val seconds = ((frame - lastFrame) / 1e9f).coerceIn(0f, LongestFrame)
        lastFrame = frame
        if (moves && abs(angle - mark) >= TrembleDegrees) {
            if (!moving) {
                startAngle = mark
                startAmount = amount
                moving = true
            }
            mark = angle
            markedAt = frame
        } else if (moving && frame - markedAt > RestNanos) {
            moving = false
        }
        val target = if (moving) bendAt(angle, startAngle, startAmount) else rest
        val pull = if (moving) HandPull else RestPull
        val gap = amount - target
        val drive = (speed + pull * gap) * seconds
        val decay = exp(-pull * seconds)
        speed = (speed - pull * drive) * decay
        val next = target + (gap + drive) * decay
        val there = abs(next - target) < Settled && abs(speed) < pull * Settled
        if (there) speed = 0f
        moveTo(if (there) target else next.coerceIn(0f, 1f))
        return moving || !there
    }

    private fun moveTo(value: Float) {
        amount = value
        if (value > OpenedAt) begun = true else if (value == 0f) begun = false
    }
}

/**
 * The bend at [angle] of a hinge that set off from [startAngle] with [startAmount]: it runs from there to 1 at [BentAngle]
 * and to 0 at [OpenAngle], so a hinge can set off from any rest without a jump.
 */
internal fun bendAt(angle: Float, startAngle: Float, startAmount: Float): Float = if (angle <= startAngle) {
    val way = startAngle - BentAngle
    if (way <= 0f || angle <= BentAngle) 1f else startAmount + (1f - startAmount) * (startAngle - angle) / way
} else {
    val way = OpenAngle - startAngle
    if (way <= 0f || angle >= OpenAngle) 0f else startAmount * (OpenAngle - angle) / way
}

/** The window's bend. Null where nothing reports one, as on iOS and in single screens under test. */
internal val LocalFoldBend = staticCompositionLocalOf<FoldBend?> { null }

/** Lets [bend] rest at [bent], and run; null while the window has no hinge. */
@Composable
internal fun FollowPosture(bend: FoldBend, bent: Boolean?) {
    val hinged = remember { booleanArrayOf(false) }
    SideEffect {
        if (hinged[0] && bent != null) bend.restAt(bent) else bend.startAt(bent == true)
        hinged[0] = bent != null
    }
    LaunchedEffect(bend) { bend.run() }
    LaunchedEffect(bend) { bend.turn.run() }
}

/** The bend of a player that has none above it: it glides from posture to posture. */
@Composable
internal fun rememberFoldBend(bent: Boolean?): FoldBend = remember { FoldBend(bent == true) }.also { FollowPosture(it, bent) }
