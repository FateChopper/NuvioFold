package com.nuvio.app.foldable.hinge

import androidx.compose.animation.core.animate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Constraints
import com.nuvio.app.core.ui.LocalFoldPosture
import com.nuvio.app.foldable.motion.FoldMotion
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlin.math.abs

/** With less of the bend than this left, the way is too short to be led by the hinge. */
private const val ShortestBend = 0.3f

/** How large a page is when it starts to settle in a window of a new size. */
private const val SettleScale = 0.97f

/**
 * Takes the elements of a page from their old places to their new ones when the page is laid out anew: with the hinge for
 * a posture, in a moment for a window of another size (cover to inner screen). Elements are known by key ([settles]), so
 * the old and the new layout need not share anything. Turned round halfway, they set off from where they are.
 */
@Stable
internal class FoldSettle(private val bend: FoldBend?) {
    private class Spot {
        var coordinates: LayoutCoordinates? = null
        var round = 0
        var from: Offset? = null
        var way = Offset.Zero
    }

    private val spots = mutableMapOf<Any, Spot>()
    private var round by mutableIntStateOf(0)
    private var settling by mutableStateOf(false)
    private var glide by mutableFloatStateOf(1f)

    // The bend at which the layout changed, and the one at which it is complete. Null when time leads.
    private var bendFrom = 0f
    private var bendTo: Float? = null

    val fraction: Float
        get() {
            if (!settling) return 1f
            val to = bendTo ?: return glide
            return ((bend!!.amount - bendFrom) / (to - bendFrom)).coerceIn(0f, 1f)
        }

    /** Call it before the new layout is applied. [bent] is the posture it is for, null if only the size has changed. */
    fun depart(bent: Boolean?) = Snapshot.withoutReadObservation {
        if (bend?.moves != true || bend.turn.arranges) return@withoutReadObservation
        val left = 1f - fraction
        spots.values.forEach { spot ->
            spot.from = spot.coordinates?.takeIf { it.isAttached }?.let { it.positionInRoot() + spot.way * left }
        }
        val to = when (bent) {
            null -> null
            true -> 1f
            false -> 0f
        }
        bendFrom = bend.amount
        bendTo = to?.takeIf { abs(it - bendFrom) >= ShortestBend }
        glide = 0f
        settling = true
        round++
    }

    suspend fun run() = snapshotFlow { round }.collectLatest {
        if (!settling) return@collectLatest
        val to = bendTo
        if (to == null) {
            animate(0f, 1f, animationSpec = FoldMotion.travel()) { value, _ -> glide = value }
        } else {
            snapshotFlow { bend!!.amount }.first { it == to }
        }
        spots.values.forEach { it.way = Offset.Zero }
        spots.entries.removeAll { it.value.coordinates?.isAttached != true }
        settling = false
    }

    private var windowSize: Constraints? = null

    /** Goes on the page itself: sees that it gets another size before anything in it is laid out for that. */
    val window: Modifier = Modifier.layout { measurable, constraints ->
        if (windowSize != null && windowSize != constraints) depart(bent = null)
        windowSize = constraints
        val placeable = measurable.measure(constraints)
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }

    fun element(key: Any): Modifier {
        val spot = spots.getOrPut(key, ::Spot)
        return Modifier.onPlaced { spot.coordinates = it }.layout { measurable, constraints ->
            val placeable = measurable.measure(constraints)
            layout(placeable.width, placeable.height) {
                val turns = bend?.turn?.playing == true
                if (!settling && !turns) {
                    placeable.place(0, 0)
                } else {
                    val at = coordinates
                    if (at != null && settling) spot.arrive(at)
                    val center = at?.let { it.positionInRoot() + Offset(placeable.width / 2f, placeable.height / 2f) } ?: Offset.Zero
                    val window = at?.findRootCoordinates()?.size
                    placeable.placeWithLayer(0, 0) {
                        if (settling) move(spot)
                        if (window != null) bend?.turn?.run { settleFromCrease(center, window) }
                        // Shelves draw past their bounds, up to the edge of the screen; an offscreen layer would cut them there.
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                    }
                }
            }
        }
    }

    /** A page can take more than one pass to reach its new layout: until it has set off, an element still learns its place. */
    private fun Spot.arrive(at: LayoutCoordinates) = Snapshot.withoutReadObservation {
        if (round == this@FoldSettle.round && fraction > 0f) return@withoutReadObservation
        round = this@FoldSettle.round
        way = from?.minus(at.positionInRoot()) ?: Offset.Zero
    }

    private fun GraphicsLayerScope.move(spot: Spot) {
        val left = 1f - fraction
        translationX = spot.way.x * left
        translationY = spot.way.y * left
        if (spot.from == null) alpha = 1f - left
    }
}

internal val LocalFoldSettle = staticCompositionLocalOf<FoldSettle?> { null }

/** For one page, which it goes on with [FoldSettle.window]. */
@Composable
internal fun rememberFoldSettle(): FoldSettle {
    val bend = LocalFoldBend.current
    val settle = remember(bend) { FoldSettle(bend) }
    val bent = LocalFoldPosture.current?.isHalfOpened == true
    val before = remember { booleanArrayOf(bent) }
    if (before[0] != bent) {
        before[0] = bent
        settle.depart(bent)
    }
    LaunchedEffect(settle) { settle.run() }
    return settle
}

/** The element [key] of the page around it: it moves from its old place to its new one, or fades in if it had none. */
@Composable
internal fun Modifier.settles(key: Any): Modifier {
    val settle = LocalFoldSettle.current ?: return this
    return then(remember(settle, key) { settle.element(key) })
}

/** A whole page that settles in a window of a new size, for pages whose elements have no place to come from. */
@Composable
internal fun Modifier.settlesAsOne(): Modifier {
    val bend = LocalFoldBend.current ?: return this
    val settle = remember(bend) { FoldSettle(bend) }
    LaunchedEffect(settle) { settle.run() }
    return then(
        remember(settle) {
            settle.window.graphicsLayer {
                val fraction = settle.fraction
                val scale = SettleScale + (1f - SettleScale) * fraction
                scaleX = scale
                scaleY = scale
                alpha = fraction
            }
        },
    )
}
