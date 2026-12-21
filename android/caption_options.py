# SPDX-License-Identifier: GPL-3.0-only
"""Add lower-pane text size and position preferences after fold_subtitles.py."""
from pathlib import Path
import sys

TARGET = Path("composeApp/src/commonMain/kotlin/com/nuvio/app/features/player/TabletopSubtitles.kt")

# This code is shared by the actual overlay and the offline JVM geometry tests.
GEOMETRY = """internal fun foldCaptionScale(expanded: Boolean, large: Boolean): Float = when {
    !expanded -> 1f
    large -> 1.8f
    else -> 1.35f
}

internal fun foldCaptionFit(available: Int, measured: Int): Float =
    (available.coerceAtLeast(0).toFloat() / measured.coerceAtLeast(1)).coerceAtMost(1f)

// The panel has already excluded system insets. Align the center of the
// measured text block, lifting long translations just enough to keep every line.
internal fun foldCaptionTop(available: Int, drawn: Float, low: Boolean): Int {
    val anchor = if (low) 0.70f else 0.50f
    val room = (available - drawn).coerceAtLeast(0f)
    return (available * anchor - drawn / 2f).coerceIn(0f, room).toInt()
}

"""


def apply(root):
    target = Path(root) / TARGET
    source = target.read_text()
    marker = "@Composable\ninternal fun FoldSubtitleOverlay("
    edits = [
        (marker, GEOMETRY + marker),
        ("    // Retain line breaks, spans and the user's font. Fit very long cues to the pane.",
         """    // Only expanded tabletop text observes these device preferences.
    val large = band.expanded && com.nuvio.app.FoldOptions.largeCaptions
    val low = band.expanded && com.nuvio.app.FoldOptions.lowCaptions
    val scale = foldCaptionScale(band.expanded, large)"""),
        ("StyledSubtitleText(lines, style, scale = if (band.expanded) 1.35f else 1f)",
         "StyledSubtitleText(lines, style, scale = scale)"),
        ("val factor = (constraints.maxHeight.toFloat() / row.height.coerceAtLeast(1)).coerceAtMost(1f)",
         "val factor = foldCaptionFit(constraints.maxHeight, row.height)"),
        ("y = ((constraints.maxHeight - row.height * factor) / 2f).toInt(),",
         "y = foldCaptionTop(constraints.maxHeight, row.height * factor, low),"),
    ]
    for old, new in edits:
        if source.count(old) != 1:
            raise ValueError("Unexpected tabletop subtitle layout at " + old[:65])
        source = source.replace(old, new)
    target.write_text(source)


if __name__ == "__main__":
    apply(sys.argv[1])
