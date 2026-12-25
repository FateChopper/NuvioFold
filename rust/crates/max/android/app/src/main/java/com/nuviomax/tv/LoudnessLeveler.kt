package com.nuviomax.tv

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.tan

/**
 * Works out how much louder or quieter sound should be to come out at [TARGET_LUFS].
 *
 * Loudness is measured as in ITU-R BS.1770: filtered to how ears hear, averaged over all channels but the subwoofer.
 * The average follows [Pace.memorySeconds], and a sudden loud passage counts at once. Below [SILENCE_LUFS] the gain
 * stays where it is, so pauses and room noise aren't pumped up. All channels share one gain.
 *
 * The same file as in the phone app, with [PeakLimiter]. Its tests are there.
 */
internal class LoudnessLeveler(
    private val pace: Pace,
    private val sampleRate: Int,
    channelCount: Int,
) {
    enum class Pace(
        /** How much of what was just heard counts. */
        val memorySeconds: Float,
        val maxBoostDb: Float,
        val raiseDbPerSecond: Float,
        val lowerDbPerSecond: Float,
    ) {
        /** Follows scenes: quiet talk comes up and explosions go down. */
        VIDEO(memorySeconds = 3f, maxBoostDb = 12f, raiseDbPerSecond = 3f, lowerDbPerSecond = 20f),

        /** Follows whole songs, so the quiet and loud parts of one song stay apart. */
        MUSIC(memorySeconds = 15f, maxBoostDb = 9f, raiseDbPerSecond = 1f, lowerDbPerSecond = 12f),
    }

    private val filters = Array(channelCount) { EarFilter(sampleRate) }
    private val weights = FloatArray(channelCount) { channelWeight(it, channelCount) }
    private val blockFrames = max(1, (sampleRate * BLOCK_SECONDS).toInt())
    private val average = Average(pace.memorySeconds)
    private val recent = Average(RECENT_SECONDS)

    private var blockPower = 0.0
    private var blockPosition = 0
    private var gainStepDb = 0f

    /** The gain now, in decibels. */
    var gainDb = 0f
        private set

    /** Forgets what was heard, for the next song. The gain moves on from where it is. */
    fun startOver() {
        average.clear()
        recent.clear()
    }

    /** Takes one sample of every channel in [frame], and returns the gain for them in decibels. */
    fun gainFor(frame: FloatArray): Float {
        for (channel in filters.indices) {
            val heard = filters[channel].next(frame[channel])
            blockPower += weights[channel] * heard * heard
        }
        gainDb += gainStepDb
        if (++blockPosition == blockFrames) {
            hear(blockPower / blockFrames)
            blockPosition = 0
            blockPower = 0.0
        }
        return gainDb
    }

    private fun hear(power: Double) {
        if (loudness(power) >= SILENCE_LUFS) {
            average.add(power)
            recent.add(power)
        }
        if (average.isEmpty) {
            gainStepDb = 0f
            return
        }
        val level = max(loudness(average.value), loudness(recent.value) - SUDDEN_DB)
        val wanted = (TARGET_LUFS - level).coerceIn(-MAX_CUT_DB, pace.maxBoostDb)
        val step = (wanted - gainDb)
            .coerceIn(-pace.lowerDbPerSecond * BLOCK_SECONDS, pace.raiseDbPerSecond * BLOCK_SECONDS)
        gainStepDb = step / blockFrames
    }

    /** A running average of power. Until it has heard [seconds], all of it counts the same. */
    private class Average(seconds: Float) {
        private val share = 1 - exp(-BLOCK_SECONDS / seconds)
        private var blocks = 0

        var value = 0.0
            private set
        val isEmpty get() = blocks == 0

        fun add(power: Double) {
            blocks++
            value += max(share, 1f / blocks) * (power - value)
        }

        fun clear() {
            blocks = 0
            value = 0.0
        }
    }

    internal companion object {
        /** About where music services and phones play. Films are often 8 to 12 dB below it. */
        const val TARGET_LUFS = -16f
        private const val SILENCE_LUFS = -50f
        private const val MAX_CUT_DB = 12f
        private const val BLOCK_SECONDS = 0.1f
        private const val RECENT_SECONDS = 0.4f
        /** How far the last moment may stand out before it counts instead of the average. */
        private const val SUDDEN_DB = 6f

        fun loudness(power: Double): Float = (-0.691 + 10 * log10(max(power, 1e-12))).toFloat()

        /** Channels come in Android's order: front left, right, center, subwoofer, then those around the listener. */
        private fun channelWeight(channel: Int, count: Int): Float = when {
            // It comes out of both speakers.
            count == 1 -> 2f
            count >= 6 && channel == 3 -> 0f
            count == 4 && channel >= 2 || count >= 5 && channel >= 3 -> 1.41f
            else -> 1f
        }
    }
}

/** The K weighting of BS.1770: a lift of the highs, as a head does, and less bass. */
private class EarFilter(sampleRate: Int) {
    private val head: Biquad
    private val bass: Biquad

    init {
        val headK = tan(PI * 1681.974450955533 / sampleRate)
        val headQ = 0.7071752369554196
        val high = 10.0.pow(3.999843853973347 / 20)
        val band = high.pow(0.4996667741545416)
        val headA0 = 1 + headK / headQ + headK * headK
        head = Biquad(
            b0 = (high + band * headK / headQ + headK * headK) / headA0,
            b1 = 2 * (headK * headK - high) / headA0,
            b2 = (high - band * headK / headQ + headK * headK) / headA0,
            a1 = 2 * (headK * headK - 1) / headA0,
            a2 = (1 - headK / headQ + headK * headK) / headA0,
        )
        val bassK = tan(PI * 38.13547087602444 / sampleRate)
        val bassQ = 0.5003270373238773
        val bassA0 = 1 + bassK / bassQ + bassK * bassK
        bass = Biquad(
            b0 = 1.0,
            b1 = -2.0,
            b2 = 1.0,
            a1 = 2 * (bassK * bassK - 1) / bassA0,
            a2 = (1 - bassK / bassQ + bassK * bassK) / bassA0,
        )
    }

    fun next(sample: Float): Double = bass.next(head.next(sample.toDouble()))
}

private class Biquad(
    private val b0: Double,
    private val b1: Double,
    private val b2: Double,
    private val a1: Double,
    private val a2: Double,
) {
    private var z1 = 0.0
    private var z2 = 0.0

    fun next(input: Double): Double {
        val output = b0 * input + z1
        z1 = b1 * input - a1 * output + z2
        z2 = b2 * input - a2 * output
        return output
    }
}
