package com.nuviomax.tv

import android.app.NativeActivity
import android.content.ActivityNotFoundException
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageInstaller
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Build
import android.speech.RecognizerIntent
import android.text.format.DateFormat
import android.view.Display
import android.view.KeyEvent
import java.io.File
import java.io.IOException

/** Starts the Rust app, and does for it what only an Activity can. */
class MainActivity : NativeActivity() {
    /** Called from Rust. `request` is the JSON that `media3.rs` writes. */
    fun play(request: String) {
        startActivity(Intent(this, PlayerActivity::class.java).putExtra(PlayerActivity.REQUEST, request))
    }

    /** Called from Rust. `request` is the JSON that `wall.rs` writes. */
    fun wall(request: String) = WallActivity.open(this, request)

    /** Called from Rust. `request` is the JSON that `sites.rs` writes. */
    fun site(request: String) = SiteActivity.open(this, request)

    /** Called from Rust. `order` is the JSON that `speaker/android.rs` writes. */
    fun music(order: String) = MusicService.order(applicationContext, order)

    /** Called from Rust, to leave the app while its music goes on. */
    fun hide() = runOnUiThread { moveTaskToBack(true) }

    /** Called from Rust with a web address. Returns whether something could open it. */
    fun openPage(url: String): Boolean = try {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        true
    } catch (_: ActivityNotFoundException) {
        false
    }

    /** Called from Rust with a checked app file. Android then asks whether to install it. */
    fun install(path: String): Boolean = try {
        val installer = packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(packageName)
        installer.openSession(installer.createSession(params)).use { session ->
            val file = File(path)
            session.openWrite("app", 0, file.length()).use { out ->
                file.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val answer = Intent(this, InstallAnswer::class.java)
            val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or mutable
            session.commit(PendingIntent.getBroadcast(this, 0, answer, flags).intentSender)
        }
        true
    } catch (_: IOException) {
        false
    } catch (_: SecurityException) {
        false
    }

    /** Called from Rust. Whether the clock is set to say 8:15 PM and not 20:15. */
    fun halvesTheDay(): Boolean = !DateFormat.is24HourFormat(this)

    /** Called from Rust. Whether something here turns speech into words. */
    fun canListen(): Boolean = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).resolveActivity(packageManager) != null

    /** Called from Rust. 1 when the TV takes HDR10, HDR10+ or HLG, and 2 more for Dolby Vision. */
    fun hdrKinds(): Int {
        val display = getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY) ?: return 0
        val kinds = if (Build.VERSION.SDK_INT >= 34) {
            display.mode.supportedHdrTypes
        } else {
            @Suppress("DEPRECATION")
            display.hdrCapabilities?.supportedHdrTypes
        } ?: return 0
        val vision = Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION
        return (if (kinds.any { it != vision }) 1 else 0) + (if (vision in kinds) 2 else 0)
    }

    /** Called from Rust, on its own thread. */
    fun listen() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "Say a film, a series or a name")
        startActivityForResult(intent, LISTEN)
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        if (request != LISTEN || result != RESULT_OK) return
        data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let(::heard)
    }

    /** Written in Rust (`android.rs`). */
    private external fun heard(words: String)

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Game controllers and some remotes send their own OK and Back.
        val same = when (event.keyCode) {
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_NUMPAD_ENTER -> KeyEvent.KEYCODE_DPAD_CENTER
            KeyEvent.KEYCODE_BUTTON_B -> KeyEvent.KEYCODE_BACK
            else -> return super.dispatchKeyEvent(event)
        }
        return super.dispatchKeyEvent(KeyEvent(event.downTime, event.eventTime, event.action, same, event.repeatCount))
    }

    private companion object {
        const val LISTEN = 1

        // Android starts the Rust app by itself, but finds `heard` only this way.
        init {
            System.loadLibrary("nuvio_max")
        }
    }
}
