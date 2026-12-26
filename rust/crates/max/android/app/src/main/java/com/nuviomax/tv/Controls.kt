package com.nuviomax.tv

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.text.format.DateFormat
import android.util.AttributeSet
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import java.util.Date
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** A line of the panel. Left and Right call [step], OK calls [press]. */
class Row(
    val title: String,
    val value: String = "",
    val chosen: Boolean = false,
    val step: ((forward: Boolean) -> Unit)? = null,
    val press: (() -> Unit)? = null,
)

enum class Panel(val title: String, val tool: Int) {
    Audio("Audio", 4),
    Subtitles("Subtitles", 5),
    Speed("Speed", 6),
    Episodes("Episodes", 7),
    More("Playback", 9),
    Chapters("Chapters", 9),
    Info("About this video", 9),
    Party("Watch together", 9),
    Languages("Translate to", 5),
    Look("Look up a word", 5),
    Meaning("Meaning", 5),
    Still("Are you still watching?", 1),
}

/** What the controls show and steer. */
interface Stage {
    val position: Long
    val duration: Long
    val buffered: Long
    val running: Boolean
    /** How far one press jumps, in milliseconds. */
    val jump: Long
    /** Where the chapters start. */
    val marks: List<Long>
    /** The name of the chapter at a moment, or nothing. */
    fun chapter(at: Long): String
    /** The button above the bar, or nothing. */
    val offer: String
    /** Whether a pause shows [Controls.scene] once the controls are gone. */
    val tellsPause: Boolean
    fun toggle()
    /** Goes on after a word was looked up. */
    fun answered()
    fun seek(position: Long)
    /** Plays at another speed. False when that isn't allowed. */
    fun hurry(speed: Float): Boolean
    /** Opens the video in another app and answers whether there is one. Null where others can't reach it. */
    val outside: (() -> Boolean)?
    /** Who watches along, in a few words, or null where nobody can. */
    val company: String?
    fun people(): List<JSONObject>
    fun accept()
    fun next()
    /** The channel before this one. */
    fun previous()
    fun streams()
    fun rows(panel: Panel): List<Row>
    fun leave()
    /** Someone holds the remote. */
    fun touched()
}

private const val ROWS = 8
private const val HIDE_AFTER = 4500L
private const val INK = 0xFF0C0A12.toInt()

/** How long a press sinks and springs back, in milliseconds. The desktop's buttons take the same time. */
private const val SINK = 90L
private const val SPRING = 420L

/**
 * The player's controls for a remote. Everything is drawn here, so that the highlight can glide between
 * buttons and rows instead of jumping. The same buttons, glass and panels as `ui/desktop/film.slint`.
 */
class Controls(context: Context, attributes: AttributeSet) : View(context, attributes) {
    /** Moves towards its target, quickly at first. The pace stays the same on slow and fast TVs. */
    private inner class Glide(private val pace: Float = 16f) {
        var at = 0f
        var to = 0f

        fun jump(value: Float) {
            at = value
            to = value
        }

        fun move(seconds: Float, near: Float): Boolean {
            val left = to - at
            if (still || abs(left) < near) {
                at = to
                return false
            }
            at += left * (1 - exp(-seconds * pace))
            return true
        }
    }

    private enum class Zone { Bar, Tools, Panel, Offer }

    private class Tool(val icon: String, val name: String)

    lateinit var stage: Stage
    var title = ""
    var subtitle = ""
    var hasNext = false
    var hasEpisodes = false
    var still = false
    /** A TV channel can't be wound, and Up and Down change it. */
    var live = false
    /** When the programme that is on starts and ends, by the clock. */
    var programme: LongRange? = null
    var accent = 0xFF46E0F5.toInt()

    /** Whether the bar and the buttons are up, so that subtitles make room. */
    var shown = false
        private set
    var panel: Panel? = null
        private set
    var onShown: (Boolean) -> Unit = {}
    /** Told from 0 to 1 how far the pause scene has come. */
    var onScene: (Float) -> Unit = {}
    private val scene = PauseScene(this)
    /** The film's own light, for the glass. Without it the glass is plain and dark. */
    var light: FilmLight? = null

    private var zone = Zone.Tools
    private var tool = 1
    private var row = 0
    private var top = 0
    private var rows = emptyList<Row>()
    private var active = 0L
    /** Where the viewer is seeking to, and when they last pressed. */
    private var target = -1L
    private var pressed = 0L
    private var offered = ""
    private var note = ""
    private var noteUntil = 0L

