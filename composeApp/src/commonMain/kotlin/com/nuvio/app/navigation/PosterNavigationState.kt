package com.nuvio.app.navigation

import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.toSize
import androidx.navigation3.runtime.NavKey
import com.nuvio.app.core.ui.PosterLiftSource
import com.nuvio.app.core.ui.PosterSources
import com.nuvio.app.core.ui.PosterZoomAnchor
import com.nuvio.app.foldable.motion.PlaybackFlights
import com.nuvio.app.foldable.motion.PosterLanding
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Which poster each open title page came from. The page grows out of that poster and goes back to it: the poster itself
 * while it is still composed, else the nearest one on screen with the same art.
 */
internal class PosterNavigationState : PosterSources {
    private val sources = mutableSetOf<PosterLiftSource>()
    private val flights = mutableMapOf<NavKey, PosterFlight>()
    private var tapped: PosterZoomAnchor? = null
    private var tappedAt: TimeMark? = null

    val playback = PlaybackFlights()
    val landings = mutableMapOf<NavKey, PosterLanding>()

    /** The content of each composed route. */
    val pages = mutableMapOf<NavKey, LayoutCoordinates>()

    /** The flight under way, in either direction. */
    var active by mutableStateOf<PosterFlight?>(null)
        private set

    override fun add(source: PosterLiftSource) {
        sources += source
    }

    override fun remove(source: PosterLiftSource) {
        sources -= source
    }

    override fun tapped(anchor: PosterZoomAnchor) {
        tapped = anchor
        tappedAt = TimeSource.Monotonic.markNow()
    }

    /** The flight that brought [route] here, or is taking it back. */
    fun flightTo(route: NavKey): PosterFlight? = active?.takeIf { it.to == route } ?: flights[route]

    fun navigate(from: AppRoute?, to: AppRoute) {
        val poster = tapped?.source.takeIf { (tappedAt?.elapsedNow() ?: return@takeIf false) < 2.seconds }
        tapped = null
        // Tapped again on its way back: the same page turns round.
        if (active?.to == to) return
        val page = from?.let(pages::get)?.takeIf { it.isAttached }?.size
        playback.navigate(from, to, poster, upright = page != null && page.height > page.width)
        active?.land()
        active = null
        flights.remove(to)
        if (from == null || to !is DetailRoute || poster?.canLift != true || !poster.artLoaded) return
        active = PosterFlight(from, to, poster).also { flights[to] = it }
    }

    /** Called before the current route leaves the back stack. */
    fun pop(from: AppRoute?) {
        playback.pop(from)
        val flight = from?.let(flights::get)
        if (flight !== active) active?.land()
        flight?.returning = true
        active = flight
        if (flight != null && flight.progress == null) close(flight)
    }

    /** [pop], but the page follows a finger that may still change its mind. */
    fun swipeBack(from: AppRoute?) {
        playback.pop(from, byHand = true)
        pop(from)
        active?.byHand = true
    }

    fun swipeCancelled(from: AppRoute?) {
        from?.let(flights::get)?.let(::opened)
        from?.let(playback::to)?.let(playback::settled)
    }

    /** The page has settled in place. */
    fun opened(flight: PosterFlight) {
        flight.byHand = false
        flight.land()
        flight.returning = false
        flight.arrived = true
        if (active === flight) active = null
    }

    /** The page has left the screen, for good when it was [PosterFlight.returning]. */
    fun close(flight: PosterFlight) {
        flight.land()
        // Covered by another page before it had settled: it is not to open again when that one closes.
        if (flight.returning) flights.remove(flight.to) else flight.arrived = true
        if (active === flight) active = null
    }

    fun clear() {
        playback.clear()
        active?.land()
        active = null
        flights.clear()
    }

    /** Finds the poster for [flight]'s way back among those now in the page underneath. */
    fun returnPoster(flight: PosterFlight): PosterLiftSource? {
        val key = flight.key ?: return null
        return posterIn(flight.from, key, flight.lastBounds) { it.artLoaded }
    }

    /** The poster with [key] on [page] that is in sight and nearest to [last]. */
    fun posterIn(page: AppRoute, key: String, last: Rect, accepts: (PosterLiftSource) -> Boolean = { true }): PosterLiftSource? {
        val shelf = pages[page]?.takeIf { it.isAttached } ?: return null
        return sources
            .filter { it.key == key && it.canLift && accepts(it) && it.mostlyVisibleIn(shelf) }
            .minByOrNull { (it.boundsIn(shelf).center - last.center).getDistanceSquared() }
    }
}

/** One title page's way out of a poster in [from], and back. */
internal class PosterFlight(val from: AppRoute, val to: DetailRoute, poster: PosterLiftSource) {
    val key: String? = poster.key
    val artwork: String? = poster.artwork
    var progress by mutableStateOf<State<Float>?>(null)
    var returning by mutableStateOf(false)

    /** Moved by a back swipe rather than by its own springs. */
    var byHand = false
    var arrived by mutableStateOf(false)

    /** The poster that is drawn on the page instead of on its shelf; null once it has landed. */
    var poster: PosterLiftSource? = poster
        private set
    var lastBounds: Rect = Rect.Zero
        private set

    /** Where the poster rests on the page, fixed when the flight starts. */
    var landing: Rect? = null

    /** The progress at which the page set off for its poster, and where it was then; null means its place at rest. */
    var departure = 1f
        private set
    var departureBounds: Rect? = null
        private set

    fun boundsOf(poster: PosterLiftSource, shelf: LayoutCoordinates?): Rect {
        if (shelf?.isAttached == true && poster.coordinates?.isAttached == true) lastBounds = poster.boundsIn(shelf)
        return lastBounds
    }

    fun lift(poster: PosterLiftSource, at: Float, from: Rect): Boolean {
        if (!poster.lift()) return false
        this.poster = poster
        departure = at
        departureBounds = from
        return true
    }

    fun land() {
        poster?.land()
        poster = null
        landing = null
        departure = 1f
        departureBounds = null
    }
}

private fun PosterLiftSource.boundsIn(page: LayoutCoordinates): Rect = coordinates
    ?.takeIf { it.isAttached }
    ?.let { page.localBoundingBoxOf(it, clipBounds = false) }
    ?: Rect.Zero

private fun PosterLiftSource.mostlyVisibleIn(page: LayoutCoordinates): Boolean {
    val whole = coordinates?.takeIf { it.isAttached } ?: return false
    val visible = page.localBoundingBoxOf(whole, clipBounds = true).size
    return visible.area >= whole.size.toSize().area / 2
}

private val Size.area get() = width * height
