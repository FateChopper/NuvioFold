package com.nuvio.app.features.livetv

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.text.format.DateFormat
import android.util.Xml
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import com.nuvio.app.core.network.IPv4FirstDns
import com.nuvio.app.core.ui.NuvioToastController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.live_tv_problem_not_a_playlist
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jetbrains.compose.resources.getString
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Date
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import kotlin.coroutines.coroutineContext

internal actual object LiveTvFiles {
    /** Only the channels are kept, so films next to them may take up this much. */
    private const val MaxPlaylistBytes = 1024L * 1024 * 1024

    /** The channels are also held in memory. */
    private const val MaxKeptPlaylistChars = 64L * 1024 * 1024
    private const val MaxGuideBytes = 150L * 1024 * 1024

    /** A small compressed guide can unpack to gigabytes, so the reader stops here. */
    private const val MaxUnpackedGuideBytes = 1024L * 1024 * 1024

    private var playlists: File? = null
    private var guides: File? = null

    /** Its own client: the add-on client reports each request's address to the crash log. */
    private val client by lazy {
        OkHttpClient.Builder()
            .dns(IPv4FirstDns())
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .build()
    }

    actual val supported: Boolean = true

    fun initialize(context: Context) {
        playlists = File(context.filesDir, "live_tv")
        guides = File(context.cacheDir, "live_tv_guide")
    }

    actual suspend fun download(id: String, url: String, onChannels: (List<LiveTvChannel>) -> Unit): ParsedLiveTvPlaylist =
        withContext(Dispatchers.IO) { fetch(url) { store(id, it, onChannels) } }

    /** Reads a playlist from [input] and keeps its channels under [id]. */
    private suspend fun store(id: String, input: InputStream, onChannels: (List<LiveTvChannel>) -> Unit): ParsedLiveTvPlaylist =
        replace(playlistFile(id)) { partial ->
            partial.bufferedWriter().use { writer ->
                var kept = 0L
                val keep = { line: String ->
                    kept += line.length + 1
                    if (kept > MaxKeptPlaylistChars) throw LiveTvException(LiveTvProblem.TooLarge)
                    writer.write(line)
                    writer.write("\n")
                }
                input.readUnpacked(MaxPlaylistBytes) {
                    parseLiveTvPlaylist(ShortLines(it).bufferedReader().lineSequence(), id, keep, onChannels)
                }.orNotAPlaylist()
            }
        }


    actual suspend fun read(id: String): ParsedLiveTvPlaylist = withContext(Dispatchers.IO) {
        val file = playlistFile(id)
        if (!file.isFile) throw LiveTvException(LiveTvProblem.FileMissing)
        parse(file, id)
    }

    private suspend fun parse(file: File, id: String): ParsedLiveTvPlaylist =
        file.readUnpacked(MaxPlaylistBytes) { parseLiveTvPlaylist(ShortLines(it).bufferedReader().lineSequence(), id) }.orNotAPlaylist()

    private fun ParsedLiveTvPlaylist.orNotAPlaylist(): ParsedLiveTvPlaylist =
        if (channels.isEmpty() && !isStream) throw LiveTvException(LiveTvProblem.NotAPlaylist) else this

    actual suspend fun guide(url: String, channels: List<LiveTvChannel>, nowMs: Long, maxAgeMs: Long): LiveTvGuide =
        withContext(Dispatchers.IO) {
            val file = guideFile(url)
            val age = System.currentTimeMillis() - file.lastModified()
            if (!file.isFile || age !in 0..maxAgeMs) {
                try {
                    fetch(url) { input -> replace(file) { partial -> partial.outputStream().use { copy(Bounded(input, MaxGuideBytes), it) } } }
                } catch (error: LiveTvException) {
                    if (!file.isFile) throw error // an old copy may still cover the next hours
                }
            }
            val builder = LiveTvGuideBuilder(channels, nowMs)
            file.readUnpacked(MaxUnpackedGuideBytes) { readGuide(it, builder) }
            builder.build().also { guide ->
                try {
                    replace(savedGuideFile(url)) { partial ->
                        partial.bufferedWriter().use { writer -> guide.save(channels, nowMs) { writer.write(it); writer.write("\n") } }
                    }
                } catch (_: IOException) {
                    // It is made again next time.
                }
            }
        }

    actual suspend fun savedGuide(url: String, channels: List<LiveTvChannel>): SavedLiveTvGuide? = withContext(Dispatchers.IO) {
        try {
            savedGuideFile(url).bufferedReader().useLines { savedLiveTvGuide(it, channels) }
        } catch (_: IOException) {
            null
        }
    }

    private fun guideFile(url: String): File =
        File(guides ?: throw LiveTvException(LiveTvProblem.FileMissing), liveTvChannelId("guide", url).substringAfter(':'))

    private fun savedGuideFile(url: String): File = guideFile(url).let { File(it.parentFile, it.name + ".saved") }

    actual fun delete(id: String) {
        playlists?.let { File(it, id).delete() }
    }

    /** Sign-out: every playlist and guide of every profile. */
    fun wipe(context: Context) {
        initialize(context)
        playlists?.deleteRecursively()
        guides?.deleteRecursively()
    }

    /** Keeps the channels of a picked document. Null when it cannot be read or holds none. */
    internal suspend fun import(context: Context, uri: Uri): Pair<String, String>? {
        val id = newLiveTvPlaylistId()
        return try {
            val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
            val input = context.contentResolver.openInputStream(uri) ?: return null
            input.use { store(id, it) {} }
            id to name.orEmpty()
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        } catch (_: LiveTvException) {
            null
        }
    }

    private fun playlistFile(id: String): File =
        File(playlists ?: throw LiveTvException(LiveTvProblem.FileMissing), id)

    private suspend fun <T> fetch(url: String, read: suspend (InputStream) -> T): T {
        val request = try {
            Request.Builder().url(url).header("User-Agent", LiveTvUserAgent).build()
        } catch (_: IllegalArgumentException) {
            throw LiveTvException(LiveTvProblem.NotAPlaylist)
        }
        // OkHttp's own messages name the host, so only the kind of failure goes on.
        try {
            return client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw LiveTvException(LiveTvProblem.Refused)
                read(NetworkStream(response.body.byteStream()))
            }
        } catch (_: IOException) {
            throw LiveTvException(LiveTvProblem.NoConnection)
        }
    }

    /** Writes next to [target] and swaps it in only when complete. */
    private suspend fun <T> replace(target: File, write: suspend (File) -> T): T {
        val folder = checkNotNull(target.parentFile).apply { mkdirs() }
        val partial = File.createTempFile("partial", null, folder)
        try {
            val written = write(partial)
            if (!partial.renameTo(target)) throw IOException("Could not keep the file")
            return written
        } finally {
            partial.delete()
        }
    }
}

