package com.nuviomax.tv

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Packs 5.1 sound as Dolby Digital (AC-3, ATSC A/52) at its highest rate, 640 kbit/s, for receivers and soundbars that
 * take surround sound in no other form. It works as `ac3enc.c` of FFmpeg does (LGPL-2.1-or-later): only long blocks, no
 * coupling, and the exponents and noise levels that A/52 prescribes. The patents on it have run out.
 */
internal class Ac3Encoder(sampleRate: Int) {
    private val rate = RATES.indexOf(sampleRate).also { require(it >= 0) }

    /** The bytes of every frame. */
    val frameSize = intArrayOf(2560, 2786, 3840)[rate]
    private val transform = Transform()
    private val hearing = HEARING[rate]
    /** The samples of the block before, for each channel. */
    private val before = Array(CHANNELS) { FloatArray(BLOCK) }
    private val coefficients = Array(CHANNELS) { Array(BLOCKS) { FloatArray(BLOCK) } }
    private val exponents = Array(CHANNELS) { Array(BLOCKS) { IntArray(BLOCK) } }
    private val strategies = Array(CHANNELS) { IntArray(BLOCKS) }
    private val levels = Array(CHANNELS) { Array(BLOCKS) { IntArray(BLOCK) } }
    private val masks = Array(CHANNELS) { Array(BLOCKS) { IntArray(BANDS) } }
    private val bits = Array(CHANNELS) { Array(BLOCKS) { IntArray(BLOCK) } }

    /** [sound] has [FRAME] samples between -1 and 1 for left, center, right, left surround, right surround and subwoofer. */
    fun encode(sound: Array<FloatArray>): ByteArray {
        for (channel in 0 until CHANNELS) {
            for (block in 0 until BLOCKS) {
                transform.run(before[channel], sound[channel], block * BLOCK, coefficients[channel][block])
                sound[channel].copyInto(before[channel], 0, block * BLOCK, (block + 1) * BLOCK)
                findExponents(coefficients[channel][block], exponents[channel][block], end(channel))
            }
            shareExponents(channel)
            for (block in 0 until BLOCKS) if (strategies[channel][block] != REUSE) measure(channel, block)
        }
        val frame = Bits(frameSize)
        // Padding, checksum and the two bits before it.
        val room = frameSize * 8 - 18 - Bits(frameSize).also { write(it, 0, mantissas = false) }.count
        var low = 0
        var high = 1023
        while (low < high) {
            val middle = (low + high + 1) / 2
            if (allocate(middle) <= room) low = middle else high = middle - 1
        }
        allocate(low)
        write(frame, low, mantissas = true)
        return seal(frame.bytes)
    }

    /** What comes next has nothing to do with what was before. */
    fun forget() = before.forEach { it.fill(0f) }

    private fun end(channel: Int) = if (channel == SUBWOOFER) SUBWOOFER_END else END

    // How large each number is, as a power of two that several numbers and blocks share

    private fun findExponents(from: FloatArray, to: IntArray, end: Int) {
        for (bin in 0 until end) {
            var exponent = 0
            var size = abs(from[bin])
            while (size < 0.5f && exponent < 24) {
                size *= 2
                exponent++
            }
            to[bin] = exponent
        }
    }

    private fun shareExponents(channel: Int) {
        val all = exponents[channel]
        val strategy = strategies[channel]
        val end = end(channel)
        var block = 0
        while (block < BLOCKS) {
            var next = block + 1
            while (next < BLOCKS && (channel == SUBWOOFER || distance(all[next], all[next - 1], end) <= NEW_ABOVE)) next++
            // Exponents that serve for long are worth more bits.
            strategy[block] = if (channel == SUBWOOFER || next - block > 3) D15 else if (next - block > 1) D25 else D45
            val shared = all[block]
            for (later in block + 1 until next) {
                strategy[later] = REUSE
                for (bin in 0 until end) shared[bin] = min(shared[bin], all[later][bin])
            }
            limit(shared, end, if (strategy[block] == D45) 4 else strategy[block])
            for (later in block + 1 until next) shared.copyInto(all[later], 0, 0, end)
            block = next
        }
    }

