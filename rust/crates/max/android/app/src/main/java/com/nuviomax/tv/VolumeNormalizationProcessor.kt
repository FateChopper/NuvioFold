@file:androidx.annotation.OptIn(UnstableApi::class)

package com.nuviomax.tv

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow

/**
 * Volume normalization: brings films and channels to about the same loudness while they play, with
 * [LoudnessLeveler] for the gain and [PeakLimiter] against clipping.
 *
 * It stays active for PCM while [isOn] is false, where it only copies, so the switch
 * works on what is playing. Encoded passthrough audio is left alone. It adds no delay.
 */
internal class VolumeNormalizationProcessor(
    private val pace: LoudnessLeveler.Pace,
    private val isOn: () -> Boolean,
) : BaseAudioProcessor() {

    private var leveler: LoudnessLeveler? = null
    private val limiter = PeakLimiter()
    private var frame = FloatArray(0)
    private var gain = 1f
    private var gainDb = 0f
    private var flushedRate = 0

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat =
        when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT -> inputAudioFormat
            else -> AudioProcessor.AudioFormat.NOT_SET
        }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val outputBuffer = replaceOutputBuffer(inputBuffer.remaining())
        if (isOn() && inputAudioFormat.channelCount > 0 && inputAudioFormat.sampleRate > 0) {
            level(inputBuffer, outputBuffer, leveler ?: newLeveler().also { leveler = it })
        } else {
            leveler = null
        }
        // Everything while it is off, and otherwise a cut-off frame, if any.
        outputBuffer.put(inputBuffer)
        outputBuffer.flip()
    }

    private fun newLeveler(): LoudnessLeveler {
        frame = FloatArray(inputAudioFormat.channelCount)
        gain = 1f
        gainDb = 0f
        limiter.configure(inputAudioFormat.sampleRate)
        limiter.reset()
        return LoudnessLeveler(pace, inputAudioFormat.sampleRate, inputAudioFormat.channelCount)
    }

    private fun level(input: ByteBuffer, output: ByteBuffer, leveler: LoudnessLeveler) {
        input.order(ByteOrder.nativeOrder())
        output.order(ByteOrder.nativeOrder())
        val isFloat = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        val frameBytes = frame.size * if (isFloat) 4 else 2
        while (input.remaining() >= frameBytes) {
            var peak = 0f
            for (channel in frame.indices) {
                val sample = if (isFloat) input.float else input.short / PCM16_SCALE
                frame[channel] = if (sample.isFinite()) sample else 0f
                peak = max(peak, abs(frame[channel]))
            }
            val wantedDb = leveler.gainFor(frame)
            if (wantedDb != gainDb) {
                gainDb = wantedDb
                gain = 10f.pow(wantedDb / 20f)
            }
            val limited = gain * limiter.gainFor(peak * gain)
            for (sample in frame) {
                val leveled = (sample * limited).coerceIn(-1f, 1f)
                if (isFloat) {
                    output.putFloat(leveled)
                } else {
                    output.putShort((leveled * PCM16_SCALE).toInt().coerceAtMost(Short.MAX_VALUE.toInt()).toShort())
                }
            }
        }
    }

    /** A jump within the video. What was heard so far still tells how loud it is. */
    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        limiter.reset()
        // The format may be another one from here on.
        if (frame.size != inputAudioFormat.channelCount || inputAudioFormat.sampleRate != flushedRate) leveler = null
        flushedRate = inputAudioFormat.sampleRate
    }

    override fun onReset() {
        leveler = null
    }

    private companion object {
        const val PCM16_SCALE = 32768f
    }
}
