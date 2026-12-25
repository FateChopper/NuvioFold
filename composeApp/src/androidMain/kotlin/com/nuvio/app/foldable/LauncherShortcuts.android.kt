package com.nuvio.app.foldable

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.nuvio.app.features.settings.AppIconPlatform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Dynamic shortcuts through [ShortcutManagerCompat], ranked in order, each a view intent of the title's deep link for
 * the launcher activity in use, with its icon. Calls go to the system one at a time, off the main thread.
 */
internal actual object LauncherShortcuts {
    private val calls = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private var context: Context? = null

    /** What the system was last given successfully; only touched on [calls]. */
    private var shown: List<TitleShortcut>? = null

    fun initialize(context: Context) {
        this.context = context.applicationContext
    }

    actual fun publish(shortcuts: List<TitleShortcut>) {
        calls.launch { show(shortcuts) }
    }

    /** Publishes the shortcuts again for the launcher activity now in use, which an app icon change replaces. */
    fun refresh() {
        calls.launch {
            val current = shown ?: return@launch
            shown = null
            show(current)
        }
    }

    private fun show(shortcuts: List<TitleShortcut>) {
        val context = context ?: return
        if (shortcuts == shown) return
        shown = null
        runCatching {
            if (shortcuts.isEmpty()) {
                ShortcutManagerCompat.removeAllDynamicShortcuts(context)
            } else {
                ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts.mapIndexed { rank, it -> it.toInfo(context, rank) })
            }
        }.onSuccess { shown = shortcuts }
    }

    private fun TitleShortcut.toInfo(context: Context, rank: Int): ShortcutInfoCompat {
        val launcher = AppIconPlatform.currentLauncherComponent(context)
        return ShortcutInfoCompat.Builder(context, id)
            .setShortLabel(label)
            .setLongLabel(label)
            .setRank(rank)
            .setIcon(IconCompat.createWithResource(context, AppIconPlatform.currentLauncherIconResource(context)))
            .setActivity(launcher)
            .setIntent(Intent(Intent.ACTION_VIEW, Uri.parse(deepLink)).setComponent(launcher))
            .build()
    }
}
