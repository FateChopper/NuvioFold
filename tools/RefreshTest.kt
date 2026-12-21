// SPDX-License-Identifier: GPL-3.0-only
package com.nuvio.app

// Minimal Android test doubles. The JVM test compiles the real refresh controller
// against these types and advances its clock without needing a specific handset.
class Display(var mode: Mode, var supportedModes: Array<Mode>, var displayId: Int = 0) {
    var isValid = true
    var arr = false
    var supportedRefreshRates = floatArrayOf()
    fun hasArrSupport(): Boolean {
        check(Build.VERSION.SDK_INT >= 36)
        return arr
    }
    val refreshRate: Float get() = mode.refreshRate
    data class Mode(val physicalWidth: Int, val physicalHeight: Int, val refreshRate: Float)
    companion object { const val INVALID_DISPLAY = -1 }
}
class DisplayManager {
    interface DisplayListener {
        fun onDisplayAdded(id: Int)
        fun onDisplayRemoved(id: Int)
        fun onDisplayChanged(id: Int)
    }
    var listener: DisplayListener? = null
    fun registerDisplayListener(l: DisplayListener, handler: Handler) { check(listener == null); listener = l }
    fun unregisterDisplayListener(l: DisplayListener) { check(listener === l); listener = null }
}
object SystemClock {
    var tick = 0L
    fun uptimeMillis() = tick
}
object Looper { fun getMainLooper() = this }
class Handler(looper: Looper) {
    companion object {
        val queue = mutableMapOf<Runnable, Long>()
        fun advance(ms: Long) {
            SystemClock.tick += ms
            for ((r, whenDue) in queue.toMap()) if (whenDue <= SystemClock.tick) {
                queue.remove(r)
                r.run()
            }
        }
    }
    fun postDelayed(r: Runnable, delay: Long) = postAtTime(r, SystemClock.tick + delay)
    fun post(r: Runnable) = postAtTime(r, SystemClock.tick)
    fun postAtTime(r: Runnable, time: Long) { check(r !in queue); queue[r] = time }
    fun removeCallbacks(r: Runnable) { queue.remove(r) }
}
class PowerManager {
    companion object { const val ACTION_POWER_SAVE_MODE_CHANGED = "power" }
    var isPowerSaveMode = false
}
class SharedPreferences {
    fun interface OnSharedPreferenceChangeListener {
        fun change(prefs: SharedPreferences, key: String?)
    }
    var boost = true
    var automatic = false
    var solid = false
    var listener: OnSharedPreferenceChangeListener? = null
    fun registerOnSharedPreferenceChangeListener(l: OnSharedPreferenceChangeListener) { listener = l }
    fun unregisterOnSharedPreferenceChangeListener(l: OnSharedPreferenceChangeListener) { check(listener === l); listener = null }
    fun getBoolean(key: String, default: Boolean) = when (key) {
        "boost" -> boost
        "automatic" -> automatic
        "solid" -> solid
        else -> default
    }
}
class Intent
class IntentFilter(val action: String)
abstract class BroadcastReceiver { abstract fun onReceive(context: Context, intent: Intent) }
open class Context {
    companion object {
        const val POWER_SERVICE = "power"
        const val DISPLAY_SERVICE = "display"
        const val MODE_PRIVATE = 0
    }
}
object ContextCompat {
    const val RECEIVER_NOT_EXPORTED = 4
    fun registerReceiver(a: Activity, r: BroadcastReceiver, filter: IntentFilter, flags: Int) {
        check(a.receiver == null && flags == RECEIVER_NOT_EXPORTED)
        a.receiver = r
    }
}
object FoldOptions { var reduced = false; var animationRate = 0f }
object ValueAnimator {
    var enabled = true
    fun areAnimatorsEnabled(): Boolean {
        check(Build.VERSION.SDK_INT >= 26)
        return enabled
    }
}
class ViewTreeObserver {
    fun interface OnPreDrawListener { fun onPreDraw(): Boolean }
    var isAlive = true
    var listener: OnPreDrawListener? = null
    fun addOnPreDrawListener(l: OnPreDrawListener) {
        check(isAlive && listener == null)
        listener = l
    }
    fun removeOnPreDrawListener(l: OnPreDrawListener) {
        check(isAlive && listener === l)
        listener = null
    }
    fun draw() { check(listener?.onPreDraw() != false) }
}
object Build { object VERSION { var SDK_INT = 35 } }
class FrameMetrics(private val ns: Long, private val budget: Long, private val first: Boolean = false) {
    companion object { const val DEADLINE = 1; const val FIRST_DRAW_FRAME = 2; const val TOTAL_DURATION = 3 }
    fun getMetric(which: Int) = when (which) {
        DEADLINE -> budget
        FIRST_DRAW_FRAME -> if (first) 1L else 0L
        TOTAL_DURATION -> ns
        else -> -1L
    }
}
class Window {
    var isHardwareAccelerated = true
    val viewTreeObserver = ViewTreeObserver()
    fun interface OnFrameMetricsAvailableListener {
        fun frame(window: Window, metrics: FrameMetrics, dropped: Int)
    }
    var observer: OnFrameMetricsAvailableListener? = null
    fun addOnFrameMetricsAvailableListener(listener: OnFrameMetricsAvailableListener, handler: Handler) {
        check(observer == null); observer = listener
    }
    fun removeOnFrameMetricsAvailableListener(listener: OnFrameMetricsAvailableListener) {
        check(observer === listener); observer = null
    }
    class Attributes(var preferredDisplayModeId: Int = 0, var preferredRefreshRate: Float = 0f)
    var writes = 0
    var attributes = Attributes()
        set(value) { field = value; writes++ }
    val decorView get() = this
    var display: Display? = null
}
class Activity : Context() {
    val window = Window()
    val prefs = SharedPreferences()
    val power = PowerManager()
    val screens = DisplayManager()
    var receiver: BroadcastReceiver? = null
    var isInPictureInPictureMode = false
    var focus = true
    fun hasWindowFocus() = focus
    fun getSharedPreferences(name: String, mode: Int) = prefs
    fun getSystemService(name: String): Any = if (name == POWER_SERVICE) power else screens
    fun unregisterReceiver(r: BroadcastReceiver) { check(receiver === r); receiver = null }
}

