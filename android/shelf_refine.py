# SPDX-License-Identifier: GPL-3.0-only
"""Unify shelf and grid captions after applying the Fold poster patches."""
from pathlib import Path
import sys

BASE = Path("composeApp/src/commonMain/kotlin/com/nuvio/app")


def replace(text, old, new):
    if text.count(old) != 1:
        raise ValueError(f"Expected one poster integration point at {old[:56]}")
    return text.replace(old, new)


def section(text, start, end, new):
    if text.count(start) != 1:
        raise ValueError("Unexpected poster block: " + start)
    i = text.index(start)
    return text[:i] + new + text[text.index(end, i + len(start)):]


LABELS = """
// Reserve two title lines so horizontal scrolling never moves the release
// line when a longer title enters the viewport. Respect scaled system fonts.
@Composable
internal fun FoldPosterCaption(title: String, detail: String?) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            minLines = 2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (!detail.isNullOrBlank()) {
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun FoldMissingArtwork(title: String) {
    val colors = MaterialTheme.colorScheme
    // Keep the fallback recognisable when a title moves between shelves.
    val accent = when (title.hashCode().and(3)) {
        0 -> colors.secondary
        1 -> colors.tertiary
        else -> colors.primary
    }
    Box(
        modifier = Modifier.fillMaxSize().drawWithCache {
            val wash = Brush.linearGradient(
                listOf(accent.copy(alpha = 0.28f), colors.surfaceContainerHigh, colors.surface),
            )
            onDrawBehind { drawRect(wash) }
        }.padding(10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = colors.onSurface,
            textAlign = TextAlign.Center,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

"""


HEADER = """    val tokens = MaterialTheme.nuvio
    val viewAll = stringResource(Res.string.home_view_all)
    val palette = MaterialTheme.colorScheme
    Row(
        modifier = modifier.fillMaxWidth()
            .heightIn(min = 48.dp)
            .then(if (onViewAllClick == null) Modifier else Modifier.clickable(
                role = androidx.compose.ui.semantics.Role.Button,
                onClickLabel = viewAll,
                onClick = onViewAllClick,
            ))
            .semantics { heading() }
            .drawWithCache {
                val ink = palette.primary
                val track = palette.onSurface.copy(alpha = 0.15f)
                val stroke = 2.dp.toPx()
                val cap = androidx.compose.ui.graphics.StrokeCap.Round
                val rtl = layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl
                // Draw only. A fling never recomposes the header or its posters.
                onDrawBehind {
                    if (state.canScrollBackward || state.canScrollForward) {
                        val layout = state.layoutInfo
                        val first = layout.visibleItemsInfo.firstOrNull()
                        val last = layout.visibleItemsInfo.lastOrNull()
                        val count = layout.totalItemsCount
                        if (first != null && last != null && count > 0 && size.width > stroke) {
                            val start = if (!state.canScrollBackward) 0f else
                                (first.index + ((layout.viewportStartOffset - first.offset).toFloat() /
                                    first.size.coerceAtLeast(1)).coerceIn(0f, 1f)) / count
                            val end = if (!state.canScrollForward) 1f else
                                (last.index + ((layout.viewportEndOffset - last.offset).toFloat() /
                                    last.size.coerceAtLeast(1)).coerceIn(0f, 1f)) / count
                            val y = size.height - stroke
                            val span = size.width - stroke
                            val left = stroke / 2f
                            val a = if (rtl) 1f - end else start
                            val b = if (rtl) 1f - start else end
                            drawLine(track, Offset(left, y), Offset(left + span, y), stroke, cap)
                            drawLine(ink, Offset(left + span * a, y), Offset(left + span * b, y), stroke, cap)
                        }
                    }
                }
            }
            .padding(bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = tokens.colors.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (onViewAllClick != null) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = palette.onSecondaryContainer,
                modifier = Modifier.size(
                    if (viewAllPillSize == NuvioViewAllPillSize.Compact) 30.dp else 34.dp,
                ).background(palette.secondaryContainer, androidx.compose.foundation.shape.CircleShape)
                    .padding(5.dp),
            )
        }
    }
}

"""