    private val fade = Glide(11f)
    private val bar = Glide()
    private val knob = Glide(20f)
    private val disc = Glide(20f)
    private val discSize = Glide(20f)
    private val discFade = Glide()
    private val slide = Glide(13f)
    private val highlight = Glide(22f)
    private val scroll = Glide(18f)
    private val tall = Glide(15f)
    private val button = Glide(13f)
    private val buttonFocus = Glide()
    private val noteFade = Glide()
    /** What the party says all the time, such as whom it waits for. */
    var party = ""
    private var heard = ""
    private var heardUntil = 0L
    private var pill = ""
    private val pillFade = Glide()
    private val sceneFade = Glide(4f)
    private var last = 0L
    /** 1 when the big button shows what starts the film. */
    private val morph = Glide(15f)
    /** How far the arrows around the seconds have turned. */
    private val turnBack = Glide(7f)
    private val turnOn = Glide(7f)
    /** When OK was last pressed. What is highlighted sinks and springs back. */
    private var kicked = 0L
    /** Where the button is that the panel grows out of. */
    private var anchor = 0f

    private val tools = listOf(
        Tool("turn-back", "Back"), Tool("pause", "Pause"), Tool("turn-on", "Forward"), Tool("next", "Next episode"),
        Tool("audio", "Audio"), Tool("subs", "Subtitles"), Tool("speed", "Speed"), Tool("episodes", "Episodes"),
        Tool("streams", "Other streams"), Tool("settings", "Playback"),
    )
    private val icons = (tools.map { it.icon } + "check").associateWith { Icon(context.assets, it) }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val glyphs = Paint(Paint.ANTI_ALIAS_FLAG)
    private val words = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    var plain: Typeface = Typeface.DEFAULT
        private set
    var bold: Typeface = Typeface.DEFAULT_BOLD
        private set
    private val box = RectF()
    private val shape = Path()
    private var shadeTop: Shader? = null
    private var shadeBottom: Shader? = null
    private var rim: Shader? = null
    /** A 720th of the height. */
    private var u = 1f

    fun fonts(regular: String, strong: String) {
        fun load(name: String, other: Typeface) =
            runCatching { Typeface.createFromAsset(context.assets, name) }.getOrDefault(other)
        plain = load(regular, Typeface.DEFAULT)
        bold = load(strong, Typeface.DEFAULT_BOLD)
    }

    /** What a pause tells about the video. */
    fun describe(logo: Bitmap?, facts: String, about: String) = scene.describe(logo, title, subtitle.ifEmpty { facts }, about)

    /** For a new video. */
    fun reset() {
        shown = false
        panel = null
        target = -1
        zone = Zone.Tools
        tool = 1
        offered = ""
        for (glide in listOf(fade, slide, button, noteFade, pillFade, sceneFade)) glide.jump(0f)
        knob.jump(0f)
        light?.forget()
        invalidate()
    }

    fun show() {
        active = SystemClock.uptimeMillis()
        if (!shown) {
            shown = true
            onShown(true)
        }
        invalidate()
    }

    fun hide() {
        shown = false
        onShown(false)
        invalidate()
    }

    /** A short message in the middle, such as when the sleep timer ran out. */
    fun say(text: String) {
        note = Tongue.say(text)
        noteUntil = SystemClock.uptimeMillis() + 2500
        invalidate()
    }

    /** A message from the others, at the top. */
    fun hear(text: String) {
        heard = text
        heardUntil = SystemClock.uptimeMillis() + 3500
        invalidate()
    }

    fun open(next: Panel) {
        panel = next
        rows = stage.rows(next)
        if (width > 0) anchor = toolAt(next.tool)
        row = rows.indexOfFirst { it.chosen }.coerceAtLeast(0)
        top = 0
        follow()
        zone = Zone.Panel
        highlight.jump(row.toFloat())
        scroll.jump(top.toFloat())
        if (slide.at < 0.02f) tall.jump(min(ROWS, rows.size).toFloat())
        show()
    }

    fun close() {
        val was = panel ?: return
        if (was == Panel.Still) return stage.leave()
        if (was in listOf(Panel.Chapters, Panel.Info, Panel.Party)) {
            open(Panel.More)
            row = rows.indexOfFirst { it.title == was.title }.coerceAtLeast(0)
            follow()
            highlight.jump(row.toFloat())
            return scroll.jump(top.toFloat())
        }
        if (was == Panel.Languages) return open(Panel.Subtitles)
        if (was == Panel.Meaning) return open(Panel.Look)
        if (was == Panel.Look) stage.answered()
        panel = null
        zone = Zone.Tools
        tool = was.tool
        show()
    }

    /** Goes back to the video, for a choice after which nothing else is wanted. */
    fun dismiss() {
        panel = null
        zone = Zone.Tools
        tool = 1
        show()
    }

