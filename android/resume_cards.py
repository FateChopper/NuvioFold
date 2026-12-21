# SPDX-License-Identifier: GPL-3.0-only
"""Present the same actual playback point across Home's three row styles."""
from pathlib import Path
import sys

PATH = Path("composeApp/src/commonMain/kotlin/com/nuvio/app/features/home/components/HomeContinueWatchingSection.kt")

# Also compiled by the standalone JVM test. No repository writes or playback decisions.
TIMING = """private data class FoldResume(val fraction: Float, val minutesLeft: Long?)

private fun foldResume(
    nextUp: Boolean, position: Long, duration: Long, fraction: Float, resumeFraction: Float?,
): FoldResume {
    if (nextUp) return FoldResume(0f, null)
    val point = when {
        duration > 0L && position > 0L -> position.coerceAtMost(duration)
        else -> null
    }
    val played = when {
        point != null -> point.toDouble() / duration
        resumeFraction != null && resumeFraction.isFinite() && resumeFraction > 0f -> resumeFraction.toDouble()
        fraction.isFinite() -> fraction.toDouble()
        else -> 0.0
    }.coerceIn(0.0, 1.0)
    if (duration <= 0L || played <= 0.0) return FoldResume(played.toFloat(), null)
    val elapsed = point ?: kotlin.math.round(duration * played).toLong().coerceIn(0L, duration)
    val left = duration - elapsed
    // Round up partial minutes and avoid overflow at Long.MAX_VALUE.
    return FoldResume(played.toFloat(), if (left == 0L) 0L else 1L + (left - 1L) / 60_000L)
}
"""

SUPPORT = """
private fun ContinueWatchingItem.foldResumeInfo() = foldResume(
    isNextUp, resumePositionMs, durationMs, progressFraction, resumeProgressFraction,
)

@Composable
private fun FoldResume.label(): String {
    val minutes = minutesLeft ?: return stringResource(
        Res.string.home_continue_watching_watched,
        "${continueWatchingProgressPercent(fraction)}%",
    )
    return when {
        minutes == 0L -> stringResource(Res.string.episodes_cd_watched)
        minutes >= 60L -> stringResource(Res.string.home_continue_watching_hours_minutes_left, minutes / 60L, minutes % 60L)
        else -> stringResource(Res.string.home_continue_watching_minutes_left, minutes)
    }
}

@Composable
private fun foldEpisodeLabel(code: String, started: Boolean): String =
    if (started) stringResource(Res.string.action_resume_episode, code) else code

"""

WIDE = """                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = resume.label(),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = if (layout.progressLabelSize.value < 12f) 12.sp else layout.progressLabelSize,
                                fontWeight = FontWeight.SemiBold,
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (resume.minutesLeft != null && resume.minutesLeft > 0L && !largeText) {
                            Text(
                                text = "${continueWatchingProgressPercent(resume.fraction)}%",
                                modifier = Modifier.padding(start = 6.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = if (layout.progressLabelSize.value < 12f) 12.sp else layout.progressLabelSize,
                                maxLines = 1,
                            )
                        }
                    }
                    NuvioProgressBar(
                        progress = resume.fraction,
                        modifier = Modifier.fillMaxWidth(),
                        height = layout.progressHeight,
                        trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f),
                    )
                }
"""

POSTER = """                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(6.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xED0F1219))
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (item.seasonNumber != null && item.episodeNumber != null) {
                        Text(
                            text = localizedContinueWatchingMetaLine(item),
                            color = Color.White.copy(alpha = 0.80f),
                            fontSize = if (layout.posterBadgeTextSize.value < 12f) 12.sp else layout.posterBadgeTextSize,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = resume.label(),
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = if (layout.progressLabelSize.value < 12f) 12.sp else layout.progressLabelSize,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    NuvioProgressBar(
                        progress = resume.fraction,
                        modifier = Modifier.fillMaxWidth(),
                        height = layout.progressHeight,
                        trackColor = Color.White.copy(alpha = 0.23f),
                    )
                }
"""


def once(src, old, new):
    if src.count(old) != 1:
        raise ValueError("Unexpected Continue Watching anchor " + old[:70])
    return src.replace(old, new)