    private fun distance(one: IntArray, other: IntArray, end: Int): Int {
        var sum = 0
        for (bin in 0 until end) sum += abs(one[bin] - other[bin])
        return sum
    }

    /** Makes them what the decoder will see: the same for [size] neighbours, and never more than 2 from the next. */
    private fun limit(exponents: IntArray, end: Int, size: Int) {
        val groups = (end - 1) / size
        val shared = IntArray(groups + 1)
        shared[0] = min(exponents[0], 15)
        for (group in 1..groups) {
            var least = 24
            for (bin in 1 + (group - 1) * size..group * size) least = min(least, exponents[bin])
            shared[group] = min(least, shared[group - 1] + 2)
        }
        for (group in groups - 1 downTo 0) shared[group] = min(shared[group], shared[group + 1] + 2)
        exponents[0] = shared[0]
        for (group in 1..groups) exponents.fill(shared[group], 1 + (group - 1) * size, 1 + group * size)
    }

    // How much noise nobody hears, by the model that the decoder has too

    private fun measure(channel: Int, block: Int) {
        val end = end(channel)
        val exponents = exponents[channel][block]
        val level = levels[channel][block]
        val bands = IntArray(BANDS + 1)
        for (bin in 0 until end) level[bin] = 3072 - (exponents[bin] shl 7)
        val last = BAND_OF[end - 1] + 1
        for (band in 0 until last) {
            var sum = level[BAND_START[band]]
            for (bin in BAND_START[band] + 1 until min(BAND_START[band + 1], end)) {
                val loudest = max(sum, level[bin])
                sum = loudest + LOG_ADD.getOrElse(min(loudest - ((sum + level[bin] + 1) shr 1), 255)) { 0 }
            }
            bands[band] = sum
        }
        val heard = IntArray(BANDS)
        val isSubwoofer = channel == SUBWOOFER
        var low = lift(0, bands[0], bands[1], 384)
        heard[0] = bands[0] - FAST_GAIN - low
        low = lift(low, bands[1], bands[2], 384)
        heard[1] = bands[1] - FAST_GAIN - low
        var fast = 0
        var slow = 0
        var begin = 7
        for (band in 2 until 7) {
            val isLast = isSubwoofer && band == 6
            if (!isLast) low = lift(low, bands[band], bands[band + 1], 384)
            fast = bands[band] - FAST_GAIN
            slow = bands[band] - SLOW_GAIN
            heard[band] = fast - low
            if (!isLast && bands[band] <= bands[band + 1]) {
                begin = band + 1
                break
            }
        }
        for (band in begin until min(last, 22)) {
            if (!(isSubwoofer && band == 6)) {
                low = if (band < 20) lift(low, bands[band], bands[band + 1], if (band < 7) 384 else 320) else max(low - 128, 0)
            }
            fast = max(fast - FAST_DECAY, bands[band] - FAST_GAIN)
            slow = max(slow - SLOW_DECAY, bands[band] - SLOW_GAIN)
            heard[band] = max(fast - low, slow)
        }
        for (band in 22 until last) {
            fast = max(fast - FAST_DECAY, bands[band] - FAST_GAIN)
            slow = max(slow - SLOW_DECAY, bands[band] - SLOW_GAIN)
            heard[band] = max(fast, slow)
        }
        val mask = masks[channel][block]
        for (band in 0 until last) {
            val quiet = DB_PER_BIT - bands[band]
            mask[band] = max(hearing[band], heard[band] + if (quiet > 0) quiet shr 2 else 0)
        }
    }

    private fun lift(now: Int, level: Int, next: Int, to: Int) = if (level + 256 == next) to else if (level > next) max(now - 64, 0) else now

