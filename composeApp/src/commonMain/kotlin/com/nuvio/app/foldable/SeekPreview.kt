package com.nuvio.app.foldable

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import com.nuvio.app.core.ui.Fold
import com.nuvio.app.core.ui.LocalFold
import com.nuvio.app.core.ui.nuvioTypeScale
import com.nuvio.app.features.player.formatPlaybackTime
import kotlin.math.roundToInt

/** Supplies preview frames for the scrubber. Called only while the user is scrubbing. */
internal fun interface SeekPreviewFrames {
    /** A frame near [positionMs], scaled to fit [seekPreviewFrameSize], or null when none can be had. */
    suspend fun frameAt(positionMs: Long): ImageBitmap?
}

/** Null (the default) means "no previews": the timeline then looks and behaves exactly as in r008. */
internal val LocalSeekPreviewFrames = staticCompositionLocalOf<SeekPreviewFrames?> { null }

internal const val SeekPreviewTag = "seek-preview"
internal val SeekPreviewFrameWidth = 160.dp
internal val SeekPreviewFrameHeight = 90.dp

/**
 * The size frames are decoded at: the bubble's, or in tabletop ([fold]) the 16:9 frame that fits the top pane of a
 * [windowWidth] window, capped at twice the bubble's so the cache stays small.
 */
internal fun seekPreviewFrameSize(fold: Fold?, windowWidth: Dp): DpSize {
    val bubble = DpSize(SeekPreviewFrameWidth, SeekPreviewFrameHeight)
    if (fold == null) return bubble
    val pane = topPaneFrameBounds(fold.top, windowWidth)
    val scale = minOf(pane.width / bubble.width, pane.height / bubble.height).coerceIn(1f, 2f)
    return bubble * scale
}

/** The most room the large tabletop frame may take: the top pane above [hingeTop], [HingeClearance] inside it. */
private fun topPaneFrameBounds(hingeTop: Dp, windowWidth: Dp) =
    DpSize(windowWidth - HingeClearance * 2, hingeTop - HingeClearance * 2)

/** Start of the cache bucket holding [positionMs]. Bucket size: (durationMs / 200).coerceIn(2_000, 10_000). */
internal fun seekPreviewBucketMs(positionMs: Long, durationMs: Long): Long {
    val bucket = (durationMs / 200).coerceIn(2_000L, 10_000L)
    return positionMs / bucket * bucket
}

/**
 * Whether frames can be read straight from [url]: a remote progressive file. Adaptive streams (HLS, DASH), torrents
 * and loopback proxies cannot be seeked by a frame retriever without a second, competing download.
 */
internal fun canPreviewFramesOf(url: String): Boolean {
    val match = REMOTE_URL.find(url.trim()) ?: return false
    val authority = match.groupValues[1].substringAfterLast('@').lowercase()
    val host = if (authority.startsWith("[")) authority.substringBefore(']') + "]" else authority.substringBefore(':')
    if (host == "localhost" || host.startsWith("127.") || host == "0.0.0.0" || host == "[::1]") return false
    val path = match.groupValues[2].substringBefore('?').substringBefore('#').lowercase()
    return !path.endsWith(".m3u8") && !path.endsWith(".mpd")
}

private val REMOTE_URL = Regex("^https?://([^/?#]+)([^\\s]*)$", RegexOption.IGNORE_CASE)

/** Platform frames for [url], or null when the platform or the stream cannot give them. */
@Composable
internal expect fun rememberSeekPreviewFrames(url: String, headers: Map<String, String>): SeekPreviewFrames?

/**
 * The scrub bubble: the frame at [positionMs] (when [LocalSeekPreviewFrames] gives one) over the scrub time. Call it
 * inside the timeline's track, only while scrubbing: it opens a popup above the track at [fraction] of its width,
 * kept inside the track's horizontal bounds and, in tabletop, below the hinge (under the track when there is no room).
 * In tabletop the bubble keeps only the time, and the frame is shown large in the top pane instead. With [showTime]
 * false (another control shows the scrub time, as Alpha's tabletop tile does) the bubble shows only a frame, if any.
 */
