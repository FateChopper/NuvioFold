package com.nuvio.app.foldable.motion

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.dp
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import coil3.compose.rememberAsyncImagePainter
import com.nuvio.app.core.ui.PosterLiftSource
import com.nuvio.app.foldable.motion.ContainerTransform.ramp
import com.nuvio.app.navigation.AppRoute
import com.nuvio.app.navigation.PlayerRoute
import kotlinx.coroutines.flow.first

/**
 * A page of the way into playback, [content], under the picture that is on its way to it. The player shows only once the
 * picture fills the window, as a video surface can neither grow nor fade; until then it opens its source unseen.
 */
@Composable
internal fun PlaybackFlightEntry(
    flights: PlaybackFlights,
    flight: PlaybackFlight,
    route: AppRoute,
    below: () -> LayoutCoordinates?,
    landing: () -> PosterLanding?,
    find: (key: String, near: Rect) -> PosterLiftSource?,
    content: @Composable () -> Unit,
) {
    val transition = LocalNavAnimatedContentScope.current.transition
    val leaving = transition.animateFloat(
        transitionSpec = { if (flight.byHand) FoldMotion.followFinger() else FoldMotion.back(Threshold) },
        label = "playback_leaving",
    ) { if (it == EnterExitState.PostExit && flight.returning) 0f else 1f }
    // Keeps the page below until the picture covers it.
    transition.animateFloat(transitionSpec = { FoldMotion.travel(Threshold) }, label = "playback_opening") {
        if (it == EnterExitState.PreEnter) 0f else 1f
    }
    val resting = transition.currentState == EnterExitState.Visible && transition.targetState == EnterExitState.Visible
    SideEffect { if (flight.route == route) flight.leaving = leaving }
    val carries = flight.route == route
    SideEffect { if (carries && !flight.returning && !flight.landed) flight.depart() }
    LaunchedEffect(flight, carries, flight.returning) {
        if (carries && !flight.returning) flight.open()
    }
    LaunchedEffect(flight, carries, resting) {
        if (!carries || !resting) return@LaunchedEffect
        snapshotFlow { flight.landed }.first { it }
        flights.settled(flight)
    }
    DisposableEffect(flight, route) {
        onDispose { flights.closed(flight, route) }
    }

    val video = route is PlayerRoute
    val picture = flight.picture?.let { rememberAsyncImagePainter(it, contentScale = ContentScale.Crop) }
    val logo = flight.logo?.let { rememberAsyncImagePainter(it, contentScale = ContentScale.Fit) }
    SideEffect { if (flight.route == route) flight.painter = picture }
    val stage = remember(flight, video, picture, logo) { PlaybackFlightStage(flight, video, picture, logo) }
    Box(Modifier.fillMaxSize().onPlaced { stage.page = it }) {
        Box(
            if (video) {
                Modifier.fillMaxSize().drawWithContent { if (stage.showsPage()) drawContent() }
            } else {
                Modifier.fillMaxSize().graphicsLayer { alpha = if (flight.route == route) stage.pageAlpha() else if (flight.landed) 1f else 0f }
            },
        ) {
            CompositionLocalProvider(LocalPlaybackFlight provides flight, content = content)
        }
        Box(Modifier.fillMaxSize().drawBehind { if (flight.route == route) with(stage) { drawPicture(below(), landing(), find) } })
    }
}

