package com.nuviomax.tv

import android.content.SharedPreferences
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer

/**
 * Finds another way to play what the TV's own decoders fail on, and remembers for which sound the app's decoders
 * were the way, so the next such video starts with them.
 */
@OptIn(UnstableApi::class)
class Repairs(private val known: SharedPreferences) {
    /** The app's sound decoders go before the TV's. */
    var ownSound = false
        private set
    private var sound = ""
    private var seconds = 0
    private var started = false
    private val tried = mutableSetOf<String>()

    /** Another video. */
    fun reset() {
        ownSound = false
        started = false
        sound = ""
        seconds = 0
        tried.clear()
    }

    /** Whether the player has to be built again, because this sound is known to need the app's decoders. */
    fun onTracks(tracks: Tracks): Boolean {
        if (tracks.isEmpty) return false
        sound = kind(tracks)
        if (started) return false
        started = true
        val uses = known.getInt(sound, 0)
        if (uses == 0 || ownSound) return false
        // It runs out, because an update of the TV may have mended its decoders.
        known.edit().putInt(sound, uses - 1).apply()
        ownSound = true
        tried += OWN_SOUND
        return true
    }

    /** What to do about [error] in [player]: true when building the player again may help. Each way is tried once. */
    fun repair(player: ExoPlayer, error: PlaybackException): Boolean {
        val bySound = when (error.errorCode) {
            in SOUND_OUTPUT -> true
            in DECODING -> MimeTypes.isAudio((error as? ExoPlaybackException)?.rendererFormat?.sampleMimeType)
            else -> return false
        }
        seconds = 0
        // Another app may have taken the decoder for a moment.
        if (!bySound) return tried.add(AGAIN)
        if (tried.add(OWN_SOUND)) {
            ownSound = true
            return true
        }
        return tried.add(OTHER_SOUND) && chooseOtherSound(player)
    }

    /** Called for every second that plays. */
    fun onSecond() {
        seconds++
        if (seconds == PROOF && ownSound && OTHER_SOUND !in tried && known.getInt(sound, 0) == 0) {
            known.edit().putInt(sound, USES).apply()
        }
    }

    private fun chooseOtherSound(player: ExoPlayer): Boolean {
        val groups = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
        val language = groups.firstOrNull { it.isSelected }?.getTrackFormat(0)?.language
        val other = groups.filter { !it.isSelected && it.isSupported }
            .maxByOrNull { it.getTrackFormat(0).language == language } ?: return false
        val track = (0 until other.length).first(other::isTrackSupported)
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(other.mediaTrackGroup, track)).build()
        return true
    }

    private fun kind(tracks: Tracks): String {
        val groups = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
        val format = (groups.firstOrNull { it.isSelected } ?: groups.firstOrNull())?.getTrackFormat(0)
        return "${format?.sampleMimeType} ${format?.channelCount}"
    }

    companion object {
        private const val AGAIN = "again"
        private const val OWN_SOUND = "own sound"
        private const val OTHER_SOUND = "other sound"

        /** This long without an error proves a way. */
        private const val PROOF = 20
        private const val USES = 10
        val DECODING =
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED..PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED
        private val SOUND_OUTPUT =
            PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED..PlaybackException.ERROR_CODE_AUDIO_TRACK_OFFLOAD_INIT_FAILED

        /** H.264 in 10 bits or with fuller colours, and H.265 with those. */
        private val RARE = Regex("avc[13]\\.(6E|7A|F4).*|h[ev][vc]1\\.4\\..*", RegexOption.IGNORE_CASE)

        /** Every picture is of a kind that decoders say no to, and then show broken without an error. */
        fun wouldBreak(tracks: Tracks): Boolean {
            val pictures = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
            return pictures.isNotEmpty() && pictures.all { group ->
                (0 until group.length).all { !group.isTrackSupported(it) && group.getTrackFormat(it).codecs?.matches(RARE) == true }
            }
        }

        /** There are such tracks, and no decoder for any of them. The player says nothing about it. */
        fun lacks(tracks: Tracks, type: Int) =
            tracks.containsType(type) && !tracks.isTypeSupported(type, /* allowExceedsCapabilities = */ true)
    }
}
