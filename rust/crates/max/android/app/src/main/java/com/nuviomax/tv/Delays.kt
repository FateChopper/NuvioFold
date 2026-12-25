package com.nuviomax.tv

import android.content.Context
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.text.TextOutput

/** Lets the sound and the subtitles run later or earlier than the picture, which Media3 can't by itself. */
@OptIn(UnstableApi::class)
class Delays(context: Context) : DefaultRenderersFactory(context) {
    /** In microseconds. Above zero is later. */
    @Volatile var sound = 0L
    @Volatile var words = 0L

    override fun buildAudioSink(context: Context, floatOutput: Boolean, outputParameters: Boolean): AudioSink? {
        val sink = super.buildAudioSink(context, floatOutput, outputParameters) ?: return null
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
