# SPDX-License-Identifier: GPL-3.0-only
"""Show a local, chapter-aware preview in the tabletop header while scrubbing."""
from pathlib import Path
from sys import argv

player = Path(argv[1]) / "composeApp/src/commonMain/kotlin/com/nuvio/app/features/player"


def replace_once(source, old, new):
    if source.count(old) != 1:
        raise ValueError(f"Unexpected player source near {old[:60]!r}")
    return source.replace(old, new)


runtime = player / "PlayerScreenRuntimeUi.kt"
shell = player / "PlayerControls.kt"
fold = player / "FoldControls.kt"

# Scrubbing position can linger during buffering. Pass the gesture flag instead.
ui = replace_once(runtime.read_text(), "            foldLayout = folded,", """            foldLayout = folded,
            previewScrub = folded && isScrubbingTimeline,
            showPreviewChapter = playerSettingsUiState.chapterTitleEnabled,""")
controls = replace_once(shell.read_text(), """    onWake: () -> Unit = {},
) {
    if (foldLayout) {""", """    onWake: () -> Unit = {},
    previewScrub: Boolean = false,
    showPreviewChapter: Boolean = false,
) {
    if (foldLayout) {""")
controls = replace_once(controls, "            dimmed = !showPlaybackControls,", """            dimmed = !showPlaybackControls,
            previewScrub = previewScrub,
            showPreviewChapter = showPreviewChapter,""")
source = replace_once(fold.read_text(), "    dimmed: Boolean,", """    dimmed: Boolean,
    previewScrub: Boolean,
    showPreviewChapter: Boolean,""")

header = """            NowPlayingTile(
                title = title,
                seasonNumber = seasonNumber,
                episodeNumber = episodeNumber,
                episodeTitle = episodeTitle,
                onNextEpisodeClick = onNextEpisodeClick?.let(interact),
                modifier = Modifier.weight(1f),
            )"""
source = replace_once(source, header, """            if (previewScrub && playbackSnapshot.durationMs > 0L) {
                ScrubPreviewTile(
                    snapshot = playbackSnapshot,
                    positionMs = displayedPositionMs,
                    chapters = if (showPreviewChapter) chapters else emptyList(),
                    modifier = Modifier.weight(1f),
                )
            } else {
""" + "\n".join("    " + line for line in header.splitlines()) + """
            }""")

source += '''
@Composable
private fun ScrubPreviewTile(
    snapshot: PlayerPlaybackSnapshot,
    positionMs: Long,
    chapters: List<PlayerChapter>,
    modifier: Modifier,
) {
    val duration = snapshot.durationMs
    val target = positionMs.coerceIn(0L, duration)
    // This tile leaves composition on release. Clock ticks must not move the baseline.
    val origin = remember { snapshot.positionMs.coerceIn(0L, duration) }
    val delta = target - origin
    val sign = if (delta < 0L) "−" else "+"
    val index = PlayerChapters.indexAt(chapters, target)
    val chapter = chapters.getOrNull(index)
    val detail = if (chapter != null) {
        val name = chapter.title?.takeIf { it.isNotBlank() }
            ?: stringResource(Res.string.compose_player_chapter_number, index + 1)
        val end = (chapters.getOrNull(index + 1)?.startMs ?: duration).coerceIn(target, duration)
        val remaining = stringResource(Res.string.compose_player_chapter_remaining, formatPlaybackTime(end - target))
        "$name • $remaining"
    } else {
        "${(target.toDouble() / duration * 100).roundToInt()}%"
    }
    Tile(onClick = null, modifier = modifier.fillMaxHeight()) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            Text(
                text = "${formatPlaybackTime(target)}  •  $sign${formatPlaybackTime(kotlin.math.abs(delta))}",
                style = MaterialTheme.nuvioTypeScale.bodyMd.copy(fontWeight = FontWeight.SemiBold),
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = detail,
                style = MaterialTheme.nuvioTypeScale.labelSm,
                color = Color.White.copy(alpha = 0.8f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
'''

# Validate every anchor before writing any of the three files.
runtime.write_text(ui)
shell.write_text(controls)
fold.write_text(source)
