# SPDX-License-Identifier: GPL-3.0-only
"""Refine the final tabletop controls after the caption and glass patches."""
from pathlib import Path
import sys

def apply(root):
    path = Path(root) / 'composeApp/src/commonMain/kotlin/com/nuvio/app/features/player/FoldControls.kt'
    source = path.read_text()
    def edit(old, new, count=1):
        nonlocal source
        if source.count(old) != count:
            raise ValueError('Unexpected player control layout at ' + old[:70])
        source = source.replace(old, new)

    edit('import androidx.compose.ui.semantics.Role', '''import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn''')
    edit('private val TileGap = 10.dp', '''private val TileGap = 8.dp

// A horizontal lane can grow with the font without squeezing its neighbours.
@Composable
private fun Modifier.actionBounds(): Modifier {
    val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceIn(1f, 2f)
    return width(104.dp * scale).height(80.dp + 40.dp * (scale - 1f))
}''')
    for width in (88, 92, 100):
        edit(f'Modifier.width({width}.dp).height(76.dp)', 'Modifier.actionBounds()')
    edit('fontSize = 11.sp, lineHeight = 13.sp', 'fontSize = 12.sp, lineHeight = 15.sp', 3)
    edit('color = Color.White.copy(alpha = 0.8f),\n                textAlign', 'color = Color.White.copy(alpha = 0.92f),\n                textAlign')
    edit('.semantics { contentDescription = label }', '.semantics { contentDescription = label; stateDescription = value }')
    edit('.semantics { contentDescription = "Subtitles below the hinge" }', '''.semantics {
                contentDescription = "Subtitles below the hinge"
                stateDescription = if (belowHinge) "Below hinge" else "On video"
            }''')
    edit(r'"Subtitles\nBelow hinge" else "Subtitles\nOn video"', r'"Placement\nBelow hinge" else "Placement\nOn video"')
    # Remove idle glass surfaces behind non-interactive metadata and the timeline.
    edit('Tile(onClick = null, modifier = modifier.fillMaxHeight()) {','Box(modifier = modifier.fillMaxHeight(), contentAlignment = Alignment.Center) {', 2)
    edit('padding(start = 16.dp, end = 4.dp)', 'padding(start = 8.dp, end = 4.dp)')
    edit('style = typeScale.bodyMd.copy(fontWeight = FontWeight.SemiBold)', 'style = typeScale.bodyMd.copy(fontSize = 18.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold)')
    edit('Tile(onClick = null, modifier = Modifier.fillMaxWidth().heightIn(min = RowHeight)) {', 'Box(modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.Center) {')
    edit('padding(horizontal = 16.dp, vertical = 12.dp)', 'padding(horizontal = 4.dp, vertical = 2.dp)')
    edit('modifier = Modifier.clickable(onClick = onRuntimeClick),','''modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .clickable(role = Role.Button, onClick = onRuntimeClick)
                .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                .wrapContentSize(Alignment.Center),''')
    if 'import androidx.compose.foundation.layout.wrapContentSize\n' not in source:
        edit('import androidx.compose.foundation.layout.sizeIn', 'import androidx.compose.foundation.layout.sizeIn\nimport androidx.compose.foundation.layout.wrapContentSize')
    edit('style = MaterialTheme.nuvioTypeScale.labelSm,\n        color = Color.White.copy(alpha = 0.85f)', '''style = MaterialTheme.nuvioTypeScale.labelSm.copy(
            fontSize = 13.sp, lineHeight = 16.sp, fontFeatureSettings = "tnum",
        ),
        color = Color.White.copy(alpha = 0.94f)''')
    edit('.clickable(onClick = onClick) else Modifier)', '.clickable(role = Role.Button, onClick = onClick) else Modifier)')
    # Bound the transport cluster on wide devices. Keep 48 dp targets on phones.
    edit('horizontalArrangement = Arrangement.spacedBy(TileGap),\n        ) {\n            if (gestureController != null)', '''horizontalArrangement = Arrangement.spacedBy(TileGap, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (gestureController != null)''')
    edit('modifier = Modifier.weight(1f).fillMaxHeight()) {\n                Icon(\n                    imageVector = Icons.Rounded.', 'modifier = Modifier.weight(1f, fill = false).widthIn(max = 96.dp).fillMaxWidth().height(64.dp)) {\n                Icon(\n                    imageVector = Icons.Rounded.', 2)
    edit('modifier = Modifier.weight(1.4f).fillMaxHeight(),', 'modifier = Modifier.weight(1.16f, fill = false).widthIn(max = 116.dp).fillMaxWidth().height(76.dp),')
    edit('''                if (playbackSnapshot.isLoading) {
                    NuvioLoadingIndicator(color = Color.White, modifier = Modifier.size(NuvioTokens.Icon.xxl))''','''                val ink = Color(0xFF0B1520)
                Box(
                    modifier = Modifier.size(56.dp).background(Color(0xFFF0FAFF), androidx.compose.foundation.shape.CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                if (playbackSnapshot.isLoading) {
                    NuvioLoadingIndicator(color = ink, modifier = Modifier.size(32.dp))''')
    edit('''                        tint = Color.White,
                        modifier = Modifier.size(NuvioTokens.Icon.xxl),
                    )
                }''','''                        tint = ink,
                        modifier = Modifier.size(36.dp),
                    )
                }
                }''')
    edit('private val SideTileWidth = 56.dp','private val SideTileWidth = 48.dp')
    edit('Modifier.fillMaxSize().padding(vertical = 12.dp)', 'Modifier.fillMaxSize().padding(vertical = 8.dp)')
    edit('TimeLabel("${(fraction * 100).roundToInt()}")', 'TimeLabel("${(fraction * 100).roundToInt()}%", Modifier.clearAndSetSemantics { })')
    # Keep every control reachable in shallow tabletop panes, even with captions off.
    edit('.then(if (captionLayout) Modifier.verticalScroll(controlsScroll) else Modifier)',
         '.verticalScroll(controlsScroll)')
    edit('''modifier = if (captionLayout) Modifier.fillMaxWidth().height(76.dp)
                else Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(min = 72.dp, max = 132.dp),''',
         'modifier = Modifier.fillMaxWidth().height(if (captionLayout) 76.dp else 84.dp),')
    path.write_text(source)

if __name__ == '__main__':
    apply(sys.argv[1])
