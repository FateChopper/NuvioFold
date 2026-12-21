# SPDX-License-Identifier: GPL-3.0-only
"""Give the featured title a wide cinematic stage and responsive navigation."""
from pathlib import Path
import sys

home = Path(sys.argv[1]) / "composeApp/src/commonMain/kotlin/com/nuvio/app/features/home"
hero = home / "components/HomeHeroSection.kt"
screen = home / "HomeScreen.kt"


def change(text, old, new):
    if text.count(old) != 1:
        raise ValueError("Hero integration point changed: " + old[:75])
    return text.replace(old, new)


h = change(screen.read_text(), 'items = homeHeroState.items,', '''items = homeHeroState.items,
                                onItemActions = onPosterLongClick,''')
s = change(hero.read_text(), 'import androidx.compose.material.icons.rounded.Info', '''import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.foundation.border''')
s = change(s, '    onItemClick: ((MetaPreview) -> Unit)? = null,', '''    onItemActions: ((MetaPreview) -> Unit)? = null,
    onItemClick: ((MetaPreview) -> Unit)? = null,''')
s = change(s, 'val layerImageUrl = items[layer.itemIndex].banner ?: items[layer.itemIndex].poster', '''val art = items[layer.itemIndex]
                            val portrait = layout.heroHeight > heroWindowWidth
                            val banner = art.banner?.takeIf { it.isNotBlank() }
                            val poster = art.poster?.takeIf { it.isNotBlank() }
                            val first = if (portrait) poster ?: banner else banner ?: poster
                            val second = (if (portrait) banner else poster)?.takeIf { it != first }
                            var failed by remember(first, second) { mutableStateOf(false) }
                            val layerImageUrl = if (failed) second else first''')
s = change(s, 'onError = { backdropFocus.onImageFailed() },', '''onError = {
                                    if (!failed && second != null) failed = true
                                    else backdropFocus.onImageFailed()
                                },''')
a = s.index('                if (layout.isTablet && onItemClick != null)')
b = s.index('                Column(',a)
s = s[:a]+s[b:]
# Move the title actions into the same column as the wordmark. Reserve the
# remaining width for the next title instead of overlaying the synopsis.
a = s.index('                    if (!layout.isTablet) {\n                        Spacer')
b = s.index('\n                }\n            }\n        }\n    }\n}',a)
s = s[:a]+'''                    Spacer(modifier = Modifier.height(14.dp))
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val available = maxWidth
                        val scale = LocalDensity.current.fontScale
                        val roomy = available >= 480.dp && layout.isTablet
                        val index = visiblePages.last().itemIndex
                        val multiple = items.size > 1
                        val arrows = multiple && available >= 222.dp
                        val next = items[(index + 1) % items.size]
                        val previous = items[(index + items.size - 1) % items.size]
                        fun step(delta: Int) {
                            if (!pagerState.isScrollInProgress) {
                                val target = pagerState.currentPage + delta
                                if (target in 0 until pagerState.pageCount) {
                                    coroutineScope.launch { pagerState.animateScrollToPage(target) }
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = if (roomy) Arrangement.Start else Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (arrows && !roomy) {
                                HeroStep(previous.name, false, false) { step(-1) }
                                Spacer(Modifier.width(6.dp))
                            }
                            HeroActions(currentItem, onItemClick, onItemActions,
                                expanded = scale <= 1.5f && available >= (if (arrows) 366.dp else 252.dp))
                            if (arrows && roomy) {
                                Spacer(Modifier.weight(1f))
                                HeroStep(previous.name, false, false) { step(-1) }
                            }
                            if (arrows) {
                                Spacer(Modifier.width(6.dp))
                                HeroStep(next.name, true, roomy && available >= 560.dp && scale <= 1.2f) { step(1) }
                            }
                        }
                    }
                    if (items.size > 1) {
                        Spacer(Modifier.height(12.dp))
                        val ink = MaterialTheme.colorScheme.onBackground
                        val accent = MaterialTheme.colorScheme.primary
                        // Track drag position inside the graphics layer. Crossing
                        // the wrap point never sweeps through unrelated titles.
                        val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current ==
                            androidx.compose.ui.unit.LayoutDirection.Rtl
                        Box(Modifier.fillMaxWidth().height(3.dp).clip(CircleShape)
                            .background(ink.copy(alpha = 0.22f))) {
                            val total = items.size
                            Box(Modifier.fillMaxWidth(1f / total).height(3.dp)
                                .graphicsLayer {
                                    val page = pagerState.currentPage % total
                                    val slot = (page + pagerState.currentPageOffsetFraction)
                                        .coerceIn(0f, (total - 1).toFloat())
                                    translationX = size.width * slot * (if (rtl) -1f else 1f)
                                }
                                .background(accent, CircleShape))
                        }
                    }'''+s[b:]
