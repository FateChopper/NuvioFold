# SPDX-License-Identifier: GPL-3.0-only
"""Add a caption placement switch to the tabletop player's existing action row."""
from pathlib import Path
from sys import argv

controls = Path(argv[1]) / 'composeApp/src/commonMain/kotlin/com/nuvio/app/features/player/FoldControls.kt'
source = controls.read_text()
if source.count('val captionLayout = com.nuvio.app.FoldOptions.subtitles') != 1:
    raise ValueError('Run fold_subtitles.py before installing the tabletop control')

imports = 'import androidx.compose.foundation.horizontalScroll'
anchor = '            actions.forEach { action ->\n                ActionTile(action = action, onClick = interact(action.onClick))'
if source.count(imports) != 1 or source.count(anchor) != 1 or 'CaptionPlacementTile(' in source:
    raise ValueError('Unexpected tabletop action row or switch already installed')

source = source.replace(imports, imports + '''
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.clearAndSetSemantics''')
source = source.replace(anchor, '''            if (com.nuvio.app.FoldOptions.available) {
                CaptionPlacementTile(captionLayout) { enabled ->
                    onInteraction()
                    com.nuvio.app.FoldOptions.change("subtitles", enabled)
                }
                if (captionLayout) {
                    CaptionReadingTile(true, FoldOptions.largeCaptions) { enabled ->
                        onInteraction()
                        FoldOptions.change("largeCaptions", enabled)
                    }
                    CaptionReadingTile(false, FoldOptions.lowCaptions) { enabled ->
                        onInteraction()
                        FoldOptions.change("lowCaptions", enabled)
                    }
                }
            }
''' + anchor)
source += '''
// Use actual controls so touch, keyboard and accessibility share the same settings.
@Composable
private fun CaptionReadingTile(sizeOption: Boolean, checked: Boolean, onChange: (Boolean) -> Unit) {
    val label = if (sizeOption) "Larger tabletop subtitles" else "Lower tabletop subtitles"
    val name = if (sizeOption) "Text size" else "Position"
    val value = if (sizeOption) {
        if (checked) "Large" else "Standard"
    } else if (checked) "Lower" else "Center"
    Tile(
        onClick = null,
        modifier = Modifier.width(88.dp).height(76.dp)
            .clip(TileShape)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .semantics { contentDescription = label },
        accentFill = if (checked) MaterialTheme.themePalette.accentBrush() else null,
    ) {
        Column(
            modifier = Modifier.clearAndSetSemantics { },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val glyph = Modifier.size(NuvioTokens.Icon.md)
            if (sizeOption) {
                Box(glyph, contentAlignment = Alignment.Center) {
                    Text("Aa", color = Color.White, maxLines = 1,
                        style = MaterialTheme.nuvioTypeScale.labelSm.copy(
                            fontSize = if (checked) 17.sp else 14.sp,
                            lineHeight = 19.sp, fontWeight = FontWeight.SemiBold))
                }
            } else {
                Box(glyph.drawBehind {
                    val w = size.width
                    val h = size.height
                    val where = if (checked) 0.72f else 0.5f
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.83f),
                        topLeft = Offset(w * 0.07f, h * 0.12f),
                        size = androidx.compose.ui.geometry.Size(w * 0.86f, h * 0.76f),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.14f),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.45.dp.toPx()),
                    )
                    drawLine(Color.White, Offset(w * 0.28f, where * h),
                        Offset(w * 0.72f, where * h), strokeWidth = 2.dp.toPx(),
                        cap = androidx.compose.ui.graphics.StrokeCap.Round)
                })
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = "$name\\n$value",
                style = MaterialTheme.nuvioTypeScale.labelSm.copy(fontSize = 11.sp, lineHeight = 13.sp),
                color = Color.White,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun CaptionPlacementTile(belowHinge: Boolean, onChange: (Boolean) -> Unit) {
    Tile(
        onClick = null,
        modifier = Modifier.width(100.dp).height(76.dp)
            .clip(TileShape)
            .toggleable(value = belowHinge, role = Role.Switch, onValueChange = onChange)
            .semantics { contentDescription = "Subtitles below the hinge" },
        accentFill = if (belowHinge) MaterialTheme.themePalette.accentBrush() else null,
    ) {
        Column(
            modifier = Modifier.clearAndSetSemantics { },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                appIconPainter(AppIconResource.PlayerSubtitles),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(NuvioTokens.Icon.md),
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = if (belowHinge) "Subtitles\\nBelow hinge" else "Subtitles\\nOn video",
                style = MaterialTheme.nuvioTypeScale.labelSm.copy(fontSize = 11.sp, lineHeight = 13.sp),
                color = Color.White,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
'''
# Let assistive input adjust both levels via the same platform controllers.
def change(old, new, count=1):
    global source
    if source.count(old) != count:
        raise ValueError(f'Unexpected tabletop level controls near {old[:50]}')
    source = source.replace(old, new)

change('                LevelTile(\n', '                LevelTile(\n                    onInteraction = onInteraction,\n', 2)
change('    write: (Float) -> Float?,', '''    write: (Float) -> Float?,
    onInteraction: () -> Unit,''')
anchor = '                progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)'
change(anchor, anchor + '''
                if (level != null) {
                    setProgress { value ->
                        if (!value.isFinite()) return@setProgress false
                        val applied = write(value.coerceIn(0f, 1f)) ?: return@setProgress false
                        level = applied
                        onInteraction()
                        true
                    }
                }''')
controls.write_text(source)
