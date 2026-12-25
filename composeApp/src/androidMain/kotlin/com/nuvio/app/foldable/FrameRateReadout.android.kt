package com.nuvio.app.foldable

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.FrameMetrics
import android.view.Window
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import kotlinx.coroutines.delay

private const val SampleMillis = 500L

@Composable
internal actual fun rememberFrameRateSample(): FrameRateSample? {
    val window = LocalActivity.current?.window ?: return null
    val view = LocalView.current
    val counter = remember(window) { LateFrameCounter() }
    var sample by remember(window) { mutableStateOf<FrameRateSample?>(null) }
    DisposableEffect(window, counter) {
        val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
            if (metrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 0L) {
                counter.frame(metrics.getMetric(FrameMetrics.TOTAL_DURATION), metrics.deadlineNs(view.display?.refreshRate))
            }
        }
        // Delivered on the main thread, where the sample below reads the counter.
        val added = runCatching { window.addOnFrameMetricsAvailableListener(listener, Handler(Looper.getMainLooper())) }.isSuccess
        onDispose { if (added) runCatching { window.removeOnFrameMetricsAvailableListener(listener) } }
    }
    LaunchedEffect(counter) {
        while (true) {
            sample = FrameRateSample(view.display?.refreshRate ?: 0f, counter.frames, counter.late)
            delay(SampleMillis)
        }
    }
    return sample
}

private fun FrameMetrics.deadlineNs(refreshHz: Float?): Long {
    val deadline = if (Build.VERSION.SDK_INT >= 31) getMetric(FrameMetrics.DEADLINE) else 0L
    return if (deadline > 0L) deadline else (1_000_000_000.0 / (refreshHz ?: 60f).coerceIn(24f, 240f)).toLong()
}
