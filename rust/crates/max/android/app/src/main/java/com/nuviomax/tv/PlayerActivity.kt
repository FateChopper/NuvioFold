package com.nuviomax.tv

import android.app.Activity
import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Display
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
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.ui.PlayerView
import com.nuviomax.tv.motion.Motion
import com.nuviomax.tv.upscale.UpscaleMode
import com.nuviomax.tv.upscale.UpscaleSpeedTest
import com.nuviomax.tv.upscale.Upscaler
import com.nuviomax.tv.upscale.needsRestFromUpscaling
import com.nuviomax.tv.upscale.sharpness
import org.json.JSONArray
import org.json.JSONObject
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.roundToInt

/** Plays one video with the TV's own decoders and tells the Rust app how far it got. */
@OptIn(UnstableApi::class)
class PlayerActivity : Activity(), Stage {
    private lateinit var view: PlayerView
    private lateinit var loading: Loading
    private lateinit var controls: Controls
    private lateinit var choices: Choices
    private lateinit var delays: Delays
    private lateinit var repairs: Repairs
    private lateinit var words: Words
    /** Whether to ask if someone still watches when this ends. */
    private var ask = false
    private var untouched = true
    /** Seconds without a first picture. */
    private var waited = 0
    private var skipped = -1L
    /** What can be skipped, as other viewers marked it. */
    private var spans = emptyList<Span>()
    private val sound by lazy { getSystemService(AudioManager::class.java).generateAudioSessionId() }
    private var player: Player? = null
    /** How the second player goes about it, when this video needs that one. */
    private var second: EnginePlayer.Setup? = null
    private var request = JSONObject()
    /** Whether this is a TV channel, which has no beginning or end. */
    private var live = false
    /** Many channels don't say that they are HLS until a player trips over it. */
    private var asHls = false
    /** Where it stopped, while there is no player. */
    private var saved = 0L
    private var playing = true
    /** What the viewer chose, kept when the player is built again. */
    private var tracks: TrackSelectionParameters? = null
    private var upscaler: Upscaler? = null
    private var motion: Motion? = null
    private val changeMotion = Runnable(::motionChanged)
    private val meter by lazy { DefaultBandwidthMeter.Builder(this).build() }