def apply(root):
    p = Path(root) / PATH
    source = p.read_text()
    if "private data class FoldResume(" in source:
        raise ValueError("Already applied Home resume upgrade")
    prefix, rest = source.split("private fun ContinueWatchingCard(")
    card, rest = rest.split("private fun ContinueWatchingWideCard(")
    wide, rest = rest.split("private fun ContinueWatchingPosterCard(")
    poster, tail = rest.split("private fun ArtworkPanel(")
    if [part.count("item.progressFraction") for part in (card, wide, poster)] != [6, 4, 3]:
        raise ValueError("Continue Watching progress model changed")
    start = card.index("    if (item.progressFraction > 0f) {",card.index("private fun continueWatchingCardBadgeText("))
    end = card.index("    return when {", start)
    card = card[:start] + "    if (resume.fraction > 0f) return resume.label()\n\n" + card[end:]
    card = once(card,"    airDateText: String?,\n): String {","    airDateText: String?,\n    resume: FoldResume,\n): String {")
    card = once(card,"continueWatchingCardBadgeText(item = item, airDateText = airDateText)",
                "continueWatchingCardBadgeText(item = item, airDateText = airDateText, resume = resume)")
    card = once(card,"text = episodeCode,", "text = foldEpisodeLabel(episodeCode, resume.fraction > 0f && !largeText),")
    card = once(card,"if (episodeTitle != null) {","if (episodeTitle != null && !largeText) {")
    wide = once(wide, ".padding(layout.wideContentPadding),",
                """.padding(horizontal = layout.wideContentPadding,
                    vertical = if (largeText) 5.dp else layout.wideContentPadding),""")
    wide = once(wide, "fontSize = layout.wideTitleSize,",
                "fontSize = layout.wideTitleSize, lineHeight = layout.wideTitleSize * 1.2f,")
    wide = wide.replace("fontSize = layout.wideMetaSize,", "fontSize = layout.wideMetaSize, lineHeight = layout.wideMetaSize * 1.2f,")
    wide = once(wide,"text = wideMetaLine,", """text = foldEpisodeLabel(
                        wideMetaLine,
                        resume.fraction > 0f && item.seasonNumber != null && item.episodeNumber != null && !largeText,
                    ),""")
    wide = once(wide,"if (episodeTitle != null) {", "if (episodeTitle != null && !largeText && (!isCompact || resume.fraction <= 0f)) {")
    wide = once(wide,"Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {",
                "Column(verticalArrangement = Arrangement.spacedBy(if (isCompact || largeText) 2.dp else 4.dp)) {")
    start = wide.index("                Column(verticalArrangement", wide.index("if (item.progressFraction > 0f)"))
    end = wide.index("\n            }\n", start)
    wide = wide[:start] + WIDE.rstrip() + wide[end:]
    start = poster.index("                Box(", poster.index("if (item.progressFraction > 0f)"))
    end = poster.index("\n            }\n",start)
    poster = poster[:start] + POSTER.rstrip() + poster[end:]
    poster = once(poster,"\n            if (item.seasonNumber != null && item.episodeNumber != null) {",
                  "\n            if (resume.fraction <= 0f && item.seasonNumber != null && item.episodeNumber != null) {")
    def prepare(part, large):
        intro = "    val resume = item.foldResumeInfo()\n"
        if large:
            intro += "    val largeText = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.1f\n"
        return once(part.replace("item.progressFraction", "resume.fraction"), "\n) {\n    val ", "\n) {\n" + intro + "    val ")
    prefix = once(prefix, "private fun continueWatchingProgressPercent(", TIMING + SUPPORT + "private fun continueWatchingProgressPercent(")
    output = (prefix + "private fun ContinueWatchingCard(" + prepare(card, True) +
              "private fun ContinueWatchingWideCard(" + prepare(wide, True) +
              "private fun ContinueWatchingPosterCard(" + prepare(poster, False) +
              "private fun ArtworkPanel(" + tail)
    p.write_text(output)


if __name__ == "__main__":
    apply(sys.argv[1])