    /** Shares the bits out for this [quality] from 0 to 1023, and returns how many that takes. */
    private fun allocate(quality: Int): Int {
        val offset = (((quality shr 4) - 15 shl 4) + (quality and 15)) shl 2
        var sum = 0
        val counts = IntArray(16)
        for (block in 0 until BLOCKS) {
            counts.fill(0)
            for (channel in 0 until CHANNELS) {
                val end = end(channel)
                val to = bits[channel][block]
                if (strategies[channel][block] == REUSE) {
                    bits[channel][block - 1].copyInto(to, 0, 0, end)
                } else {
                    val level = levels[channel][block]
                    var band = 0
                    var bin = 0
                    while (bin < end) {
                        val noise = (max(masks[channel][block][band] - offset - FLOOR, 0) and 0x1FE0) + FLOOR
                        val next = min(BAND_START[++band], end)
                        while (bin < next) {
                            to[bin] = POINTERS[((level[bin] - noise) shr 5).coerceIn(0, 63)]
                            bin++
                        }
                    }
                }
                for (bin in 0 until end) counts[to[bin]]++
            }
            sum += (counts[1] + 2) / 3 * 5 + (counts[2] + 2) / 3 * 7 + (counts[4] + 1) / 2 * 7
            for (pointer in 3..15) if (pointer != 4) sum += counts[pointer] * width(pointer)
        }
        return sum
    }

    private fun width(pointer: Int) = when (pointer) {
        3 -> 3
        14 -> 14
        15 -> 16
        else -> pointer - 1
    }

    // The frame

    private fun write(to: Bits, quality: Int, mantissas: Boolean) {
        to.put(16, 0x0B77)
        to.put(16, 0) // The first checksum, see [seal].
        to.put(2, rate)
        to.put(6, 36) // 640 kbit/s
        to.put(5, 8) // The version of the format.
        to.put(3, 0) // The main sound.
        to.put(3, 7) // Three speakers in front, two behind.
        to.put(2, 0) // Whoever mixes it down takes the center at -3 dB,
        to.put(2, 0) // and the surrounds too.
        to.put(1, 1) // A subwoofer.
        to.put(5, 31) // Leave the volume as it is.
        to.put(8, 0) // Nothing of the rest: compression, language, room, copyright, original, time codes and more.
        for (block in 0 until BLOCKS) writeBlock(to, block, quality, mantissas)
    }

    private fun writeBlock(to: Bits, block: Int, quality: Int, mantissas: Boolean) {
        val isFirst = block == 0
        to.put(MAIN, 0) // Long blocks.
        to.put(MAIN, 31) // Noise where nothing was sent.
        to.put(1, 0) // No volume changes.
        to.put(1, if (isFirst) 1 else 0)
        if (isFirst) to.put(1, 0) // No coupling.
        for (channel in 0 until MAIN) to.put(2, strategies[channel][block])
        to.put(1, strategies[SUBWOOFER][block])
        for (channel in 0 until MAIN) if (strategies[channel][block] != REUSE) to.put(6, (END - 73) / 3)
        for (channel in 0 until CHANNELS) {
            if (strategies[channel][block] == REUSE) continue
            val exponents = exponents[channel][block]
            val size = if (strategies[channel][block] == D45) 4 else strategies[channel][block]
            to.put(4, exponents[0])
            var last = exponents[0]
            for (bin in 1 until end(channel) step size * 3) {
                var group = 0
                for (part in 0 until 3) {
                    val exponent = exponents[bin + part * size]
                    group = group * 5 + exponent - last + 2
                    last = exponent
                }
                to.put(7, group)
            }
            if (channel != SUBWOOFER) to.put(2, 0)
        }
        to.put(1, if (isFirst) 1 else 0)
        if (isFirst) {
            to.put(2, 2) // SLOW_DECAY
            to.put(2, 1) // FAST_DECAY
            to.put(2, 1) // SLOW_GAIN
            to.put(2, 3) // DB_PER_BIT
            to.put(3, 7) // FLOOR
        }
        to.put(1, if (isFirst) 1 else 0)
        if (isFirst) {
            to.put(6, quality shr 4)
            repeat(CHANNELS) {
                to.put(4, quality and 15)
                to.put(3, 4) // FAST_GAIN
            }
        }
        to.put(2, 0) // No corrections, nothing skipped.
        if (mantissas) writeMantissas(to, block)
    }

