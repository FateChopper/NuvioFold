package com.nuvio.app.features.aisearch

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.io.File
import java.security.MessageDigest

/**
 * Gemma 4 E2B (Apache 2.0) in app storage, about 2.6 GB. It is only fetched when the user asks for it.
 *
 * Android's DownloadManager does the fetching: it goes on while the app is closed, and resumes after a lost
 * connection. The file is pinned to a commit and checked against [SHA256], so the host doesn't have to be trusted.
 */
internal class GemmaModel(private val context: Context) {
    private val preferences by lazy { context.getSharedPreferences("ai_search_model", Context.MODE_PRIVATE) }
    private val downloads by lazy { context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager }

    /** DownloadManager can only write to external app storage. Null while that isn't mounted. */
    private val folder: File? get() = context.getExternalFilesDir("ai")
    val file: File? get() = folder?.let { File(it, "gemma-4-E2B-it.litertlm") }
    private val part: File? get() = folder?.let { File(it, "gemma-4-E2B-it.part") }

    /** Only a checked file gets the final name, so its presence is enough. */
    val isReady: Boolean get() = file?.isFile == true
    val isDownloading: Boolean get() = downloadId != NONE && query() != null

    private var downloadId: Long
        get() = preferences.getLong("download", NONE)
        set(value) = preferences.edit().putLong("download", value).apply()

    /** Starts the download, or follows the running one; emits the percentage, null while it is unknown. */
    fun download(title: String): Flow<Int?> = flow {
        if (isReady) return@flow
        val folder = folder ?: throw AiSearchException(AiSearchProblem.NoSpace)
        if (!isDownloading) {
            remove()
            if (folder.usableSpace < SIZE + SPARE_SPACE) throw AiSearchException(AiSearchProblem.NoSpace)
            downloadId = downloads.enqueue(
                DownloadManager.Request(Uri.parse(URL))
                    .setTitle(title)
                    .setAllowedOverMetered(false)
                    .setAllowedOverRoaming(false)
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                    .setDestinationUri(Uri.fromFile(part)),
            )
        }
        while (true) {
            // Gone: the user stopped it, here or from the notification.
            val step = query() ?: throw AiSearchException(AiSearchProblem.DownloadFailed)
            when (step.status) {
                DownloadManager.STATUS_SUCCESSFUL -> break
                DownloadManager.STATUS_FAILED -> {
                    remove()
                    throw AiSearchException(
                        if (step.reason == DownloadManager.ERROR_INSUFFICIENT_SPACE) {
                            AiSearchProblem.NoSpace
                        } else {
                            AiSearchProblem.DownloadFailed
                        },
                    )
                }
                else -> emit(if (step.done > 0) (step.done * 100 / SIZE).toInt().coerceIn(0, 99) else null)
            }
            delay(POLL_MS)
        }
        val part = part
        if (part == null || part.sha256() != SHA256 || !part.renameTo(checkNotNull(file))) {
            remove()
            throw AiSearchException(AiSearchProblem.DownloadFailed)
        }
        // Forgetting the finished download would delete its file, but that has another name by now.
        downloads.remove(downloadId)
        downloadId = NONE
    }.flowOn(Dispatchers.IO)

    fun remove() {
        if (downloadId != NONE) downloads.remove(downloadId)
        downloadId = NONE
        part?.delete()
        file?.delete()
    }

    private class Step(val status: Int, val reason: Int, val done: Long)

    private fun query(): Step? =
        downloads.query(DownloadManager.Query().setFilterById(downloadId))?.use { row ->
            if (!row.moveToFirst()) return@use null
            fun column(name: String) = row.getLong(row.getColumnIndexOrThrow(name))
            Step(
                status = column(DownloadManager.COLUMN_STATUS).toInt(),
                reason = column(DownloadManager.COLUMN_REASON).toInt(),
                done = column(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR),
            )
        }

    private suspend fun File.sha256(): String? {
        if (!isFile) return null
        val digest = MessageDigest.getInstance("SHA-256")
        inputStream().use { input ->
            val buffer = ByteArray(1 shl 20)
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val NONE = -1L
        const val POLL_MS = 1_000L

        const val URL = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/" +
            "6e5c4f1e395deb959c494953478fa5cec4b8008f/gemma-4-E2B-it.litertlm"
        const val SHA256 = "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c"

        /** For the percentage and the space check. */
        const val SIZE = 2_588_147_712L

        /** For what the engine prepares on first use, and so that the phone isn't left full. */
        const val SPARE_SPACE = 1_500_000_000L
    }
}
