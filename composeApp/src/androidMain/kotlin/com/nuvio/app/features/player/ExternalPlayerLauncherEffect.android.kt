package com.nuvio.app.features.player

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

@Composable
actual fun rememberExternalPlayerLauncher(
    onResult: (ExternalPlaybackResult?) -> Unit,
): (ExternalPlayerIntentResult.Success) -> Boolean {
    // The user can come back without closing the player, which then returns no result.
    LifecycleEventEffect(Lifecycle.Event.ON_START) { ExternalPlayback.end() }
    val launcher = rememberLauncherForActivityResult(
        contract = ExternalPlayerActivityContract(),
    ) { playerResult ->
        ExternalPlayback.end()
        val commonResult = playerResult?.let {
            ExternalPlaybackResult(
                positionMs = it.positionMs,
                durationMs = it.durationMs,
                endedByUser = it.endedByUser,
            )
        }
        onResult(commonResult)
    }

    return remember(launcher) {
        { intentResult: ExternalPlayerIntentResult.Success ->
            val intent = intentResult.intent
            if (intent is Intent) {
                try {
                    ExternalPlayback.begin()
                    launcher.launch(intent)
                    true
                } catch (_: Throwable) {
                    ExternalPlayback.end()
                    false
                }
            } else {
                false
            }
        }
    }
}
