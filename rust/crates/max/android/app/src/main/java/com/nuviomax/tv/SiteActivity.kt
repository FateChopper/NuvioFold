package com.nuviomax.tv

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject

/**
 * A page of YouTube, Twitch or Kick, as the site makes it. The arrows of the remote move a pointer over it, OK clicks,
 * and at the edges the page scrolls.
 */
class SiteActivity : Activity() {
    private lateinit var root: FrameLayout
    private lateinit var bar: LinearLayout
    private lateinit var title: TextView
    private lateinit var save: Key
    private lateinit var note: TextView
    private lateinit var pointer: Pointer
    private var page: WebView? = null
    private var video: View? = null
    private var videoGone: WebChromeClient.CustomViewCallback? = null
    private var site = ""
    private var start = ""
    private var accent = Color.WHITE
    private var font: Typeface? = null
    private var bold: Typeface? = null
    private val saved = mutableSetOf<String>()

    private val clock = Handler(Looper.getMainLooper())
    private val step = Runnable(::glide)
    private val hide = Runnable { pointer.animate().alpha(0f).setDuration(300) }
    private val held = mutableSetOf<Int>()
    private var since = 0L
    private var last = 0L
    private var pressed = 0L

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.decorView.setBackgroundColor(BACK)
        val request = JSONObject(intent.getStringExtra(PlayerActivity.REQUEST) ?: "{}")
        site = request.optString("site")
        start = request.optString("url")
        request.optJSONArray("saved")?.let { list -> for (at in 0 until list.length()) saved += list.optString(at) }
        val look = request.optJSONObject("loading") ?: JSONObject()
        accent = look.optInt("first", 0x46E0F5) or (0xFF shl 24)
        font = typeface(look.optString("font"))
        bold = typeface(look.optString("bold"))
        root = FrameLayout(this)
        setContentView(root)
        build()
        root.post { pointer.put(root.width / 2f, root.height / 2f) }
        // The site's own data belongs to whoever is watching.
        forgetOthers(request.optLong("profile")) { if (!isDestroyed) open(state?.getString(URL)?.takeIf { stays(start, it) } ?: start) }
    }

    override fun onResume() {
        super.onResume()
        page?.onResume()
        wake()
    }

    override fun onPause() {
        super.onPause()
        held.clear()
        clock.removeCallbacks(step)
        page?.onPause()
    }

    override fun onDestroy() {
        super.onDestroy()
        clock.removeCallbacksAndMessages(null)
        leaveVideo()
        close()
        CookieManager.getInstance().runCatching { flush() }
    }

    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        page?.url?.let { state.putString(URL, it) }
    }

    private fun build() {
        bar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(6), dp(20), dp(6))
        }
        title = words(site, 17f, bold).apply {
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(14), 0, dp(14), 0)
        }
        save = Key("favourite", "Save", ::toggle)
        bar.addView(Key("close", "Close", ::finish))
        bar.addView(Key("back", "Back") { if (page?.canGoBack() == true) page?.goBack() })
        bar.addView(Key("replay", "Load again", ::again))
        bar.addView(title, LinearLayout.LayoutParams(0, WRAP, 1f))
        bar.addView(save)
        root.addView(bar, FrameLayout.LayoutParams(MATCH, dp(BAR)))
        note = words("", 19f, font).apply {
            maxLines = 4
            gravity = Gravity.CENTER
        }
        root.addView(note, FrameLayout.LayoutParams(dp(620), WRAP, Gravity.CENTER))
        pointer = Pointer(this)
        root.addView(pointer, FrameLayout.LayoutParams(dp(34), dp(34)))
        told()
    }

    @SuppressLint("SetJavaScriptEnabled") // These sites are nothing without it, and no other site is opened here.
    private fun open(url: String) {
        close()
        say("Opening $site…")
        // The web view is an app of its own, which some TVs don't have, and which is away while it is updated.
        val made = runCatching { WebView(this) }.getOrNull() ?: return say("This TV has no web view, which these pages need.\nLook for \"Android System WebView\" in its app store.")
        made.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mediaPlaybackRequiresUserGesture = false
        }
        made.setBackgroundColor(BACK)
        made.webChromeClient = Chrome()
        made.webViewClient = Links()
        // The remote moves the pointer, so nothing on the page takes the arrows.
        made.isFocusableInTouchMode = true
        page = made
        root.addView(made, 0, FrameLayout.LayoutParams(MATCH, MATCH).apply { topMargin = dp(BAR) })
        made.loadUrl(url)
        wake()
    }

    private fun close() {
        val old = page ?: return
        page = null
        root.removeView(old)
        old.destroy()
    }

    private fun again() {
        val open = page ?: return open(start)
        say("")
        open.reload()
    }

    private fun say(text: String) {
        note.text = Tongue.say(text)
        note.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun toggle() {
        val url = page?.url ?: return
        val key = key(url)
        if (key.isEmpty()) return android.widget.Toast.makeText(this, "Open a video or a channel to save it", android.widget.Toast.LENGTH_SHORT).show()
        if (!saved.remove(key)) saved += key
        toggle(url, page?.title.orEmpty())
        told()
    }

    /** What the bar says about the page. */
    private fun told() {
        val name = page?.title?.removeSuffix(" - $site")?.trim().orEmpty()
        title.text = if (name.isEmpty() || name.startsWith("http")) site else name
        val key = page?.url?.let(::key).orEmpty()
        val isSaved = key in saved
        save.show(if (isSaved) "favourite-fill" else "favourite", if (isSaved) "Saved" else "Save")
        save.alpha = if (key.isEmpty()) 0.45f else 1f
    }

    // The remote

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        when (val key = event.keyCode) {
            in ARROWS -> {
                if (!down) {
                    held -= key
                } else if (held.add(key)) {
                    if (held.size == 1) {
                        since = SystemClock.uptimeMillis()
                        last = since - FRAME
                    }
                    clock.removeCallbacks(step)
                    glide()
                }
            }
            in OK -> if (down && event.repeatCount == 0) touch(MotionEvent.ACTION_DOWN) else if (!down) touch(MotionEvent.ACTION_UP)
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> if (!down) back()
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> if (down && event.repeatCount == 0) {
                // The largest one, because small ones beside it are ads and previews.
                page?.evaluateJavascript(
                    "(()=>{const v=[...document.querySelectorAll('video')].sort((a,b)=>b.clientWidth*b.clientHeight-a.clientWidth*a.clientHeight)[0];if(v){v.paused?v.play():v.pause()}})()",
                    null,
                )
            }
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> if (down) scroll(0f, 3f)
            KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> if (down) scroll(0f, -3f)
            // Letters of a keyboard, the volume and everything else.
            else -> return super.dispatchKeyEvent(event)
        }
        return true
    }

    private fun back() {
        when {
            video != null -> leaveVideo()
            page?.canGoBack() == true -> page?.goBack()
            else -> finish()
        }
    }

    /** Moves the pointer for as long as an arrow is down, slowly at first. */
    private fun glide() {
        if (held.isEmpty()) return
        val now = SystemClock.uptimeMillis()
        val passed = (now - last).coerceIn(1, 60) / 1000f
        last = now
        val speed = dp(SLOW) + (dp(FAST) - dp(SLOW)) * ((now - since) / 900f).coerceAtMost(1f)
        fun way(less: Int, more: Int) = (if (more in held) 1 else 0) - (if (less in held) 1 else 0)
        val across = way(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT) * speed * passed
        val along = way(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN) * speed * passed
        val (x, y) = pointer.at
        // Near the lower edge, and just below the bar, the page scrolls until it can't. Then the pointer goes on.
        val top = if (video == null) dp(BAR + EDGE).toFloat() else 0f
        val page = page
        val scrolls = video == null && page != null && y > dp(BAR)
        if (scrolls && along > 0 && y + along > root.height - dp(EDGE)) {
            scroll(0f, -passed * WHEEL)
            pointer.put(x + across, y)
        } else if (scrolls && along < 0 && y + along < top && page?.canScrollVertically(-1) == true) {
            scroll(0f, passed * WHEEL)
            pointer.put(x + across, y)
        } else {
            pointer.put(x + across, y + along)
        }
        send(MotionEvent.ACTION_HOVER_MOVE)
        if (pressed != 0L) touch(MotionEvent.ACTION_MOVE)
        wake()
        clock.postDelayed(step, FRAME)
    }

    /** Shows the pointer. Over a video that fills the screen it goes away by itself. */
    private fun wake() {
        clock.removeCallbacks(hide)
        pointer.animate().cancel()
        pointer.alpha = 1f
        if (video != null) clock.postDelayed(hide, REST)
    }

    private fun touch(action: Int) {
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) pressed = now else if (pressed == 0L) return
        val (x, y) = pointer.at
        val event = MotionEvent.obtain(pressed, now, action, x, y, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
        root.dispatchTouchEvent(event)
        event.recycle()
        if (action == MotionEvent.ACTION_UP) pressed = 0L
        pointer.press(pressed != 0L)
        wake()
    }

    private fun scroll(across: Float, along: Float) = send(MotionEvent.ACTION_SCROLL, across, along)

    /** Tells the page about a mouse at the place of the pointer. */
    private fun send(action: Int, across: Float = 0f, along: Float = 0f) {
        val now = SystemClock.uptimeMillis()
        val (left, top) = pointer.at
        val place = MotionEvent.PointerCoords().apply {
            x = left
            y = top
            setAxisValue(MotionEvent.AXIS_HSCROLL, across)
            setAxisValue(MotionEvent.AXIS_VSCROLL, along)
        }
        val kind = MotionEvent.PointerProperties().apply { toolType = MotionEvent.TOOL_TYPE_MOUSE }
        val event = MotionEvent.obtain(now, now, action, 1, arrayOf(kind), arrayOf(place), 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0)
        root.dispatchGenericMotionEvent(event)
        event.recycle()
    }

    // The page

    private inner class Links : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (!request.isForMainFrame || stays(start, request.url.toString())) return false
            // Only what someone clicked leaves the app, never what a page opens by itself.
            if (request.hasGesture() && request.url.scheme in setOf("http", "https")) {
                val opened = runCatching { startActivity(Intent(Intent.ACTION_VIEW, request.url)) }
                if (opened.isFailure) android.widget.Toast.makeText(this@SiteActivity, "This TV has no browser for that link", android.widget.Toast.LENGTH_SHORT).show()
            }
            return true
        }

        override fun onPageStarted(view: WebView, url: String, icon: Bitmap?) = told()

        override fun onPageCommitVisible(view: WebView, url: String) = say("")

        /** Also called when the site moves on without loading a page. */
        override fun doUpdateVisitedHistory(view: WebView, url: String, again: Boolean) = told()

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) say("$site can't be reached.\nCheck the connection and load it again.")
        }

        /** Android ends the page when memory is short. The app would go with it otherwise. */
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            val url = view.url?.takeIf { stays(start, it) } ?: start
            leaveVideo()
            close()
            start = url
            say("This TV ran out of memory for the page.\nLoad it again to go on.")
            return true
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onReceivedTitle(view: WebView, title: String?) = told()

        /** These sites need neither a camera nor a microphone. */
        override fun onPermissionRequest(request: PermissionRequest) {
            val video = PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID
            if (video in request.resources) request.grant(arrayOf(video)) else request.deny()
        }

        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            if (video != null) return callback.onCustomViewHidden()
            video = view
            videoGone = callback
            view.setBackgroundColor(Color.BLACK)
            root.addView(view, root.indexOfChild(pointer), FrameLayout.LayoutParams(MATCH, MATCH))
            bar.visibility = View.INVISIBLE
            wake()
        }

        override fun onHideCustomView() = leaveVideo()
    }

    private fun leaveVideo() {
        val view = video ?: return
        video = null
        root.removeView(view)
        bar.visibility = View.VISIBLE
        videoGone?.onCustomViewHidden()
        videoGone = null
        wake()
    }

    /** Clears what the sites know when someone else watches than last time. */
    private fun forgetOthers(profile: Long, then: () -> Unit) {
        val known = getSharedPreferences("sites", MODE_PRIVATE)
        val before = known.getLong("profile", profile)
        if (before == profile) {
            known.edit().putLong("profile", profile).apply()
            return then()
        }
        runCatching {
            WebStorage.getInstance().deleteAllData()
            WebView(this).run {
                clearCache(true)
                destroy()
            }
            CookieManager.getInstance().run {
                removeAllCookies {
                    flush()
                    known.edit().putLong("profile", profile).apply()
                    then()
                }
            }
        }.onFailure { say("This TV has no web view, which these pages need.") }
    }

    // How it looks

    private fun dp(size: Int) = (size * resources.displayMetrics.density).toInt()

    private fun typeface(file: String) = file.takeIf { it.isNotEmpty() }?.let { runCatching { Typeface.createFromFile(it) }.getOrNull() }

    private fun words(text: String, size: Float, face: Typeface?) = TextView(this).apply {
        this.text = text
        typeface = face
        maxLines = 1
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, size)
    }

    /** A button of the bar: an icon with its name. */
    private inner class Key(icon: String, name: String, private val act: () -> Unit) : LinearLayout(this) {
        private val sign = Sign(icon)
        private val label = words(Tongue.say(name), 15f, bold)

        init {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(7), dp(14), dp(7))
            addView(sign, LayoutParams(dp(20), dp(20)))
            addView(label, LayoutParams(WRAP, WRAP).apply { leftMargin = dp(7) })
            setOnClickListener { act() }
            setOnHoverListener { _, event ->
                light(event.action != MotionEvent.ACTION_HOVER_EXIT)
                false
            }
        }

        private fun light(on: Boolean) {
            background = if (on) GradientDrawable().apply { setColor(0x33FFFFFF); cornerRadius = dp(20).toFloat() } else null
        }

        fun show(icon: String, name: String) {
            sign.icon = Icon(assets, icon)
            sign.invalidate()
            label.text = Tongue.say(name)
        }
    }

    private inner class Sign(name: String) : View(this) {
        var icon = Icon(assets, name)
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

        override fun onDraw(canvas: Canvas) = icon.draw(canvas, paint, width / 2f, height / 2f, width.toFloat())
    }

    /** An arrow, with its tip at [at]. */
    private inner class Pointer(context: Context) : View(context) {
        val at get() = Pair(translationX + TIP, translationY + TIP)
        private val shape = Path().apply {
            moveTo(0f, 0f)
            lineTo(0f, 20f)
            lineTo(5.4f, 15.4f)
            lineTo(9f, 23f)
            lineTo(12.6f, 21.4f)
            lineTo(9.1f, 14f)
            lineTo(16f, 13.6f)
            close()
        }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeJoin = Paint.Join.ROUND }
        private var down = false

        fun put(x: Float, y: Float) {
            translationX = x.coerceIn(0f, maxOf(0f, root.width - 1f)) - TIP
            translationY = y.coerceIn(0f, maxOf(0f, root.height - 1f)) - TIP
        }

        fun press(on: Boolean) {
            down = on
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val size = resources.displayMetrics.density * 1.25f
            canvas.translate(TIP, TIP)
            canvas.scale(size, size)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2.6f
            paint.color = 0xE0101014.toInt()
            canvas.drawPath(shape, paint)
            paint.style = Paint.Style.FILL
            paint.color = if (down) accent else Color.WHITE
            canvas.drawPath(shape, paint)
        }
    }

    // Implemented in `sites/android.rs`.
    private external fun stays(home: String, url: String): Boolean
    private external fun key(url: String): String
    private external fun toggle(url: String, title: String)

    companion object {
        private const val URL = "url"
        private const val BAR = 52
        private const val EDGE = 24
        private const val TIP = 4f
        /** How fast the pointer is at first and later, in dp a second, and how fast the page scrolls. */
        private const val SLOW = 190
        private const val FAST = 780
        private const val WHEEL = 9f
        private const val FRAME = 16L
        private const val REST = 3_000L
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        private val BACK = 0xFF0C0B10.toInt()
        private val ARROWS = setOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN)
        private val OK = setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_BUTTON_A)

        fun open(context: Context, request: String) =
            context.startActivity(Intent(context, SiteActivity::class.java).putExtra(PlayerActivity.REQUEST, request))

        init {
            System.loadLibrary("nuvio_max")
        }
    }
}