fun main() {
    testEffectsLifecycle()
    testActiveMotion()
    testFoldTransitions()
    fun mode(hz: Float, w: Int = 1080) = Display.Mode(w, 2400, hz)
    fun best(vararg hz: Int) = browsingRate(1080, 2400, hz.map { mode(it.toFloat()) }.toTypedArray())
    check(best() == 0f && best(60) == 0f && best(48,60,144) == 0f)
    check(best(60,90) == 90f && best(120,90,144) == 120f)
    check(browsingRate(1080,2400,arrayOf(mode(120f,1440), mode(90f))) == 90f)
    check(browsingRate(1080,2400,arrayOf(mode(119.88f))) == 119.88f)
    val rates = floatArrayOf(Float.NaN, 60f, 90f, 120f, 144f)
    check(browsingRate(1080,2400,arrayOf(mode(144f)),rates) == 120f)
    check(browsingRate(1080,2400,arrayOf(mode(60f),mode(144f,1440)),rates) == 0f)
    check(browsingRate(1080,2400,arrayOf(mode(144f)),floatArrayOf(90f)) == 90f)
    val a = Activity()
    val view = a.window
    val screen = Display(mode(60f), arrayOf(mode(60f),mode(120f)))
    view.display = screen
    val manager = AdaptiveRefresh(a)
    var checks = 0
    fun expect(hz: Int) {
        val actual = view.attributes.preferredRefreshRate
        check(actual == hz.toFloat()) { "Check $checks expected $hz got $actual" }
        checks++
    }
    manager.interaction(); expect(0)
    manager.resume(); manager.resume(); expect(120)
    Handler.advance(1000)
    repeat(240) { manager.interaction() }
    check(view.writes == 1 && Handler.queue.size == 1)
    Handler.advance(1399); expect(120)
    Handler.advance(1); expect(0)
    manager.interaction(); expect(120)
    manager.startPlayer(); manager.interaction(); expect(0)
    manager.startPlayer(); manager.finishPlayer(); expect(0)
    manager.finishPlayer(); expect(120)
    a.power.isPowerSaveMode = true
    a.receiver!!.onReceive(a,Intent()); manager.interaction(); expect(0)
    a.power.isPowerSaveMode = false
    a.receiver!!.onReceive(a,Intent()); expect(120)
    a.prefs.boost = false
    a.prefs.listener!!.change(a.prefs,"boost"); manager.interaction(); expect(0)
    a.prefs.boost = true
    a.prefs.listener!!.change(a.prefs,"boost"); expect(120)
    a.focus = false; manager.focusChanged(false); manager.interaction(); expect(0)
    a.focus = true; a.isInPictureInPictureMode = true
    manager.focusChanged(true); expect(0)
    a.isInPictureInPictureMode = false; manager.interaction(); expect(120)
    screen.supportedModes = arrayOf(mode(90f),mode(60f))
    a.screens.listener!!.onDisplayChanged(0); expect(90)
    screen.supportedModes = arrayOf(mode(60f))
    manager.refreshDisplay(); manager.interaction(); expect(0)
    view.display = Display(mode(60f),arrayOf(mode(120f)),1)
    view.attributes.preferredDisplayModeId = 2
    manager.refreshDisplay(); manager.interaction(); expect(0)
    view.attributes.preferredDisplayModeId = 0
    view.attributes.preferredRefreshRate = 24f
    manager.interaction(); expect(24)
    view.attributes.preferredRefreshRate = 0f
    manager.interaction(); expect(120)
    view.attributes.preferredRefreshRate = 30f
    manager.pause(); manager.pause(); expect(30)
    check(Handler.queue.isEmpty() && a.receiver == null && a.prefs.listener == null && a.screens.listener == null)
    println("Refresh controller passed $checks state checks plus mode selection, lifecycle cleanup and touch coalescing")
}

