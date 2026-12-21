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

# Only the optics respond to the touch. Click, toggle, drag, wake and
# accessibility events still belong to the underlying Compose controls.
from shutil import copyfile
common = target.parent
android = Path(sys.argv[1]) / 'composeApp/src/androidMain/kotlin/com/nuvio/app'
copyfile(Path(__file__).with_name('PlayerLens.kt'), common/'PlayerLens.kt')
copyfile(Path(__file__).with_name('AndroidPlayerLens.kt'), android/'features/player/AndroidPlayerLens.kt')
main = android/'MainActivity.kt'
text = main.read_text()
anchor = '        val foldPrefs = applicationContext.getSharedPreferences("fold_motion", 0)'
assert text.count(anchor) == 1
main.write_text(text.replace(anchor, '        com.nuvio.app.features.player.installPlayerLens()\n' + anchor))
replace('import androidx.compose.ui.draw.drawWithCache','''import androidx.compose.ui.draw.drawWithCache
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.wrapContentWidth''')
replace('private val TileShape = RoundedCornerShape(NuvioTokens.Radius.xl)',
        'private val TileShape = RoundedCornerShape(20.dp)')
replace('    val edge = remember(accent != null) {','''    val lens = remember { PlayerLens.factory?.invoke() }
    val follow = FoldOptions.motion
    var pressed by remember { mutableStateOf(false) }
    val contact = remember { mutableStateOf(Offset.Zero) }
    val force = animateFloatAsState(
        targetValue = if (follow && pressed) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.76f, stiffness = 590f),
        label = "foldLensCompression",
    )
    val edge = remember {''')
replace('    return base.drawWithCache {','''    val responsive = if (!follow) this else this
        .pointerInput(Unit) {
            try {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    if (!down.isConsumed) {
                        contact.value = down.position
                        pressed = true
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val active = event.changes.firstOrNull { it.id == down.id && it.pressed }
                            if (active != null) contact.value = active.position
                        } while (active != null)
                        pressed = false
                    }
                }
            } finally { pressed = false }
        }
        .graphicsLayer {
            val amount = force.value
            scaleX = 1f - amount * 0.018f
            scaleY = 1f - amount * 0.044f
        }
    return responsive.clip(shape).drawWithCache {''')
replace('''            drawRect(frost)
            if (accent != null) drawRect(accent, alpha = 0.22f)
            drawRect(reflection)''','''            val pressure = force.value.coerceIn(0f, 1f)
            val position = if (pressure > 0f) contact.value else center
            if (lens?.draw(this, position, pressure, accent != null) != true) {
                drawRect(frost)
                drawRect(reflection)
                if (pressure > 0f) drawCircle(
                    color = Color.White, alpha = 0.09f * pressure,
                    center = position, radius = size.height * 0.8f,
                )
            }
            if (accent != null) drawRect(accent, alpha = 0.14f)''')
replace('}.border(if (accent == null) 0.8.dp else 1.1.dp, edge, shape)',
        '}.then(if (lens != null) Modifier else Modifier.border(0.9.dp, edge, shape))')
replace('Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),',
        'Modifier.fillMaxWidth().wrapContentWidth(Alignment.CenterHorizontally).horizontalScroll(rememberScrollState()),')
# Stop two independent volume/brightness wakeups once the controls disappear.
replace('    read: () -> Float?,','    visible: Boolean,\n    read: () -> Float?,')
replace('    LaunchedEffect(adjusting) {\n        while (!adjusting) {',
        '    LaunchedEffect(adjusting, visible) {\n        if (!visible || adjusting) return@LaunchedEffect\n        level = read()\n        while (true) {')
for site in ('read = gestureController::currentBrightness,', 'read = { gestureController.currentVolume()?.fraction },'):
    replace('                    '+site, '                    visible = !dimmed,\n                    '+site)
target.write_text(body)
