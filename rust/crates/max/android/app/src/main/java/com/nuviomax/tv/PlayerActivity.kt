package com.nuviomax.tv

import android.app.Activity
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.view.SurfaceView
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.nuviomax.tv.upscale.UpscaleMode
import com.nuviomax.tv.upscale.UpscaleSpeedTest
import com.nuviomax.tv.upscale.Upscaler
import com.nuviomax.tv.upscale.needsRestFromUpscaling
import org.json.JSONArray
import org.json.JSONObject
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/** Plays one video with the TV's own decoders and tells the Rust app how far it got. */
@OptIn(UnstableApi::class)
class PlayerActivity : Activity(), Stage {
    private lateinit var view: PlayerView
    private lateinit var loading: Loading
    private lateinit var controls: Controls
    private lateinit var choices: Choices
    private lateinit var delays: Delays
    /** Whether to ask if someone still watches when this ends. */
    private var ask = false
    private var untouched = true
    private var skipped = -1L
    private val sound by lazy { getSystemService(AudioManager::class.java).generateAudioSessionId() }
    private var player: ExoPlayer? = null
    private var request = JSONObject()
    /** Where it stopped, while there is no player. */
    private var saved = 0L
    private var playing = true
    /** What the viewer chose, kept when the player is built again. */
    private var tracks: TrackSelectionParameters? = null
    private var upscaler: Upscaler? = null
    private val clock = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            report(PLAYING)
            clock.postDelayed(this, 1000)
            watch()
            if (upscaler?.onTick() == true) rebuild()
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setContentView(R.layout.player)
        view = findViewById(R.id.video)
        controls = findViewById(R.id.controls)
        controls.stage = this
        delays = Delays(this)
        choices = Choices(view, delays) { name, value -> change(name, value.toString()) }
        controls.onShown = choices::style
        loading = Loading(findViewById(android.R.id.content))
        read(intent)
        state?.let { saved = it.getLong(POSITION, saved) }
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
        state.putLong(POSITION, position)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!loading.covers) return controls.key(event) || super.dispatchKeyEvent(event)
        // Nothing to control yet.
        if (event.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_UP) leave(CLOSED)
        return true
    }

    // What the controls show and steer

    override val position get() = player?.currentPosition ?: saved
    override val duration get() = player?.duration?.takeIf { it != C.TIME_UNSET } ?: 0
    override val buffered get() = player?.bufferedPosition ?: 0
    override val running get() = player?.playWhenReady == true
    override val jump get() = choices.number("seek", 10) * 1000L
    override val marks get() = choices.chapters.map { it.start }

    private fun chapter() = choices.chapters.indexOfLast { it.start <= position + 200 }

    /** Where the intro that is playing ends. The last seconds aren't worth a button. */
    private fun intro(): Long? {
        val index = chapter()
        val end = choices.chapters.getOrNull(index + 1)?.start ?: return null
        return end.takeIf { choices.chapters.getOrNull(index)?.kind == "intro" && it - position > 3000 }
    }

    override val offer: String
        get() = when {
            loading.covers -> ""
            intro() != null -> "Skip intro"
            request.optString("next").isEmpty() -> ""
            duration > 300_000 && duration - position < 40_000 -> "Next: " + request.optString("next")
            choices.chapters.getOrNull(chapter())?.kind == "credits" && position > duration * 0.7 -> "Next: " + request.optString("next")
            else -> ""
        }

    override fun accept() = intro()?.let(::seek) ?: next()

    override fun toggle() {
        player?.let { it.playWhenReady = !it.playWhenReady }
    }

    override fun seek(position: Long) {
        player?.seekTo(position)
    }

    override fun next() = leave(NEXT)

    override fun streams() = leave(STREAMS)

    override fun leave() = leave(CLOSED)

    override fun rows(panel: Panel) = choices.rows(panel, controls, this) { leave(EPISODE, "$it") }

    override fun touched() {
        ask = false
        if (untouched) change("touched", "true")
        untouched = false
    }

    /** Once a second. */
    private fun watch() {
        if (choices.chapters.isEmpty()) {
            choices.chapters = JSONArray(chapters().ifEmpty { "[]" }).objects()
                .map { Choices.Chapter(it.optString("title"), (it.optDouble("start") * 1000).toLong(), it.optString("kind")) }
        }
        val end = intro()
        // Only once, so that going back to an intro still works.
        if (choices.flag("skip_intros") && end != null && end != skipped) {
            skipped = end
            seek(end)
        }
        if (choices.sleeps()) {
            player?.playWhenReady = false
            controls.say("Good night")
        }
        controls.refresh()
    }

    private fun read(intent: Intent) {
        request = JSONObject(intent.getStringExtra(REQUEST) ?: "{}")
        saved = (request.optDouble("start") * 1000).toLong()
        val look = request.optJSONObject("loading") ?: JSONObject()
        controls.title = request.optString("title")
        controls.subtitle = request.optString("subtitle")
        controls.hasNext = request.optString("next").isNotEmpty()
        controls.hasEpisodes = request.optJSONArray("episodes").objects().size > 1
        controls.still = look.optBoolean("still")
        controls.accent = look.optInt("first", 0x46E0F5) or (0xFF shl 24)
        controls.fonts(look.optString("font"), look.optString("bold"))
        controls.reset()
        choices.read(request)
        choices.style(false)
        ask = request.optBoolean("ask")
        untouched = true
        skipped = -1
        playing = true
        tracks = null
        loading.open(request)
        prepareUpscaler()
    }

    private fun prepareUpscaler() {
        upscaler = null
        val mode = UpscaleMode.named(request.optString("upscaling"))
        if (mode == UpscaleMode.Off) return
        val next = Upscaler(mode, request.optBoolean("anime"), applicationContext::needsRestFromUpscaling)
        upscaler = next
        thread(name = "UpscaleSpeedTest") {
            val device = UpscaleSpeedTest.device(applicationContext)
            clock.post {
                next.device = device
                if (upscaler === next) player?.let { upscaleIfUseful(it.currentTracks) }
            }
        }
    }

    /** The TV's real size. Android often draws apps at 1080p on a 4K TV and stretches them. */
    private fun upscaleIfUseful(tracks: Tracks) {
        val screen = view.display?.mode ?: return
        if (upscaler?.onTracks(tracks, screen.physicalWidth, screen.physicalHeight) == true) rebuild()
    }

    /** ExoPlayer takes video effects only before it opens the video, so changing them needs a new player. */
    private fun rebuild() {
        // The caller may be one of the old player's own listeners.
        clock.post {
            if (player == null || isFinishing) return@post
            close()
            open()
        }
    }

    /** Gives an upscaled picture every pixel of the TV, and others their usual surface. */
    private fun sizeSurface(width: Int, height: Int) {
        val holder = (view.videoSurfaceView as? SurfaceView)?.holder ?: return
        val screen = view.display?.mode
        if (upscaler?.on != true || screen == null || width <= 0 || height <= 0) return holder.setSizeFromLayout()
        val scale = minOf(screen.physicalWidth.toFloat() / width, screen.physicalHeight.toFloat() / height)
        holder.setFixedSize((width * scale).roundToInt(), (height * scale).roundToInt())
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
        val exo = ExoPlayer.Builder(this, delays)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(this, http)))
            // A busy TV would otherwise stand still for seconds while the upscaler goes on or off.
            .setDetachSurfaceTimeoutMs(700)
            .build()
        exo.trackSelectionParameters = tracks ?: exo.trackSelectionParameters.buildUpon().apply {
            languages("audioLanguage")?.let { setPreferredAudioLanguages(*it) }
            val wanted = languages("subtitleLanguage")
            wanted?.let { setPreferredTextLanguages(*it) }
            if (wanted == null) setIgnoredTextSelectionFlags(C.SELECTION_FLAG_DEFAULT)
        }.build()
        exo.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) return ended()
                loading.wait(state == Player.STATE_BUFFERING)
                // Sound alone has no first picture.
                if (state == Player.STATE_READY && !exo.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)) begin()
            }

            override fun onRenderedFirstFrame() = begin()

            override fun onTracksChanged(tracks: Tracks) = upscaleIfUseful(tracks)

            override fun onVideoSizeChanged(size: VideoSize) = sizeSurface(size.width, size.height)

            override fun onPlayerError(error: PlaybackException) = when {
                // A slow TV can time out while it lets go of a player that was already replaced.
                player !== exo -> Unit
                upscaler?.giveUp() == true -> {
                    Log.w("VideoUpscaler", "Playing without upscaling", error)
                    rebuild()
                }
                else -> leave(FAILED, error.errorCodeName)
            }
        })
        exo.addAnalyticsListener(object : AnalyticsListener {
            override fun onDroppedVideoFrames(time: AnalyticsListener.EventTime, dropped: Int, elapsedMs: Long) {
                choices.frames += dropped
                if (upscaler?.onDroppedFrames(dropped) == true) rebuild()
            }
        })
        upscaler?.effect()?.let { exo.setVideoEffects(listOf(it)) }
        exo.setMediaItem(item(), saved)
        exo.setPlaybackSpeed(choices.speed)
        exo.audioSessionId = sound
        exo.playWhenReady = playing
        exo.prepare()
        player = exo
        view.player = exo
        choices.player = exo
        choices.upscaled = upscaler?.on == true
        choices.listen(sound)
        clock.post(tick)
    }

    private fun begin() {
        if (!loading.covers) return
        loading.close()
        controls.show()
    }

    private fun ended() {
        if (ask && request.optString("next").isNotEmpty()) return controls.open(Panel.Still)
        leave(ENDED)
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
        val old = player ?: return
        saved = old.currentPosition
        playing = old.playWhenReady
        tracks = old.trackSelectionParameters
        // First, because letting go of the screen and `release` can still report errors.
        player = null
        view.player = null
        choices.release()
        old.release()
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

    // Implemented in `media3.rs`.
    private external fun report(how: Int, position: Long, duration: Long, error: String)
    private external fun change(name: String, value: String)
    private external fun chapters(): String

    companion object {
        const val REQUEST = "request"
        private const val POSITION = "position"
        // Keep these in step with `media3.rs`.
        private const val PLAYING = 0
        private const val CLOSED = 1
        private const val ENDED = 2
        private const val NEXT = 3
        private const val FAILED = 4
        private const val EPISODE = 5
        private const val STREAMS = 6

        init {
            System.loadLibrary("nuvio_max")
        }
    }
}