s = change(s, 'val colors = listOf(0.76f, 0.51f, 0.12f, 0.03f)',
           'val colors = listOf(0.91f, 0.64f, 0.16f, 0.01f)')
s = change(s, 'Brush.verticalGradient(listOf(0.02f, 0.12f, 0.34f, 0.78f)',
           'Brush.verticalGradient(listOf(0.18f, 0.01f, 0.06f, 0.45f, 0.94f)')
s = change(s, 'alpha = heroVisibility(pageOffset) * backdropFocus.revealAlpha',
           '''// The rear image stays opaque under the incoming layer,
                                        // avoiding a dark flash halfway through each swipe.
                                        val front = layer.page == visiblePages.last().page
                                        alpha = (if (front && visiblePages.size > 1)
                                            heroVisibility(pageOffset)
                                        else 1f).coerceIn(0f, 1f) * backdropFocus.revealAlpha''')
# The sliding indicator replaces one animated layout node per title.
start=s.index('private fun Modifier.heroDot(')
end=s.index('private fun heroPageOffset(', start)
s=s[:start]+s[end:]
s = change(s, 'the graphics layers and the two dot measurements.', 'the graphics layers.')
s+="""

@Composable
private fun HeroStep(title: String, forward: Boolean, showTitle: Boolean, choose: () -> Unit) {
    val ink = MaterialTheme.colorScheme.onBackground
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = Modifier.clip(shape)
            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.68f))
            .border(1.dp, ink.copy(alpha = 0.24f), shape)
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = choose),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showTitle) {
            Text(title, modifier = Modifier.padding(start = 16.dp).widthIn(max = 148.dp),
                color = ink, style = MaterialTheme.typography.labelLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(
            if (forward) Icons.AutoMirrored.Rounded.KeyboardArrowRight else Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
            if (forward) "Next featured title, $title" else "Previous featured title, $title",
            modifier = Modifier.size(48.dp).padding(12.dp),
            tint = ink,
        )
    }
}

@Composable
private fun HeroActions(
    item: MetaPreview,
    details: ((MetaPreview) -> Unit)?,
    more: ((MetaPreview) -> Unit)?,
    expanded: Boolean,
) {
    val palette = MaterialTheme.colorScheme
    val label = stringResource(Res.string.home_view_details)
    if (details != null) {
        Surface(
            modifier = Modifier.clip(RoundedCornerShape(16.dp))
                .clickable(role = androidx.compose.ui.semantics.Role.Button) { details(item) },
            color = palette.primary,
            contentColor = palette.onPrimary,
            shape = RoundedCornerShape(16.dp),
        ) {
            if (expanded) {
                Text(label, modifier = Modifier.widthIn(max = 184.dp).heightIn(min = 48.dp)
                    .wrapContentHeight().padding(horizontal = 20.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else {
                Icon(Icons.Rounded.Info, label, modifier = Modifier.size(48.dp).padding(12.dp))
            }
        }
    }
    if (more != null) {
        if (details != null) Spacer(Modifier.width(6.dp))
        Surface(
            modifier = Modifier.size(48.dp).clip(RoundedCornerShape(16.dp))
                .clickable(role = androidx.compose.ui.semantics.Role.Button) { more(item) },
            color = palette.surfaceContainerHigh, contentColor = palette.onSurface,
            shape = RoundedCornerShape(16.dp),
        ) {
            Icon(Icons.Rounded.MoreVert, "More actions for ${item.name}", modifier = Modifier.padding(12.dp))
        }
    }
}
"""
screen.write_text(h)
hero.write_text(s)
