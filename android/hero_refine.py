# SPDX-License-Identifier: GPL-3.0-only
"""Expose the native title menu and choose artwork for the measured pane."""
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
import androidx.compose.material.icons.rounded.MoreVert''')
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
s = s[:a]+'''                if (layout.isTablet && (onItemClick != null || onItemActions != null)) {
                    Row(
                        modifier = Modifier.align(Alignment.BottomEnd)
                            .padding(PaddingValues(horizontal = layout.contentHorizontalPadding).withVerticalBar())
                            .padding(bottom = layout.contentVerticalPadding + 38.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HeroActions(currentItem, onItemClick, onItemActions,
                            expanded = heroWindowWidth >= 1000.dp && LocalDensity.current.fontScale <= 1.2f)
                    }
                }

'''+s[b:]
a=s.index('                        Surface(',s.index('if (!layout.isTablet) {\n                        Spacer'))
b=s.index('                    if (items.size > 1)',a)
s=s[:a]+'''                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            HeroActions(currentItem, onItemClick, onItemActions,
                                expanded = heroWindowWidth >= 310.dp && LocalDensity.current.fontScale <= 1.5f)
                        }
                    }

'''+s[b:]
s+="""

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
            modifier = Modifier.clip(CircleShape)
                .clickable(role = androidx.compose.ui.semantics.Role.Button) { details(item) },
            color = palette.onBackground,
            contentColor = palette.background,
            shape = CircleShape,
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
        Surface(
            modifier = Modifier.size(48.dp).clip(CircleShape)
                .clickable(role = androidx.compose.ui.semantics.Role.Button) { more(item) },
            color = palette.surfaceContainerHigh, contentColor = palette.onSurface,
            shape = CircleShape,
        ) {
            Icon(Icons.Rounded.MoreVert, "More actions for ${item.name}", modifier = Modifier.padding(12.dp))
        }
    }
}
"""
screen.write_text(h)
hero.write_text(s)
