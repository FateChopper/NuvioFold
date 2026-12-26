package com.nuviomax.tv.motion

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** A picture to show at [timeUs] of the film: [between] is 0 at the frame before and 1 at the newest. */
internal data class MotionPicture(val timeUs: Long, val between: Float)

/** Below this many times the film's own pace there is nothing to gain. As in fill.rs. */
internal const val LEAST_GAIN = 1.25f

/**
 * How many pictures a second a [screen] shows for [wanted]: all of them, or every second, third and so on, so that each
 * stays up equally long. As `every` in motion.rs.
 */
internal fun motionRate(screen: Float, wanted: Int): Float {
    val ratio = screen / wanted.coerceAtLeast(1)
    if (ratio <= 1f) return screen
    val fewer = floor(ratio)
    val more = ceil(ratio)
    return screen / if (ratio / fewer <= more / ratio) fewer else more
}

/**
 * The pictures from the frame at [lastUs] to the one at [nowUs], with [rate] a second for the viewer, who watches at
 * [speed]. A film that fits a whole number of times keeps its own frames. Another, such as 24 frames on 60, gets every
 * picture where the screen's beat falls, because its own frames would each come a little early or late.
 */
internal fun motionPictures(lastUs: Long, nowUs: Long, rate: Float, speed: Float): List<MotionPicture> {
    val newest = MotionPicture(nowUs, 1f)
    val frameUs = nowUs - lastUs
    // A jump, a missing frame, or a film that is quick already.
    if (rate <= 0f || frameUs !in SHORTEST_FRAME_US..LONGEST_FRAME_US) return listOf(newest)
    val stepUs = 1_000_000.0 * speed.coerceAtLeast(0.1f) / rate
    val fit = frameUs / stepUs
    if (fit < LEAST_GAIN) return listOf(newest)
    val whole = fit.roundToInt()
    // Files often keep times in whole milliseconds.
    if (whole >= 2 && abs(fit - whole) * stepUs <= ROUNDING_US) {
        return (1..whole).map { MotionPicture(lastUs + frameUs * it / whole, it / whole.toFloat()) }
    }
    val slack = stepUs * 0.02
    var beat = floor((lastUs + slack) / stepUs) + 1
    return buildList {
        while (beat * stepUs <= nowUs + slack) {
            val timeUs = (beat++ * stepUs).toLong().coerceAtMost(nowUs)
            add(MotionPicture(timeUs, (timeUs - lastUs) / frameUs.toFloat()))
        }
    }
}

/** What the motion search and each picture take here, in milliseconds. */
internal data class MotionCost(val search: Float, val picture: Float) {
    /** [rate], or half or a quarter of it and so on, as this device can manage it for [film] frames a second. 0 when it can't. */
    fun affordable(rate: Float, film: Float): Float {
        var now = rate
        while (now >= film * LEAST_GAIN) {
            if (search * film + picture * now <= MOST_MS_PER_SECOND) return now
            now /= 2
        }
        return 0f
    }
}

private const val SHORTEST_FRAME_US = 9_000L
private const val LONGEST_FRAME_US = 70_000L
private const val ROUNDING_US = 750.0

/** The rest of the time is for the film itself, the screen and what sharpens it. */
private const val MOST_MS_PER_SECOND = 500f
