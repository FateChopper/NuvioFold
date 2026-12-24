package com.nuviomax.tv

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import org.json.JSONObject

/** Plays one video with the TV's own decoders and tells the Rust app how far it got. */
@OptIn(UnstableApi::class)
class PlayerActivity : Activity() {
    private lateinit var view: PlayerView
    private var player: ExoPlayer? = null
    private var request = JSONObject()
    private var position = 0L
    private val clock = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            report(PLAYING)
            clock.postDelayed(this, 1000)
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setContentView(R.layout.player)
        view = findViewById(R.id.video)
        val heading = findViewById<View>(R.id.heading)
        view.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { heading.visibility = it })
        view.controllerShowTimeoutMs = 4000
        read(intent)
        state?.let { position = it.getLong(POSITION, position) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        close()
        read(intent)
        open()
    }

    override fun onStart() {
        super.onStart()
        open()
    }

    override fun onStop() {
        super.onStop()
        report(PLAYING)
        close()
    }

    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        state.putLong(POSITION, player?.currentPosition ?: position)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) {
                if (view.isControllerFullyVisible && player?.isPlaying == true) view.hideController() else leave(CLOSED)
            }
            return true
        }
        return view.dispatchKeyEvent(event) || super.dispatchKeyEvent(event)
    }

    private fun read(intent: Intent) {
        request = JSONObject(intent.getStringExtra(REQUEST) ?: "{}")
        position = (request.optDouble("start") * 1000).toLong()
        findViewById<TextView>(R.id.title).text = request.optString("title")
        findViewById<TextView>(R.id.subtitle).text = request.optString("subtitle")
        view.subtitleView?.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * request.optInt("subtitleSize", 100) / 100)
    }

    private fun open() {
        if (player != null) return
        val headers = request.optJSONObject("headers") ?: JSONObject()
        val http = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            // A torrent can need a while before its first bytes arrive.
            .setReadTimeoutMs(60_000)
            .setDefaultRequestProperties(headers.keys().asSequence().associateWith { headers.getString(it) })
        headers.keys().asSequence().firstOrNull { it.equals("User-Agent", ignoreCase = true) }?.let { http.setUserAgent(headers.getString(it)) }
        val exo = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(this, http)))
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build()
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon().apply {
            languages("audioLanguage")?.let { setPreferredAudioLanguages(*it) }
            val wanted = languages("subtitleLanguage")
            wanted?.let { setPreferredTextLanguages(*it) }
            if (wanted == null) setIgnoredTextSelectionFlags(C.SELECTION_FLAG_DEFAULT)
        }.build()
        exo.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) leave(ENDED)
            }

            override fun onPlayerError(error: PlaybackException) = leave(FAILED, error.errorCodeName)
        })
        exo.setMediaItem(item(), position)
        exo.playWhenReady = true
        exo.prepare()
        player = exo
        view.player = if (request.optBoolean("hasNext")) WithNext(exo) else exo
        clock.post(tick)
    }

    private fun item(): MediaItem {
        val list = request.optJSONArray("subtitles")
        val subtitles = (0 until (list?.length() ?: 0)).map { index ->
            val subtitle = list!!.getJSONObject(index)
            val url = subtitle.getString("url")
            val type = when (url.substringBefore('?').substringAfterLast('.').lowercase()) {
                "vtt" -> MimeTypes.TEXT_VTT
                "ass", "ssa" -> MimeTypes.TEXT_SSA
                "ttml", "xml" -> MimeTypes.APPLICATION_TTML
                else -> MimeTypes.APPLICATION_SUBRIP
            }
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(url))
                .setMimeType(type)
                .setLanguage(subtitle.optString("language"))
                .setLabel(subtitle.optString("name").ifEmpty { null })
                .build()
        }
        return MediaItem.Builder().setUri(request.getString("url")).setSubtitleConfigurations(subtitles).build()
    }

    private fun languages(name: String): Array<String>? =
        request.optString(name).split(',').filter(String::isNotBlank).toTypedArray().takeIf { it.isNotEmpty() }

    private fun close() {
        clock.removeCallbacks(tick)
        player?.let {
            position = it.currentPosition
            view.player = null
            it.release()
        }
        player = null
    }

    private fun leave(how: Int, error: String = "") {
        if (isFinishing) return
        report(how, error)
        close()
        finish()
    }

    private fun report(how: Int, error: String = "") {
        val player = player ?: return
        val duration = player.duration.takeIf { it != C.TIME_UNSET } ?: 0
        report(how, player.currentPosition, duration, error)
    }

    /** The player's own Next button, which it shows only when something can follow. */
    private inner class WithNext(player: Player) : ForwardingPlayer(player) {
        override fun getAvailableCommands(): Player.Commands =
            super.getAvailableCommands().buildUpon().addAll(COMMAND_SEEK_TO_NEXT, COMMAND_SEEK_TO_NEXT_MEDIA_ITEM).build()

        override fun isCommandAvailable(command: Int): Boolean = availableCommands.contains(command)

        override fun seekToNext() = leave(NEXT)

        override fun seekToNextMediaItem() = leave(NEXT)
    }

    /** Implemented in `media3.rs`. */
    private external fun report(how: Int, position: Long, duration: Long, error: String)

    companion object {
        const val REQUEST = "request"
        private const val POSITION = "position"
        // Keep these in step with `media3.rs`.
        private const val PLAYING = 0
        private const val CLOSED = 1
        private const val ENDED = 2
        private const val NEXT = 3
        private const val FAILED = 4

        init {
            System.loadLibrary("nuvio_max")
        }
    }
}
