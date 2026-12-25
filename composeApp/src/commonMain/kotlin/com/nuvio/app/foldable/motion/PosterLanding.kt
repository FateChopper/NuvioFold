package com.nuvio.app.foldable.motion

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.nuvio.app.foldable.HingeSpan

/** Where a title page wants the poster that opened it to come to rest: its hero, or the hero's pane. */
internal class PosterLanding {
    private var coordinates: LayoutCoordinates? = null

    /** Whether the page has its own content (or an error) to show yet, or is still loading. */
    var ready by mutableStateOf(false)

    fun place(coordinates: LayoutCoordinates) {
        this.coordinates = coordinates
    }

    /** The visible part of the hero in [page], or null while it is missing or mostly scrolled away. */
    fun boundsIn(page: LayoutCoordinates): Rect? {
        val hero = coordinates?.takeIf { it.isAttached } ?: return null
        return page.localBoundingBoxOf(hero).takeIf { it.height * 2 >= hero.size.height && it.width > 0f }
    }
}

internal val LocalPosterLanding = staticCompositionLocalOf<PosterLanding?> { null }

@Composable
internal fun Modifier.posterLanding(): Modifier {
    val landing = LocalPosterLanding.current ?: return this
    return onPlaced(landing::place)
}

/** The landing on a [page] without a hero to measure: the start or top pane at a hinge, else its top part. */
internal fun Density.fallbackLanding(page: Size, hinge: HingeSpan, rtl: Boolean): Rect {
    val vertical = with(hinge) { verticalIn(page.width.toInt()) }
    val horizontal = with(hinge) { horizontalIn(page.height.toInt()) }
    return when {
        vertical != null && !rtl -> Rect(0f, 0f, vertical.first.toFloat(), page.height)
        vertical != null -> Rect(vertical.last + 1f, 0f, page.width, page.height)
        horizontal != null -> Rect(0f, 0f, page.width, horizontal.first.toFloat())
        else -> Rect(0f, 0f, page.width, minOf(page.height, page.width * 1.2f, 720.dp.toPx()))
    }
}
