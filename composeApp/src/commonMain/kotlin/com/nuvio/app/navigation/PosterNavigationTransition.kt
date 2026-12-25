package com.nuvio.app.navigation

import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import com.nuvio.app.core.ui.PosterLiftSource
import com.nuvio.app.foldable.HingeSpan
import com.nuvio.app.foldable.motion.ContainerTransform
import com.nuvio.app.foldable.motion.FoldMotion
import com.nuvio.app.foldable.motion.LoadingPoster
import com.nuvio.app.foldable.motion.LocalPosterLanding
import com.nuvio.app.foldable.motion.PlaybackFlightEntry
import com.nuvio.app.foldable.motion.PosterLanding
import com.nuvio.app.foldable.motion.fallbackLanding
import com.nuvio.app.foldable.rememberHingeSpan

/** Wraps [entry] so that a title page can grow out of a poster in the page below it, and shrink back into it. */
internal fun posterNavigationEntry(
    key: NavKey,
    entry: NavEntry<NavKey>,
    state: PosterNavigationState,
): NavEntry<NavKey> = NavEntry(key = key, contentKey = entry.contentKey, metadata = entry.metadata) {
    val playback = remember(key) { (key as? AppRoute)?.let(state.playback::to) }
    if (playback == null) {
        PosterNavigationEntry(key, state) { entry.Content() }
    } else {
        PlaybackFlightEntry(
            flights = state.playback,
            flight = playback,
            route = key as AppRoute,
            below = { state.pages[playback.from] },
            landing = { state.landings[playback.from] },
            find = { name, last -> state.posterIn(playback.from, name, last) },
        ) { PosterNavigationEntry(key, state) { entry.Content() } }
    }
}

@Composable
private fun PosterNavigationEntry(
    route: NavKey,
    state: PosterNavigationState,
    content: @Composable () -> Unit,
) {
    val flight = state.flightTo(route)
    val above = state.active?.takeIf { it.from == route }
    val landing = remember { PosterLanding() }
    val hinge = rememberHingeSpan()
    val loadingArtwork = remember(flight) { flight?.takeUnless { it.arrived }?.artwork }
    val page = if (flight == null) Modifier else Modifier.posterFlight(flight, state, landing, hinge)
    DisposableEffect(state, route) {
        state.landings[route] = landing
        onDispose {
            state.pages.remove(route)
            state.landings.remove(route)
        }
    }
    Box(
        Modifier.fillMaxSize()
            .then(if (above == null) Modifier else Modifier.dimmedUnder(above))
            .then(page)
            .background(MaterialTheme.colorScheme.background)
            .onPlaced { state.pages[route] = it },
    ) {
        CompositionLocalProvider(LocalPosterLanding provides landing, content = content)
        loadingArtwork?.let { LoadingPoster(it, landing, hinge) }
    }
}

/** Only dimmed: scaling it as well would move the live glass on it. */
private fun Modifier.dimmedUnder(flight: PosterFlight) = drawWithContent {
    drawContent()
    val progress = flight.progress?.value ?: 0f
    if (progress > 0f) drawRect(Color.Black, alpha = MaxDim * progress.coerceAtMost(1f))
}

@Composable
private fun Modifier.posterFlight(
    flight: PosterFlight,
    state: PosterNavigationState,
    landing: PosterLanding,
    hinge: HingeSpan,
): Modifier {
    val transition = LocalNavAnimatedContentScope.current.transition
    val progress = transition.animateFloat(
        transitionSpec = {
            when {
                flight.byHand -> FoldMotion.followFinger()
                targetState == EnterExitState.PostExit -> FoldMotion.back(0.0005f)
                else -> FoldMotion.travel(0.0005f)
            }
        },
        label = "poster_flight",
    ) {
        when (it) {
            EnterExitState.PreEnter -> if (flight.arrived) 1f else 0f
            EnterExitState.Visible -> 1f
            EnterExitState.PostExit -> if (flight.returning) 0f else 1f
        }
    }
    SideEffect { flight.progress = progress }
    val resting = transition.currentState == EnterExitState.Visible && transition.targetState == EnterExitState.Visible
    LaunchedEffect(flight, resting) {
        if (resting) state.opened(flight)
    }
    DisposableEffect(flight) {
        onDispose { state.close(flight) }
    }

    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val stage = remember(flight, rtl) { PosterFlightStage(flight, state, landing, hinge, rtl) }
    return then(hinge.modifier)
        .graphicsLayer {
            val value = progress.value
            if (value < 1f && size.minDimension > 0f) with(stage) { placePage(value) }
        }
        .drawWithContent {
            drawContent()
            with(stage) { drawPoster(progress.value) }
        }
}

