# SPDX-License-Identifier: GPL-3.0-only
"""Build the tabletop transport, chapter navigation and scrub preview."""
from pathlib import Path
import sys

HEADER = """    val chapter = chapters.getOrNull(index)
    val detail = if (chapter != null) {"""

METER = """    val chapter = chapters.getOrNull(index)
    // Reuse the timeline's resolved chapter. Invalid ranges fall back to the film.
    val start = chapter?.startMs ?: 0L
    val end = (chapters.getOrNull(index + 1)?.startMs ?: duration).coerceIn(target, duration)
    val local = chapter != null && start >= 0L && start <= target && end > start
    val fraction = (if (local) {
        (target - start).toDouble() / (end - start)
    } else {
        target.toDouble() / duration.coerceAtLeast(1L)
    }).toFloat().coerceIn(0f, 1f)
    val progress = "${(fraction * 100).roundToInt()}%"
    val detail = if (chapter != null) {"""

TILE = """    Box(modifier = modifier.fillMaxHeight(), contentAlignment = Alignment.Center) {"""
PREVIEW = """    // Visual feedback only. Keep the actual seek bar as the single adjustable node.
    Box(
        modifier = modifier.fillMaxHeight()
            .semantics(mergeDescendants = true) {
                if (local) stateDescription = "$progress through chapter"
            }
            .drawBehind {
                val inset = 12.dp.toPx()
                val span = size.width - 2f * inset
                if (span <= 0f) return@drawBehind
                val y = size.height - 3.dp.toPx()
                val rtl = layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl
                val from = if (rtl) size.width - inset else inset
                val to = if (rtl) inset else size.width - inset
                val cue = Offset(from + (to - from) * fraction, y)
                val thickness = 2.dp.toPx()
                val mint = Color(0xFFA5EFE0)
                drawLine(Color(0xFF65717D), Offset(from, y), Offset(to, y), thickness)
                drawLine(mint, Offset(from, y), cue, thickness)
                drawCircle(Color.White, 2.5.dp.toPx(), cue)
            },
        contentAlignment = Alignment.Center,
    ) {"""


TRANSPORT = """                Box(
                    modifier = Modifier.size(72.dp).drawBehind {
                        // One clock, shared with the seek bar. No animation loop or extra surface.
                        if (dimmed || duration <= 0L) return@drawBehind
                        val radius = size.minDimension / 2f - 3.dp.toPx()
                        if (radius < 20.dp.toPx()) return@drawBehind
                        val bounds = androidx.compose.ui.geometry.Size(radius * 2f, radius * 2f)
                        val offset = Offset(center.x - radius, center.y - radius)
                        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(
                            width = 3.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round,
                        )
                        drawCircle(Color(0x664D646F), radius, center, style = stroke)
                        if (position > 0L) {
                            drawArc(Color(0xFFA5EFE0), -90f, 360f * (position.toFloat() / duration),
                                false, offset, bounds, style = stroke)
                        }
                        if (ready) for (mark in moments.marks) {
                            val angle = (mark.toDouble() / duration - 0.25) * 2.0 * kotlin.math.PI
                            val pin = Offset(center.x + radius * kotlin.math.cos(angle).toFloat(),
                                center.y + radius * kotlin.math.sin(angle).toFloat())
                            drawCircle(Color(0xFF081C1C), 3.dp.toPx(), pin)
                            drawCircle(Color(0xFFFFDA92), 2.dp.toPx(), pin)
                        }
                    }.padding(9.dp).background(
                        if (playbackSnapshot.isPlaying) Color(0xFFF0FAFF) else Color(0xFFA5EFE0),
                        androidx.compose.foundation.shape.CircleShape,
                    ),
                    contentAlignment = Alignment.Center,
                ) {"""