    /** A second passed, or something else changed. */
    fun refresh() {
        val now = SystemClock.uptimeMillis()
        panel?.let {
            rows = stage.rows(it)
            row = row.coerceIn(0, max(0, rows.size - 1))
            follow()
        }
        val givesWay = stage.running || stage.tellsPause
        if (shown && panel == null && givesWay && target < 0 && now - active > HIDE_AFTER) hide()
        val offer = stage.offer
        if (offer != offered && offer.isNotEmpty() && panel == null && !shown) zone = Zone.Offer
        if (offer.isEmpty() && zone == Zone.Offer) zone = Zone.Tools
        offered = offer
        invalidate()
    }

    private fun follow() {
        if (row < top) top = row
        if (row >= top + ROWS) top = row - ROWS + 1
        top = top.coerceIn(0, max(0, rows.size - ROWS))
    }

    private fun usable(index: Int) = when (index) {
        !in tools.indices -> false
        0, 2, 6, 8 -> !live
        3 -> hasNext
        7 -> hasEpisodes
        else -> true
    }

    private fun name(index: Int) = when {
        index == 0 -> "${stage.jump / 1000} seconds back"
        index == 2 -> "${stage.jump / 1000} seconds on"
        live && index == 3 -> "Next channel"
        live && index == 7 -> "Channels"
        else -> tools[index].name
    }.let(Tongue::say)

    private fun name(panel: Panel) = Tongue.say(if (live && panel == Panel.Episodes) "Channels" else panel.title)

