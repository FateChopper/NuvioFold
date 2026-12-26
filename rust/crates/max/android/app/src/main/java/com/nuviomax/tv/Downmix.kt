@file:androidx.annotation.OptIn(UnstableApi::class)

package com.nuviomax.tv

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.nuviomax.tv.Speaker.BackCenter
import com.nuviomax.tv.Speaker.BackLeft
import com.nuviomax.tv.Speaker.BackRight
import com.nuviomax.tv.Speaker.Center
import com.nuviomax.tv.Speaker.Left
import com.nuviomax.tv.Speaker.Right
import com.nuviomax.tv.Speaker.SideLeft
import com.nuviomax.tv.Speaker.SideRight
import com.nuviomax.tv.Speaker.Subwoofer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow

internal enum class Speaker { Left, Right, Center, Subwoofer, BackLeft, BackRight, BackCenter, SideLeft, SideRight }

/** What sound can be mixed down to, in the order Android takes the channels. */
internal enum class SpeakerLayout(val speakers: List<Speaker>) {
    Stereo(listOf(Left, Right)),
    Surround51(listOf(Left, Right, Center, Subwoofer, BackLeft, BackRight)),
    /** The same, packed as Dolby Digital by [DolbySink]. */
    Dolby51(Surround51.speakers),
    ;

    /** What the output takes when the sound isn't packed. */
    val unpacked get() = if (this == Dolby51) Stereo else this

    companion object {
        /** The best fit for an output that takes [channels] at most, or null when it takes everything. */
        fun forOutput(channels: Int): SpeakerLayout? = when {
            channels >= 8 -> null
            channels >= 6 -> Surround51
            else -> Stereo
        }
    }
}

/**
 * How much of each channel goes to each speaker, by the levels of ITU-R BS.775: the center and the surrounds at -3 dB
 * to each side. The subwoofer channel, which most downmixes leave out, comes along at -6 dB, so no music is lost.
 */
internal object Downmix {
    private const val MINUS_3_DB = 0.70710677f
    private const val MINUS_6_DB = 0.5f

    /** The speakers of decoded film sound with this many channels, or null when it isn't known. */
    fun speakersOf(channels: Int): List<Speaker>? = when (channels) {
        3 -> listOf(Left, Right, Center)
        // Dolby and DTS sound with four channels has a center and one surround channel.
        4 -> listOf(Left, Right, Center, BackCenter)
        5 -> listOf(Left, Right, Center, BackLeft, BackRight)
        6 -> SpeakerLayout.Surround51.speakers
        // As FFmpeg decodes 6.1.
        7 -> listOf(Left, Right, Center, Subwoofer, BackCenter, SideLeft, SideRight)
        8 -> SpeakerLayout.Surround51.speakers + listOf(SideLeft, SideRight)
        else -> null
    }

    /** One row for each speaker of [to] with the level of each channel, or null when there is nothing to mix down. */
    fun matrix(channels: Int, to: SpeakerLayout, centerGain: Float = 1f): Array<FloatArray>? {
        val from = speakersOf(channels)?.takeIf { channels > to.speakers.size } ?: return null
        val rows = Array(to.speakers.size) { FloatArray(channels) }
        fun put(channel: Int, speaker: Speaker, level: Float) {
            val at = to.speakers.indexOf(speaker)
            when {
                at >= 0 -> rows[at][channel] += level
                speaker == Center -> for (side in listOf(Left, Right)) put(channel, side, level * MINUS_3_DB * centerGain)
                speaker == Subwoofer -> for (side in listOf(Left, Right)) put(channel, side, level * MINUS_6_DB)
                speaker == BackCenter -> for (side in listOf(BackLeft, BackRight)) put(channel, side, level * MINUS_3_DB)
                // The surrounds of 7.1 share the two of 5.1.
                speaker == SideLeft -> put(channel, BackLeft, level)
                speaker == SideRight -> put(channel, BackRight, level)
                else -> put(channel, if (speaker == BackLeft) Left else Right, level * MINUS_3_DB)
            }
        }
        from.forEachIndexed { channel, speaker -> put(channel, speaker, 1f) }
        return rows
    }
}

