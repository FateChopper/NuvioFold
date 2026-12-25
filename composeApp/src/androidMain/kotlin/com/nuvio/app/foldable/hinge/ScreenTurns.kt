package com.nuvio.app.foldable.hinge

import android.os.SystemClock
import android.view.Surface
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.window.layout.WindowMetricsCalculator
import com.nuvio.app.FoldOptions
import com.nuvio.app.foldable.motion.DeviceScreen
import com.nuvio.app.foldable.motion.ScreenMoves

/** The screen as it is in the frame being composed: the window's new configuration arrives before its first frame there. */
@Composable
internal fun rememberDeviceScreen(): DeviceScreen {
    val activity = LocalActivity.current
    val view = LocalView.current
    return remember(activity, view, LocalConfiguration.current) {
        val metrics = WindowMetricsCalculator.getOrCreate()
        val whole = activity?.let { metrics.computeMaximumWindowMetrics(it).bounds }
        val display = view.display
        DeviceScreen(
            size = whole?.let { IntSize(it.width(), it.height()) } ?: IntSize.Zero,
            displayId = display?.displayId ?: 0,
            rotated = display?.rotation == Surface.ROTATION_90 || display?.rotation == Surface.ROTATION_270,
            filled = whole != null && metrics.computeCurrentWindowMetrics(activity).bounds == whole,
        )
    }
}

/** Plays [FoldBend.turn] when the app, while in use, arrives on the device's other [screen]. */
@Composable
internal fun TurnBetweenScreens(bend: FoldBend, screen: DeviceScreen) {
    val moves = remember { ScreenMoves() }
    val presence = remember { Presence() }
    remember(screen) {
        val kind = moves.to(screen)
        if (kind != null && FoldOptions.unfolding && bend.moves && !presence.justBack) bend.turn.begin(kind, screen)
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        lifecycle.addObserver(presence)
        onDispose { lifecycle.removeObserver(presence) }
    }
}

/** Whether the app is only now coming back from the background, where it does not matter which screen it left. */
private class Presence : LifecycleEventObserver {
    private var stoppedAt = Long.MAX_VALUE
    private var backAt = Long.MIN_VALUE / 2

    val justBack get() = SystemClock.elapsedRealtime() - backAt < JustBackMillis

    override fun onStateChanged(source: LifecycleOwner, event: Lifecycle.Event) {
        val now = SystemClock.elapsedRealtime()
        if (event == Lifecycle.Event.ON_STOP) stoppedAt = now
        // Some devices stop the app for a moment while they change screens.
        if (event == Lifecycle.Event.ON_START && now - SwitchMillis > stoppedAt) backAt = now
    }
}

private const val SwitchMillis = 1_500L
private const val JustBackMillis = 500L
