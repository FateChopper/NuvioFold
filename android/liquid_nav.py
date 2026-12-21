# SPDX-License-Identifier: GPL-3.0-only
"""Refine the Android dock after fold_ui.py. Keep the existing Haze and Jelly layers."""
from hashlib import sha256
from pathlib import Path
from sys import argv

ui = Path(argv[1]) / 'composeApp/src/androidMain/kotlin/com/nuvio/app/core/ui'
shader = ui/'glass/GlassBarShader.kt'
surface = ui/'glass/GlassBarSurface.kt'
pill = ui/'jelly/JellyDrawing.kt'


def pinned(path, digest):
    text = path.read_text()
    if sha256(text.encode()).hexdigest() != digest:
        raise ValueError(f'Unexpected Nuvio source for {path.name}')
    return text


def once(text, old, new):
    if text.count(old) != 1:
        raise ValueError(f'Expected one glass anchor: {old[:60]}')
    return text.replace(old, new)


shader_src = pinned(shader, 'b8c396d562a75b15f9e69cbc7818c5e69800a803775e9321e80fc1ea2f99a1f5')
surface_src = pinned(surface, '3a5fe880bb2fec71fb5e1f6f00ee99015cb2dd235532fb95baa0c76cf9ecf988')
pill_src = pinned(pill, '5d6d761bdd0211fbb1a650e8f52317155b1a82df9da13f302bffc244b9a0ba95')

# Keep the original signed distance coverage and premultiplied output. The
# backdrop is already blurred. Two nearby bent samples suffice along the rim.
shader_src = (shader_src[:shader_src.index('half3 sampleLight(')] +
              shader_src[shader_src.index('half4 main('):])
shader_src = shader_src[:shader_src.index('    float2 tangent =')] + """    float depth = max(-distanceToEdge, 0.0) / density;
    half3 tint = half3(0.085, 0.093, 0.112);
    half3 surface = mix(backdrop.eval(position).rgb, tint, 0.64);
    if (depth >= 12.0 || glowStrength <= 0.0) return half4(surface * coverage, coverage);

    float rim = 1.0 - smoothstep(0.0, 12.0, depth);
    float2 bend = normal * (density * rim * rim);
    half3 inner = backdrop.eval(position - bend * 12.0).rgb;
    half3 outer = backdrop.eval(position - bend * 10.5).rgb;
    half3 light = half3(outer.r, (inner.g + outer.g) * 0.5, inner.b);
    half3 color = mix(surface, mix(light, tint, 0.52), rim * glowStrength);

    float key = max(dot(normal, float2(-0.6, -0.8)), 0.0);
    float bounce = max(dot(normal, float2(0.8, 0.6)), 0.0);
    float line = 1.0 - smoothstep(0.0, 1.05, abs(depth - 0.42));
    float gleam = line * (0.08 + 0.31 * key + 0.14 * bounce)
        + rim * rim * (0.08 * key + 0.035 * bounce);
    color = mix(color, half3(0.96, 0.98, 1.0), gleam * glowStrength);
""" + shader_src[shader_src.index('    return half4(clamp(color'):]

surface_src = once(surface_src, 'Color(0xFF1C1C1E)', 'Color(0xFF16181D)')
surface_src = once(surface_src, 'if (hazeState != null) 0.55f else 0.82f',
                   'if (hazeState?.blurEnabled == true) 0.64f else 0.94f')
surface_src = once(surface_src,
    'listOf(Color.White.copy(alpha = 0.27f), Color.White.copy(alpha = 0.02f)),',
    '''0f to Color(0x66F4FAFF),
                        0.45f to Color(0x10FFFFFF),
                        1f to Color(0x32D8E6FF),''')
surface_src = once(surface_src, 'val width = 0.75.dp.toPx()', '''val width = 0.9.dp.toPx()
                    val stroke = Stroke(width)''')
surface_src = once(surface_src, 'style = Stroke(width),', 'style = stroke,')

# Reuse the pill's existing clip so the rim follows both spring deformation
# and RTL movement. The gradient stays in dock coordinates as the pill moves.
pill_src = once(pill_src, 'import androidx.compose.ui.graphics.drawscope.DrawScope',
                '''import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import com.nuvio.app.FoldOptions''')
pill_src = once(pill_src, 'internal fun DrawScope.drawJellyPill(',
                '''private val lensEdge = Brush.verticalGradient(
    0f to Color(0xA6FFFFFF),
    0.42f to Color(0x20E8F4FF),
    0.67f to Color(0x0CFFFFFF),
    1f to Color(0x61D3E8FF),
)

internal fun DrawScope.drawJellyPill(''')
pill_src = once(pill_src, '    clipPath(jellyPillPath(frame, count)) {',
                '''    val lens = jellyPillPath(frame, count)
    clipPath(lens) {''')
pill_src = once(pill_src, '        drawJellyGlow(frame, glowColor)', '''        if (!FoldOptions.useSolidBar && glowColor.alpha > 0f) {
            drawJellyGlow(frame, glowColor)
            // A brighter, thicker inner lip under the finger. No idle animation.
            val pressure = frame.glowOpacity
            drawPath(
                path = lens,
                brush = lensEdge,
                alpha = (0.58f + 0.42f * pressure) * glowColor.alpha,
                style = Stroke((1.5f + 0.6f * pressure).dp.toPx()),
            )
        }''')

shader.write_text(shader_src)
surface.write_text(surface_src)
pill.write_text(pill_src)
