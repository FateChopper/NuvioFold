package com.nuvio.app.features.player

import android.os.SystemClock
import kotlin.time.Duration.Companion.hours

/**
 * Knows that another app plays a film for this one, which itself is off screen then and looks unused. The film can
 * still need this process: Usenet films are served by it, and it records the progress afterwards.
 */
internal object ExternalPlayback {
    /** Longer than a film with a break. A player that never leads back here does not count for ever. */
    private val LongestMs = 6.hours.inWholeMilliseconds

    @Volatile
    private var startedAtMs: Long? = null

    val isOpen: Boolean get() = startedAtMs?.let { SystemClock.elapsedRealtime() - it < LongestMs } ?: false

    fun begin() {
        startedAtMs = SystemClock.elapsedRealtime()
    }

    fun end() {
        startedAtMs = null
    }
}
