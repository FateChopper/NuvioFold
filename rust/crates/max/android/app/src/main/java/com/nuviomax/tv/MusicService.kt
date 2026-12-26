package com.nuviomax.tv

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Metadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.metadata.icy.IcyInfo
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import org.json.JSONObject

/**
 * Plays one song at a time, also while another app is open. The queue is in Rust (`src/music/queue.rs`), so "next" and
 * "previous" go there. `src/music/speaker/android.rs` is the other side.
 */
@OptIn(UnstableApi::class)
class MusicService : MediaSessionService() {
    private lateinit var player: ExoPlayer
    private lateinit var session: MediaSession
    private val clock = Handler(Looper.getMainLooper())
    @Volatile private var evenVolume = false
    /** Which song this is, so that Rust can tell late news from the last one. */
    private var turn = 0
    private var onAir = ""
    private var error = ""
    /** An order from Rust is being followed, so it needs no word about it. */
    private var ordered = false

    override fun onCreate() {
        super.onCreate()
        val http = RedirectMemoryDataSource.Factory(DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true))
        player = ExoPlayer.Builder(this, Sound(this))
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(this, http)))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        player.addListener(News())
        val app = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        session = MediaSession.Builder(this, Buttons(player)).setSessionActivity(app).build()
        addSession(session)
        running = this
        waiting.forEach(::follow)
        waiting.clear()
        tick()
    }

    /** Without the app there is no queue, so Android need not start this again by itself. */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        return START_NOT_STICKY
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onDestroy() {
        running = null
        clock.removeCallbacksAndMessages(null)
        session.release()
        player.release()
        super.onDestroy()
    }

    private fun follow(order: JSONObject) {
        ordered = true
        when (order.getString("do")) {
            "play" -> play(order)
            "pause" -> player.playWhenReady = !order.getBoolean("paused")
            "seek" -> player.seekTo(order.getLong("to"))
            "speed" -> player.setPlaybackSpeed(order.getDouble("speed").toFloat())
            "even" -> evenVolume = order.getBoolean("on")
            // The session stays, and with it the notification's place, because the next song usually follows at once.
            "stop" -> player.stop()
            "end" -> {
                player.clearMediaItems()
                stopSelf()
            }
        }
        ordered = false
    }

    private fun play(order: JSONObject) {
        turn = order.getInt("turn")
        onAir = ""
        error = ""
        val about = MediaMetadata.Builder()
            .setTitle(order.getString("title"))
            .setArtist(order.getString("artist"))
            .setMediaType(if (order.getBoolean("live")) MediaMetadata.MEDIA_TYPE_RADIO_STATION else MediaMetadata.MEDIA_TYPE_MUSIC)
        order.getString("art").takeIf { it.startsWith("http") }?.let { about.setArtworkUri(Uri.parse(it)) }
        val item = MediaItem.Builder().setUri(order.getString("url")).setMediaMetadata(about.build()).build()
        player.setMediaItem(item, order.getLong("start").takeIf { it > 0 } ?: C.TIME_UNSET)
        player.setPlaybackSpeed(order.getDouble("speed").toFloat())
        player.playWhenReady = true
        player.prepare()
    }

    /** Tells Rust how far the song is, a few times a second. */
    private fun tick() {
        tell()
        clock.postDelayed(::tick, 250)
    }

    private fun tell() {
        if (turn == 0) return
        var flags = 0
        if (player.playbackState == Player.STATE_BUFFERING) flags = flags or WAITING
        if (player.playbackState == Player.STATE_ENDED) flags = flags or ENDED
        val duration = player.duration.takeIf { it != C.TIME_UNSET && !player.isCurrentMediaItemLive } ?: 0
        report(turn, player.currentPosition, duration, flags, error, onAir)
    }

    private inner class News : Player.Listener {
        override fun onPlaybackStateChanged(state: Int) = tell()

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!ordered) command(if (playWhenReady) PLAY else PAUSE)
        }

        override fun onPlayerError(problem: PlaybackException) {
            error = when (problem.errorCode) {
                in 2000..2999 -> "This one can't be loaded now"
                in 5000..5999 -> "This TV has no sound output that works"
                else -> "This TV can't play this kind of sound"
            }
            tell()
        }

        override fun onTracksChanged(tracks: Tracks) {
            tracks.lyrics()?.let { lyrics(turn, it) }
        }

        override fun onMetadata(metadata: Metadata) {
            for (index in 0 until metadata.length()) (metadata[index] as? IcyInfo)?.title?.let { onAir = it.trim() }
        }
    }

    /** What the TV's own controls and other remotes see. */
    private class Buttons(player: Player) : ForwardingSimpleBasePlayer(player) {
        override fun getState(): State {
            val state = super.getState()
            val commands = state.availableCommands.buildUpon()
                .addAll(
                    Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                    Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                )
                .build()
            return state.buildUpon().setAvailableCommands(commands).build()
        }

        override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
            when (seekCommand) {
                Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> command(NEXT)
                Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> command(PREVIOUS)
                else -> return super.handleSeek(mediaItemIndex, positionMs, seekCommand)
            }
            return Futures.immediateVoidFuture()
        }

        override fun handleStop(): ListenableFuture<*> {
            command(STOP)
            return Futures.immediateVoidFuture()
        }
    }

    private inner class Sound(context: Context) : DefaultRenderersFactory(context) {
        init {
            setExtensionRendererMode(EXTENSION_RENDERER_MODE_ON)
        }

        override fun buildAudioSink(context: Context, floatOutput: Boolean, outputParameters: Boolean): AudioSink {
            val outputLayout = OutputLayout()
            val even = VolumeNormalizationProcessor(LoudnessLeveler.Pace.MUSIC) { evenVolume }
            val sink = DefaultAudioSink.Builder(context)
                .setEnableFloatOutput(floatOutput)
                .setEnableAudioOutputPlaybackParameters(outputParameters)
                .setAudioProcessors(arrayOf(DownmixProcessor(outputLayout::layout), even))
                .build()
            return SpeakerSink(sink, outputLayout, look = { context.outputLayout { false } })
        }
    }

    companion object {
        init {
            System.loadLibrary("nuvio_max")
        }

        // As in `speaker/android.rs`.
        private const val WAITING = 1
        private const val ENDED = 2
        private const val NEXT = 0
        private const val PREVIOUS = 1
        private const val PLAY = 2
        private const val PAUSE = 3
        private const val STOP = 4

        /** Only used on the main thread, as is [waiting]. */
        private var running: MusicService? = null
        private val waiting = mutableListOf<JSONObject>()
        private val main = Handler(Looper.getMainLooper())

        /** Takes an order from Rust, on any thread, and starts the service for the first song. */
        fun order(context: Context, text: String) {
            val order = JSONObject(text)
            main.post {
                running?.let { return@post it.follow(order) }
                val what = order.getString("do")
                if (what == "end") return@post waiting.clear()
                waiting += order
                if (what == "play") context.startService(Intent(context, MusicService::class.java))
            }
        }

        // Written in Rust.
        @JvmStatic private external fun report(turn: Int, position: Long, duration: Long, flags: Int, error: String, onAir: String)
        @JvmStatic private external fun lyrics(turn: Int, text: String)
        @JvmStatic private external fun command(what: Int)
    }
}
