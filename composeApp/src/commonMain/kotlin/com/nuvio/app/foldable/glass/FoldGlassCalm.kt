package com.nuvio.app.foldable.glass

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import com.nuvio.app.core.ui.NuvioTokens
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How calm every lens is: 0 = full refraction, 1 = calm. Read it only in a layer or draw block, never in composition. */
internal object FoldGlassCalm {
    internal val animation = Animatable(0f)

    val amount: Float get() = animation.value
}

/** Without a scroll for this long, calm glass comes back. */
private const val RestMillis = 150L

/** Calms the glass while the content under it is dragged or flung, if "Calm glass while scrolling" is on. */
@Composable
internal fun rememberFoldGlassCalmConnection(): NestedScrollConnection {
    val scope = rememberCoroutineScope()
    // The tabs may have left mid-fling, and their scope with them, so calm can still be on.
    LaunchedEffect(Unit) { FoldGlassCalm.animation.snapTo(0f) }
    return remember(scope) { FoldGlassCalmConnection(scope) }
}

private class FoldGlassCalmConnection(private val scope: CoroutineScope) : NestedScrollConnection {
    private var scrolls = 0

    /** Waits for the scrolling to stop; set while the glass is calm. */
    private var resting: Job? = null

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        scrolls++
        if (resting == null && FoldGlassSettings.calmWhileScrolling.value) {
            easeTo(1f)
            resting = scope.launch {
                // A cancelled fling, a mouse wheel and TalkBack's scroll actions end without onPostFling.
                do {
                    val seen = scrolls
                    delay(RestMillis)
                } while (scrolls != seen)
                rest()
            }
        }
        return Offset.Zero
    }

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
        rest()
        return Velocity.Zero
    }

    private fun rest() {
        val wait = resting ?: return
        resting = null
        wait.cancel()
        easeTo(0f)
    }

    private fun easeTo(amount: Float) {
        scope.launch { FoldGlassCalm.animation.animateTo(amount, tween(NuvioTokens.Motion.fastMillis)) }
    }
}
