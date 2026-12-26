package com.nuviomax.tv

import android.content.Context
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.text.TextOutput
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/** Lets the sound and the subtitles run later or earlier than the picture, and evens out the volume. Media3 can't by itself. */
@OptIn(UnstableApi::class)
class Delays(context: Context) : DefaultRenderersFactory(context) {
    /** In microseconds. Above zero is later. */
    @Volatile var sound = 0L
    @Volatile var words = 0L
    /** Volume normalization, which has to sit in the sound that is built here. */
    @Volatile var evenVolume = false
    /** Quiet voices are lifted by the TV, in `Choices.listen`. */
    @Volatile var nightMode = false
    /** Reads the subtitles ahead of the picture, for translation. */
    @Volatile var ahead = false
    /** Whether [hears] gets the sound: from this millisecond on, its samples, their rate and channels, and whether they are floating. */
    @Volatile var listens = false
    @Volatile var hears: (Long, ByteArray, Int, Int, Boolean) -> Unit = { _, _, _, _, _ -> }

    override fun buildAudioSink(context: Context, floatOutput: Boolean, outputParameters: Boolean): AudioSink {
        val outputLayout = OutputLayout()
        val plain = DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(floatOutput)
            .setEnableAudioOutputPlaybackParameters(outputParameters)
            // Mixed down first, so that the volume is that of what is heard.
            .setAudioProcessors(
                arrayOf(
                    DownmixProcessor({ outputLayout.layout?.unpacked }),
                    VolumeNormalizationProcessor(LoudnessLeveler.Pace.VIDEO) { evenVolume },
                ),
            )
            .build()
        val sink = DolbySink(
            plain,
            outputLayout::layout,
            listOf(
                DownmixProcessor({ SpeakerLayout.Surround51 }),
                VolumeNormalizationProcessor(LoudnessLeveler.Pace.VIDEO) { evenVolume },
            ),
        )
        // The TV's own sound effects can't reach into packed sound.
        val look = { context.outputLayout { !nightMode && plain.supportsFormat(DolbySink.FORMAT) } }
        // The picture follows the clock of the sound.
        return object : ForwardingAudioSink(SpeakerSink(sink, outputLayout, look = look)) {
            override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
                val at = super.getCurrentPositionUs(sourceEnded)
                return if (at == AudioSink.CURRENT_POSITION_NOT_SET) at else at + sound
            }

            private var format: Format? = null
            private val heard = ByteArrayOutputStream()
            private var from = 0L
            private var last = C.TIME_UNSET

            override fun configure(config: AudioSink.AudioSinkConfig) {
                heard.reset()
                // Sound that the TV itself unpacks can't be heard here.
                format = config.format.takeIf { it.pcmEncoding == C.ENCODING_PCM_16BIT || it.pcmEncoding == C.ENCODING_PCM_FLOAT }
                super.configure(config)
            }

            override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
                // The same buffer comes again until the sink has room for it.
                if (listens && presentationTimeUs != last) copy(buffer.duplicate(), presentationTimeUs)
                last = presentationTimeUs
                return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
            }

            override fun flush() {
                heard.reset()
                last = C.TIME_UNSET
                super.flush()
            }

            private fun copy(buffer: ByteBuffer, at: Long) {
                val format = format ?: return
                if (heard.size() == 0) from = at - MediaTime.START
                val bytes = ByteArray(buffer.remaining()).also(buffer::get)
                heard.write(bytes, 0, bytes.size)
                val floating = format.pcmEncoding == C.ENCODING_PCM_FLOAT
                if (heard.size() < format.sampleRate * format.channelCount * (if (floating) 4 else 2)) return
                hears(from / 1000, heard.toByteArray(), format.sampleRate, format.channelCount, floating)
                heard.reset()
            }
        }
    }

    override fun buildTextRenderers(context: Context, output: TextOutput, looper: Looper, mode: Int, out: ArrayList<Renderer>) {
        val first = out.size
        super.buildTextRenderers(context, output, looper, mode, out)
        for (index in first until out.size) {
            out[index] = object : ForwardingRenderer(out[index]) {
                private var lead = 0L

                override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
                    // Little by little, so that no line in between is passed over.
                    lead = if (ahead) minOf(lead + LEAD_STEP, LEAD) else 0
                    super.render(if (ahead) positionUs + lead else positionUs - words, elapsedRealtimeUs)
                }

                override fun resetPosition(positionUs: Long, sampleStreamIsResetToKeyFrame: Boolean) {
                    lead = 0
                    super.resetPosition(positionUs, sampleStreamIsResetToKeyFrame)
                }
            }
        }
    }

    private object MediaTime {
        /** Where ExoPlayer's own time starts for the first video. There is only one here. */
        const val START = 1_000_000_000_000L
    }

    private companion object {
        const val LEAD = 12_000_000L
        const val LEAD_STEP = 50_000L
    }
}
