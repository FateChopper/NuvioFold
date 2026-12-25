package com.nuvio.app.features.themestore

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.core.view.WindowCompat
import java.text.DateFormat
import java.util.Date

@Composable
internal actual fun SystemBarIcons(dark: Boolean) {
    val window = LocalActivity.current?.window ?: return
    LaunchedEffect(window, dark) {
        WindowCompat.getInsetsController(window, window.decorView).run {
            isAppearanceLightStatusBars = dark
            isAppearanceLightNavigationBars = dark
        }
    }
}

internal actual fun skinClockText(): String = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date())
