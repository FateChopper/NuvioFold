package com.nuvio.app.core.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.nuvio.app.foldable.motion.PressScale

/** The posters on screen, for the page transition that one of them opens or takes back. Null where there is none. */
internal interface PosterSources {
    fun add(source: PosterLiftSource)
    fun remove(source: PosterLiftSource)
    fun tapped(anchor: PosterZoomAnchor)
}

internal val LocalPosterSources = staticCompositionLocalOf<PosterSources?> { null }

/** How much of a poster stays on its shelf while a menu holds it. */
internal const val LiftedPosterGhost = 0.28f

internal class PosterLiftSource(
    private val graphicsContext: GraphicsContext,
    val key: String? = null,
    val cornerRadius: Dp = 0.dp,
    val artwork: String? = key,
    private val sources: PosterSources? = null,
) : RememberObserver {
    val layer = graphicsContext.createGraphicsLayer()
    var bounds: Rect? = null
    var coordinates: LayoutCoordinates? = null
    var artLoaded = false
    var isLifted by mutableStateOf(false)
        private set
    private var ghost = 0f
    private var rememberCount = 0

    val canDraw: Boolean
        get() = !layer.isReleased && layer.size.width > 0 && layer.size.height > 0

    /** Whether its card is still in the window; without it the layer cannot be recorded again if that is needed. */
    val isAttached: Boolean
        get() = coordinates?.isAttached == true

    val canLift: Boolean
        get() = rememberCount > 0 && canDraw

    /** Takes the poster from its card, which keeps a copy of [leaving] opacity. */
    fun lift(leaving: Float = 0f): Boolean {
        if (!canLift) return false
        ghost = leaving
        isLifted = true
        return true
    }

    fun land() {
        isLifted = false
        if (!layer.isReleased) layer.alpha = 1f
        if (rememberCount == 0) release()
    }

    fun DrawScope.drawAtRest() {
        if (!isLifted) return drawLayer(layer)
        if (ghost == 0f) return
        drawIntoCanvas { canvas ->
            canvas.saveLayer(size.toRect(), Paint().apply { alpha = ghost })
            drawLayer(layer)
            canvas.restore()
        }
    }

    override fun onRemembered() {
        rememberCount++
        sources?.add(this)
    }

    override fun onForgotten() {
        rememberCount--
        if (rememberCount > 0) return
        sources?.remove(this)
        if (!isLifted) release()
    }

    override fun onAbandoned() {
        if (rememberCount == 0 && !isLifted) release()
    }

    private fun release() {
        if (!layer.isReleased) graphicsContext.releaseGraphicsLayer(layer)
    }
}

@Composable
internal fun rememberPosterLiftSource(
    key: String?,
    cornerRadius: Dp = 0.dp,
    artwork: String? = key,
): PosterLiftSource {
    val graphicsContext = LocalGraphicsContext.current
    val sources = LocalPosterSources.current
    return remember(graphicsContext, sources, key, cornerRadius, artwork) {
        PosterLiftSource(graphicsContext, key, cornerRadius, artwork, sources)
    }
}

/** Draws through the [source]'s layer, so that an overlay can draw the same content while it is lifted from here. */
internal fun Modifier.posterLiftSource(source: PosterLiftSource): Modifier = this
    .drawWithContent {
        source.layer.record { this@drawWithContent.drawContent() }
        with(source) { drawAtRest() }
    }
    .onGloballyPositioned { coordinates ->
        source.coordinates = coordinates
        source.bounds = Rect(coordinates.positionInRoot(), coordinates.size.toSize())
    }

@Composable
internal fun Modifier.posterCardClickable(
    onClick: (() -> Unit)?,
    onLongClick: (() -> Unit)?,
    zoomImageUrl: String? = null,
    zoomCornerRadius: Dp = NuvioTokens.Radius.poster,
    source: PosterLiftSource = rememberPosterLiftSource(zoomImageUrl, zoomCornerRadius),
): Modifier = Modifier.posterLiftSource(source).then(this).lifting(source, onClick, onLongClick)

/** Clicks on a card whose poster is [source]: a tap opens it from there, a long press lifts it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Modifier.lifting(source: PosterLiftSource, onClick: (() -> Unit)?, onLongClick: (() -> Unit)?): Modifier {
    val sources = LocalPosterSources.current
    if (onClick == null && onLongClick == null) return this
    return this
        .combinedClickable(
            interactionSource = null,
            indication = PressScale,
            onClick = {
                if (onClick != null) {
                    source.anchor()?.let { sources?.tapped(it) }
                    onClick()
                }
            },
            onLongClick = onLongClick?.let { longClick ->
                {
                    source.anchor()?.let(PosterZoomAnchorHolder::stash)
                    longClick()
                }
            },
        )
}

internal fun PosterLiftSource.anchor(): PosterZoomAnchor? =
    bounds?.let { bounds -> PosterZoomAnchor(bounds, key, cornerRadius).also { it.source = this } }

internal fun DrawScope.drawLiftedPoster(source: PosterLiftSource) {
    if (!source.canDraw) return
    val layer = source.layer
    scale(
        scaleX = size.width / layer.size.width,
        scaleY = size.height / layer.size.height,
        pivot = Offset.Zero,
    ) {
        drawLayer(layer)
    }
}
