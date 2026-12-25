package com.nuvio.app.features.friends

import kotlinx.coroutines.delay
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

internal data class PlaybackMoment(val playing: Boolean, val positionMs: Long, val durationMs: Long)

/**
 * Follows one title while it plays and calls [report] once it has really been watched for two minutes, again every five
 * minutes so friends see it as playing, and a last time when it is nearly over. A report that fails is tried again.
 */
internal suspend fun followPlayback(read: () -> PlaybackMoment, report: suspend (finished: Boolean) -> Boolean) {
    var played = Duration.ZERO
    var next = FirstReport
    while (true) {
        delay(Tick)
        val moment = read()
        if (moment.playing) played += Tick
        if (played < FirstReport) continue
        if (moment.durationMs > 0 && moment.positionMs >= moment.durationMs * FinishedFraction) {
            if (report(true)) return
            delay(Retry)
        } else if (moment.playing && played >= next) {
            next = played + if (report(false)) Repeat else Retry
        }
    }
}

private const val FinishedFraction = 0.9
private val Tick = 5.seconds
private val FirstReport = 2.minutes
private val Repeat = 5.minutes
private val Retry = 1.minutes