/**
 * Mixes surround sound down to [layout] when it has fewer speakers. Every channel is kept at its usual level, and
 * [PeakLimiter] holds back the moments where the sum would distort. With [isQuieter] all of it is turned down instead,
 * so far that it never can. Encoded passthrough audio is left alone.
 */
internal class DownmixProcessor(
    private val layout: () -> SpeakerLayout?,
    private val isQuieter: Boolean = false,
    private val centerDb: () -> Int = { 0 },
) : BaseAudioProcessor() {

    private val limiter = PeakLimiter()
    private var pending: SpeakerLayout? = null
    private var target: SpeakerLayout? = null
    private var matrix: Array<FloatArray> = emptyArray()
    private var matrixCenterDb = 0
    private var input = FloatArray(0)
    private var output = FloatArray(0)

    /** Whether the center channel is being mixed into the sides right now. */
    @Volatile
    var mixesCenter = false
        private set

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val known = inputAudioFormat.encoding == C.ENCODING_PCM_16BIT || inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        pending = layout()?.takeIf { known && Downmix.matrix(inputAudioFormat.channelCount, it) != null }
        val speakers = pending?.speakers ?: return AudioProcessor.AudioFormat.NOT_SET
        return AudioProcessor.AudioFormat(inputAudioFormat.sampleRate, speakers.size, inputAudioFormat.encoding)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val target = target ?: return
        if (centerDb() != matrixCenterDb) mixTo(target)
        val isFloat = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        val frames = inputBuffer.remaining() / inputAudioFormat.bytesPerFrame
        val mixed = replaceOutputBuffer(frames * outputAudioFormat.bytesPerFrame).order(ByteOrder.nativeOrder())
        inputBuffer.order(ByteOrder.nativeOrder())
        repeat(frames) {
            for (channel in input.indices) {
                val sample = if (isFloat) inputBuffer.float else inputBuffer.short / PCM16_SCALE
                input[channel] = if (sample.isFinite()) sample else 0f
            }
            var peak = 0f
            for (speaker in output.indices) {
                val levels = matrix[speaker]
                var sum = 0f
                for (channel in input.indices) sum += levels[channel] * input[channel]
                output[speaker] = sum
                peak = max(peak, abs(sum))
            }
            val gain = limiter.gainFor(peak)
            for (sample in output) {
                val limited = (sample * gain).coerceIn(-1f, 1f)
                if (isFloat) {
                    mixed.putFloat(limited)
                } else {
                    mixed.putShort((limited * PCM16_SCALE).toInt().coerceAtMost(Short.MAX_VALUE.toInt()).toShort())
                }
            }
        }
        // A cut-off frame, if any.
        inputBuffer.position(inputBuffer.limit())
        mixed.flip()
    }

    private fun mixTo(layout: SpeakerLayout) {
        matrixCenterDb = centerDb()
        matrix = Downmix.matrix(inputAudioFormat.channelCount, layout, 10f.pow(matrixCenterDb / 20f)) ?: emptyArray()
        if (!isQuieter) return
        val loudest = matrix.maxOf { it.sum() }
        for (levels in matrix) for (channel in levels.indices) levels[channel] /= loudest
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        limiter.configure(inputAudioFormat.sampleRate)
        limiter.reset()
        // What was asked for in [onConfigure] counts from here on.
        target = pending
        val layout = target
        mixesCenter = layout != null && Center !in layout.speakers
        if (layout == null) return
        input = FloatArray(inputAudioFormat.channelCount)
        output = FloatArray(layout.speakers.size)
        mixTo(layout)
    }

    override fun onReset() {
        pending = null
        target = null
        mixesCenter = false
    }

    private companion object {
        const val PCM16_SCALE = 32768f
    }
}
