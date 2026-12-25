package com.nuvio.app.foldable.motion

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateTo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.util.VelocityTracker1D
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.NavigationEventTransitionState
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * How far a back swipe has got: 0 where the screen rests, 1 where it has left. It is where the finger is while the
 * finger is down, and goes on from there at the finger's speed when it lifts.
 */
@Stable
internal class BackSwipe(private val scope: CoroutineScope, private val onMove: (Float) -> Unit = {}) {
    /** Read it only while laying out or drawing. */
    var progress by mutableFloatStateOf(0f)
        private set
    private val speed = VelocityTracker1D(isDataDifferential = false)
    private var lastMove = 0L
    private var from = 0f
    private var release: Job? = null

    /** Whether this moves at all; not while the system's animations are off. */
    private val moves get() = scope.coroutineContext[MotionDurationScale]?.scaleFactor != 0f

    /** The finger is down. A screen still on its way back from an earlier swipe is caught where it is. */
    fun start() {
        release?.cancel()
        speed.resetTracking()
        lastMove = 0L
        from = progress
    }

    suspend fun follow(finger: Float) {
        if (!moves) return
        moveTo(from + (1f - from) * finger)
        // Before Android 16 the events carry no time of their own.
        withFrameNanos { frame ->
            lastMove = frame / NanosPerMilli
            speed.addDataPoint(lastMove, progress)
        }
    }

    /** How fast the finger was when it lifted, a moment ago. */
    suspend fun releaseSpeed(): Float {
        val now = withFrameNanos { it } / NanosPerMilli
        return if (lastMove != 0L && now - lastMove < StillMillis) speed.calculateVelocity() else 0f
    }

    /** Goes on to [target], then calls [onEnd] unless another swipe comes in between. */
    fun release(target: Float, onEnd: () -> Unit = {}) {
        release?.cancel()
        release = scope.launch {
            AnimationState(progress, releaseSpeed())
                .animateTo(target, FoldMotion.back(SettledDistance)) {
                    moveTo(value.coerceIn(0f, 1f))
                    if (target == 1f && value >= 1f) cancelAnimation()
                }
            moveTo(target)
            onEnd()
        }
    }

    private fun moveTo(value: Float) {
        progress = value
        onMove(value)
    }

    fun reset() {
        release?.cancel()
        progress = 0f
    }
}

/**
 * Back for something that closes itself, such as a panel or a page within a page: [onBack] is called as soon as the
 * finger lifts, and the closing animation joins in while the swipe runs on. A new [key] starts a new swipe.
 */
@Composable
internal fun rememberBackSwipe(enabled: Boolean, onBack: () -> Unit, key: Any? = null): BackSwipe {
    val scope = rememberCoroutineScope()
    val swipe = remember(key) { BackSwipe(scope) }
    val stillThere by rememberUpdatedState(enabled)
    LaunchedEffect(swipe, enabled) {
        if (enabled) swipe.reset()
    }
    BackSwipeEvents(
        enabled = enabled,
        onStart = swipe::start,
        onMove = { swipe.follow(it.progress) },
        onCancel = { swipe.release(0f) },
        onBack = {
            if (swipe.progress > 0f) swipe.release(1f) { if (stillThere) swipe.release(0f) }
            onBack()
        },
    )
    return swipe
}

/** Follows the back swipe over a dialog's own window, which closes the dialog by itself. */
@Composable
internal fun rememberWindowBackSwipe(): BackSwipe {
    val scope = rememberCoroutineScope()
    val swipe = remember { BackSwipe(scope) }
    val events = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher?.transitionState ?: return swipe
    LaunchedEffect(events) {
        var following = false
        events.collect { event ->
            val finger = (event as? NavigationEventTransitionState.InProgress)?.latestEvent?.progress
            if (finger != null && !following) swipe.start()
            if (finger != null) swipe.follow(finger) else if (following) swipe.release(0f)
            following = finger != null
        }
    }
    return swipe
}

/** Back events for the topmost enabled caller. [onMove] gets the latest event, at most once in a frame. */
@Composable
internal fun BackSwipeEvents(
    enabled: Boolean,
    onStart: () -> Unit,
    onMove: suspend (NavigationEvent) -> Unit,
    onCancel: () -> Unit,
    onBack: () -> Unit,
) {
    if (LocalNavigationEventDispatcherOwner.current == null) return
    val state = rememberNavigationEventState(NavigationEventInfo.None)
    NavigationBackHandler(state, isBackEnabled = enabled, onBackCancelled = onCancel, onBackCompleted = onBack)
    val currentOnStart by rememberUpdatedState(onStart)
    val currentOnMove by rememberUpdatedState(onMove)
    LaunchedEffect(state) {
        var following = false
        snapshotFlow { (state.transitionState as? NavigationEventTransitionState.InProgress)?.latestEvent }.collect { event ->
            if (event != null && !following) currentOnStart()
            following = event != null
            if (event != null) currentOnMove(event)
        }
    }
}

/** Shrinks a panel, sheet or dialog a little under a back swipe, as Android does with its own. */
internal fun Modifier.recedeWithBack(swipe: BackSwipe): Modifier = graphicsLayer { recede(swipe.progress) }

internal fun GraphicsLayerScope.recede(progress: Float) {
    val scale = 1f - (1f - FoldMotion.RecedeScale) * progress
    scaleX = scale
    scaleY = scale
}

private const val NanosPerMilli = 1_000_000L

/** A finger that has not moved for this long has no speed left. */
private const val StillMillis = 50L

/** The end of the spring's tail that nobody sees: two pixels of a thousand. */
private const val SettledDistance = 0.002f
