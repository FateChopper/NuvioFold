package com.nuvio.app.features.calendar

import androidx.compose.animation.core.animate
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import com.nuvio.app.foldable.motion.FoldMotion

@Stable
internal class MonthCollapse {
    var fraction by mutableFloatStateOf(0f)
        private set
    var range = 0f
    private var collapsing = false
    private var releaseSpeed = 0f

    val isCollapsed: Boolean get() = fraction > 0.5f

    val connection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
            if (available.y < 0f) Offset(0f, move(available.y)) else Offset.Zero

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
            if (available.y > 0f) Offset(0f, move(available.y)) else Offset.Zero

        override suspend fun onPreFling(available: Velocity): Velocity {
            if (fraction <= 0f || fraction >= 1f) return Velocity.Zero
            releaseSpeed = -available.y / range
            return available
        }
    }

    private fun move(delta: Float): Float {
        if (range <= 0f) return 0f
        val next = (fraction - delta / range).coerceIn(0f, 1f)
        val consumed = (fraction - next) * range
        if (next != fraction) {
            collapsing = next > fraction
            fraction = next
        }
        return consumed
    }

    suspend fun settle() {
        val speed = releaseSpeed
        releaseSpeed = 0f
        if (fraction <= 0f || fraction >= 1f) return
        animate(
            initialValue = fraction,
            targetValue = if (collapsing) 1f else 0f,
            initialVelocity = speed,
            animationSpec = FoldMotion.back(),
        ) { value, _ -> fraction = value.coerceIn(0f, 1f) }
    }

    fun reset() {
        fraction = 0f
    }
}
