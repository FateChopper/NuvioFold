package com.nuviomax.tv

import android.content.Context
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.text.TextOutput

/** Lets the sound and the subtitles run later or earlier than the picture, and evens out the volume. Media3 can't by itself. */
@OptIn(UnstableApi::class)
class Delays(context: Context) : DefaultRenderersFactory(context) {
    /** In microseconds. Above zero is later. */
    @Volatile var sound = 0L
    @Volatile var words = 0L
    /** Volume normalization, which has to sit in the sound that is built here. */
    @Volatile var evenVolume = false

    override fun buildAudioSink(context: Context, floatOutput: Boolean, outputParameters: Boolean): AudioSink {
        val sink = DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(floatOutput)
            .setEnableAudioOutputPlaybackParameters(outputParameters)
            .setAudioProcessors(arrayOf(VolumeNormalizationProcessor(LoudnessLeveler.Pace.VIDEO) { evenVolume }))
            .build()
        // The picture follows the clock of the sound.
        return object : ForwardingAudioSink(sink) {
            override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
                val at = super.getCurrentPositionUs(sourceEnded)
                return if (at == AudioSink.CURRENT_POSITION_NOT_SET) at else at + sound
            }
        }
    }

    override fun buildTextRenderers(context: Context, output: TextOutput, looper: Looper, mode: Int, out: ArrayList<Renderer>) {
        val first = out.size
        super.buildTextRenderers(context, output, looper, mode, out)
        for (index in first until out.size) {
            out[index] = object : ForwardingRenderer(out[index]) {
                override fun render(positionUs: Long, elapsedRealtimeUs: Long) = super.render(positionUs - words, elapsedRealtimeUs)
            }
        }
    }
}
