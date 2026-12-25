package com.nuvio.app.foldable.glass

import android.app.UiModeManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Trace
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nuvio.app.R

internal actual fun foldGlassSdkInt(): Int = Build.VERSION.SDK_INT

/**
 * The system's transparency inputs, read defensively. [read] is a named seam: tests replace it to stand in for
 * `UiModeManager.getContrast()` and then call [changed]; production reads the platform.
 */
internal object FoldGlassSystemContrast {
    private const val HighTextContrastKey = "high_text_contrast_enabled"

    /** Bumped on resume, on a contrast or high-text-contrast change, and by tests; every reader re-reads. */
    internal val generation = mutableIntStateOf(0)

    internal val defaultRead: (Context) -> Boolean = ::readPlatform

    internal var read: (Context) -> Boolean = defaultRead

    fun changed() {
        generation.intValue++
    }

    internal fun highTextContrastUri() = Settings.Secure.getUriFor(HighTextContrastKey)

    private fun readPlatform(context: Context): Boolean {
        val contrast = if (Build.VERSION.SDK_INT >= 34) {
            runCatching { (context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager)?.contrast ?: 0f }.getOrDefault(0f)
        } else {
            0f
        }
        val highText = runCatching { Settings.Secure.getInt(context.contentResolver, HighTextContrastKey, 0) == 1 }.getOrDefault(false)
        return contrast > 0f || highText
    }
}

@Composable
internal actual fun rememberFoldGlassReducedBySystem(): Boolean {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val generation = FoldGlassSystemContrast.generation.intValue
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) FoldGlassSystemContrast.changed() }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    DisposableEffect(context) {
        val resolver = context.contentResolver
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) = FoldGlassSystemContrast.changed()
        }
        val registered = runCatching {
            resolver.registerContentObserver(FoldGlassSystemContrast.highTextContrastUri(), false, observer)
        }.isSuccess
        val uiModeManager = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        val listener: Any? = if (Build.VERSION.SDK_INT >= 34 && uiModeManager != null) {
            runCatching {
                UiModeManager.ContrastChangeListener { FoldGlassSystemContrast.changed() }
                    .also { uiModeManager.addContrastChangeListener(context.mainExecutor, it) }
            }.getOrNull()
        } else {
            null
        }
        onDispose {
            if (registered) resolver.unregisterContentObserver(observer)
            if (Build.VERSION.SDK_INT >= 34 && listener is UiModeManager.ContrastChangeListener) {
                runCatching { uiModeManager?.removeContrastChangeListener(listener) }
            }
        }
    }
    return remember(context, configuration, generation) { FoldGlassSystemContrast.read(context) }
}

@Composable
internal actual fun rememberFoldGlassPowerSave(): Boolean {
    val context = LocalContext.current
    val powerManager = remember(context) { context.getSystemService(Context.POWER_SERVICE) as? PowerManager }
    var powerSave by remember(powerManager) { mutableStateOf(powerManager?.isPowerSaveMode == true) }
    DisposableEffect(context, powerManager) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                powerSave = powerManager?.isPowerSaveMode == true
            }
        }
        val filter = IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        // A system broadcast: it reaches a not-exported receiver. ContextCompat would add a manifest permission below 33.
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            context.registerReceiver(receiver, filter)
        }
        powerSave = powerManager?.isPowerSaveMode == true
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
    return powerSave
}

internal actual fun foldGlassTraceBegin(tier: FoldGlassTier) {
    Trace.beginSection(
        when (tier) {
            FoldGlassTier.Liquid -> "FoldGlass:Liquid"
            FoldGlassTier.Frosted -> "FoldGlass:Frosted"
            FoldGlassTier.Tinted -> "FoldGlass:Tinted"
            FoldGlassTier.Solid -> "FoldGlass:Solid"
        },
    )
}

internal actual fun foldGlassTraceEnd() = Trace.endSection()

@Composable
internal actual fun FoldDialogExit() {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    SideEffect { window?.setWindowAnimations(R.style.FoldDialogAnimation) }
}