/** Draws the picture of one [flight] while it is under way. Nothing here runs while composing or measuring. */
private class PlaybackFlightStage(
    private val flight: PlaybackFlight,
    private val video: Boolean,
    private val picture: Painter?,
    private val logo: Painter?,
) {
    var page: LayoutCoordinates? = null
    private val outline = Path()
    private var home: Rect? = null

    /**
     * On the way back the picture first covers the page, and then shrinks. On the way in it stays over a video, and gives
     * way to a page that has a picture of its own.
     */
    private fun covers() = when {
        flight.staying < 1f -> if (video && flight.opened < 1f) 1f else ramp(1f - flight.staying, 0f, Cover)
        video -> 1f
        else -> 1f - ramp(flight.opened, 0.6f, 0.96f)
    }
    private fun travelled() = flight.opened * (flight.staying / (1f - Cover)).coerceAtMost(1f)

    fun showsPage() = flight.opened == 1f && (flight.staying == 1f || covers() < 1f)

    fun pageAlpha() = if (flight.staying < 1f) 1f - covers() else ramp(flight.opened, 0.3f, 0.6f)

    fun DrawScope.drawPicture(below: LayoutCoordinates?, landing: PosterLanding?, find: (String, Rect) -> PosterLiftSource?) {
        val covers = covers()
        if (covers == 0f || flight.opened == 1f && flight.staying == 1f) return
        val page = page?.takeIf { it.isAttached } ?: return
        val travelled = travelled()
        val window = Rect(Offset.Zero, size)
        home = flight.home(page, TouchRadius.toPx(), below, landing, find)
        val home = home
        val from = home ?: window.scaled(if (flight.returning) FoldMotion.SwipeScale else FoldMotion.RecedeScale)
        val fromCard = flight.card != null
        val alpha = covers * when {
            home == null -> ContainerTransform.pageAlpha(travelled)
            fromCard -> 1f
            else -> ramp(travelled, 0f, 0.2f)
        }
        val at = lerp(from, window, travelled)
        drawRect(Color.Black, alpha = MaxDim * travelled * covers)
        outline.rewind()
        val radius = flight.homeRadius.toPx() * (1f - travelled)
        if (radius < 0.5f) outline.addRect(at) else outline.addRoundRect(RoundRect(at, CornerRadius(radius)))
        clipPath(outline) {
            when {
                logo != null -> drawLogo(logo, at, travelled, alpha)
                picture != null && picture.intrinsicSize.isSpecified -> drawFilling(picture, at, travelled, alpha)
                // Until the picture has loaded there is only the card's own.
                !fromCard -> drawRect(Color.Black, at.topLeft, at.size, alpha)
            }
            val loaded = logo == null && picture?.intrinsicSize?.isSpecified == true
            flight.card?.let { drawCard(it, at, if (loaded) alpha * ContainerTransform.artworkAlpha(travelled) else alpha) }
        }
    }

    /** Cropped as a card is at the start, and as the whole window's picture at the end. */
    private fun DrawScope.drawFilling(picture: Painter, at: Rect, travelled: Float, alpha: Float) {
        val art = picture.intrinsicSize
        val scale = maxOf(at.width / art.width, at.height / art.height)
        val drawn = Size(art.width * scale, art.height * scale)
        val top = at.top + (at.height - drawn.height) / 2 * (1f - travelled)
        withTransform({ translate(at.center.x - drawn.width / 2, top) }) { with(picture) { draw(drawn, alpha) } }
    }

    private fun DrawScope.drawLogo(logo: Painter, at: Rect, travelled: Float, alpha: Float) {
        drawRect(Color.Black, at.topLeft, at.size, alpha)
        drawRect(LogoGround, at.topLeft, at.size, alpha * (1f - travelled))
        val art = logo.intrinsicSize.takeIf { it.isSpecified } ?: return
        val room = lerp(at.size * LogoShare, openingLogoSize(size), travelled)
        val scale = minOf(room.width / art.width, room.height / art.height)
        val drawn = Size(art.width * scale, art.height * scale)
        withTransform({ translate(at.center.x - drawn.width / 2, at.center.y - drawn.height / 2) }) { with(logo) { draw(drawn, alpha) } }
    }

    private fun DrawScope.drawCard(card: PosterLiftSource, at: Rect, alpha: Float) {
        if (!card.canDraw || alpha <= 0f) return
        val layer = card.layer
        layer.alpha = alpha
        val scale = maxOf(at.width / layer.size.width, at.height / layer.size.height)
        withTransform({
            translate(at.center.x - layer.size.width * scale / 2, at.center.y - layer.size.height * scale / 2)
            scale(scale, scale, Offset.Zero)
        }) { drawLayer(layer) }
    }

    private fun Rect.scaled(share: Float) = Rect(center - Offset(width, height) * (share / 2), size * share)
}

/** The room for a title's logo over its picture, in a page of [this] size. */
internal fun DrawScope.openingLogoSize(page: Size) =
    Size(minOf(320.dp.toPx(), page.width - 48.dp.toPx()), minOf(180.dp.toPx(), page.height * 0.4f))

/** Remembers where the finger last came down, for what opens the player and has no picture of its own to hand over. */
internal fun Modifier.notesTouch(flights: PlaybackFlights): Modifier = pointerInput(flights) {
    awaitEachGesture { flights.touched(awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).position) }
}

/** Both pages stay while a picture is under way; without one [otherwise]. */
internal fun AnimatedContentTransitionScope<*>.withPicture(flights: PlaybackFlights, otherwise: ContentTransform): ContentTransform =
    if (flights.active != null) with(FoldMotion) { held() } else otherwise

private const val Threshold = 0.0005f

/** The part of the way back in which the picture comes back over the video. */
private const val Cover = 0.18f
private const val MaxDim = 0.72f
private const val LogoShare = 0.62f
private val LogoGround = Color(0xFF1B1F27)