    /** The numbers themselves. Coarse ones are packed two or three together, across the channels. */
    private fun writeMantissas(to: Bits, block: Int) {
        val places = IntArray(5)
        val values = IntArray(5)
        val counts = IntArray(5)
        for (channel in 0 until CHANNELS) {
            val numbers = coefficients[channel][block]
            val exponents = exponents[channel][block]
            val bits = bits[channel][block]
            for (bin in 0 until end(channel)) {
                val pointer = bits[bin]
                if (pointer == 0) continue
                val number = numbers[bin] * (1 shl exponents[bin])
                val steps = STEPS[pointer]
                if (steps == 0) {
                    val width = width(pointer)
                    val half = 1 shl (width - 1)
                    to.put(width, floor(number * half + 0.5f).toInt().coerceIn(-half, half - 1) and (1 shl width) - 1)
                    continue
                }
                val step = floor((number + 1) * steps / 2).toInt().coerceIn(0, steps - 1)
                if (pointer == 3 || pointer == 5) {
                    to.put(width(pointer), step)
                    continue
                }
                val size = if (pointer == 4) 2 else 3
                val width = if (pointer == 1) 5 else 7
                // The first of a group keeps the place of all.
                if (counts[pointer] == 0) places[pointer] = to.skip(width)
                values[pointer] = values[pointer] * steps + step
                if (++counts[pointer] == size) {
                    to.putAt(places[pointer], width, values[pointer])
                    counts[pointer] = 0
                    values[pointer] = 0
                }
            }
        }
        for (pointer in intArrayOf(1, 2, 4)) {
            if (counts[pointer] == 0) continue
            val steps = STEPS[pointer]
            repeat((if (pointer == 4) 2 else 3) - counts[pointer]) { values[pointer] = values[pointer] * steps + steps / 2 }
            to.putAt(places[pointer], if (pointer == 1) 5 else 7, values[pointer])
        }
    }

    /** Puts in the two checksums. The first stands before what it covers, so it is worked out backwards. */
    private fun seal(frame: ByteArray): ByteArray {
        val words = frameSize / 2
        val part = ((words shr 1) + (words shr 3)) * 2
        put16(frame, 2, multiply(unshift((part - 2) * 8), checksum(frame, 4, part)))
        put16(frame, frameSize - 2, 0)
        var second = checksum(frame, part, frameSize - 2)
        if (second == 0x0B77) {
            // It must not look like the beginning of a frame.
            frame[frameSize - 3] = (frame[frameSize - 3].toInt() xor 1).toByte()
            second = second xor 0x8005
        }
        put16(frame, frameSize - 2, second)
        return frame
    }

    private fun put16(frame: ByteArray, at: Int, value: Int) {
        frame[at] = (value shr 8).toByte()
        frame[at + 1] = value.toByte()
    }

    private fun checksum(frame: ByteArray, from: Int, to: Int): Int {
        var sum = 0
        for (at in from until to) {
            sum = sum xor (frame[at].toInt() and 255 shl 8)
            repeat(8) { sum = if (sum and 0x8000 != 0) sum shl 1 xor POLYNOMIAL else sum shl 1 }
        }
        return sum and 0xFFFF
    }

    private fun multiply(one: Int, other: Int): Int {
        var product = 0
        var shifted = one
        var rest = other
        while (rest != 0) {
            if (rest and 1 != 0) product = product xor shifted
            shifted = shifted shl 1
            if (shifted and 0x10000 != 0) shifted = shifted xor POLYNOMIAL
            rest = rest shr 1
        }
        return product
    }

    /** What undoes this many steps of the checksum. */
    private fun unshift(steps: Int): Int {
        var result = 1
        var power = POLYNOMIAL shr 1
        var rest = steps
        while (rest != 0) {
            if (rest and 1 != 0) result = multiply(result, power)
            power = multiply(power, power)
            rest = rest shr 1
        }
        return result
    }

    private class Bits(size: Int) {
        val bytes = ByteArray(size)
        var count = 0
            private set

        fun put(width: Int, value: Int) = putAt(skip(width), width, value)

        fun skip(width: Int) = count.also { count += width }

        fun putAt(place: Int, width: Int, value: Int) {
            for (bit in 0 until width) {
                if (value shr (width - 1 - bit) and 1 == 0) continue
                val at = place + bit
                bytes[at shr 3] = (bytes[at shr 3].toInt() or (0x80 shr (at and 7))).toByte()
            }
        }
    }

