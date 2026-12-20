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
import androidx.compose.ui.semantics.clearAndSetSemantics''')
source = source.replace(anchor, '''            if (com.nuvio.app.FoldOptions.available) {
                CaptionPlacementTile(captionLayout) { enabled ->
                    onInteraction()
                    com.nuvio.app.FoldOptions.change("subtitles", enabled)
                }
            }
''' + anchor)
source += '''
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
controls.write_text(source)
