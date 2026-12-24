package com.nuviomax.tv

import android.app.NativeActivity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.view.KeyEvent

/** Starts the Rust app, and does for it what only an Activity can. */
class MainActivity : NativeActivity() {
    /** Called from Rust. `request` is the JSON that `media3.rs` writes. */
    fun play(request: String) {
        startActivity(Intent(this, PlayerActivity::class.java).putExtra(PlayerActivity.REQUEST, request))
    }

    /** Called from Rust with a web address. Returns whether something could open it. */
    fun openPage(url: String): Boolean = try {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        true
    } catch (_: ActivityNotFoundException) {
        false
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Game controllers and some remotes send their own OK and Back.
        val same = when (event.keyCode) {
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_NUMPAD_ENTER -> KeyEvent.KEYCODE_DPAD_CENTER
            KeyEvent.KEYCODE_BUTTON_B -> KeyEvent.KEYCODE_BACK
            else -> return super.dispatchKeyEvent(event)
        }
        return super.dispatchKeyEvent(KeyEvent(event.downTime, event.eventTime, event.action, same, event.repeatCount))
    }
}