private suspend fun copy(input: InputStream, output: OutputStream) {
    val buffer = ByteArray(64 * 1024)
    while (true) {
        val read = input.read(buffer)
        if (read < 0) return
        output.write(buffer, 0, read)
        coroutineContext.ensureActive()
        LiveTvPlayback.awaitStarted()
    }
}

internal actual fun newLiveTvPlaylistId(): String = UUID.randomUUID().toString()

/** Fails with [LiveTvProblem.TooLarge] once more than [maxBytes] come out of [input]. */
private class Bounded(private val input: InputStream, private val maxBytes: Long) : InputStream() {
    private var count = 0L

    override fun read(): Int = input.read().also { if (it >= 0) count(1) }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        input.read(buffer, offset, length).also { if (it > 0) count(it) }

    override fun close() = input.close()

    private fun count(bytes: Int) {
        count += bytes
        if (count > maxBytes) throw LiveTvException(LiveTvProblem.TooLarge)
    }
}

/** Fails with [LiveTvProblem.NotAPlaylist] at a line too long for any channel, before it fills the memory. */
private class ShortLines(private val input: InputStream) : InputStream() {
    private var length = 0

    override fun read(): Int = input.read().also { if (it >= 0) count(it.toByte()) }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        input.read(buffer, offset, length).also { read -> for (index in offset until offset + read) count(buffer[index]) }

    private fun count(byte: Byte) {
        length = if (byte == LineFeed || byte == CarriageReturn) 0 else length + 1
        if (length > MaxLineBytes) throw LiveTvException(LiveTvProblem.NotAPlaylist)
    }

    private companion object {
        /** Room for a logo written into the line. */
        const val MaxLineBytes = 1024 * 1024
        const val LineFeed = '\n'.code.toByte()
        const val CarriageReturn = '\r'.code.toByte()
    }
}