private fun testActiveMotion() {
    val a = Activity()
    val w = a.window
    val tree = w.viewTreeObserver
    val mode = Display.Mode(1840, 2208, 120f)
    w.display = Display(mode, arrayOf(mode))
    val r = AdaptiveRefresh(a)
    fun frame(ms: Long) { Handler.advance(ms); tree.draw() }
    r.resume()
    repeat(280) { frame(9) }
    check(w.writes == 1 && w.attributes.preferredRefreshRate == 120f)
    Handler.advance(320)
    check(w.writes == 2 && w.attributes.preferredRefreshRate == 0f)
    repeat(6) { frame(500) }
    repeat(4) { tree.draw() }
    check(w.writes == 2 && Handler.queue.isEmpty())
    frame(16)
    check(w.writes == 2 && Handler.queue.size == 1)
    Handler.advance(0)
    check(w.writes == 3 && w.attributes.preferredRefreshRate == 120f)
    Handler.advance(320)
    check(w.writes == 4 && Handler.queue.isEmpty())
    repeat(3) { frame(16) }
    a.focus = false
    r.focusChanged(false)
    check(tree.listener == null && Handler.queue.isEmpty())
    a.focus = true
    ValueAnimator.enabled = false
    r.focusChanged(true)
    check(tree.listener == null && w.attributes.preferredRefreshRate == 0f)
    ValueAnimator.enabled = true
    r.focusChanged(true)
    r.startPlayer()
    check(tree.listener == null && Handler.queue.isEmpty())
    check(w.attributes.preferredRefreshRate == 0f && FoldOptions.animationRate == 120f)
    w.attributes.preferredRefreshRate = 24f
    a.isInPictureInPictureMode = true
    r.pictureInPictureChanged(true)
    check(FoldOptions.animationRate == 0f)
    a.isInPictureInPictureMode = false
    r.pictureInPictureChanged(false)
    check(FoldOptions.animationRate == 120f && w.attributes.preferredRefreshRate == 24f)
    w.display = Display(mode, arrayOf(mode.copy(refreshRate = 90f)), 1)
    r.refreshDisplay()
    check(FoldOptions.animationRate == 90f)
    a.power.isPowerSaveMode = true
    a.receiver!!.onReceive(a, Intent())
    check(FoldOptions.animationRate == 0f && tree.listener == null)
    r.finishPlayer()
    r.pause()
    check(w.attributes.preferredRefreshRate == 24f && Handler.queue.isEmpty())
    // API 24/25 do not have ValueAnimator.areAnimatorsEnabled.
    Build.VERSION.SDK_INT = 24
    a.power.isPowerSaveMode = false
    w.attributes.preferredRefreshRate = 0f
    r.resume()
    check(w.attributes.preferredRefreshRate == 90f)
    r.pause()
    Build.VERSION.SDK_INT = 35
    check(tree.listener == null && Handler.queue.isEmpty())
    println("Long flings, automatic transitions, quiet frames, actuator cleanup and video control votes passed.")
}