    /** What Media3 supposes for this country before it has measured anything. */
    private val guess by lazy { meter.bitrateEstimate }
    private val clock = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            report(PLAYING)
            clock.postDelayed(this, 1000)
            if (loading.covers && request.optBoolean("others") && ++waited > SLOWEST) return leave(FAILED, "It took too long.")
            watch()
            if (player?.isPlaying == true) repairs.onSecond()
            motion?.let {
                it.screen = view.display?.refreshRate ?: it.screen
                it.speed = pace
            }
            if (motion?.onTick() == true || upscaler?.onTick() == true) rebuild()
        }
    }

    /** Keeps this player with the others who watch together. */
    private val together = object : Runnable {
        override fun run() {
            clock.postDelayed(this, 250)
            (player as? EnginePlayer)?.tuning = choices.tuning(controls.shown)
            keepUp()
        }
    }
    private var party = JSONObject()

    /** The film is over and stands still for a moment, with the similar one on offer. */
    private var rests = false
    private var offered = false
    private var drawn = 0
    private val restEnds = Runnable { leave(ENDED) }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setContentView(R.layout.player)
        view = findViewById(R.id.video)
        controls = findViewById(R.id.controls)
        controls.stage = this
        controls.light = FilmLight { view.videoSurfaceView as? SurfaceView }
        delays = Delays(this)
        delays.setEnableDecoderFallback(true)
        repairs = Repairs(getSharedPreferences("repairs", MODE_PRIVATE))
        words = Words(view, delays, controls::say)
        choices = Choices(view, delays, words) { name, value ->
            change(name, value.toString())
            // Whoever steps through the choices shouldn't wait for each of them.
            if (name == "motion_rate") {
                clock.removeCallbacks(changeMotion)
                clock.postDelayed(changeMotion, 1500)
            }
        }
        controls.onShown = choices::style
        controls.onScene = choices::fade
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

    override fun onDestroy() {
        super.onDestroy()
        words.close()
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
    override val duration get() = player?.duration?.takeIf { it != C.TIME_UNSET && !live } ?: 0
    override val buffered get() = player?.bufferedPosition ?: 0
    override val running get() = player?.playWhenReady == true
    override val jump get() = choices.number("seek", 10) * 1000L
    override val marks get() = choices.chapters.map { it.start }

    override fun chapter(at: Long) = choices.chapters.lastOrNull { it.start <= at }?.title.orEmpty()

    private fun chapter() = choices.chapters.indexOfLast { it.start <= position + 200 }

    /** Where the intro that is playing ends. The last seconds aren't worth a button. */
    private fun intro(): Long? {
        val index = chapter()
        val end = choices.chapters.getOrNull(index + 1)?.start ?: return null
        return end.takeIf { choices.chapters.getOrNull(index)?.kind == "intro" && it - position > 3000 }
    }

    /** Where the intro or recap ends that other viewers marked here. */
    private fun marked() = spans.firstOrNull {
        it.kind != "credits" && it.start <= position + 200 && it.end - position > 3000
    }

    override val offer: String
        get() = when {
            loading.covers || live -> ""
            intro() != null -> "Skip intro"
            marked() != null -> if (marked()?.kind == "recap") "Skip recap" else "Skip intro"
            rests || creditsRun() -> coming
            else -> ""
        }

    override val tellsPause get() = choices.flag("pause_scene") && !rests && !loading.covers

    /** As `credits_run` in playback.rs: only what is marked or named, never a guess from the time that is left. */
    private fun creditsRun() = position > duration / 2 &&
        (spans.any { it.kind == "credits" && position in it.start until it.end } ||
            choices.chapters.getOrNull(chapter())?.kind == "credits")

    /** The next episode, or after a film a similar one. */
    private val coming: String
        get() = request.optString("next").let { if (it.isEmpty()) request.optString("suggest") else "Next: $it" }

    override fun accept() = (intro() ?: marked()?.end)?.let(::seek) ?: next()

    override fun answered() {
        if (choices.answered() && player?.playWhenReady == false) toggle()
    }

    override fun toggle() {
        player?.let { if (steer(paused = it.playWhenReady)) it.playWhenReady = !it.playWhenReady }
    }

    override fun seek(position: Long) {
        val from = this.position
        if (!steer(position = position)) return
        player?.seekTo(position)
        // In a party everyone would have to go back.
        if (!live && party.optString("line").isEmpty()) choices.went(from, position)
    }

    override fun hurry(speed: Float): Boolean {
        if (!steer(speed = speed)) return false
        player?.setPlaybackSpeed(speed)
        return true
    }

    /** Other apps can't read this one's files, and it sleeps behind them with the addresses it serves itself. */
    override val outside: (() -> Boolean)?
        get() {
            val url = request.optString("url")
            val near = !url.startsWith("http") || Uri.parse(url).host in listOf("127.0.0.1", "localhost")
            return if (near) null else ({ openOutside(url) })
        }

    /** Players agree on these extras: the title, where to start, and what the server wants to be told. */
    private fun openOutside(url: String): Boolean {
        val headers = request.optJSONObject("headers") ?: JSONObject()
        val video = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(url), "video/*")
            .putExtra("title", request.optString("title"))
            .putExtra("headers", headers.keys().asSequence().flatMap { listOf(it, headers.getString(it)) }.toList().toTypedArray())
        if (!live) video.putExtra("position", position.toInt()).putExtra("from_start", false)
        return try {
            startActivity(video)
            player?.pause()
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    override val company: String? get() = if (live) null else party.optString("summary")

    override fun people() = JSONArray(lines()).objects()

    /** Tells the others what the viewer does here. False when only the host may. */
    private fun steer(paused: Boolean = !running, position: Long = this.position, speed: Float = pace) =
        live || act(paused, position, speed).also { if (!it) keepUp() }

    private val pace get() = player?.playbackParameters?.speed ?: 1f

    private fun keepUp() {
        val now = player ?: return
        if (live) return
        val state = now.playbackState
        val flags = (if (now.playWhenReady) 0 else 1) or
            (if (state == Player.STATE_BUFFERING && now.playWhenReady) 2 else 0) or
            (if (loading.covers) 0 else 4) or
            (if (state == Player.STATE_ENDED) 8 else 0)
        party = JSONObject(party(now.currentPosition, duration, flags, pace))
        if (party.optBoolean("close")) return leave(CLOSED)
        if (!party.isNull("seek")) now.seekTo(party.getLong("seek"))
        if (!party.isNull("speed")) party.getDouble("speed").toFloat().let {
            now.setPlaybackSpeed(it)
            choices.keptUp(it)
        }
        if (!party.isNull("paused")) {
            val pause = party.getBoolean("paused")
            val new = now.playWhenReady == pause
            now.playWhenReady = !pause
            if (new && !loading.covers) controls.show()
        }
        controls.party = party.optString("line")
        if (!party.isNull("note")) controls.hear(party.getString("note"))
    }

    override fun next() = leave(NEXT)

    override fun previous() = leave(PREVIOUS)

    override fun streams() = leave(STREAMS)

    override fun leave() = leave(CLOSED)

    override fun rows(panel: Panel) = choices.rows(panel, controls, this) { leave(EPISODE, "$it") }

    override fun touched() {
        ask = false
        if (untouched) change("touched", "true")
        untouched = false
    }

    /** Whether only the subtitles still go on. The player waits for them, and stops with an error in the end. */
    private fun outlasted(): Boolean {
        val pictures = (player as? ExoPlayer)?.videoDecoderCounters?.renderedOutputBufferCount ?: 0
        val still = pictures == drawn
        drawn = pictures
        return still && running && !live && duration > 0 && position > duration + 500
    }

    /** Once a second. */
    private fun watch() {
        if (!live && choices.chapters.isEmpty()) {
            choices.chapters = JSONArray(chapters().ifEmpty { "[]" }).objects()
                .map { Choices.Chapter(it.optString("title"), (it.optDouble("start") * 1000).toLong(), it.optString("kind")) }
        }
        if (!live && spans.isEmpty()) {
            spans = JSONArray(spans().ifEmpty { "[]" }).objects().map {
                Span(it.optString("kind"), (it.optDouble("start") * 1000).toLong(), (it.optDouble("end") * 1000).toLong())
            }
        }
        offered = offered || creditsRun()
        if (outlasted()) {
            player?.pause()
            return ended()
        }
        choices.caughtUp(position)
        val end = intro() ?: marked()?.end
        // Only once, so that going back to an intro still works.
        if (choices.flag("skip_intros") && !party.optBoolean("guest") && end != null && end != skipped) {
            skipped = end
            seek(end)
        }
        if (choices.sleeps()) {
            player?.playWhenReady = false
            controls.say("Good night")
        }
        words.tend()
        controls.refresh()
    }

    private fun read(intent: Intent) {
        request = JSONObject(intent.getStringExtra(REQUEST) ?: "{}")
        saved = (request.optDouble("start") * 1000).toLong()
        val look = request.optJSONObject("loading") ?: JSONObject()
        controls.title = request.optString("title")
        controls.subtitle = request.optString("subtitle")
        live = request.optBoolean("live")
        spans = emptyList()
        asHls = false
        repairs.reset()
        second = null
        controls.live = live
        controls.programme = request.optJSONObject("programme")
            ?.let { it.optLong("start") * 1000..it.optLong("end") * 1000 }?.takeIf { it.last > it.first }
        controls.hasNext = live || request.optString("next").isNotEmpty()
        controls.hasEpisodes = request.optJSONArray("episodes").objects().size > 1
        controls.still = look.optBoolean("still")
        controls.accent = look.optInt("first", 0x46E0F5) or (0xFF shl 24)
        controls.fonts(look.optString("font"), look.optString("bold"))
        controls.reset()
        controls.describe(BitmapFactory.decodeFile(look.optString("logo")), request.optString("facts"), request.optString("about"))
        choices.read(request)
        words.read(request)
        choices.style(false)
        ask = request.optBoolean("ask")
        untouched = true
        waited = 0
        party = JSONObject()
        controls.party = ""
        skipped = -1
        offered = false
        playing = true
        tracks = null
        loading.open(request)
        prepareUpscaler()
    }

    /** The number of pictures the viewer wants filled in, if any. */
    private fun prepareMotion() {
        val wanted = choices.number("motion_rate", 0)
        motion = if (live || !choices.flag("smooth_motion") || wanted <= 0) null else Motion(wanted, applicationContext::needsRestFromUpscaling)
        choices.motion = motion
    }

    private fun motionChanged() {
        val before = motion?.on == true
        prepareMotion()
        val tracks = player?.currentTracks ?: return
        val moves = view.display?.let { motion?.onTracks(tracks, it) } == true
        if (!moves) window.attributes = window.attributes.apply { preferredDisplayModeId = 0 }
        keepPace(tracks)
        if (moves || before) rebuild()
    }

    private fun prepareUpscaler() {
        upscaler = null
        prepareMotion()
        val mode = UpscaleMode.named(request.optString("upscaling"))
        if (mode == UpscaleMode.Off) return
        val next = Upscaler(mode, sharpness(request.optString("sharpness")), request.optBoolean("anime"), applicationContext::needsRestFromUpscaling)
        next.filled = { film -> motion?.filled(film) ?: film }
        next.withMotion = { motion?.on == true }
        upscaler = next
        val newerModels = request.opt("models") as? String
        thread(name = "UpscaleSpeedTest") {
            val device = UpscaleSpeedTest.device(applicationContext, newerModels)
            clock.post {
                next.device = device
                if (upscaler === next) player?.let { upscaleIfUseful(it.currentTracks) }
            }
        }
    }

    /** The TV's real size. Android often draws apps at 1080p on a 4K TV and stretches them. */
    private fun upscaleIfUseful(tracks: Tracks) {
        val display = view.display ?: return
        val screen = display.mode
        val moves = motion?.onTracks(tracks, display) == true
        if (upscaler?.onTracks(tracks, screen.physicalWidth, screen.physicalHeight) == true || moves) rebuild()
    }

    /** Lets the TV show as many pictures each second as the film has, or a whole number of times that. */
    private fun keepPace(tracks: Tracks) {
        motion?.takeIf(Motion::on)?.let { motion ->
            val best = motion.mode(view.display ?: return)
            window.attributes = window.attributes.apply { preferredDisplayModeId = best.modeId }
            return
        }
        val film = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }
            .maxOfOrNull { group -> (0 until group.length).filter(group::isTrackSelected).maxOf { group.getTrackFormat(it).frameRate } }
            ?: return
        val screen = view.display ?: return
        if (!choices.flag("smooth_motion") || film < 10) return
        val now = screen.mode
        val fits = { mode: Display.Mode -> (mode.refreshRate / film).let { abs(it - it.roundToInt()) < 0.002f * it } }
        if (fits(now)) return
        val better = screen.supportedModes
            .filter { it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight && fits(it) }
            .maxByOrNull { it.refreshRate } ?: return
        window.attributes = window.attributes.apply { preferredDisplayModeId = better.modeId }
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
        second?.let { return open(it) }
        val headers = request.optJSONObject("headers") ?: JSONObject()
        val http = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            // A torrent can need a while before its first bytes arrive.
            .setReadTimeoutMs(60_000)
            .setDefaultRequestProperties(headers.keys().asSequence().associateWith { headers.getString(it) })
        headers.keys().asSequence().firstOrNull { it.equals("User-Agent", ignoreCase = true) }?.let { http.setUserAgent(headers.getString(it)) }
        // The app's sound decoders help out where the TV has none, or take over where the TV's fail.
        delays.setExtensionRendererMode(
            if (repairs.ownSound) DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
            else DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON,
        )
        val exo = ExoPlayer.Builder(this, delays)
            .setBandwidthMeter(meter.also { guess })
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(DefaultDataSource.Factory(this, RedirectMemoryDataSource.Factory(http)))
                    .setSubtitleParserFactory(ReadableSubtitles()),
            )
            // A busy TV would otherwise stand still for seconds while the upscaler goes on or off.
            .setDetachSurfaceTimeoutMs(700)
            .setLoadControl(DefaultLoadControl.Builder().setTargetBufferBytes(room()).build())
            // It saves a TV nothing, and until Media3 1.12 the position is up to 200 ms old with it
            // (androidx/media#3286), which others who watch along would follow.
            .experimentalSetDynamicSchedulingEnabled(false)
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
                rest(false)
                loading.wait(state == Player.STATE_BUFFERING)
                // Sound alone has no first picture.
                if (state == Player.STATE_READY && !exo.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)) begin()
            }

            override fun onRenderedFirstFrame() = begin()

            override fun onTracksChanged(tracks: Tracks) {
                if (player !== exo) return
                if (Repairs.lacks(tracks, C.TRACK_TYPE_VIDEO)) {
                    return if (turnTo(tracks, processor = false)) rebuild() else leave(FAILED, "This TV can't show its kind of picture.")
                }
                if (Repairs.wouldBreak(tracks) && turnTo(tracks, processor = true)) return rebuild()
                // ExoPlayer is silent about pictures it doesn't know, such as ProRes.
                val unseen = !live && !tracks.isEmpty && !tracks.containsType(C.TRACK_TYPE_VIDEO)
                if (unseen && turnTo(tracks, processor = false)) return rebuild()
                if (Repairs.lacks(tracks, C.TRACK_TYPE_AUDIO) && turnTo(tracks, processor = false)) return rebuild()
                if (repairs.onTracks(tracks)) return rebuild()
                upscaleIfUseful(tracks)
                keepPace(tracks)
            }

            override fun onVideoSizeChanged(size: VideoSize) = sizeSurface(size.width, size.height)

            override fun onPlayerError(error: PlaybackException) = when {
                // A slow TV can time out while it lets go of a player that was already replaced.
                player !== exo -> Unit
                // It was paused, or the line was slow, for longer than the channel keeps.
                error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW -> {
                    exo.seekToDefaultPosition()
                    exo.prepare()
                }
                live && !asHls && error.errorCode in UNREADABLE -> {
                    asHls = true
                    rebuild()
                }
                motion?.giveUp() == true -> {
                    Log.w("SmoothMotion", "Playing without it", error)
                    rebuild()
                }
                upscaler?.giveUp() == true -> {
                    Log.w("VideoUpscaler", "Playing without upscaling", error)
                    rebuild()
                }
                repairs.repair(exo, error) -> {
                    Log.w("Repairs", "Trying another way", error)
                    rebuild()
                }
                (error.errorCode in UNREADABLE || error.errorCode in Repairs.DECODING) &&
                    turnTo(exo.currentTracks, processor = error.errorCode in Repairs.DECODING) -> {
                    Log.w("Repairs", "Turning to the second player", error)
                    rebuild()
                }
                else -> leave(FAILED, error.errorCodeName)
            }
        })
        exo.addAnalyticsListener(object : AnalyticsListener {
            override fun onDroppedVideoFrames(time: AnalyticsListener.EventTime, dropped: Int, elapsedMs: Long) {
                choices.frames += dropped
                // The pictures in between go first.
                if (motion?.on == true) {
                    if (motion?.onDroppedFrames(dropped) == true) rebuild()
                } else if (upscaler?.onDroppedFrames(dropped) == true) rebuild()
            }
        })
        val effects = listOfNotNull(motion?.effect(), upscaler?.effect())
        if (effects.isNotEmpty()) exo.setVideoEffects(effects)
        // Otherwise the TV would slow down to the pace of the film itself.
        if (motion?.on == true) exo.videoChangeFrameRateStrategy = C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF
        if (live) exo.setMediaItem(item()) else exo.setMediaItem(item(), saved)
        exo.setPlaybackSpeed(choices.speed)
        exo.audioSessionId = sound
        exo.playWhenReady = playing
        exo.prepare()
        start(exo)
        choices.upscaled = upscaler?.on == true
    }

    private fun start(with: Player) {
        player = with
        view.player = with
        choices.player = with
        words.attach(with)
        choices.upscaled = false
        choices.listen(sound)
        clock.post(tick)
        clock.post(together)
    }

    /**
     * Whether the second player may show this video, once ExoPlayer or the TV couldn't. Then it is on.
     * With [processor] it leaves the TV's own decoder alone, because that is what failed.
     */
    private fun turnTo(tracks: Tracks, processor: Boolean): Boolean {
        if (second != null) return false
        val picture = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }.flatMap { group -> (0 until group.length).map(group::getTrackFormat) }
        // Only the second player's own decoder reads how the colours of this kind have to be turned.
        val dolbyVision = picture.any { it.codecs?.matches(ONLY_DOLBY_VISION) == true }
        val byProcessor = processor || dolbyVision
        // No TV's processor keeps up with 4K. Another stream is the better way then, if there is one.
        val heavy = picture.isNotEmpty() && picture.all { it.width > 2000 || it.height > 1200 }
        if (heavy && Repairs.lacks(tracks, C.TRACK_TYPE_VIDEO) && request.optBoolean("others")) return false
        if (heavy && byProcessor) return false
        val headers = request.optJSONObject("headers") ?: JSONObject()
        second = EnginePlayer.Setup(headers.keys().asSequence().associateWith { headers.getString(it) }, byProcessor, live, sound, room())
        return true
    }

    private fun open(setup: EnginePlayer.Setup) {
        val engine = EnginePlayer(applicationContext, setup)
        engine.trackSelectionParameters = tracks ?: engine.trackSelectionParameters.buildUpon().apply {
            languages("audioLanguage")?.let { setPreferredAudioLanguages(*it) }
            languages("subtitleLanguage")?.let { setPreferredTextLanguages(*it) }
        }.build()
        engine.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) return ended()
                rest(false)
                loading.wait(state == Player.STATE_BUFFERING)
                if (state == Player.STATE_READY && !engine.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)) begin()
            }

            override fun onRenderedFirstFrame() = begin()

            override fun onPlayerError(error: PlaybackException) {
                if (player === engine) leave(FAILED, error.message.orEmpty())
            }
        })
        if (live) engine.setMediaItem(item()) else engine.setMediaItem(item(), saved)
        engine.setPlaybackSpeed(choices.speed)
        engine.playWhenReady = playing
        engine.prepare()
        start(engine)
    }

    /** How much of the video to keep ready. Media3 takes up to 144 MB, which small TVs don't have to give. */
    private fun room(): Int {
        val device = ActivityManager.MemoryInfo().also(getSystemService(ActivityManager::class.java)::getMemoryInfo)
        val megabytes = when {
            device.totalMem < 1_400_000_000 -> 50
            device.totalMem < 1_900_000_000 -> 80
            else -> return DefaultLoadControl.DEFAULT_TARGET_BUFFER_BYTES
        }
        return megabytes * 1024 * 1024
    }

    private fun begin() {
        // ExoPlayer may start with the sound alone while the second player is about to take its place.
        if (!loading.covers || (second != null && player !is EnginePlayer)) return
        loading.close()
        controls.show()
        if (player?.let { Repairs.lacks(it.currentTracks, C.TRACK_TYPE_AUDIO) } == true) controls.say("This TV can't play this kind of sound")
    }

    private fun ended() {
        if (ask && request.optString("next").isNotEmpty()) return controls.open(Panel.Still)
        // Credits that weren't known had no button, so the film gets its moment now.
        val late = request.optString("next").isEmpty() && request.optString("suggest").isNotEmpty() && !offered
        if (late && !choices.sleepsAtEnd && !party.optBoolean("guest") && duration > 0) return rest(true)
        leave(ENDED)
    }

    private fun rest(on: Boolean) {
        clock.removeCallbacks(restEnds)
        if (on) clock.postDelayed(restEnds, OFFER_AFTER)
        if (on == rests) return
        rests = on
        if (on) controls.hide()
        controls.refresh()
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
                .setId("${Words.FILE}$index")
                .setMimeType(type)
                .setLanguage(subtitle.optString("language"))
                .setLabel(subtitle.optString("name").ifEmpty { null })
                .build()
        }
        return MediaItem.Builder().setUri(request.getString("url")).setSubtitleConfigurations(subtitles)
            .apply { if (asHls) setMimeType(MimeTypes.APPLICATION_M3U8) }
            .build()
    }

    private fun languages(name: String): Array<String>? =
        request.optString(name).split(',').filter(String::isNotBlank).toTypedArray().takeIf { it.isNotEmpty() }

    private fun close() {
        rests = false
        clock.removeCallbacks(restEnds)
        clock.removeCallbacks(tick)
        clock.removeCallbacks(together)
        val old = player ?: return
        // ExoPlayer goes back to 0 in files it can't skip in, which the next try or the second player may well do.
        saved = if (loading.covers) maxOf(saved, old.currentPosition) else old.currentPosition
        playing = old.playWhenReady
        tracks = old.trackSelectionParameters
        // First, because letting go of the screen and `release` can still report errors.
        player = null
        view.player = null
        choices.release()
        words.detach()
        old.release()
    }

    private fun leave(how: Int, error: String = "") {
        if (isFinishing) return
        if (meter.bitrateEstimate != guess) change("speed", (meter.bitrateEstimate / 8).toString())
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
    private external fun spans(): String
    private external fun party(position: Long, duration: Long, flags: Int, speed: Float): String
    private external fun act(paused: Boolean, position: Long, speed: Float): Boolean
    private external fun lines(): String

    private class Span(val kind: String, val start: Long, val end: Long)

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
        private const val PREVIOUS = 7

        /** How long a film that ended stands still, as in playback.rs. */
        private const val OFFER_AFTER = 15_000L

        /** How many seconds a stream may take to start while there are others to try, as in playback.rs. */
        private const val SLOWEST = 30
        /** Dolby Vision without a picture for other TVs in it. */
        private val ONLY_DOLBY_VISION = Regex("dv(he|h1|a1|av)\\.05.*")
        val UNREADABLE = PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED..PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED

        init {
            System.loadLibrary("nuvio_max")
        }
    }
}