/** Tells a connection that fails from content that is damaged. */
private class NetworkStream(private val input: InputStream) : InputStream() {
    override fun read(): Int = reading { input.read() }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = reading { input.read(buffer, offset, length) }

    override fun close() = input.close()

    private inline fun reading(read: () -> Int): Int = try {
        read()
    } catch (_: IOException) {
        throw LiveTvException(LiveTvProblem.NoConnection)
    }
}

private inline fun <T> File.readUnpacked(maxBytes: Long, block: (InputStream) -> T): T = inputStream().use { it.readUnpacked(maxBytes, block) }

/** Gives [block] at most [maxBytes] of the unzipped content. Damaged content is [LiveTvProblem.NotAPlaylist]. */
private inline fun <T> InputStream.readUnpacked(maxBytes: Long, block: (InputStream) -> T): T = try {
    block(Bounded(unpacked(), maxBytes))
} catch (_: IOException) {
    throw LiveTvException(LiveTvProblem.NotAPlaylist)
}

/** The stream's content, unzipped when it is a gzip file whatever its name or headers say. */
private fun InputStream.unpacked(): InputStream {
    val buffered = BufferedInputStream(this, 64 * 1024)
    buffered.mark(2)
    val gzip = buffered.read() == 0x1f && buffered.read() == 0x8b
    buffered.reset()
    return if (gzip) GZIPInputStream(buffered, 64 * 1024) else buffered
}

/** Reads an XMLTV file with a pull parser, so its size does not matter. A broken end keeps what came before it. */
private suspend fun readGuide(input: InputStream, builder: LiveTvGuideBuilder) {
    val parser = Xml.newPullParser()
    try {
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(input, null)
        var elements = 0
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType != XmlPullParser.START_TAG) continue
            if (++elements % 1_000 == 0) {
                coroutineContext.ensureActive()
                LiveTvPlayback.awaitStarted()
            }
            when (parser.name) {
                "channel" -> {
                    val id = parser.getAttributeValue(null, "id")?.trim().orEmpty()
                    parser.texts("display-name").forEach { builder.channel(id, it) }
                }
                "programme" -> {
                    val id = parser.getAttributeValue(null, "channel")?.trim().orEmpty()
                    if (!builder.wants(id)) continue
                    val start = parser.getAttributeValue(null, "start")?.let(::parseGuideTime)
                    val stop = parser.getAttributeValue(null, "stop")?.let(::parseGuideTime)
                    val title = parser.texts("title").firstOrNull()
                    if (start != null && stop != null && title != null) builder.programme(id, title, start, stop)
                }
            }
        }
    } catch (error: CancellationException) {
        throw error
    } catch (_: XmlPullParserException) {
    } catch (_: IOException) {
    } catch (_: LiveTvException) {
    }
}

/** From an element's start to its end: the texts of its direct children called [child]. */
private fun XmlPullParser.texts(child: String): List<String> {
    val texts = ArrayList<String>(1)
    val outer = depth
    while (next() != XmlPullParser.END_DOCUMENT) {
        if (eventType == XmlPullParser.END_TAG && depth == outer) break
        if (eventType == XmlPullParser.START_TAG && depth == outer + 1 && name == child) {
            val text = StringBuilder()
            while (next() != XmlPullParser.END_DOCUMENT && !(eventType == XmlPullParser.END_TAG && depth == outer + 1)) {
                if (eventType == XmlPullParser.TEXT) text.append(getText())
            }
            text.trim().toString().takeIf(String::isNotEmpty)?.let(texts::add)
        }
    }
    return texts
}

@Composable
internal actual fun rememberLiveTvFilePicker(onPicked: (id: String, fileName: String) -> Unit): (() -> Unit)? {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val latest = rememberUpdatedState(onPicked)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val picked = withContext(Dispatchers.IO) { LiveTvFiles.import(context, uri) }
            if (picked == null) {
                NuvioToastController.show(getString(Res.string.live_tv_problem_not_a_playlist))
            } else {
                latest.value(picked.first, picked.second)
            }
        }
    }
    // Providers report playlists under many types, so the picker shows every file and reading it decides.
    return { launcher.launch(arrayOf("*/*")) }
}

@Composable
internal actual fun rememberLiveTvClock(): (epochMs: Long) -> String {
    val context = LocalContext.current
    return remember(context) {
        val format = DateFormat.getTimeFormat(context)
        val formatted: (Long) -> String = { format.format(Date(it)) }
        formatted
    }
}
