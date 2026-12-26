package com.nuviomax.tv

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import org.json.JSONObject

/** Up to four channels side by side. All of them play, and only the one with the frame is heard. */
@OptIn(UnstableApi::class)
class WallActivity : Activity() {
    private lateinit var root: FrameLayout
    private lateinit var hint: TextView
    private val tiles = mutableListOf<Tile>()
    private var heard = 0
    private var held = false
    private var accent = Color.WHITE
    private var font: Typeface? = null
    private var bold: Typeface? = null
    private val clock = Handler(Looper.getMainLooper())
    private val hide = Runnable { tell(false) }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.decorView.setBackgroundColor(Color.BLACK)
        root = object : FrameLayout(this) {
            override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
                super.onSizeChanged(width, height, oldWidth, oldHeight)
                post(::place)
            }
        }
        setContentView(root)
        val request = JSONObject(intent.getStringExtra(PlayerActivity.REQUEST) ?: "{}")
        val look = request.optJSONObject("loading") ?: JSONObject()
        accent = look.optInt("first", 0x46E0F5) or (0xFF shl 24)
        font = typeface(look.optString("font"))
        bold = typeface(look.optString("bold"))
        request.optJSONArray("tiles").objects().forEachIndexed { number, tile -> tiles += Tile(number, tile) }
        tiles.forEach { root.addView(it.view) }
        hint = words("OK opens one large. Hold OK to take it away", 15f, font).apply {
            background = GradientDrawable().apply { setColor(0xA8000000.toInt()); cornerRadius = 100f }
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        root.addView(hint, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(24) })
        hear(state?.getInt(HEARD) ?: 0)
    }

    override fun onStart() {
        super.onStart()
        tiles.forEach { it.start() }
        hear(heard)
    }

    override fun onStop() {
        super.onStop()
        clock.removeCallbacks(hide)
        tiles.forEach { it.stop() }
    }

    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        state.putInt(HEARD, heard)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val key = event.keyCode
        if (key in OK) {
            // Held down it does something else, so a press counts when it ends.
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (event.repeatCount == 0) held = false
                if (event.isLongPress || event.repeatCount > 12 && !held) hold()
            } else if (!held) {
                open()
            }
            return true
        }
        val down = event.action == KeyEvent.ACTION_DOWN
        val columns = columns(tiles.size, root.width, root.height)
        val next = when (key) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (heard % columns > 0) heard - 1 else heard
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (heard % columns + 1 < columns && heard + 1 < tiles.size) heard + 1 else heard
            KeyEvent.KEYCODE_DPAD_UP -> if (heard >= columns) heard - columns else heard
            KeyEvent.KEYCODE_DPAD_DOWN ->
                if ((heard / columns + 1) * columns < tiles.size) minOf(heard + columns, tiles.size - 1) else heard
            else -> return super.dispatchKeyEvent(event)
        }
        if (down) hear(next)
        return true
    }

    private fun open() {
        val tile = tiles.getOrNull(heard) ?: return
        if (tile.failed) return tile.start()
        act(LARGE, tile.number)
        finish()
    }

    private fun hold() {
        held = true
        val tile = tiles.getOrNull(heard) ?: return
        act(AWAY, tile.number)
        tile.stop()
        tiles.remove(tile)
        root.removeView(tile.view)
        if (tiles.isEmpty()) return finish()
        place()
        hear(minOf(heard, tiles.size - 1))
    }

    private fun hear(tile: Int) {
        heard = tile.coerceIn(0, maxOf(0, tiles.size - 1))
        tiles.forEachIndexed { at, it -> it.hear(at == heard, tiles.size > 1) }
        tell(true)
    }

    /** The names, which go by themselves. */
    private fun tell(on: Boolean) {
        clock.removeCallbacks(hide)
        for (view in tiles.map { it.names } + hint) view.animate().alpha(if (on) 1f else 0f).setDuration(200)
        if (on) clock.postDelayed(hide, TOLD)
    }

    /** Lays the tiles out. A last row that isn't full is in the middle. */
    private fun place() {
        if (root.width == 0) return
        val columns = columns(tiles.size, root.width, root.height)
        val rows = (tiles.size + columns - 1) / columns
        val gap = dp(4)
        tiles.forEachIndexed { at, tile ->
            val row = at / columns
            val inRow = minOf(columns, tiles.size - row * columns)
            val (from, to) = part(root.width, columns, at % columns, gap)
            val aside = (columns - inRow) * (root.width + gap) / columns / 2
            val (top, bottom) = part(root.height, rows, row, gap)
            tile.view.layoutParams = FrameLayout.LayoutParams(to - from, bottom - top).apply {
                leftMargin = from + aside
                topMargin = top
            }
        }
    }

    private fun part(size: Int, parts: Int, at: Int, gap: Int): Pair<Int, Int> {
        val room = size - gap * (parts - 1)
        return room * at / parts + gap * at to room * (at + 1) / parts + gap * at
    }

    private fun dp(size: Int) = (size * resources.displayMetrics.density).toInt()

    private fun typeface(file: String) = file.takeIf { it.isNotEmpty() }?.let { runCatching { Typeface.createFromFile(it) }.getOrNull() }

    private fun words(text: String, size: Float, face: Typeface?) = TextView(this).apply {
        this.text = text
        typeface = face
        maxLines = 1
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, size)
    }

    /** What one channel may keep ready, as several share a TV's small memory. */
    private fun room(): Int {
        val device = ActivityManager.MemoryInfo().also(getSystemService(ActivityManager::class.java)::getMemoryInfo)
        return (if (device.totalMem < 1_900_000_000) 10 else 24) * 1024 * 1024
    }

    private inner class Tile(val number: Int, private val channel: JSONObject) : Player.Listener {
        val view = FrameLayout(this@WallActivity)
        val names = LinearLayout(this@WallActivity)
        private val surface = SurfaceView(this@WallActivity)
        private val frame = AspectRatioFrameLayout(this@WallActivity)
        private val note = words("", 15f, font)
        private val edge = View(this@WallActivity)
        private var player: ExoPlayer? = null
        private var asHls = false
        private var began = 0L
        private var shown = false
        private var loud = false
        var failed = false
            private set

        init {
            frame.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            frame.setAspectRatio(16f / 9f)
            frame.addView(surface)
            view.addView(frame, FrameLayout.LayoutParams(MATCH, MATCH, Gravity.CENTER))
            view.addView(note, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
            note.gravity = Gravity.CENTER
            note.maxLines = 3
            names.orientation = LinearLayout.HORIZONTAL
            names.gravity = Gravity.BOTTOM
            names.setPadding(dp(18), dp(40), dp(18), dp(14))
            names.background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xC4000000.toInt(), 0))
            names.addView(words(channel.optString("name"), 17f, bold))
            names.addView(words("   " + channel.optString("now"), 14f, font).apply { alpha = 0.75f })
            view.addView(names, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))
            view.addView(edge, FrameLayout.LayoutParams(MATCH, MATCH))
        }

        fun hear(on: Boolean, several: Boolean) {
            loud = on
            player?.volume = if (on) 1f else 0f
            edge.background = if (on && several) GradientDrawable().apply { setStroke(dp(3), accent) } else null
        }

        fun start() {
            stop()
            failed = false
            shown = false
            note.text = channel.optString("name") + "\n" + Tongue.say("Loading…")
            note.visibility = View.VISIBLE
            val url = channel.optString("url")
            if (url.isEmpty()) return fail(null)
            val headers = channel.optJSONObject("headers") ?: JSONObject()
            val http = DefaultHttpDataSource.Factory()
                .setAllowCrossProtocolRedirects(true)
                .setDefaultRequestProperties(headers.keys().asSequence().associateWith { headers.getString(it) })
            headers.keys().asSequence().firstOrNull { it.equals("User-Agent", ignoreCase = true) }?.let { http.setUserAgent(headers.getString(it)) }
            val renderers = DefaultRenderersFactory(this@WallActivity)
                .setEnableDecoderFallback(true)
                .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            val exo = ExoPlayer.Builder(this@WallActivity, renderers)
                .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(this@WallActivity, RedirectMemoryDataSource.Factory(http))))
                .setLoadControl(DefaultLoadControl.Builder().setTargetBufferBytes(room()).build())
                .setDetachSurfaceTimeoutMs(700)
                .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), false)
                .build()
            // Several share what the TV can decode.
            exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                .setMaxVideoSize(1280, 720)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
            exo.volume = if (loud) 1f else 0f
            exo.addListener(this)
            exo.setVideoSurfaceView(surface)
            val item = MediaItem.Builder().setUri(url)
            if (asHls) item.setMimeType(MimeTypes.APPLICATION_M3U8)
            exo.setMediaItem(item.build())
            exo.playWhenReady = true
            exo.prepare()
            began = SystemClock.elapsedRealtime()
            player = exo
        }

        fun stop() {
            val old = player ?: return
            // First, because letting go can still report errors.
            player = null
            old.removeListener(this)
            old.release()
        }

        override fun onVideoSizeChanged(size: VideoSize) {
            if (size.height > 0) frame.setAspectRatio(size.width * size.pixelWidthHeightRatio / size.height)
        }

        override fun onRenderedFirstFrame() {
            shown = true
            note.visibility = View.GONE
        }

        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_ENDED) again(null)
        }

        override fun onPlayerError(error: PlaybackException) = again(error)

        /** Servers close a live connection now and then. One that breaks off at once is really over. */
        private fun again(error: PlaybackException?) {
            val exo = player ?: return
            when {
                error?.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW -> {
                    exo.seekToDefaultPosition()
                    exo.prepare()
                }
                error != null && !asHls && error.errorCode in PlayerActivity.UNREADABLE -> {
                    asHls = true
                    clock.post { if (player === exo) start() }
                }
                shown && SystemClock.elapsedRealtime() - began > RAN -> clock.post { if (player === exo) start() }
                else -> fail(error)
            }
        }

        private fun fail(error: PlaybackException?) {
            failed = true
            clock.post { if (failed) stop() }
            val many = error?.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
                error?.errorCode == PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED
            val why = if (many && tiles.size > 1) "This TV can't play this many at once" else "This channel doesn't play now"
            note.text = channel.optString("name") + "\n" + Tongue.say(why) + "\n" + Tongue.say("Press OK to try again")
            note.visibility = View.VISIBLE
        }
    }

    /** Implemented in `wall.rs`. */
    private external fun act(what: Int, tile: Int)

    companion object {
        private const val HEARD = "heard"
        // Keep these in step with `wall.rs`.
        private const val LARGE = 0
        private const val AWAY = 1
        private const val TOLD = 4_000L
        private const val RAN = 10_000L
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        private val OK = setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A)

        fun open(context: Context, request: String) =
            context.startActivity(Intent(context, WallActivity::class.java).putExtra(PlayerActivity.REQUEST, request))

        /** How many pictures of 16:9 beside each other make them the largest, as in `wall.rs`. */
        fun columns(count: Int, width: Int, height: Int): Int = (maxOf(1, count) downTo 1).maxByOrNull { columns ->
            val rows = (count + columns - 1) / columns
            minOf(width.toFloat() / columns, height.toFloat() / maxOf(1, rows) * 16 / 9)
        } ?: 1

        init {
            System.loadLibrary("nuvio_max")
        }
    }
}