    /** From 512 samples to 256 frequencies. */
    private class Transform {
        private val window = window()
        private val folded = FloatArray(BLOCK)
        private val real = FloatArray(BLOCK / 2)
        private val imaginary = FloatArray(BLOCK / 2)
        private val turnCos = FloatArray(BLOCK / 2) { cos(PI * (4 * it + 1) / (4 * BLOCK)).toFloat() }
        private val turnSin = FloatArray(BLOCK / 2) { -sin(PI * (4 * it + 1) / (4 * BLOCK)).toFloat() }
        private val rootCos = FloatArray(BLOCK / 4) { cos(4 * PI * it / BLOCK).toFloat() }
        private val rootSin = FloatArray(BLOCK / 4) { -sin(4 * PI * it / BLOCK).toFloat() }

        fun run(first: FloatArray, sound: FloatArray, from: Int, to: FloatArray) {
            val half = BLOCK / 2
            for (at in 0 until half) {
                // The four quarters of the window are folded onto two.
                val third = sound[from + half - 1 - at] * window[half + at]
                val fourth = sound[from + half + at] * window[half - 1 - at]
                folded[at] = -third - fourth
                folded[half + at] = first[at] * window[at] - first[BLOCK - 1 - at] * window[BLOCK - 1 - at]
            }
            for (at in 0 until half) {
                val one = folded[2 * at]
                val other = folded[BLOCK - 1 - 2 * at]
                // In the order that the steps below need.
                val place = Integer.reverse(at) ushr (32 - 7)
                real[place] = one * turnCos[at] - other * turnSin[at]
                imaginary[place] = one * turnSin[at] + other * turnCos[at]
            }
            var size = 2
            while (size <= half) {
                val step = half / size
                for (start in 0 until half step size) for (at in 0 until size / 2) {
                    val low = start + at
                    val high = low + size / 2
                    val cos = rootCos[at * step]
                    val sin = rootSin[at * step]
                    val x = real[high] * cos - imaginary[high] * sin
                    val y = real[high] * sin + imaginary[high] * cos
                    real[high] = real[low] - x
                    imaginary[high] = imaginary[low] - y
                    real[low] += x
                    imaginary[low] += y
                }
                size *= 2
            }
            for (at in 0 until half) {
                to[2 * at] = (real[at] * turnCos[at] - imaginary[at] * turnSin[at]) * SCALE
                to[BLOCK - 1 - 2 * at] = -(real[at] * turnSin[at] + imaginary[at] * turnCos[at]) * SCALE
            }
        }

        /** The Kaiser-Bessel window of A/52, with an alpha of 5. */
        private fun window(): FloatArray {
            val sums = DoubleArray(BLOCK + 1)
            for (at in 0..BLOCK) {
                val square = at * (BLOCK - at) * (5 * PI / BLOCK) * (5 * PI / BLOCK)
                var bessel = 1.0
                for (term in 50 downTo 1) bessel = bessel * square / (term * term) + 1
                sums[at] = bessel + if (at > 0) sums[at - 1] else 0.0
            }
            return FloatArray(BLOCK) { sqrt(sums[it] / sums[BLOCK]).toFloat() }
        }

        private companion object {
            const val SCALE = -2f / (2 * BLOCK)
        }
    }

