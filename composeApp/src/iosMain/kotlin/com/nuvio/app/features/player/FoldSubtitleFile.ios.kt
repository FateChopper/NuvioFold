package com.nuvio.app.features.player

import androidx.compose.runtime.Composable

/** Not offered on iOS yet: the Open file row is hidden. */
@Composable
internal actual fun rememberSubtitleFilePicker(onPicked: (url: String, fileName: String) -> Unit): (() -> Unit)? = null

internal actual suspend fun readSubtitleFileText(url: String): String =
    throw UnsupportedOperationException("Subtitle files cannot be opened on iOS")
