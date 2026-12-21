# SPDX-License-Identifier: GPL-3.0-only
"""Add a chapter-relative progress preview to the tabletop scrub header."""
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
    path.write_text(before + anchor + tile + end + after)


if __name__ == "__main__":
    apply(sys.argv[1])