    companion object {
        /** The samples of each channel in a frame. */
        const val FRAME = 1536
        /** How many samples later a decoder plays them. */
        const val DELAY = 256
        const val CHANNELS = 6
        const val SUBWOOFER = 5
        val RATES = listOf(48_000, 44_100, 32_000)
        private const val MAIN = 5
        private const val BLOCK = 256
        private const val BLOCKS = 6
        private const val BANDS = 50
        /** Up to 21 kHz. Higher ones would only take bits from what can be heard. */
        private const val END = 229
        private const val SUBWOOFER_END = 7

        // How many neighbours share an exponent.
        private const val REUSE = 0
        private const val D15 = 1
        private const val D25 = 2
        private const val D45 = 3
        private const val NEW_ABOVE = 500

        private const val SLOW_DECAY = 0x13
        private const val FAST_DECAY = 0x53
        private const val SLOW_GAIN = 0x4D8
        private const val FAST_GAIN = 0x280
        private const val DB_PER_BIT = 0xB00
        private const val FLOOR = -2048
        private const val POLYNOMIAL = 0x18005

        private val BAND_START = IntArray(29) { it } + intArrayOf(
            31, 34, 37, 40, 43, 46, 49, 55, 61, 67, 73, 79, 85, 97, 109, 121, 133, 157, 181, 205, 229, 253,
        )
        private val BAND_OF = IntArray(253).also { of -> for (band in 0 until BANDS) of.fill(band, BAND_START[band], BAND_START[band + 1]) }
        private val POINTERS = intArrayOf(
            0, 1, 1, 1, 1, 1, 2, 2, 3, 3, 3, 4, 4, 5, 5, 6, 6, 6, 6, 7, 7, 7, 7, 8, 8, 8, 8, 9, 9, 9, 9, 10,
            10, 10, 10, 11, 11, 11, 11, 12, 12, 12, 12, 13, 13, 13, 13, 14, 14, 14, 14, 14, 14, 14, 14, 15, 15, 15, 15, 15, 15, 15, 15, 15,
        )

        /** How many values a coarse number can have. */
        private val STEPS = intArrayOf(0, 3, 5, 7, 11, 15, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)
        private val LOG_ADD = intArrayOf(
            64, 63, 62, 61, 60, 59, 58, 57, 56, 55, 54, 53, 52, 52, 51, 50, 49, 48, 47, 47,
            46, 45, 44, 44, 43, 42, 41, 41, 40, 39, 38, 38, 37, 36, 36, 35, 35, 34, 33, 33,
            32, 32, 31, 30, 30, 29, 29, 28, 28, 27, 27, 26, 26, 25, 25, 24, 24, 23, 23, 22,
            22, 21, 21, 21, 20, 20, 19, 19, 19, 18, 18, 18, 17, 17, 17, 16, 16, 16, 15, 15,
            15, 14, 14, 14, 13, 13, 13, 13, 12, 12, 12, 12, 11, 11, 11, 11, 10, 10, 10, 10,
            10, 9, 9, 9, 9, 9, 8, 8, 8, 8, 8, 8, 7, 7, 7, 7, 7, 7, 6, 6,
            6, 6, 6, 6, 6, 6, 5, 5, 5, 5, 5, 5, 5, 5, 4, 4, 4, 4, 4, 4,
            4, 4, 4, 4, 4, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 2,
            2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 1, 1,
            1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
            1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
        )

        /** The quietest sound anyone hears in each band, for the three rates. */
        private val HEARING = arrayOf(
            intArrayOf(
                1232, 1232, 1088, 1024, 992, 960, 944, 944, 928, 928, 928, 928, 928, 912, 912, 912, 896, 896, 880, 880,
                864, 864, 848, 848, 832, 832, 816, 800, 784, 768, 752, 752, 752, 752, 768, 784, 832, 912, 992, 1056,
                1120, 1168, 1184, 1120, 1088, 1088, 1312, 2048, 2112, 2112,
            ),
            intArrayOf(
                1264, 1264, 1120, 1040, 992, 976, 960, 944, 944, 928, 928, 928, 928, 928, 912, 912, 912, 896, 896, 896,
                880, 880, 864, 864, 848, 848, 832, 832, 800, 784, 768, 752, 752, 752, 752, 768, 800, 848, 912, 992,
                1056, 1104, 1184, 1168, 1120, 1088, 1152, 1584, 2112, 2112,
            ),
            intArrayOf(
                1408, 1408, 1200, 1104, 1056, 1008, 992, 976, 960, 944, 944, 944, 928, 928, 928, 928, 928, 928, 928, 928,
                912, 912, 912, 912, 896, 896, 896, 880, 864, 848, 832, 816, 800, 784, 768, 752, 752, 752, 768, 784,
                816, 848, 960, 1040, 1136, 1184, 1120, 1088, 1104, 1248,
            ),
        )
    }
}
