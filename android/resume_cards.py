# SPDX-License-Identifier: GPL-3.0-only
"""Present the same actual playback point across Home's three row styles."""
from pathlib import Path
import sys

PATH = Path("composeApp/src/commonMain/kotlin/com/nuvio/app/features/home/components/HomeContinueWatchingSection.kt")

# Also compiled by the standalone JVM test. No repository writes or playback decisions.
TIMING = """private fun foldTimecode(position: Long, duration: Long): String? {
    // Only show a precise clock when the provider supplied a real offset.
    if (position < 1000L || (duration > 0L && position >= duration)) return null
    val seconds = position / 1000L
    val hours = seconds / 3600L
    if (hours > 99L) return null
    val minutes = seconds / 60L % 60L
    val tail = (seconds % 60L).toString().padStart(2, '0')
    return if (hours == 0L) "$minutes:$tail"
        else "$hours:${minutes.toString().padStart(2, '0')}:$tail"
}

private data class FoldResume(val fraction: Float, val minutesLeft: Long?)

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
private val FoldInk = Color(0xFF080D14)
private val FoldMint = Color(0xFF85F5D3)

@Composable
private fun FoldClock(time: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.clip(RoundedCornerShape(50))
            .background(FoldInk.copy(alpha = 0.86f))
            .padding(start = 5.dp, end = 8.dp, top = 3.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Icon(androidx.compose.material.icons.Icons.Rounded.PlayArrow, null,
            modifier = Modifier.size(15.dp), tint = FoldMint)
        Text(text = time, color = Color.White, fontSize = 12.sp, lineHeight = 15.sp,
            fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun FoldTimeline(progress: Float, modifier: Modifier, height: Dp,
    trackColor: Color, ink: Color = FoldMint) {
    // Paint all three parts in one draw, without a layer per segment.
    androidx.compose.foundation.Canvas(modifier.height(maxOf(height, 6.dp))) {
        val r = minOf(size.height / 2f, size.width / 2f)
        if (r > 0f) {
            val rtl = layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl
            val start = if (rtl) size.width - r else r
            val end = size.width - start
            val y = size.height / 2f
            val marker = Offset(start + (end - start) * progress.coerceIn(0f, 1f), y)
            val cap = androidx.compose.ui.graphics.StrokeCap.Round
            drawLine(trackColor, Offset(start,y), Offset(end,y), r, cap)
            drawLine(ink, Offset(start,y), marker, r, cap)
            drawCircle(ink, r, marker)
        }
    }
}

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
                        if (resume.minutesLeft != null && resume.minutesLeft > 0L && !largeText && (clock != null || !isCompact)) {
                            Text(
                                text = clock ?: "${continueWatchingProgressPercent(resume.fraction)}%",
                                modifier = Modifier.padding(start = 6.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = if (layout.progressLabelSize.value < 12f) 12.sp else layout.progressLabelSize,
                                maxLines = 1,
                            )
                        }
                    }
                    FoldTimeline(
                        progress = resume.fraction,
                        modifier = Modifier.fillMaxWidth(),
                        height = layout.progressHeight,
                        trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f),
                        ink = MaterialTheme.colorScheme.primary,
                    )
                }
"""

POSTER = """                if (clock != null && !item.shufflePlayback && layout.posterCardWidth >= 112.dp &&
                    androidx.compose.ui.platform.LocalDensity.current.fontScale <= 1.2f) {
                    FoldClock(clock, Modifier.align(Alignment.TopEnd).padding(6.dp))
                }
                Column(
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
                    FoldTimeline(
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
    # Cache the gradient until size changes. Keep the scrim behind the text
    # even if loading artwork fails or the provider has no image at all.
    prefix = once(prefix, "import androidx.compose.ui.draw.drawWithContent",
                  "import androidx.compose.ui.draw.drawWithCache" + "\n" +
                  "import androidx.compose.material.icons.rounded.PlayArrow")
    a = card.index("                    .drawWithContent {")
    b = card.index("                contentScale = ContentScale.Crop,", a)
    card = card[:a].rstrip() + "," + "\n" + card[b:]
    a = card.index("        if (item.shufflePlayback)")
    card = card[:a] + """        Spacer(Modifier.fillMaxSize().drawWithCache {
            val shade = Brush.verticalGradient(
                0f to Color.Transparent,
                0.32f to FoldInk.copy(alpha = 0.12f),
                0.70f to FoldInk.copy(alpha = 0.82f),
                1f to FoldInk,
            )
            onDrawBehind { drawRect(shade) }
        })
        val showClock = !item.shufflePlayback && !largeText && cardMetrics.width >= 215.dp
        if (clock != null && showClock) {
            FoldClock(clock, Modifier.align(Alignment.TopStart).padding(cardMetrics.badgeInset))
        }
""" + card[a:]
    card = card.replace("    val backgroundColor = MaterialTheme.colorScheme.background" + "\n", "")
    card = card.replace("MaterialTheme.colorScheme.onBackground", "Color.White")
    card = once(card, "fontSize = cardMetrics.badgeTextSize,", "fontSize = maxOf(11f, cardMetrics.badgeTextSize.value).sp,")
    card = once(card, ".background(badgeBackground)", ".background(if (resume.fraction > 0f) FoldInk.copy(alpha = 0.86f) else badgeBackground)")
    card = once(card, ".align(Alignment.TopEnd)", """.align(Alignment.TopEnd)
                .fillMaxWidth(if ((clock != null && showClock) || item.shufflePlayback) 0.52f else 1f)
                .wrapContentWidth(Alignment.End)""")
    prefix = once(prefix, "import androidx.compose.foundation.layout.width" + "\n",
                  "import androidx.compose.foundation.layout.width" + "\n" +
                  "import androidx.compose.foundation.layout.wrapContentWidth" + "\n")
    a = card.index("            Box(", card.index("        if (item.progressFraction > 0f) {"))
    b = card.index("\n" + "        }" + "\n", a)
    card = card[:a] + """            FoldTimeline(
                progress = item.progressFraction,
                modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth()
                    .padding(horizontal = cardMetrics.progressHorizontalPadding, vertical = 1.dp),
                height = cardMetrics.progressHeight,
                trackColor = Color.White.copy(alpha = 0.30f),
            )""" + card[b:]
    def prepare(part, large):
        intro = "    val resume = item.foldResumeInfo()\n"
        intro += """    val clock = if (resume.fraction > 0f)
        remember(item.resumePositionMs, item.durationMs) { foldTimecode(item.resumePositionMs, item.durationMs) }
        else null
"""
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