/** Moves the page and draws the poster over it, for one flight. Everything here runs while placing or drawing. */
private class PosterFlightStage(
    private val flight: PosterFlight,
    private val state: PosterNavigationState,
    private val landing: PosterLanding,
    private val hinge: HingeSpan,
    private val rtl: Boolean,
) {
    private var pageOrigin = Offset.Zero
    private var pageScale = 1f

    fun GraphicsLayerScope.placePage(progress: Float) {
        transformOrigin = TransformOrigin(0f, 0f)
        val poster = poster(progress, size)
        if (poster == null) {
            val bounds = receding(progress, size)
            scaleX = bounds.width / size.width
            scaleY = scaleX
            translationX = bounds.left
            translationY = bounds.top
            alpha = ContainerTransform.pageAlpha(progress)
            return
        }
        val travelled = travelled(progress)
        val container = lerp(shelfBounds(poster), flight.departureBounds ?: Rect(Offset.Zero, size), travelled)
        pageScale = ContainerTransform.pageScale(container, size)
        pageOrigin = Offset(if (rtl) container.right - size.width * pageScale else container.left, container.top)
        scaleX = pageScale
        scaleY = pageScale
        translationX = pageOrigin.x
        translationY = pageOrigin.y
        shape = ContainerShape(container.toPage(), poster.cornerRadius.toPx() * (1f - travelled) / pageScale)
        clip = true
    }

    fun DrawScope.drawPoster(progress: Float) {
        val poster = flight.poster ?: return
        val alpha = ContainerTransform.artworkAlpha(travelled(progress))
        if (alpha == 0f || !poster.canDraw || !poster.isAttached) return
        val layer = poster.layer
        // Measured here, as the page's own content is only placed after its layer.
        val rest = flight.landing ?: landing().also { flight.landing = it }
        val start = flight.departureBounds?.let { page ->
            val scale = page.width / size.width
            Rect(page.topLeft + rest.topLeft * scale, rest.size * scale)
        } ?: rest
        val target = lerp(shelfBounds(poster), start, travelled(progress)).toPage()
        // The layer has the poster's round corners in it, so it is drawn a little larger than its frame.
        val inset = poster.cornerRadius.toPx() * CornerInset * ContainerTransform.ramp(travelled(progress), 0f, 0.1f)
        val scale = maxOf(
            target.width / (layer.size.width - 2 * inset),
            target.height / (layer.size.height - 2 * inset),
        )
        layer.alpha = alpha
        clipRect(target.left, target.top, target.right, target.bottom) {
            withTransform({
                translate(
                    target.center.x - layer.size.width * scale / 2,
                    target.center.y - layer.size.height * scale / 2,
                )
                scale(scale, scale, Offset.Zero)
            }) { drawLayer(layer) }
        }
    }

    /**
     * The poster this flight draws. On the way back it is looked up in the page below, which may take a few frames to be
     * there and to load it. Until then this page only recedes; once it fades, it is done without.
     */
    private fun poster(progress: Float, size: Size): PosterLiftSource? {
        flight.poster?.let { if (it.isLifted || it.lift()) return it }
        if (!flight.returning || ContainerTransform.pageAlpha(progress) < 1f) return null
        return state.returnPoster(flight)?.takeIf { flight.lift(it, at = progress, from = receding(progress, size)) }
    }

    private fun receding(progress: Float, size: Size): Rect {
        val scale = FoldMotion.SwipeScale + (1f - FoldMotion.SwipeScale) * progress
        return Rect(Offset(size.width * (1f - scale) / 2, size.height * (1f - scale) / 2), size * scale)
    }

    private fun travelled(progress: Float) = (progress / flight.departure).coerceIn(0f, 1f)

    private fun shelfBounds(poster: PosterLiftSource) = flight.boundsOf(poster, state.pages[flight.from])

    private fun DrawScope.landing(): Rect =
        state.pages[flight.to]?.takeIf { it.isAttached }?.let(landing::boundsIn) ?: fallbackLanding(size, hinge, rtl)

    private fun Rect.toPage() = Rect((topLeft - pageOrigin) / pageScale, size / pageScale)
}

private class ContainerShape(private val bounds: Rect, private val radius: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rounded(RoundRect(bounds, CornerRadius(radius)))
}

private const val MaxDim = 0.5f

/** How far into a rounded corner its curve reaches along the diagonal, as a share of the radius. */
private const val CornerInset = 0.3f