private fun testFoldTransitions() {
    val device = Activity()
    val window = device.window
    val tree = window.viewTreeObserver
    val outer = Display.Mode(1080, 2400, 60f)
    val inner = Display.Mode(1840, 2208, 120f)
    val refresh = AdaptiveRefresh(device)
    window.display = Display(outer, arrayOf(outer))
    refresh.resume()
    check(window.writes == 0)
    window.display = Display(inner, arrayOf(inner), 1)
    refresh.onDisplayChanged(1)
    check(window.attributes.preferredRefreshRate == 120f && window.writes == 1)
    // Repeated notifications about the same display cannot hold it awake.
    Handler.advance(250)
    refresh.onDisplayChanged(1)
    Handler.advance(70)
    check(window.writes == 2 && Handler.queue.isEmpty())
    fun draw(ms: Long) { Handler.advance(ms); tree.draw() }
    draw(100); draw(0)
    check(Handler.queue.isEmpty())
    draw(8)
    check(window.writes == 2 && Handler.queue.size == 1)
    Handler.advance(0)
    check(window.attributes.preferredRefreshRate == 120f)
    // A system animation change does not need to wait for focus to change.
    ValueAnimator.enabled = false
    repeat(48) { draw(8); refresh.interaction() }
    check(window.attributes.preferredRefreshRate == 0f && Handler.queue.isEmpty())
    ValueAnimator.enabled = true
    draw(100); draw(33)
    check(Handler.queue.isEmpty())
    draw(33)
    check(Handler.queue.size == 1)
    Handler.advance(0)
    check(window.attributes.preferredRefreshRate == 120f)
    refresh.interaction()
    Handler.advance(300)
    window.display = Display(outer, arrayOf(outer, outer.copy(refreshRate = 90f)))
    refresh.onDisplayChanged(0)
    Handler.advance(1099)
    check(window.attributes.preferredRefreshRate == 90f)
    Handler.advance(1)
    check(window.attributes.preferredRefreshRate == 0f)
    window.display = null
    refresh.onDisplayRemoved(0)
    device.power.isPowerSaveMode = true
    device.receiver!!.onReceive(device, Intent())
    window.display = Display(inner, arrayOf(inner), 1)
    refresh.onDisplayAdded(1)
    check(window.attributes.preferredRefreshRate == 0f)
    refresh.pause()
    Build.VERSION.SDK_INT = 36
    device.power.isPowerSaveMode = false
    val fast = inner.copy(refreshRate = 144f)
    val adaptive = Display(fast, arrayOf(fast))
    adaptive.supportedRefreshRates = floatArrayOf(60f, 120f, 144f)
    window.display = adaptive
    refresh.resume()
    check(window.attributes.preferredRefreshRate == 0f)
    adaptive.arr = true
    refresh.onDisplayChanged(0)
    check(window.attributes.preferredRefreshRate == 120f)
    refresh.pause()
    Build.VERSION.SDK_INT = 35
    check(Handler.queue.isEmpty() && tree.listener == null)
    println("Cold motion, fold handoff, deadline preservation and live reduced motion checks passed.")
}

private fun testEffectsLifecycle() {
    val device = Activity()
    val screen = Display.Mode(1080, 2400, 120f)
    device.window.display = Display(screen, arrayOf(screen))
    device.prefs.automatic = true
    device.prefs.boost = false
    val refresh = AdaptiveRefresh(device)
    refresh.resume()
    refresh.touch(true)
    val observer = checkNotNull(device.window.observer)
    repeat(120) {
        Handler.advance(9)
        observer.frame(device.window, FrameMetrics(11_000_000, 8_333_333), 0)
    }
    Handler.advance(1600)
    check(!FoldOptions.reduced)
    refresh.touch(false)
    Handler.advance(1400)
    check(FoldOptions.reduced && device.window.observer == null)
    refresh.pause()
    Handler.advance(60_001)
    refresh.resume()
    check(!FoldOptions.reduced && device.window.observer != null)
    refresh.startPlayer()
    check(device.window.observer == null)
    refresh.finishPlayer()
    check(device.window.observer != null)
    device.power.isPowerSaveMode = true
    device.receiver!!.onReceive(device, Intent())
    check(FoldOptions.reduced && device.window.observer == null)
    device.prefs.automatic = false
    device.prefs.listener!!.change(device.prefs,"automatic")
    check(!FoldOptions.reduced && device.window.observer == null)
    device.power.isPowerSaveMode = false
    device.prefs.automatic = true
    device.prefs.solid = true
    device.prefs.listener!!.change(device.prefs,"solid")
    check(device.window.observer == null)
    refresh.pause()
    check(Handler.queue.isEmpty())
    println("Effect lifecycle, gesture, pause, player and preference checks passed.")
}
