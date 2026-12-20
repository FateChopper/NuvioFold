// SPDX-License-Identifier: GPL-3.0-only
package com.nuvio.app

// Minimal Android test doubles. The JVM test compiles the real refresh controller
// against these types and advances its clock without needing a specific handset.
class Display(var mode: Mode, var supportedModes: Array<Mode>, var displayId: Int = 0) {
    var isValid = true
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
    var listener: OnSharedPreferenceChangeListener? = null
    fun registerOnSharedPreferenceChangeListener(l: OnSharedPreferenceChangeListener) { listener = l }
    fun unregisterOnSharedPreferenceChangeListener(l: OnSharedPreferenceChangeListener) { check(listener === l); listener = null }
    fun getBoolean(key: String, default: Boolean) = if (key == "boost") boost else default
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
class Window {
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
    fun mode(hz: Float, w: Int = 1080) = Display.Mode(w, 2400, hz)
    fun best(vararg hz: Int) = browsingRate(1080, 2400, hz.map { mode(it.toFloat()) }.toTypedArray())
    check(best() == 0f && best(60) == 0f && best(48,60,144) == 0f)
    check(best(60,90) == 90f && best(120,90,144) == 120f)
    check(browsingRate(1080,2400,arrayOf(mode(120f,1440), mode(90f))) == 90f)
    check(browsingRate(1080,2400,arrayOf(mode(119.88f))) == 119.88f)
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
