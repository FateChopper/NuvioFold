@file:androidx.annotation.OptIn(UnstableApi::class)

package com.nuviomax.tv

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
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

/**
 * Sends surround sound on as Dolby Digital when [layout] says that the output takes it in no other form. All other
 * sound goes to [sink] as it is. [processors] change the sound first, because nothing can once it is packed.
 */
internal class DolbySink(
    private val sink: AudioSink,
    private val layout: () -> SpeakerLayout?,
    private val processors: List<AudioProcessor>,
) : ForwardingAudioSink(sink) {
    private var config: AudioSink.AudioSinkConfig? = null
    private var speed = 1f
    private var encoder: Ac3Encoder? = null
    private var active = emptyList<AudioProcessor>()
    /** Where each channel that comes out of [active] goes in a Dolby frame, and how loud. */
    private var places = emptyList<List<Pair<Int, Float>>>()
    private var isFloat = false
    private var waiting = Array(Ac3Encoder.CHANNELS) { FloatArray(0) }
    private var waits = 0
    /** When the first sample of [waiting] is heard. */
    private var at = 0L
    private var frame: ByteBuffer? = null
    private var frameAt = 0L
    /** The buffer that came last is in [waiting], but the sink has no room for all of it yet. */
    private var isInsideBuffer = false

    override fun configure(config: AudioSink.AudioSinkConfig) {
        this.config = config
        clear()
        val format = config.format
        if (!fits(format)) {
            encoder = null
            return super.configure(config)
        }
        super.configure(AudioSink.AudioSinkConfig.Builder(FORMAT.buildUpon().setSampleRate(format.sampleRate).build()).build())
        encoder = Ac3Encoder(format.sampleRate)
        isFloat = format.pcmEncoding == C.ENCODING_PCM_FLOAT
        var sound = AudioProcessor.AudioFormat(format.sampleRate, format.channelCount, format.pcmEncoding)
        active = processors.filter { processor ->
            val next = processor.configure(sound)
            processor.isActive.also { if (it) sound = next }
        }
        active.forEach { it.flush(AudioProcessor.StreamMetadata.DEFAULT) }
        places = Downmix.speakersOf(sound.channelCount)!!.map { speaker ->
            when (speaker) {
                BackCenter -> listOf(3 to HALF, 4 to HALF)
                else -> listOf(ORDER.indexOf(speaker) to 1f)
            }
        }
    }

    private fun fits(format: Format) = layout() == SpeakerLayout.Dolby51 && speed == 1f &&
        format.sampleMimeType == MimeTypes.AUDIO_RAW && format.sampleRate == FORMAT.sampleRate &&
        (format.pcmEncoding == C.ENCODING_PCM_16BIT || format.pcmEncoding == C.ENCODING_PCM_FLOAT) &&
        Downmix.speakersOf(format.channelCount) != null

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        val before = config
        // Packed sound has only one speed.
        if (!isInsideBuffer && before != null && fits(before.format) != (encoder != null)) {
            configure(before.with(before.format.buildUpon().setEncoderDelay(0).build()))
        }
        val encoder = encoder ?: return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount).also { isInsideBuffer = !it }
        if (!isInsideBuffer) take(buffer, presentationTimeUs, encoder)
        isInsideBuffer = !send(encoder)
        return !isInsideBuffer
    }

    private fun take(buffer: ByteBuffer, time: Long, encoder: Ac3Encoder) {
        val rate = config!!.format.sampleRate
        at = time - (waits + Ac3Encoder.DELAY) * C.MICROS_PER_SECOND / rate
        var sound = arrange(buffer)
        for (processor in active) {
            processor.queueInput(sound)
            sound = processor.output
        }
        sound.order(ByteOrder.nativeOrder())
        val samples = sound.remaining() / places.size / (if (isFloat) 4 else 2)
        if (waiting[0].size < waits + samples) waiting = Array(waiting.size) { waiting[it].copyOf(waits + samples + encoder.frameSize) }
        for (sample in waits until waits + samples) {
            for (channel in waiting) channel[sample] = 0f
            for (place in places) {
                val value = if (isFloat) sound.float else sound.short / 32768f
                for ((channel, level) in place) waiting[channel][sample] += value * level
            }
        }
        waits += samples
    }

    /** Puts the channels in Android's order where a decoder has its own. */
    private fun arrange(buffer: ByteBuffer): ByteBuffer {
        val order = config!!.outputChannelMapping
        buffer.order(ByteOrder.nativeOrder())
        if (order == null || order.isEmpty) return buffer
        val width = if (isFloat) 4 else 2
        val channels = config!!.format.channelCount
        val sound = ByteBuffer.allocateDirect(buffer.remaining()).order(ByteOrder.nativeOrder())
        for (start in buffer.position() until buffer.limit() - channels * width + 1 step channels * width) {
            for (channel in 0 until channels) {
                val from = start + order.get(channel) * width
                if (isFloat) sound.putFloat(buffer.getFloat(from)) else sound.putShort(buffer.getShort(from))
            }
        }
        buffer.position(buffer.limit())
        sound.flip()
        return sound
    }

    /** False while the sink has no room for all whole frames. */
    private fun send(encoder: Ac3Encoder): Boolean {
        while (true) {
            val next = frame ?: if (waits >= Ac3Encoder.FRAME) pack(encoder) else return true
            if (!super.handleBuffer(next, frameAt, 1)) return false
            frame = null
        }
    }

    private fun pack(encoder: Ac3Encoder): ByteBuffer {
        val bytes = encoder.encode(waiting)
        waits -= Ac3Encoder.FRAME
        for (channel in waiting) channel.copyInto(channel, 0, Ac3Encoder.FRAME, Ac3Encoder.FRAME + waits)
        frameAt = at
        at += Ac3Encoder.FRAME * C.MICROS_PER_SECOND / config!!.format.sampleRate
        // ExoPlayer's sink takes no other order.
        return ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.LITTLE_ENDIAN).put(bytes).also {
            it.flip()
            frame = it
        }
    }

    override fun playToEndOfStream() {
        val encoder = encoder
        if (encoder != null && waits > 0) {
            // Silence fills the last frame.
            waiting = Array(waiting.size) { channel -> waiting[channel].copyOf(waits).copyOf(maxOf(waits, Ac3Encoder.FRAME)) }
            waits = waiting[0].size
            send(encoder)
        }
        super.playToEndOfStream()
    }

    override fun hasPendingData() = super.hasPendingData() || frame != null

    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) {
        speed = playbackParameters.speed
        super.setPlaybackParameters(playbackParameters)
    }

    override fun flush() {
        clear()
        super.flush()
    }

    override fun reset() {
        clear()
        processors.forEach(AudioProcessor::reset)
        super.reset()
    }

    private fun clear() {
        waits = 0
        frame = null
        isInsideBuffer = false
        encoder?.forget()
        active.forEach { it.flush(AudioProcessor.StreamMetadata.DEFAULT) }
    }

    companion object {
        private const val HALF = 0.70710677f
        private val ORDER = listOf(Left, Center, Right, BackLeft, BackRight, Subwoofer)

        /** What the output has to take. */
        val FORMAT: Format = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AC3).setChannelCount(Ac3Encoder.CHANNELS).setSampleRate(48_000).build()
    }
}
