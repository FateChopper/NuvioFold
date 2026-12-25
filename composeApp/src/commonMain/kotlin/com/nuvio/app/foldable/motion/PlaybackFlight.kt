package com.nuvio.app.foldable.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.PosterLiftSource
import com.nuvio.app.features.player.PlayerLaunchStore
import com.nuvio.app.features.streams.StreamLaunchStore
import com.nuvio.app.navigation.AppRoute
import com.nuvio.app.navigation.PlayerRoute
import com.nuvio.app.navigation.StreamRoute
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * One way into playback out of the picture that was tapped, and back into it. If streams are looked up first, the same
 * flight goes on in the player, so the picture never leaves the screen in between.
 */
@Stable
internal class PlaybackFlight(
    val from: AppRoute,
    to: AppRoute,
    /** What was tapped, taken from its card while the picture is under way. */
    source: PosterLiftSource?,
    picture: String?,
    logo: String?,
    private val touch: Offset?,
) {
    /** The page that has the picture now. */
    var route by mutableStateOf(to)
    var picture by mutableStateOf(picture)
        private set

    /** All the picture there is to a channel. */
    var logo by mutableStateOf(logo)
        private set

    /** [picture] at full size, once it has begun to load. */
    var painter by mutableStateOf<Painter?>(null)
    val words = OpeningWords(shown = picture == null)

    private val fromCard = source != null
    private val key = source?.key
    private val cardRadius = source?.cornerRadius ?: 0.dp
    var card: PosterLiftSource? = source
        private set
    private var cardBounds = source?.bounds

    private val opening = Animatable(0f, Landed)

    /** From the tapped picture (0) to the whole window (1). Read it, and [staying], only while drawing. */
    val opened: Float get() = opening.value
    val landed by derivedStateOf { opening.value == 1f }

    /** Goes to 0 as the page leaves, by itself or with a finger. */
    var leaving by mutableStateOf<State<Float>?>(null)
    val staying: Float get() = leaving?.value ?: 1f
    var returning by mutableStateOf(false)
    var byHand = false

    /** Takes the picture from its card, in the first frame that draws it here. */
    fun depart() {
        val card = card ?: return
        if (!card.isLifted && !card.lift()) this.card = null
    }

    suspend fun open() {
        opening.animateTo(1f, FoldMotion.travel(Landed))
    }

    /** Something else plays now than what was tapped. */
    fun show(picture: String?, logo: String?) {
        this.picture = picture
        this.logo = logo.takeIf { picture == null }
    }

    /** Where the picture comes from and goes back to, in the page at [page]; null if there is no such place any more. */
    fun home(page: LayoutCoordinates, touchRadius: Float, below: LayoutCoordinates?, landing: PosterLanding?, find: (key: String, near: Rect) -> PosterLiftSource?): Rect? {
        val shelf = below?.takeIf { it.isAttached }
        if (fromCard) {
            if (card?.isAttached != true && returning && key != null) {
                find(key, cardBounds ?: Rect.Zero)?.takeIf { it.lift() }?.let { card = it }
            }
            val at = card?.coordinates?.takeIf { it.isAttached }
            if (at != null) cardBounds = Rect(at.positionInRoot(), at.size.width.toFloat(), at.size.height.toFloat())
            // A card without a key lies over the pages and is gone while the player is open.
            else if (returning && key != null) return null
            return cardBounds?.translate(-page.positionInRoot())
        }
        shelf?.let { landing?.boundsIn(it) }?.let { return it }
        return touch?.let { Rect(it, touchRadius) }?.translate(-page.positionInRoot())
    }

    val homeRadius: Dp get() = if (fromCard) cardRadius else 0.dp

    fun land() {
        card?.land()
        card = null
    }
}

private fun Rect(topLeft: Offset, width: Float, height: Float) = Rect(topLeft.x, topLeft.y, topLeft.x + width, topLeft.y + height)

/** The name over the picture while the source opens: late enough that a quick start never shows it, and calm for a slow one. */
@Stable
internal class OpeningWords(shown: Boolean = false) {
    private val appearing = Animatable(if (shown) 1f else 0f)
    private val breathing = Animatable(1f)
    val alpha: Float get() = appearing.value
    val scale: Float get() = breathing.value

