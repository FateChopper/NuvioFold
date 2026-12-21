# SPDX-License-Identifier: GPL-3.0-only
"""Apply to the fully integrated FoldControls after the caption and timeline patches."""
from pathlib import Path
import sys

target = Path(sys.argv[1]) / 'composeApp/src/commonMain/kotlin/com/nuvio/app/features/player/FoldControls.kt'
body = target.read_text()


def replace(old, new):
    global body
    if body.count(old) != 1:
        raise ValueError('Unexpected FoldControls source at ' + old[:70])
    body = body.replace(old, new)


replace('import androidx.compose.ui.graphics.SolidColor', '''import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import com.nuvio.app.FoldOptions''')
replace('''private val TileColor = Color.White.copy(alpha = 0.08f)
private val TileBorder = Color.White.copy(alpha = 0.06f)''', '''// The tabletop has an opaque black backing. No video sampling, second blur or
// perpetual animation. Each tile keeps its own brush cache at its actual size.
@Composable
private fun Modifier.foldLens(accent: Brush? = null): Modifier {
    val shape = TileShape
    val base = this.clip(shape)
    if (FoldOptions.useSolidBar) return base.background(
        if (accent == null) Color(0xFF1C1D22) else Color(0xFF393D47)
    ).border(1.dp, Color(0xFF474B53), shape)
    val edge = remember(accent != null) {
        Brush.linearGradient(
            0.0f to Color(0x91FFFFFF),
            0.28f to Color(0x27EAF3FF),
            0.55f to Color(0x12B9C6E0),
            0.85f to Color(0x40D4E6FF),
            1f to Color(0x74FFFFFF),
        )
    }
    return base.drawWithCache {
        val frost = Brush.verticalGradient(
            0.00f to Color(0xFF30353F),
            0.24f to Color(0xFF1E222C),
            0.72f to Color(0xFF14161D),
            1.00f to Color(0xFF1C2029),
        )
        val reflection = Brush.radialGradient(
            colors = listOf(Color(0x20CDE9FF), Color(0x00CDE9FF)),
            center = Offset(size.width * 0.17f, -size.height * 0.55f),
            radius = size.height.coerceAtLeast(1f),
        )
        onDrawBehind {
            drawRect(frost)
            if (accent != null) drawRect(accent, alpha = 0.22f)
            drawRect(reflection)
        }
    }.border(if (accent == null) 0.8.dp else 1.1.dp, edge, shape)
}''')
replace('    background: Brush = SolidColor(TileColor),\n','')
replace('''            .clip(TileShape)
            .background(background)
            .then(if (accentFill != null) Modifier.background(accentFill, alpha = 0.5f) else Modifier)
            .border(NuvioTokens.Border.thin, TileBorder, TileShape)''',
        '''            .foldLens(accentFill)''')
replace('''            .clip(TileShape)
            .background(TileColor)
            .border(NuvioTokens.Border.thin, TileBorder, TileShape)
            .drawBehind {
                clipRect(top = size.height * (1f - fraction)) {
                    drawRect(brush = accent, alpha = 0.5f)
                }
            }''','''            .foldLens()
            .drawBehind {
                val surface = size.height * (1f - fraction)
                if (fraction > 0f) clipRect(top = surface) {
                    drawRect(brush = accent, alpha = 0.26f)
                    if (fraction < 1f) drawLine(
                        color = Color.White.copy(alpha = if (adjusting) 0.92f else 0.58f),
                        start = Offset(0f, surface), end = Offset(size.width, surface),
                        strokeWidth = (if (adjusting) 3.dp else 2.dp).toPx(),
                    )
                }
            }''')
target.write_text(body)
