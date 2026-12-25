package com.nuvio.app.features.player

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.net.URI
import java.util.UUID

internal const val MaxSubtitleFileBytes = 8 * 1024 * 1024

/**
 * The opened-subtitle folder last resolved from a [Context]; [readSubtitleFileText] reads only from here. It is kept
 * because the reader is called from engine code that holds no Context.
 */
@Volatile
private var openedSubtitleRoot: File? = null

/** Where opened files live for the session: app-private cache, emptied when the player leaves. */
internal fun subtitleFileDir(context: Context): File =
    File(context.cacheDir, "opened-subtitles").also { openedSubtitleRoot = it }

/**
 * Copies the picked document at [uri] into [subtitleFileDir] and returns its file: url and display name, or null when
 * it is not an SRT/VTT/ASS/SSA file, is larger than [MaxSubtitleFileBytes] or cannot be read.
 */
internal fun copySubtitleFile(context: Context, uri: Uri): Pair<String, String>? {
    var target: File? = null
    return runCatching {
        val resolver = context.contentResolver
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: uri.lastPathSegment?.substringAfterLast('/')
        if (name == null || !isSubtitleFileName(name)) return null
        val copy = File(subtitleFileDir(context).apply { mkdirs() }, "${UUID.randomUUID()}.${name.substringAfterLast('.').lowercase()}")
        target = copy
        requireNotNull(resolver.openInputStream(uri)).use { input ->
            copy.outputStream().use { output ->
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > MaxSubtitleFileBytes) {
                        copy.delete()
                        return null
                    }
                    output.write(buffer, 0, count)
                }
            }
        }
        Uri.fromFile(copy).toString() to name
    }.onFailure {
        // A read that fails mid-copy must not leave a partial file behind.
        target?.delete()
    }.getOrNull()
}

/**
 * Reads an opened file, and only that: the url's canonical path (symlinks and `..` resolved) must sit directly in the
 * opened-subtitle folder, and the file may hold at most [MaxSubtitleFileBytes], checked before and while reading, so
 * an unbounded or growing file (`/dev/zero`) cannot exhaust memory. Anything else throws [SecurityException].
 */
internal actual suspend fun readSubtitleFileText(url: String): String =
    withContext(Dispatchers.IO) { decodeSubtitleBytes(readBoundedBytes(openedSubtitleFileFor(url))) }

/** The opened file [url] names, or [SecurityException] when it is not a regular file inside the opened-subtitle folder. */
internal fun openedSubtitleFileFor(url: String): File {
    val root = (openedSubtitleRoot ?: PlayerSettingsStorage.applicationContext()?.let(::subtitleFileDir))
        ?.canonicalFile ?: throw SecurityException("No opened-subtitle folder")
    val file = runCatching { File(URI(url)).canonicalFile }.getOrNull()
        ?: throw SecurityException("Not a file url")
    if (file.parentFile != root || !file.isFile) throw SecurityException("Not an opened subtitle file")
    if (file.length() > MaxSubtitleFileBytes) throw SecurityException("Subtitle file too large")
    return file
}

private fun readBoundedBytes(file: File): ByteArray = file.inputStream().use(::readBoundedBytes)

/** Reads [input] whole, but throws [SecurityException] as soon as it passes [MaxSubtitleFileBytes]. */
internal fun readBoundedBytes(input: java.io.InputStream): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        if (out.size() + count > MaxSubtitleFileBytes) throw SecurityException("Subtitle file too large")
        out.write(buffer, 0, count)
    }
    return out.toByteArray()
}

/**
 * Decodes a subtitle file from the device. A BOM (UTF-8, UTF-16 LE/BE) wins; else valid UTF-8 is read as UTF-8;
 * anything else is a legacy single-byte file, read as Windows-1252 (ISO-8859-1 where that charset is missing), so
 * Latin-1 accents show instead of replacement glyphs. The BOM is not part of the text.
 */
internal fun decodeSubtitleBytes(bytes: ByteArray): String {
    fun startsWith(vararg prefix: Int) = bytes.size >= prefix.size && prefix.indices.all { bytes[it] == prefix[it].toByte() }
    return when {
        startsWith(0xEF, 0xBB, 0xBF) -> String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        startsWith(0xFF, 0xFE) -> String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        startsWith(0xFE, 0xFF) -> String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        else -> try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: CharacterCodingException) {
            String(bytes, legacySubtitleCharset)
        }
    }
}

private val legacySubtitleCharset: Charset =
    runCatching { Charset.forName("windows-1252") }.getOrDefault(Charsets.ISO_8859_1)

@Composable
internal actual fun rememberSubtitleFilePicker(onPicked: (url: String, fileName: String) -> Unit): (() -> Unit)? {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val latest = rememberUpdatedState(onPicked)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val picked = withContext(Dispatchers.IO) { copySubtitleFile(context, uri) } ?: return@launch
            latest.value(picked.first, picked.second)
        }
    }
    DisposableEffect(context) {
        onDispose { subtitleFileDir(context).deleteRecursively() }
    }
    // Many providers report .srt/.ass as application/octet-stream, so the picker shows every file and the copy checks the name.
    return { launcher.launch(arrayOf("*/*")) }
}