    /** Goes on from where it was when it is called again, as from the next page. */
    suspend fun appear(landed: () -> Boolean) {
        snapshotFlow(landed).first { it }
        if (appearing.value == 0f) delay(QuickStartMillis)
        appearing.animateTo(1f, tween(AppearMillis, easing = LinearEasing))
        breathing.animateTo(BreathScale, infiniteRepeatable(tween(BreathMillis, easing = LinearEasing), RepeatMode.Reverse))
    }
}

/** The ways into the player and the streams page that are open, by page. */
internal class PlaybackFlights {
    private val flights = mutableMapOf<AppRoute, PlaybackFlight>()
    private var touch: Offset? = null
    private var touchedAt: TimeMark? = null

    /** The flight under way, in either direction. */
    var active by mutableStateOf<PlaybackFlight?>(null)
        private set

    fun to(route: AppRoute): PlaybackFlight? = flights[route]

    fun touched(at: Offset) {
        touch = at
        touchedAt = TimeSource.Monotonic.markNow()
    }

    /** [tapped] is the card that was tapped, if it was one, and [upright] says whether the window is. */
    fun navigate(from: AppRoute?, to: AppRoute, tapped: PosterLiftSource?, upright: Boolean) {
        active?.let { if (it.landed) settled(it) }
        if (from == null || to !is PlayerRoute && to !is StreamRoute) return
        val carried = flights.values.firstOrNull { it.from == from && it.route is StreamRoute && !it.returning }
        if (carried != null && to is PlayerRoute) {
            flights.remove(carried.route)
            carried.route = to
            flights[to] = carried
            active = carried
            return
        }
        val launch = launchPicture(to) ?: return
        val card = tapped?.takeIf { it.canLift }
        // An upright poster has too little to fill a wide window with.
        val fits = card != null && (card.layer.size.width >= card.layer.size.height || launch.picture == null || upright)
        val picture = card?.artwork?.takeIf { fits } ?: launch.picture
        if (picture == null && launch.logo == null) return
        val recent = touchedAt?.let { it.elapsedNow() < 2.seconds } == true
        active?.land()
        active = PlaybackFlight(from, to, card, picture, launch.logo.takeIf { picture == null }, touch.takeIf { recent }).also { flights[to] = it }
    }

    /** Called before [route] leaves the back stack, or as a swipe begins that may take it away. */
    fun pop(route: AppRoute?, byHand: Boolean = false) {
        val flight = route?.let(flights::get) ?: return
        flight.returning = true
        flight.byHand = flight.byHand || byHand
        active = flight
        if (flight.leaving == null) closed(flight)
    }

    /** The page stays after all. */
    fun settled(flight: PlaybackFlight) {
        flight.land()
        flight.returning = false
        flight.byHand = false
        if (active === flight) active = null
    }

    /** The page of [route] is gone, unless its picture has gone on to the next one. */
    fun closed(flight: PlaybackFlight, route: AppRoute = flight.route) {
        if (flight.route != route) return
        flight.land()
        if (flight.returning) flights.remove(route)
        if (active === flight) active = null
    }

    fun clear() {
        active?.land()
        active = null
        flights.clear()
    }
}

private class LaunchPicture(val picture: String?, val logo: String?)

private fun launchPicture(route: AppRoute): LaunchPicture? = when (route) {
    is StreamRoute -> StreamLaunchStore.get(route.launchId)?.let { LaunchPicture(it.background ?: it.poster, it.logo) }
    is PlayerRoute -> PlayerLaunchStore.get(route.launchId)?.let { LaunchPicture(it.background ?: it.poster, it.logo) }
    else -> null
}

/** The flight that brought the page around it here, for what the page itself shows of the picture. */
internal val LocalPlaybackFlight = staticCompositionLocalOf<PlaybackFlight?> { null }

/** The place a finger covers. */
internal val TouchRadius = 36.dp

/** So near to the end that the last step does not show. */
private const val Landed = 0.002f
private const val QuickStartMillis = 180L
private const val AppearMillis = 260
private const val BreathScale = 1.04f
private const val BreathMillis = 2_000