    /** Answers the remote. Back is handled when the button comes up, or the screen behind gets it too. */
    fun key(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE) {
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) back()
            return true
        }
        val again = event.repeatCount > 0
        val known = code in KNOWN
        if (event.action != KeyEvent.ACTION_DOWN || !known) return known
        stage.touched()
        if (!again && code in PRESSES) kicked = SystemClock.uptimeMillis()
        when (code) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE -> if (!again) toggle()
            KeyEvent.KEYCODE_MEDIA_PLAY -> if (!stage.running) toggle()
            KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP -> if (stage.running) toggle()
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> seekBy(stage.jump * 3)
            KeyEvent.KEYCODE_MEDIA_REWIND -> seekBy(-stage.jump * 3)
            KeyEvent.KEYCODE_MEDIA_NEXT -> if (hasNext && !again) stage.next()
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> if (!live) stage.seek(0) else if (!again) stage.previous()
            KeyEvent.KEYCODE_CHANNEL_UP -> if (live && !again) stage.next()
            KeyEvent.KEYCODE_CHANNEL_DOWN -> if (live && !again) stage.previous()
            KeyEvent.KEYCODE_GUIDE -> if (hasEpisodes) open(Panel.Episodes)
            KeyEvent.KEYCODE_CAPTIONS -> open(Panel.Subtitles)
            KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK -> open(Panel.Audio)
            KeyEvent.KEYCODE_INFO -> open(Panel.Info)
            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_SETTINGS -> open(Panel.More)
            else -> move(code, again)
        }
        invalidate()
        return true
    }

    private fun back() {
        when {
            panel != null -> close()
            target >= 0 -> target = -1
            shown && stage.running -> hide()
            else -> stage.leave()
        }
        invalidate()
    }

    private fun move(code: Int, again: Boolean) {
        val ok = code !in ARROWS
        if (ok && again) return
        val side = when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> -1
            KeyEvent.KEYCODE_DPAD_RIGHT -> 1
            else -> 0
        }
        if (panel != null) return inPanel(code, ok, side)
        if (!shown) {
            when {
                ok && zone == Zone.Offer -> stage.accept()
                ok -> {
                    zone = Zone.Tools
                    tool = 1
                    toggle()
                }
                live && side == 0 -> if (!again) if (code == KeyEvent.KEYCODE_DPAD_UP) stage.next() else stage.previous()
                live -> open(if (hasEpisodes) Panel.Episodes else Panel.More)
                side != 0 -> {
                    zone = Zone.Bar
                    seekBy(side * stage.jump)
                }
                else -> {
                    if (zone == Zone.Offer && offered.isEmpty() || zone != Zone.Offer) {
                        zone = Zone.Tools
                        tool = 1
                    }
                    show()
                }
            }
            return
        }
        show()
        when (zone) {
            Zone.Bar -> when {
                // Holding the button moves faster.
                side != 0 -> seekBy(side * stage.jump * if (again) 3 else 1)
                ok -> if (target >= 0) land() else toggle()
                code == KeyEvent.KEYCODE_DPAD_DOWN -> zone = Zone.Tools
                offered.isNotEmpty() -> zone = Zone.Offer
            }
            Zone.Tools -> when {
                side != 0 -> generateSequence(tool + side) { it + side }.takeWhile { it in tools.indices }.firstOrNull(::usable)?.let { tool = it }
                ok -> use()
                code == KeyEvent.KEYCODE_DPAD_UP -> if (live) hide() else zone = Zone.Bar
            }
            Zone.Offer -> when {
                ok -> stage.accept()
                code == KeyEvent.KEYCODE_DPAD_DOWN -> zone = Zone.Bar
            }
            Zone.Panel -> zone = Zone.Tools
        }
    }

    private fun inPanel(code: Int, ok: Boolean, side: Int) {
        val here = rows.getOrNull(row)
        when {
            code == KeyEvent.KEYCODE_DPAD_UP -> row = max(0, row - 1)
            code == KeyEvent.KEYCODE_DPAD_DOWN -> row = min(rows.size - 1, row + 1)
            ok && here?.press != null -> here.press.invoke()
            here?.step != null -> here.step.invoke(ok || side > 0)
            !ok && panel != Panel.Still -> return close()
        }
        panel?.let { rows = stage.rows(it) }
        follow()
        show()
    }

    private fun use() {
        when (tool) {
            0 -> seekBy(-stage.jump)
            1 -> toggle()
            2 -> seekBy(stage.jump)
            3 -> stage.next()
            8 -> stage.streams()
            else -> Panel.entries.firstOrNull { it.tool == tool }?.let(::open)
        }
    }

    private fun toggle() {
        stage.toggle()
        show()
    }

    private fun seekBy(by: Long) {
        val end = stage.duration
        if (end <= 0) return
        val from = if (target >= 0) target else stage.position
        target = (from + by).coerceIn(0, max(0, end - 1000))
        if (by < 0) turnBack.to -= 360 else turnOn.to += 360
        pressed = SystemClock.uptimeMillis()
        show()
    }

    private fun land() {
        if (target < 0) return
        stage.seek(target)
        knob.to = share(target)
        target = -1
    }

    /** How far the bar has come. */
    private fun place(): Float {
        val on = programme ?: return share(if (target >= 0) target else stage.position)
        return ((System.currentTimeMillis() - on.first).toFloat() / (on.last - on.first)).coerceIn(0f, 1f)
    }

    private fun share(at: Long) = if (stage.duration > 0) (at.toFloat() / stage.duration).coerceIn(0f, 1f) else 0f

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP) if (shown) toggle() else show()
        return true
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        u = height / 720f
        shadeTop = LinearGradient(0f, 0f, 0f, 170 * u, 0xC0000000.toInt(), 0, Shader.TileMode.CLAMP)
        shadeBottom = LinearGradient(0f, height - 330 * u, 0f, height.toFloat(), 0, 0xE0000000.toInt(), Shader.TileMode.CLAMP)
        rim = LinearGradient(0f, 0f, 0f, 64 * u, 0x73FFFFFF, 0x1FFFFFFF, Shader.TileMode.CLAMP)
    }

    // Drawing

    override fun onDraw(canvas: Canvas) {
        if (width == 0 || !::stage.isInitialized) return
        val now = SystemClock.uptimeMillis()
        // After a pause in drawing the first step is an ordinary one.
        val seconds = if (now - last > 100) 1 / 60f else (now - last) / 1000f
        last = now
        if (target >= 0 && now - pressed > 450) land()

        fade.to = if (shown) 1f else 0f
        bar.to = if (zone == Zone.Bar) 1f else 0f
        slide.to = if (panel != null) 1f else 0f
        button.to = if (offered.isNotEmpty() && panel == null) 1f else 0f
        buttonFocus.to = if (zone == Zone.Offer) 1f else 0f
        noteFade.to = if (now < noteUntil) 1f else 0f
        val tells = !shown && panel == null && !stage.running && stage.tellsPause
        sceneFade.to = if (tells) 1f else 0f
        // It comes slowly and leaves at once.
        if (!tells && sceneFade.at > 0.5f) sceneFade.jump(0.5f)
        val told = if (now < heardUntil) heard else party
        if (told.isNotEmpty()) pill = told
        pillFade.to = if (told.isEmpty()) 0f else 1f
        discFade.to = if (zone == Zone.Tools) 1f else 0f
        disc.to = toolAt(tool)
        discSize.to = if (tool == 1) 60f else 50f
        morph.to = if (stage.running) 0f else 1f
        if (discFade.at < 0.05f || fade.at < 0.05f) {
            disc.jump(disc.to)
            discSize.jump(discSize.to)
            morph.jump(morph.to)
        }
        highlight.to = row.toFloat()
        scroll.to = top.toFloat()
        if (panel != null) tall.to = min(ROWS, rows.size).toFloat()
        val place = place()
        knob.to = place
        if (fade.at < 0.05f) knob.jump(place)

        var moving = false
        for (glide in listOf(fade, bar, slide, button, buttonFocus, noteFade, pillFade, discFade, highlight, scroll, tall, sceneFade, morph)) moving = glide.move(seconds, 0.002f) || moving
        moving = knob.move(seconds, 0.0002f) || moving
        for (glide in listOf(disc, discSize)) moving = glide.move(seconds, 0.05f) || moving
        for (glide in listOf(turnBack, turnOn)) moving = glide.move(seconds, 0.5f) || moving
        moving = !still && now - kicked < SINK + SPRING || moving

        val glassy = fade.at > 0 || button.at > 0 || slide.at > 0 || noteFade.at > 0 || pillFade.at > 0
        if (glassy) light?.look(this, now)

        onScene(sceneFade.at)
        if (sceneFade.at > 0) scene.draw(canvas, sceneFade.at)
        if (fade.at > 0) drawBar(canvas, fade.at)
        if (button.at > 0) drawOffer(canvas, button.at)
        if (slide.at > 0) drawPanel(canvas, slide.at)
        if (noteFade.at > 0) drawNote(canvas, note, 330f, noteFade.at)
        if (pillFade.at > 0) drawNote(canvas, pill, 28f - 20 * (1 - pillFade.at), pillFade.at)
        // The bar creeps on by itself, which needs far fewer pictures.
        when {
            moving -> postInvalidateOnAnimation()
            target >= 0 -> postInvalidateDelayed(max(1L, pressed + 460 - now))
            note.isNotEmpty() && now < noteUntil -> postInvalidateDelayed(noteUntil - now + 1)
            now < heardUntil -> postInvalidateDelayed(min(heardUntil - now + 1, if (shown) 200L else 5000L))
            shown -> postInvalidateDelayed(if (stage.running) 200 else 1000)
            // The time on its clock.
            tells -> postInvalidateDelayed(5000)
        }
    }

    private fun toolAt(index: Int): Float {
        val left = (0..index).filter(::usable)
        // Play is in the middle of the screen.
        if (index <= 3) return width / u / 2 + (left.size - (0..1).count(::usable)) * 62
        val right = (index until tools.size).filter(::usable)
        return width / u - 48 - 38 - (right.size - 1) * 58
    }

    private fun glass(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float, corner: Float, alpha: Float) {
        box.set(left * u, top * u, right * u, bottom * u)
        val film = light?.shader
        paint.color = if (film == null) 0xD214121B.toInt() else Color.WHITE
        paint.shader = film
        paint.alpha = (paint.alpha * alpha).toInt()
        canvas.drawRoundRect(box, corner * u, corner * u, paint)
        paint.shader = null
        canvas.save()
        canvas.translate(0f, box.top)
        box.offset(0f, -box.top)
        val line = max(1f, 1.2f * u)
        box.inset(line / 2, line / 2)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = line
        paint.color = Color.WHITE
        paint.shader = rim
        paint.alpha = (255 * alpha).toInt()
        canvas.drawRoundRect(box, corner * u, corner * u, paint)
        paint.style = Paint.Style.FILL
        paint.shader = null
        canvas.restore()
    }

    private fun text(canvas: Canvas, text: String, x: Float, y: Float, size: Float, color: Int, alpha: Float, strong: Boolean = false, align: Paint.Align = Paint.Align.LEFT, room: Float = 0f) {
        words.typeface = if (strong) bold else plain
        words.textSize = size * u
        words.color = color
        words.alpha = (words.alpha * alpha).toInt()
        words.textAlign = align
        val fitting = if (room > 0) TextUtils.ellipsize(text, words, room * u, TextUtils.TruncateAt.END).toString() else text
        canvas.drawText(fitting, x * u, y * u, words)
    }

    private fun wide(text: String, size: Float, strong: Boolean): Float {
        words.typeface = if (strong) bold else plain
        words.textSize = size * u
        return words.measureText(text) / u
    }

    /** How large the pressed thing is at this moment: it sinks fast, and springs back a little too far. */
    private fun sunk(depth: Float): Float {
        val since = last - kicked
        if (still || since >= SINK + SPRING) return 1f
        if (since < SINK) return 1 - depth * sin(since / SINK.toFloat() * 1.5708f)
        val after = (since - SINK) / 1000f
        return 1 - depth * exp(-11 * after) * cos(17 * after)
    }

    /** Two bars that turn into a triangle, as `PlayMark` does on computers. */
    private fun drawMark(canvas: Canvas, x: Float, y: Float, size: Float) {
        val t = morph.at
        fun px(from: Float, to: Float) = (x + (from + (to - from) * t - 12) * size / 24) * u
        fun py(from: Float, to: Float) = (y + (from + (to - from) * t - 12) * size / 24) * u
        shape.rewind()
        shape.moveTo(px(6.9f, 8.2f), py(5.6f, 5.4f))
        shape.lineTo(px(9.7f, 13.6f), py(5.6f, 8.7f))
        shape.lineTo(px(9.7f, 13.6f), py(18.4f, 15.3f))
        shape.lineTo(px(6.9f, 8.2f), py(18.4f, 18.6f))
        shape.close()
        shape.moveTo(px(14.3f, 13.2f), py(5.6f, 8.46f))
        shape.lineTo(px(17.1f, 19f), py(5.6f, 12f))
        shape.lineTo(px(17.1f, 19f), py(18.4f, 12f))
        shape.lineTo(px(14.3f, 13.2f), py(18.4f, 15.54f))
        shape.close()
        glyphs.style = Paint.Style.FILL_AND_STROKE
        glyphs.strokeJoin = Paint.Join.ROUND
        glyphs.strokeWidth = size * 0.066f * u
        canvas.drawPath(shape, glyphs)
        glyphs.style = Paint.Style.FILL
    }

    /** A pane with a name, and perhaps a quieter word after it. */
    private fun drawTip(canvas: Canvas, x: Float, y: Float, name: String, more: String, alpha: Float) {
        val first = wide(name, 16f, true)
        val second = if (more.isEmpty()) 0f else min(wide(more, 16f, false), 320f) + 10
        val half = (first + second) / 2 + 17
        val middle = x.coerceIn(48 + half, max(48 + half, width / u - 48 - half))
        glass(canvas, middle - half, y - 60, middle + half, y - 22, 19f, alpha)
        text(canvas, name, middle - half + 17, y - 35.5f, 16f, Color.WHITE, alpha, true)
        if (more.isNotEmpty()) text(canvas, more, middle - half + 27 + first, y - 35.5f, 16f, 0xB8FFFFFF.toInt(), alpha, room = 320f)
    }

    private fun drawBar(canvas: Canvas, alpha: Float) {
        val w = width / u
        paint.color = Color.BLACK
        paint.alpha = (255 * alpha).toInt()
        paint.shader = shadeTop
        canvas.drawRect(0f, 0f, width.toFloat(), 170 * u, paint)
        paint.shader = shadeBottom
        canvas.drawRect(0f, height - 330 * u, width.toFloat(), height.toFloat(), paint)
        paint.shader = null
        // It rises into place.
        canvas.save()
        canvas.translate(0f, -(1 - alpha) * 14 * u)
        text(canvas, title, 48f, 64f, 27f, Color.WHITE, alpha, true, room = w - 330)
        if (subtitle.isNotEmpty()) text(canvas, subtitle, 48f, 90f, 15.5f, 0xD0FFFFFF.toInt(), alpha, room = w - 330)
        val clock = DateFormat.getTimeFormat(context)
        // A tall panel reaches up to here.
        val free = alpha * (1 - slide.at)
        text(canvas, clock.format(Date()), w - 48, 62f, 20f, Color.WHITE, free, true, Paint.Align.RIGHT)
        val left = stage.duration - stage.position
        if (stage.duration > 0) {
            text(canvas, Tongue.say("Ends at " + clock.format(Date(System.currentTimeMillis() + left))), w - 48, 88f, 14f, 0xB0FFFFFF.toInt(), free, align = Paint.Align.RIGHT)
        }
        canvas.restore()

        canvas.save()
        canvas.translate(0f, (1 - alpha) * 24 * u)
        val (from, to, y) = Triple(130f, w - 130, 578f)
        val at = if (target >= 0) target else stage.position
        val on = programme
        val (before, after) = when {
            on != null -> clock.format(Date(on.first)) to clock.format(Date(on.last))
            live -> Tongue.say("Live") to ""
            else -> time(at) to "-" + time(stage.duration - at)
        }
        text(canvas, before, 48f, y + 6, 16f, Color.WHITE, alpha, true)
        text(canvas, after, w - 48, y + 6, 16f, Color.WHITE, alpha, true, Paint.Align.RIGHT)
        // Without a guide there is nothing to measure.
        val bare = live && on == null
        val thick = 5 + 4 * bar.at
        val alpha = if (bare) 0f else alpha
        fun line(start: Float, end: Float, color: Int) {
            box.set(start * u, (y - thick / 2) * u, end * u, (y + thick / 2) * u)
            paint.color = color
            paint.alpha = (paint.alpha * alpha).toInt()
            canvas.drawRoundRect(box, thick * u, thick * u, paint)
        }
        val head = from + (to - from) * knob.at
        // The chapters are pieces of the line.
        val edges = listOf(from) + stage.marks.map { from + (to - from) * share(it) }.filter { it > from + 4 && it < to - 4 } + to
        for ((start, end) in edges.zipWithNext()) {
            val left = if (start > from) start + 3 else start
            if (end - left < 1) continue
            line(left, end, 0x47FFFFFF)
            val loaded = min(end, from + (to - from) * share(stage.buffered))
            if (loaded > left) line(left, loaded, 0x47FFFFFF)
            val seen = min(end, max(head, from + thick))
            if (seen > left) line(left, seen, accent)
        }
        if (bar.at > 0) {
            paint.color = accent
            paint.alpha = (70 * bar.at * alpha).toInt()
            canvas.drawCircle(head * u, y * u, 20 * bar.at * u, paint)
        }
        paint.color = Color.WHITE
        paint.alpha = (255 * alpha).toInt()
        canvas.drawCircle(head * u, y * u, (6 + 5 * bar.at) * u, paint)
        if (bar.at > 0.02f && !live) drawTip(canvas, head, y, time(at), stage.chapter(at), alpha * bar.at * (1 - slide.at))
        val focus = discFade.at * alpha
        if (focus > 0.02f && tool != 1) drawTip(canvas, disc.at, y, name(tool), "", focus * (1 - slide.at))
        canvas.restore()

        val middle = 646f
        // The islands come one after the other.
        val (playing, choosing) = listOf(0.12f, 0.24f).map { ((fade.at - it) / (1 - it)).coerceIn(0f, 1f) }
        fun low(index: Int) = middle + (1 - if (index <= 3) playing else choosing) * 34
        glass(canvas, toolAt((0..3).first(::usable)) - 40, low(0) - 34, toolAt((0..3).last(::usable)) + 40, low(0) + 34, 34f, playing)
        glass(canvas, toolAt(4) - 38, low(4) - 34, w - 48, low(4) + 34, 34f, choosing)
        paint.color = Color.WHITE
        paint.alpha = (46 * playing).toInt()
        canvas.drawCircle(toolAt(1) * u, low(1) * u, 27 * u, paint)
        val sunk = if (zone == Zone.Tools) sunk(0.14f) else 1f
        paint.color = Color.WHITE
        paint.alpha = (255 * focus).toInt()
        canvas.drawCircle(disc.at * u, low(tool) * u, discSize.at / 2 * sunk * u, paint)
        for ((index, item) in tools.withIndex()) {
            if (!usable(index)) continue
            val x = toolAt(index)
            // The icon turns dark as the highlight slides under it.
            val under = (1 - abs(disc.at - x) / 34).coerceIn(0f, 1f) * discFade.at
            val shade = (255 * (1 - under)).toInt()
            glyphs.color = Color.rgb(max(shade, 12), max(shade, 10), max(shade, 18))
            val shown = if (index <= 3) playing else choosing
            glyphs.alpha = (255 * shown).toInt()
            // An open panel keeps its button lit.
            if (slide.at > 0 && (panel?.tool ?: -1) == index && index != 1) {
                glyphs.color = accent
                glyphs.alpha = (255 * shown).toInt()
            }
            val size = if (index == tool) sunk else 1f
            val turned = when (index) {
                0 -> turnBack.at
                2 -> turnOn.at
                else -> null
            }
            if (index == 1) {
                drawMark(canvas, x, low(1), 34 * size)
                continue
            }
            canvas.save()
            if (turned != null) canvas.rotate(turned, x * u, low(index) * u)
            icons.getValue(item.icon).draw(canvas, glyphs, x * u, low(index) * u, (if (turned != null) 34 else 27) * size * u)
            canvas.restore()
            if (turned != null) text(canvas, "${stage.jump / 1000}", x, low(index) + 4.6f, 11.5f * size, glyphs.color, shown, true, Paint.Align.CENTER)
        }
    }

    private fun drawOffer(canvas: Canvas, alpha: Float) {
        val label = Tongue.say(offered.ifEmpty { return })
        val half = wide(label, 18f, true) / 2 + 28
        val x = width / u - 48 - half + (1 - alpha) * 30
        // Above the names of the buttons, or in the corner once those are gone.
        val y = 476f + (1 - fade.at) * 114
        val big = (1 + 0.05f * buttonFocus.at) * if (zone == Zone.Offer) sunk(0.08f) else 1f
        canvas.save()
        canvas.scale(big, big, x * u, y * u)
        glass(canvas, x - half, y - 27, x + half, y + 27, 27f, alpha)
        paint.color = Color.WHITE
        paint.alpha = (255 * alpha * buttonFocus.at).toInt()
        box.set((x - half) * u, (y - 27) * u, (x + half) * u, (y + 27) * u)
        canvas.drawRoundRect(box, 27 * u, 27 * u, paint)
        text(canvas, label, x, y + 6.5f, 18f, if (buttonFocus.at > 0.5f) INK else Color.WHITE, alpha, true, Paint.Align.CENTER)
        canvas.restore()
    }

    private fun drawPanel(canvas: Canvas, alpha: Float) {
        val wide = 470f
        // It grows out of its button.
        val left = (anchor - wide / 2).coerceIn(48f, width / u - 48 - wide)
        val bottom = 536f
        val high = tall.at * 50 + 84
        val start = bottom - high
        // Behind the glass everything steps back a little.
        paint.color = Color.BLACK
        paint.alpha = (50 * alpha).toInt()
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        canvas.save()
        val grown = 0.86f + 0.14f * alpha
        canvas.scale(grown, grown, anchor * u, (bottom + 40) * u)
        glass(canvas, left, start, left + wide, bottom, 30f, alpha)
        val name = panel?.let(::name) ?: lastTitle
        lastTitle = name
        text(canvas, name, left + 28, start + 43, 22f, Color.WHITE, alpha, true)
        canvas.save()
        canvas.clipRect(left * u, (start + 64) * u, (left + wide) * u, (bottom - 14) * u)
        val base = start + 66 - scroll.at * 50
        box.set((left + 12) * u, (base + highlight.at * 50) * u, (left + wide - 12) * u, (base + highlight.at * 50 + 48) * u)
        val sink = (1 - sunk(0.03f)) * box.width() / 2
        box.inset(sink, sink * box.height() / box.width())
        paint.color = Color.WHITE
        paint.alpha = (255 * alpha).toInt()
        canvas.drawRoundRect(box, 18 * u, 18 * u, paint)
        for (index in max(0, scroll.at.toInt() - 1)..min(rows.lastIndex, scroll.at.toInt() + ROWS + 1)) {
            val item = rows[index]
            val y = base + index * 50 + 30
            val dark = abs(highlight.at - index) < 0.5f
            val tick = if (item.chosen) 34f else 0f
            var room = wide - 60 - tick
            if (item.value.isNotEmpty()) {
                val own = Tongue.say(item.value)
                val arrows = item.step != null && dark
                val value = if (arrows) "‹  $own  ›" else own
                text(canvas, value, left + wide - 30 - tick, y, 15.5f, if (dark) INK else 0xB8FFFFFF.toInt(), alpha, dark, Paint.Align.RIGHT)
                room -= wide(value, 15.5f, dark) + 14
            }
            text(canvas, if (panel == Panel.Look) item.title else Tongue.say(item.title), left + 30, y, 16.5f, if (dark) INK else Color.WHITE, alpha, item.chosen || dark, room = room)
            if (item.chosen) {
                glyphs.color = if (dark) INK else accent
                glyphs.alpha = (255 * alpha).toInt()
                icons.getValue("check").draw(canvas, glyphs, (left + wide - 40) * u, (y - 6) * u, 22 * u)
            }
        }
        canvas.restore()
        canvas.restore()
    }

    private var lastTitle = ""

    private fun drawNote(canvas: Canvas, note: String, top: Float, alpha: Float) {
        val half = min(wide(note, 19f, true) / 2, 330f) + 30
        val x = width / u / 2
        glass(canvas, x - half, top, x + half, top + 60, 30f, alpha)
        text(canvas, note, x, top + 37, 19f, Color.WHITE, alpha, true, Paint.Align.CENTER, room = 660f)
    }

    companion object {
        private val ARROWS = KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT
        private val PRESSES = listOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A)
        private val KNOWN = ARROWS + PRESSES + listOf(
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE,
            KeyEvent.KEYCODE_MEDIA_STOP, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_NEXT,
            KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_CAPTIONS, KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK, KeyEvent.KEYCODE_INFO,
            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_SETTINGS, KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_CHANNEL_DOWN,
            KeyEvent.KEYCODE_GUIDE,
        )

        /** Such as 1:02:09. */
        fun time(milliseconds: Long): String {
            val all = max(0, milliseconds) / 1000
            val (hours, minutes, seconds) = Triple(all / 3600, all / 60 % 60, all % 60)
            return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds) else "%d:%02d".format(minutes, seconds)
        }
    }
}
