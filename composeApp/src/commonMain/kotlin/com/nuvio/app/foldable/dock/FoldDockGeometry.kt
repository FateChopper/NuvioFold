package com.nuvio.app.foldable.dock

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp

/** Where the dock sits on a wide window. Right and Left are physical sides: a hand doesn't mirror with the language. */
internal enum class FoldDockSide { Right, Left, Bottom }

/**
 * The side dock's shape for [count] items: a capsule holding all but the last item, and a separate bubble under it for the
 * last one (the profile). Item positions are continuous: 1.5 is halfway between the second and the third item.
 */
@Immutable
internal data class FoldDockGeometry(val count: Int, val itemHeight: Dp) {
    init {
        require(count >= 2) { "The dock needs an item in its capsule and one in its bubble" }
    }

    val capsuleHeight: Dp get() = itemHeight * (count - 1) + Inset * 2
    val bubbleRadius: Dp get() = Width / 2
    val bubbleCenter: Dp get() = capsuleHeight + Gap + bubbleRadius
    val height: Dp get() = capsuleHeight + Gap + Width

    /** The vertical centre of the item at [position], from the dock's top. */
    fun centerOf(position: Float): Dp {
        val lastInCapsule = count - 2
        val capsuleCenter = Inset + itemHeight * (position.coerceIn(0f, lastInCapsule.toFloat()) + 0.5f)
        val beyond = (position - lastInCapsule).coerceIn(0f, 1f)
        return capsuleCenter + (bubbleCenter - capsuleCenter) * beyond
    }

    /** The item position under [y], the inverse of [centerOf], held to the first and last item. */
    fun positionAt(y: Dp): Float {
        val lastInCapsule = count - 2
        val lastCenter = centerOf(lastInCapsule.toFloat())
        return if (y <= lastCenter) {
            ((y - Inset) / itemHeight - 0.5f).coerceIn(0f, lastInCapsule.toFloat())
        } else {
            lastInCapsule + ((y - lastCenter) / (bubbleCenter - lastCenter)).coerceIn(0f, 1f)
        }
    }

    companion object {
        val Width = 70.dp
        val Inset = 5.dp

        /** Between the capsule and the bubble. */
        val Gap = 8.dp

        /** Between the dock and the window's safe edge, and between the dock and the content beside it. */
        val EdgeGap = 10.dp
        private val ContentGap = 8.dp

        /** What the dock takes from the content on its side, on top of the safe inset. */
        val ReservedWidth = EdgeGap + Width + ContentGap

        private val MaxItemHeight = 60.dp
        private val MinItemHeight = 48.dp

        /** The largest comfortable dock that fits [available]; items never go below a 48 dp target. */
        fun fitting(count: Int, available: Dp): FoldDockGeometry {
            val room = (available - Inset * 2 - Gap - Width) / (count - 1)
            return FoldDockGeometry(count, room.coerceIn(MinItemHeight, MaxItemHeight))
        }
    }
}

/** The dock's centre, as a fraction of the space it may use: a little below the middle, where a holding thumb rests. */
internal const val FoldDockThumbLine = 0.56f

/** The dock's top between [top] and [bottom]: centred on [FoldDockThumbLine], moved only as far as it takes to fit. */
internal fun foldDockTop(top: Dp, bottom: Dp, height: Dp): Dp =
    (top + (bottom - top) * FoldDockThumbLine - height / 2).coerceIn(top, maxOf(top, bottom - height))
