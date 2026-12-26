package com.nuviomax.tv

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import `is`.xyz.mpv.MPV
import `is`.xyz.mpv.MPVNode
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * mpv behind the face of a Media3 player, for the videos that ExoPlayer can't open or this TV has no decoder for. It
 * brings its own decoders for nearly everything there is, such as AV1, H.264 with 10 bits, DivX, VC-1 and WMV.
 */
@OptIn(UnstableApi::class)
class EnginePlayer(
    private val context: Context,
    private val setup: Setup,
    looper: Looper = Looper.getMainLooper(),
) : SimpleBasePlayer(looper) {
    /** How it plays. [processor] keeps it from the TV's own video decoder, which may be what failed. */
    class Setup(val headers: Map<String, String>, val processor: Boolean, val live: Boolean, val session: Int, val memory: Int)

    /** What the viewer can change while it plays, in the names of mpv. */
    var tuning: Map<String, String> = emptyMap()
        set(value) {
            val new = value.filter { (name, wish) -> field[name] != wish }
            field = value
            if (new.isNotEmpty()) tell { new.forEach { (name, wish) -> setPropertyString(name, wish) } }
        }

    private class Track(val type: Int, val id: Int?, val file: Uri?, val format: Format, val selected: Boolean) {
        val group = TrackGroup(format.id!!, format)
    }

    private val main = Handler(looper)
    /** Every word to mpv goes through here, because it can take a while to answer. */
    private val line = Executors.newSingleThreadExecutor { Thread(it, "Engine").apply { isDaemon = true } }
    private var engine: MPV? = null

    private var item: MediaItem? = null
    private var wanted = TrackSelectionParameters.DEFAULT
    private var state = Player.STATE_IDLE
    private var error: PlaybackException? = null
    private var runs = false
    private var speed = 1f
    private var opened = false
    private var drawn = false
    private var tells = false
    private var ended = false
    private var waits = false
    private var seeks = false
    @Volatile private var position = 0L
    @Volatile private var loaded = 0L
    private var duration = C.TIME_UNSET
    private var size = VideoSize.UNKNOWN
    private var tracks = emptyList<Track>()
    private var holder: SurfaceHolder? = null
    /** Files that mpv already has, and their numbers there. */
    private val added = mutableMapOf<Uri, Int>()
    private var complaint = ""

    var droppedFrames = 0
        private set

    private fun tell(what: MPV.() -> Unit) {
        try {
            line.execute { engine?.let { runCatching { it.what() }.onFailure { error -> Log.w(TAG, "Engine", error) } } }
        } catch (_: RejectedExecutionException) {
            // It was already let go.
        }
    }

    private fun hear(what: () -> Unit) {
        main.post {
            if (line.isShutdown) return@post
            what()
            invalidateState()
        }
    }

    // What the app asks for

    override fun getState(): State {
        val builder = State.Builder()
            .setAvailableCommands(COMMANDS)
            .setPlayWhenReady(runs, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(if (item == null && state != Player.STATE_IDLE) Player.STATE_ENDED else state)
            .setPlayerError(error)
            .setPlaybackParameters(PlaybackParameters(speed))
            .setTrackSelectionParameters(wanted)
            .setVideoSize(size)
            .setAudioSessionId(setup.session)
            .setContentPositionMs { position }
            .setContentBufferedPositionMs { maxOf(position, loaded) }
            .setTotalBufferedDurationMs { maxOf(0, loaded - position) }
            .setNewlyRenderedFirstFrame(tells)
        tells = false
        item?.let {
            val video = MediaItemData.Builder(ONLY)
                .setMediaItem(it)
                .setTracks(Tracks(tracks.map { track -> track.group(track.selected) }))
                .setIsSeekable(!setup.live)
                .setIsDynamic(setup.live)
                .setDurationUs(if (duration == C.TIME_UNSET || setup.live) C.TIME_UNSET else duration * 1000)
            builder.setPlaylist(listOf(video.build())).setCurrentMediaItemIndex(0)
        }
        return builder.build()
    }

    private fun Track.group(selected: Boolean) = Tracks.Group(group, false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(selected))

    override fun handleSetMediaItems(items: List<MediaItem>, index: Int, start: Long): ListenableFuture<*> {
        item = items.firstOrNull()
        position = if (start == C.TIME_UNSET) 0 else start
        return done()
    }

    override fun handlePrepare(): ListenableFuture<*> {
        val item = item ?: return done()
        error = null
        opened = false
        state = Player.STATE_BUFFERING
        val url = item.localConfiguration!!.uri.let { if (it.scheme == "file") it.path!! else it.toString() }
        val start = position
        val paused = !runs
        Log.i(TAG, "Opening at ${start / 1000} s")
        try {
            line.execute {
                try {
                    val engine = engine ?: create().also { engine = it }
                    engine.setPropertyString("start", if (start > 0) "${start / 1000.0}" else "none")
                    engine.setPropertyBoolean("pause", paused)
                    engine.command("loadfile", url, "replace")
                } catch (problem: Throwable) {
                    // A TV whose processor the engine isn't built for, or that is out of memory.
                    Log.w(TAG, "Engine", problem)
                    hear { fail("The second player doesn't run here.") }
                }
            }
        } catch (_: RejectedExecutionException) {
            // It was already let go.
        }
        return done()
    }

    private fun create(): MPV {
        val trust = File(context.filesDir, "cacert.pem")
        context.assets.open("cacert.pem").use { from -> trust.outputStream().use(from::copyTo) }
        val mpv = MPV(context)
        mpv.command("apply-profile", "fast")
        val (agents, headers) = setup.headers.entries.partition { it.key.equals("User-Agent", ignoreCase = true) }
        val memory = setup.memory.takeIf { it > 0 } ?: MEMORY
        val options = mapOf(
            "vo" to "gpu-next,gpu",
            // The TV's own decoder where it has one, and the processor where it hasn't.
            "hwdec" to if (setup.processor) "no" else "auto",
            "ao" to "audiotrack,opensles",
            "audiotrack-session-id" to "${setup.session}",
            "force-window" to "no",
            "idle" to "yes",
            "keep-open" to "yes",
            "keep-open-pause" to "no",
            "stop-playback-on-init-failure" to "no",
            "audio-fallback-to-null" to "yes",
            "ytdl" to "no",
            "sub-auto" to "no",
            "load-unsafe-playlists" to "no",
            "network-timeout" to "60",
            "tls-verify" to "yes",
            "tls-ca-file" to trust.path,
            "demuxer-max-bytes" to "$memory",
            "demuxer-max-back-bytes" to "${memory / 4}",
            "volume-max" to "200",
            "msg-level" to "all=warn",
        )
        options.forEach { (name, value) -> if (mpv.setOptionString(name, value) < 0) Log.w(TAG, "No option $name=$value") }
        agents.firstOrNull()?.let { mpv.setPropertyString("user-agent", it.value) }
        mpv.setPropertyString("http-header-fields", headers.joinToString(",") { (name, value) -> "$name: $value".replace(",", "\\,") })
        mpv.addObserver(observer)
        mpv.addLogObserver(object : MPV.LogObserver {
            override fun logMessage(prefix: String, level: Int, text: String) {
                if (level <= MPV.mpvLogLevel.MPV_LOG_LEVEL_ERROR) complaint = text.trim()
            }
        })
        FLAGS.forEach { mpv.observeProperty(it, MPV.mpvFormat.MPV_FORMAT_FLAG) }
        NUMBERS.forEach { mpv.observeProperty(it, MPV.mpvFormat.MPV_FORMAT_DOUBLE) }
        mpv.observeProperty("track-list", MPV.mpvFormat.MPV_FORMAT_NODE)
        main.post {
            val now = tuning
            tell { now.forEach { (name, value) -> setPropertyString(name, value) } }
            holder?.let(::attach)
        }
        return mpv
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        runs = playWhenReady
        tell { setPropertyBoolean("pause", !playWhenReady) }
        return done()
    }

    override fun handleSeek(index: Int, to: Long, command: Int): ListenableFuture<*> {
        if (setup.live || to == C.TIME_UNSET) return done()
        position = to
        ended = false
        seeks = true
        settle()
        tell { command("seek", "${to / 1000.0}", "absolute") }
        return done()
    }

    override fun handleSetPlaybackParameters(parameters: PlaybackParameters): ListenableFuture<*> {
        speed = parameters.speed
        tell { setPropertyDouble("speed", parameters.speed.toDouble()) }
        return done()
    }

    override fun handleSetTrackSelectionParameters(parameters: TrackSelectionParameters): ListenableFuture<*> {
        val before = wanted
        wanted = parameters
        if (opened) listOf(C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_TEXT).filter { before.wishes(it) != parameters.wishes(it) }.forEach(::choose)
        return done()
    }

    private fun TrackSelectionParameters.wishes(type: Int) = listOf(
        type in disabledTrackTypes,
        overrides.values.filter { it.type == type },
        if (type == C.TRACK_TYPE_AUDIO) preferredAudioLanguages else preferredTextLanguages,
    )

    /** Plays the track that the viewer picked, or one in the first of their languages that there is. */
    private fun choose(type: Int) {
        val all = tracks.filter { it.type == type }
        val picked = all.firstOrNull { wanted.overrides.containsKey(it.group) }
        val languages = if (type == C.TRACK_TYPE_AUDIO) wanted.preferredAudioLanguages else wanted.preferredTextLanguages
        val own = languages.firstNotNullOfOrNull { language ->
            all.filter { it.format.selectionFlags and C.SELECTION_FLAG_FORCED == 0 }
                // The video's own go before the files of add-ons, which come later in the list.
                .firstOrNull { short(it.format.language) == short(language) }
        }
        val track = if (type in wanted.disabledTrackTypes) null else picked ?: own
        val name = if (type == C.TRACK_TYPE_AUDIO) "aid" else "sid"
        when {
            track?.id != null -> tell { setPropertyString(name, "${track.id}") }
            track?.file != null -> track.file.let { file -> tell { command("sub-add", "$file", "select", track.format.label.orEmpty(), track.format.language.orEmpty()) } }
            type == C.TRACK_TYPE_AUDIO && type !in wanted.disabledTrackTypes -> tell { setPropertyString(name, "auto") }
            else -> tell { setPropertyString(name, "no") }
        }
    }

    private fun short(language: String?) = language?.let { Util.normalizeLanguageCode(it).substringBefore('-') }

    // The picture

    private val surface = object : SurfaceHolder.Callback {
        override fun surfaceCreated(holder: SurfaceHolder) = attach(holder)

        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) =
            tell { setPropertyString("android-surface-size", "${width}x$height") }

        // Android takes the surface away as soon as this returns, so mpv has to be done with it by then.
        override fun surfaceDestroyed(holder: SurfaceHolder) = letGo()
    }

    private fun attach(holder: SurfaceHolder) {
        val target = holder.surface?.takeIf { it.isValid } ?: return
        val frame = holder.surfaceFrame
        tell {
            attachSurface(target)
            setOptionString("force-window", "yes")
            setPropertyString("android-surface-size", "${frame.width()}x${frame.height()}")
            setPropertyString("vo", "gpu-next,gpu")
        }
    }

    private fun letGo() {
        runCatching {
            line.submit {
                engine?.run {
                    setPropertyString("vo", "null")
                    setPropertyString("force-window", "no")
                    detachSurface()
                }
            }.get()
        }
    }

    override fun handleSetVideoOutput(output: Any): ListenableFuture<*> {
        val new = (output as? SurfaceView)?.holder ?: output as? SurfaceHolder ?: return done()
        if (new === holder) return done()
        holder?.removeCallback(surface)
        holder = new
        new.addCallback(surface)
        attach(new)
        return done()
    }

    override fun handleClearVideoOutput(output: Any?): ListenableFuture<*> {
        holder?.removeCallback(surface)
        if (holder != null) letGo()
        holder = null
        return done()
    }

    override fun handleStop(): ListenableFuture<*> {
        state = Player.STATE_IDLE
        tell { command("stop") }
        return done()
    }

    override fun handleRelease(): ListenableFuture<*> {
        handleClearVideoOutput(null)
        line.execute {
            engine?.run {
                removeObserver(observer)
                runCatching { close() }
            }
            engine = null
        }
        line.shutdown()
        return done()
    }

    private fun done(): ListenableFuture<*> = Futures.immediateVoidFuture()

    // What mpv tells

    private val observer = object : MPV.EventObserver {
        override fun eventProperty(property: String) = Unit
        override fun eventProperty(property: String, value: Long) = Unit
        override fun eventProperty(property: String, value: String) = Unit

        override fun eventProperty(property: String, value: Boolean) = hear {
            when (property) {
                "paused-for-cache" -> waits = value
                "seeking" -> seeks = value
                "eof-reached" -> ended = value
            }
            settle()
        }

        override fun eventProperty(property: String, value: Double) {
            when (property) {
                "time-pos" -> if (!seeks) position = (value * 1000).toLong()
                "demuxer-cache-time" -> loaded = (value * 1000).toLong()
                "duration" -> hear { duration = (value * 1000).toLong() }
                "frame-drop-count" -> hear { droppedFrames = value.toInt() }
            }
        }

        override fun eventProperty(property: String, value: MPVNode) {
            val found = value.asArray().orEmpty().toList()
            hear { list(found) }
        }

        override fun event(id: Int, data: MPVNode) = when (id) {
            MPV.mpvEvent.MPV_EVENT_FILE_LOADED -> hear {
                opened = true
                choose(C.TRACK_TYPE_AUDIO)
                choose(C.TRACK_TYPE_TEXT)
            }
            MPV.mpvEvent.MPV_EVENT_VIDEO_RECONFIG -> measure()
            // Sent when something plays for the first time, and after every seek.
            MPV.mpvEvent.MPV_EVENT_PLAYBACK_RESTART -> {
                measure()
                hear {
                    seeks = false
                    if (!drawn) tells = tracks.any { it.type == C.TRACK_TYPE_VIDEO }
                    drawn = true
                    settle()
                }
            }
            MPV.mpvEvent.MPV_EVENT_END_FILE -> {
                val reason = data["reason"]?.asString()
                if (reason == "error") hear { fail(data["file_error"]?.asString() ?: complaint) } else Unit
            }
            else -> Unit
        }
    }

    /** The size of the picture. mpv answers this one at once. */
    private fun measure() = tell {
        val width = getPropertyInt("dwidth") ?: 0
        val height = getPropertyInt("dheight") ?: 0
        if (width > 0 && height > 0) hear { size = VideoSize(width, height) }
    }

    private fun fail(why: String) {
        state = Player.STATE_IDLE
        error = PlaybackException(why, null, PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED)
    }

    private fun settle() {
        if (error != null || state == Player.STATE_IDLE) return
        state = when {
            ended -> Player.STATE_ENDED
            !drawn || waits || seeks -> Player.STATE_BUFFERING
            else -> Player.STATE_READY
        }
    }

    private fun list(found: List<MPVNode>) {
        fun MPVNode.text(name: String) = get(name)?.asString()?.takeIf { it.isNotBlank() }
        fun MPVNode.number(name: String) = get(name)?.let { it.asInt()?.toInt() ?: it.asDouble()?.toInt() }
        fun MPVNode.flag(name: String) = get(name)?.asBoolean() == true
        val files = item?.localConfiguration?.subtitleConfigurations.orEmpty()
        added.clear()
        var file: Uri? = null
        val own = found.mapNotNull { node ->
            val type = when (node.text("type")) {
                "video" -> C.TRACK_TYPE_VIDEO
                "audio" -> C.TRACK_TYPE_AUDIO
                "sub" -> C.TRACK_TYPE_TEXT
                else -> return@mapNotNull null
            }
            val id = node.number("id") ?: return@mapNotNull null
            val outside = node.text("external-filename")
            if (outside != null) {
                val source = files.firstOrNull { it.uri.toString() == outside }?.uri ?: return@mapNotNull null
                added[source] = id
                if (node.flag("selected")) file = source
                return@mapNotNull null
            }
            // A cover is no film.
            if (node.flag("albumart")) return@mapNotNull null
            val codec = node.text("codec")
            val format = Format.Builder()
                .setId("$type:$id")
                .setLanguage(node.text("lang"))
                .setLabel(node.text("title"))
                .setSampleMimeType(kind(type, codec))
                .setCodecs(codec)
                .setSelectionFlags((if (node.flag("forced")) C.SELECTION_FLAG_FORCED else 0) or (if (node.flag("default")) C.SELECTION_FLAG_DEFAULT else 0))
            if (type == C.TRACK_TYPE_VIDEO) format
                .setWidth(node.number("demux-w") ?: Format.NO_VALUE)
                .setHeight(node.number("demux-h") ?: Format.NO_VALUE)
                .setFrameRate(node["demux-fps"]?.asDouble()?.toFloat() ?: Format.NO_VALUE.toFloat())
            if (type == C.TRACK_TYPE_AUDIO) format
                .setChannelCount(node.number("demux-channel-count") ?: Format.NO_VALUE)
                .setSampleRate(node.number("demux-samplerate") ?: Format.NO_VALUE)
            Track(type, id, null, format.build(), node.flag("selected"))
        }
        tracks = own + files.map {
            val format = Format.Builder().setId(it.id).setLanguage(it.language).setLabel(it.label).setSampleMimeType(it.mimeType).build()
            Track(C.TRACK_TYPE_TEXT, added[it.uri], it.uri, format, it.uri == file)
        }
    }

    private fun kind(type: Int, codec: String?): String = when (codec) {
        "hdmv_pgs_subtitle" -> MimeTypes.APPLICATION_PGS
        "dvd_subtitle" -> MimeTypes.APPLICATION_VOBSUB
        "dvb_subtitle" -> MimeTypes.APPLICATION_DVBSUBS
        "h264" -> MimeTypes.VIDEO_H264
        "hevc" -> MimeTypes.VIDEO_H265
        else -> when (type) {
            C.TRACK_TYPE_VIDEO -> "video/$codec"
            C.TRACK_TYPE_AUDIO -> "audio/$codec"
            else -> "text/$codec"
        }
    }

    companion object {
        /** What ExoPlayer keeps of a film too, in bytes. */
        const val MEMORY = 128 * 1024 * 1024

        private const val TAG = "EnginePlayer"
        private const val ONLY = "video"
        private val FLAGS = listOf("paused-for-cache", "seeking", "eof-reached")
        private val NUMBERS = listOf("time-pos", "demuxer-cache-time", "duration", "frame-drop-count")
        private val COMMANDS = Player.Commands.Builder().addAll(
            Player.COMMAND_PLAY_PAUSE, Player.COMMAND_PREPARE, Player.COMMAND_STOP, Player.COMMAND_RELEASE,
            Player.COMMAND_SEEK_TO_DEFAULT_POSITION, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_MEDIA_ITEM,
            Player.COMMAND_SET_SPEED_AND_PITCH, Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_TIMELINE,
            Player.COMMAND_SET_MEDIA_ITEM, Player.COMMAND_CHANGE_MEDIA_ITEMS, Player.COMMAND_SET_VIDEO_SURFACE,
            Player.COMMAND_GET_TEXT, Player.COMMAND_GET_TRACKS, Player.COMMAND_SET_TRACK_SELECTION_PARAMETERS,
        ).build()
    }
}