CHAPTERS = """                    if (ready && chapters.isNotEmpty()) {
                        val current = PlayerChapters.indexAt(chapters, position)
                        val start = chapters.getOrNull(current)?.startMs
                        // At a chapter boundary, step back instead of seeking to the same frame.
                        val back = if (start != null && position - start >= 3000L) current else current - 1
                        val previous = chapters.getOrNull(back)?.startMs
                        val next = chapters.getOrNull(current + 1)?.startMs
                        if (previous != null && previous >= 0L && previous < position) {
                            val action = if (back == current) "Restart" else "Previous"
                            MomentButton(action, formatPlaybackTime(previous),
                                if (back == current) "Restart chapter" else "Previous chapter") {
                                jump(previous)
                            }
                        }
                        if (next != null && next > position && next < duration) {
                            MomentButton("Next", formatPlaybackTime(next), "Next chapter") { jump(next) }
                        }
                    }
"""


def transport(source):
    def replace(old, new):
        nonlocal source
        if source.count(old) != 1:
            raise ValueError("Unexpected transport anchor " + old[:64])
        source = source.replace(old, new)

    origin = source.index("        val duration = playbackSnapshot.durationMs\n")
    state = source[origin:source.index("        fun jump(to: Long)", origin)]
    replace(state, "")
    row = "        Row(\n            modifier = Modifier.fillMaxWidth().height(if (captionLayout) 76.dp else 84.dp),"
    replace(row, state + row)
    replace("""                Box(
                    modifier = Modifier.size(56.dp).background(Color(0xFFF0FAFF), androidx.compose.foundation.shape.CircleShape),
                    contentAlignment = Alignment.Center,
                ) {""", TRANSPORT)
    replace('MomentButton("Moments", "Open", "Open moments")',
            'MomentButton("Moments", if (moments.marks.isEmpty()) "Open" else "${moments.marks.size}/4", "Open moments")')
    anchor = "                    actions.forEach { action ->"
    replace(anchor, CHAPTERS + anchor)
    replace('else "Play from moment $time") {', 'else "Play from moment $time", scene = !editing) {')
    replace("primary: Boolean = false, enabled: Boolean = true, action: () -> Unit,",
            "primary: Boolean = false, enabled: Boolean = true, scene: Boolean = false, action: () -> Unit,")
    replace("primary -> Color(0xFF081C1C)", "primary -> Color(0xFF081C1C)\n        scene -> Color(0xFFFFDA92)")
    replace("primary -> Color(0xFFA5EFE0)", "primary -> Color(0xFFA5EFE0)\n        scene -> Color(0xFF352B1F)")
    return source


def apply(root):
    path = Path(root) / "composeApp/src/commonMain/kotlin/com/nuvio/app/features/player/FoldControls.kt"
    source = path.read_text()
    if "private data class FoldMoments(" not in source:
        raise ValueError("Apply moments.patch before the tabletop progress preview")
    height = "Modifier.fillMaxWidth().height(RowHeight),"
    if source.count(height) != 1:
        raise ValueError("Unexpected player header")
    source = source.replace(height, """Modifier.fillMaxWidth().height(
                RowHeight + 44.dp * (androidx.compose.ui.platform.LocalDensity.current.fontScale - 1f).coerceIn(0f, 1f)
            ),
            verticalAlignment = Alignment.CenterVertically,""")
    before, anchor, tail = source.partition("private fun ScrubPreviewTile(")
    tile, end, after = tail.partition("\n}\n")
    if not anchor or not end:
        raise ValueError("Missing tabletop scrub preview")
    replacements = (
        ("        val end = (chapters.getOrNull(index + 1)?.startMs ?: duration).coerceIn(target, duration)\n", ""),
        ('"${(target.toDouble() / duration * 100).roundToInt()}%"', "progress"),
        (HEADER, METER),
        (TILE, PREVIEW),
    )
    for old, new in replacements:
        if tile.count(old) != 1:
            raise ValueError("Unexpected tabletop preview at " + old[:50])
        tile = tile.replace(old, new)
    path.write_text(transport(before + anchor + tile + end + after))


if __name__ == "__main__":
    apply(sys.argv[1])