@Composable
internal fun SeekPreviewBubble(positionMs: Long, durationMs: Long, fraction: Float, showTime: Boolean = true) {
    val frames = LocalSeekPreviewFrames.current
    val bucketMs = seekPreviewBucketMs(positionMs, durationMs)
    var frame by remember { mutableStateOf<ImageBitmap?>(null) }
    if (frames != null) {
        LaunchedEffect(frames, bucketMs) { frame = frames.frameAt(bucketMs) }
    }
    val fold = LocalFold.current
    if (fold != null) frame?.let { TopPaneSeekFrame(it, hingeTop = fold.top) }
    val hingeBottomPx = fold?.bottom?.let { with(LocalDensity.current) { it.roundToPx() } }
    val position = remember(fraction, hingeBottomPx) { SeekPreviewBubblePosition(fraction, hingeBottomPx) }
    val bubbleFrame = frame.takeIf { fold == null }
    if (!showTime && bubbleFrame == null) return
    Popup(popupPositionProvider = position) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .background(Color.Black.copy(alpha = 0.78f), BubbleShape)
                .padding(4.dp),
        ) {
            bubbleFrame?.let {
                Image(bitmap = it, contentDescription = null, modifier = Modifier.clip(BubbleShape).testTag(SeekPreviewTag))
            }
            if (showTime) {
                Text(
                    text = formatPlaybackTime(positionMs),
                    style = MaterialTheme.nuvioTypeScale.bodyMd,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
    }
}

private val BubbleShape = RoundedCornerShape(8.dp)

/** [frame] as large as the top pane allows, centred in it and [HingeClearance] clear of its edges and the hinge. */
@Composable
private fun TopPaneSeekFrame(frame: ImageBitmap, hingeTop: Dp) {
    val windowWidth = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    val (maxWidth, maxHeight) = topPaneFrameBounds(hingeTop, windowWidth)
    if (maxHeight <= 0.dp || maxWidth <= 0.dp) return
    val hingeTopPx = with(LocalDensity.current) { hingeTop.roundToPx() }
    val position = remember(hingeTopPx) { TopPaneFramePosition(hingeTopPx) }
    Popup(popupPositionProvider = position) {
        Image(
            bitmap = frame,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .sizeIn(maxWidth = maxWidth, maxHeight = maxHeight)
                .aspectRatio(frame.width.toFloat() / frame.height)
                .clip(BubbleShape)
                .testTag(SeekPreviewTag),
        )
    }
}

/** Centred in the window's width and in the pane above a horizontal hinge whose top edge is at [hingeTopPx]. */
internal class TopPaneFramePosition(private val hingeTopPx: Int) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset = IntOffset(
        (windowSize.width - popupContentSize.width) / 2,
        (hingeTopPx - popupContentSize.height) / 2,
    )
}

/**
 * Above the anchor (the track) at [fraction] of its width, inside its horizontal bounds. Under the anchor instead when
 * the space above is cut by the window top or by a hinge whose bottom edge ([hingeBottomPx], window px) is above it.
 */
internal class SeekPreviewBubblePosition(
    private val fraction: Float,
    private val hingeBottomPx: Int?,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val maxX = (anchorBounds.right - popupContentSize.width).coerceAtLeast(anchorBounds.left)
        val x = (anchorBounds.left + anchorBounds.width * fraction - popupContentSize.width / 2f).roundToInt()
        val above = anchorBounds.top - popupContentSize.height
        val minY = hingeBottomPx?.takeIf { it <= anchorBounds.top } ?: 0
        return IntOffset(x.coerceIn(anchorBounds.left, maxX), if (above >= minY) above else anchorBounds.bottom)
    }
}