def shelf(text):
    text = replace(text, "import androidx.compose.ui.draw.alpha", """import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics""")
    text = replace(text, "import androidx.compose.ui.semantics.clearAndSetSemantics\n", "")
    text = replace(text, "itemSpacing: Dp = 10.dp", "itemSpacing: Dp = 12.dp")
    text = replace(text, "NuvioShelfSectionHeader(\n                title = title,",
                   "NuvioShelfSectionHeader(\n                state = state,\n                title = title,")
    text = replace(text, "private fun NuvioShelfSectionHeader(\n",
                   "private fun NuvioShelfSectionHeader(\n    state: LazyListState,\n")
    text = replace(text, "            if (!imageUrl.isNullOrBlank()) {", """            val failed = remember(imageUrl, fallbackImageUrl) { androidx.compose.runtime.mutableStateOf(false) }
            if (!imageUrl.isNullOrBlank() && !failed.value) {""")
    text = replace(text, "model = foldShelfImage(imageUrl, fallbackImageUrl),",
                   "model = foldShelfImage(imageUrl, fallbackImageUrl),\n                    onError = { failed.value = true },")
    text = replace(text, "Arrangement.spacedBy(NuvioTokens.Space.s6)", "Arrangement.spacedBy(8.dp)")
    text = section(text, "                Text(\n                    text = title,\n                    modifier = Modifier.padding(horizontal = NuvioTokens.Space.s14)",
                   "            }\n\n            if (!bottomLeftLogoUrl", "                FoldMissingArtwork(title)\n")
    text = replace(text, "if (!bottomLeftLogoUrl.isNullOrBlank() || !bottomLeftText.isNullOrBlank()) {",
                   "if (!failed.value && !imageUrl.isNullOrBlank() && (!bottomLeftLogoUrl.isNullOrBlank() || !bottomLeftText.isNullOrBlank())) {")
    text = section(text, "        if (shouldShowTitleBelow) {", "@Composable\nprivate fun NuvioShelfSectionHeader",
                   "        if (shouldShowTitleBelow) FoldPosterCaption(title, detailLine)\n    }\n}\n" + LABELS)
    header = text.index("private fun NuvioShelfSectionHeader(")
    start = text.index("    val tokens = MaterialTheme.nuvio", header)
    end = text.index("private val NuvioPosterShape.aspectRatio:", start)
    return text[:start] + HEADER + text[end:]


def grid(text):
    text = replace(text, "import androidx.compose.ui.text.font.FontWeight", """import com.nuvio.app.core.ui.FoldPosterCaption
import com.nuvio.app.core.ui.FoldMissingArtwork""")
    for name in ("androidx.compose.foundation.layout.height", "androidx.compose.material3.Text",
                 "androidx.compose.ui.text.style.TextOverflow"):
        text = replace(text, "import " + name + "\n", "")
    text = replace(text, "    Column(\n        modifier = modifier,", """    val shape = remember(cornerRadiusDp) { RoundedCornerShape(cornerRadiusDp.dp) }
    Column(
        modifier = modifier,""")
    text = replace(text, ".clip(RoundedCornerShape(cornerRadiusDp.dp))", ".clip(shape)")
    text = replace(text, "shape = RoundedCornerShape(cornerRadiusDp.dp),", "shape = shape,")
    text = replace(text, "if (item.poster != null)", """val failed = remember(item.poster, item.rawPosterUrl) { androidx.compose.runtime.mutableStateOf(false) }
            if (!item.poster.isNullOrBlank() && !failed.value)""")
    text = replace(text, "model = imageModel,", "model = imageModel,\n                    onError = { failed.value = true },")
    text = section(text, "                // A missing poster", "            }\n            NuvioPosterWatchedOverlay(",
                   "                FoldMissingArtwork(item.name)\n")
    return section(text, "        if (!hideLabels) {", "private fun PosterShape.posterGridAspectRatio", """        if (!hideLabels) {
            FoldPosterCaption(item.name, item.releaseInfo?.let { formatReleaseDateForDisplay(it) })
        }
    }
}

""")


def apply(root):
    base = root / BASE
    a = base / 'core/ui/ShelfComponents.kt'
    b = base / 'features/home/components/PosterGrid.kt'
    output = shelf(a.read_text()), grid(b.read_text())
    a.write_text(output[0])
    b.write_text(output[1])


if __name__ == "__main__":
    apply(Path(sys.argv[1]))
