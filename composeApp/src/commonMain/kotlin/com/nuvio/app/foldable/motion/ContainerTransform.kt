package com.nuvio.app.foldable.motion

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size

/**
 * A poster growing into a page, at a progress from 0 (the poster) to 1 (the page). The page is clipped to a container
 * on its way from the poster's bounds to the window, and scaled to cover it. The artwork travels on its own to the part
 * of the page where the title's art rests, and dissolves into it on the way.
 */
internal object ContainerTransform {
    fun pageScale(container: Rect, page: Size): Float =
        maxOf(container.width / page.width, container.height / page.height)

    fun artworkAlpha(progress: Float): Float = 1f - ramp(progress, from = 0.3f, to = 0.8f)

    /** Without a poster: the page is opaque for most of the way, so that two pages of text do not lie over each other. */
    fun pageAlpha(progress: Float): Float = ramp(progress, from = 0f, to = 0.4f)

    /** 0 below [from], 1 above [to], linear between them. */
    fun ramp(value: Float, from: Float, to: Float): Float = ((value - from) / (to - from)).coerceIn(0f, 1f)
}
