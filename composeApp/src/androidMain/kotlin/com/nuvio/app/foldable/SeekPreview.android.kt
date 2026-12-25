package com.nuvio.app.foldable

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import com.nuvio.app.core.ui.LocalFold
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
internal actual fun rememberSeekPreviewFrames(url: String, headers: Map<String, String>): SeekPreviewFrames? {
    val density = LocalDensity.current
    val windowWidth = with(density) { LocalWindowInfo.current.containerSize.width.toDp() }
    val size = with(density) { seekPreviewFrameSize(LocalFold.current, windowWidth).toSize() }
    val frames = remember(url, size) {
        if (!canPreviewFramesOf(url)) return@remember null
        RetrieverSeekPreviewFrames(
            widthPx = size.width.roundToInt(),
            heightPx = size.height.roundToInt(),
            open = { MediaMetadataRetriever().apply { setDataSource(url, headers) } },
        )
    }
    if (frames != null) DisposableEffect(frames) { onDispose { frames.close() } }
    return frames
}

/**
 * Reads frames with a [MediaMetadataRetriever] that [open] creates on the first [frameAt], so nothing connects to
 * the stream until the user scrubs. The retriever is not thread-safe and its calls block, so they run one at a time
 * on [Dispatchers.IO]; a caller cancelled while waiting (a newer scrub position) never starts its fetch.
 */
internal class RetrieverSeekPreviewFrames(
    private val widthPx: Int,
    private val heightPx: Int,
    private val open: () -> MediaMetadataRetriever,
) : SeekPreviewFrames {
    private val lock = Mutex()
    /** Sized in bytes; each frame counts as at least 1/[MAX_CACHED_FRAMES] of the budget, so it also caps the count. */
    private val cache = object : LruCache<Long, ImageBitmap>(MAX_CACHE_BYTES) {
        override fun sizeOf(key: Long, value: ImageBitmap): Int =
            maxOf(value.asAndroidBitmap().allocationByteCount, MAX_CACHE_BYTES / MAX_CACHED_FRAMES)
    }
    private var retriever: MediaMetadataRetriever? = null
    private var unavailable = false

    override suspend fun frameAt(positionMs: Long): ImageBitmap? = withContext(Dispatchers.IO) {
        lock.withLock {
            ensureActive()
            if (unavailable) return@withLock null
            val source = retriever ?: openOrNull() ?: return@withLock null
            cache.get(positionMs) ?: source.scaledFrame(positionMs * 1_000)?.asImageBitmap()?.also { cache.put(positionMs, it) }
        }
    }

    /** Releases the retriever once any fetch in progress ends. Later calls return null. */
    fun close(): Job = CoroutineScope(Dispatchers.IO).launch {
        lock.withLock {
            unavailable = true
            retriever?.release()
            retriever = null
            cache.evictAll()
        }
    }

    private fun openOrNull(): MediaMetadataRetriever? {
        val opened = runCatching(open).getOrNull()
        if (opened == null) {
            unavailable = true
            return null
        }
        retriever = opened
        return opened
    }

    private fun MediaMetadataRetriever.scaledFrame(timeUs: Long): Bitmap? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, widthPx, heightPx)
        } else {
            getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let(::fitted)
        }
    }.getOrNull()

    private fun fitted(frame: Bitmap): Bitmap {
        val scale = minOf(widthPx.toFloat() / frame.width, heightPx.toFloat() / frame.height)
        if (scale >= 1f) return frame
        return Bitmap.createScaledBitmap(frame, (frame.width * scale).roundToInt(), (frame.height * scale).roundToInt(), true)
            .also { if (it !== frame) frame.recycle() }
    }

    private companion object {
        const val MAX_CACHED_FRAMES = 48
        const val MAX_CACHE_BYTES = 8 * 1024 * 1024
    }
}
