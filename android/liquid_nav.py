# SPDX-License-Identifier: GPL-3.0-only
"""Refract the live Android dock and selection in one Haze-backed pass."""
from hashlib import sha256
from pathlib import Path
from sys import argv

ui = Path(argv[1]) / 'composeApp/src/androidMain/kotlin/com/nuvio/app/core/ui'
shader = ui/'glass/GlassBarShader.kt'
surface = ui/'glass/GlassBarSurface.kt'
pill = ui/'jelly/JellyDrawing.kt'
spring = ui/'jelly/JellyMotion.kt'
dock = ui/'FloatingNavigationBar.android.kt'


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
motion = pinned(spring, '4f61b299e46e1650dc5c98d691f0310495b5b390adf2bf6ef6d099dcce813b06')
nav = dock.read_text()  # already integrated by fold_ui.py

# Displace only the recorded scene. Icons and text are drawn afterwards, never
# stretched by the optics. The transitions use signed distances in pixels.
shader_src = shader_src[:shader_src.index('half3 sampleLight(')] + '''uniform float4 lens;
uniform float2 stretch;
uniform float3 touch;
uniform float clearMode;

half4 main(float2 position) {
    float2 local = position - resolution * 0.5;
    float2 halfSize = max(resolution * 0.5 - outset, float2(0.5));
    float radius = min(halfSize.x, halfSize.y);
    float2 edge = local - clamp(local, -halfSize + radius, halfSize - radius);
    float radial = length(edge);
    float depth = radius - radial;
    float coverage = smoothstep(-0.5, 0.5, depth);
    if (coverage <= 0.0) return half4(0.0);

    float2 normal = edge / max(radial, 0.001);
    // Clear rim uses a single RGB sample. The selected tab lights the surface
    // without moving the pixels under it. Only the outer 7.5dp bends light.
    if (clearMode > 0.5) {
        float rim = 1.0 - smoothstep(0.0, 7.5 * density, depth);
        float2 refraction = normal * (11.5 * density * rim * rim * glowStrength);
        half3 scene = backdrop.eval(position - refraction).rgb;
        half luminance = dot(scene, half3(0.2126, 0.7152, 0.0722));
        float transmission = mix(0.44, 0.20, smoothstep(0.12, 0.70, luminance));
        half3 color = mix(half3(0.042), scene, transmission + 0.36 * rim);
        float2 p = (position - lens.xy) / stretch;
        if (lens.z > 0.0 && lens.w > 0.0 && abs(p.x) < lens.z + density) {
            float r = min(lens.z, lens.w);
            float2 v = p - clamp(p, -lens.zw + r, lens.zw - r);
            float focus = r - length(v);
            float mask = smoothstep(-0.5, 0.5, focus);
            float line = 1.0 - smoothstep(0.0, max(1.0, density * 0.72), abs(focus - 0.5 * density));
            float gain = mask * (0.08 + touch.z * 0.07) + line * (0.13 + touch.z * 0.13);
            color = mix(color, half3(1.0), gain * glowStrength);
        }
        if (rim > 0.0) {
            float rimLine = 1.0 - smoothstep(0.0, max(1.0, density * 0.94), abs(depth - 0.48 * density));
            float key = max(0.0, dot(normal, float2(-0.6, -0.8)));
            float bounce = max(0.0, dot(normal, float2(0.8, 0.6)));
            float2 delta = (touch.xy - position) / (density * 46.0);
            float spot = touch.z * (1.0 - smoothstep(0.0, 1.0, dot(delta, delta)));
            float reflection = rimLine * (0.13 + 0.38 * key + 0.19 * bounce + 0.21 * spot)
                             + rim * rim * (0.045 + 0.065 * key + 0.13 * spot);
            color = mix(color, half3(1.0), clamp(reflection * glowStrength, 0.0, 1.0));
        }
        return half4(clamp(color, 0.0, 1.0) * coverage, coverage);
    }

    float bevel = 1.0 - smoothstep(0.0, 10.0 * density, depth);
    float2 shift = normal * (10.0 * bevel * bevel);
    float2 direction = normal;
    float lip = depth;
    float bend = bevel;
    float pressure = touch.z;
    float inside = 0.0;

    // Match Compose's scaled round rect, including narrower-than-tall tabs.
    float2 p = (position - lens.xy) / stretch;
    if (lens.z > 0.0 && abs(p.x) < lens.z + 1.0) {
        float r = min(lens.z, lens.w);
        float2 v = p - clamp(p, -lens.zw + r, lens.zw - r);
        float d = length(v);
        float inner = r - d;
        inside = smoothstep(-0.6, 0.6, inner);
        float curved = inside * (1.0 - smoothstep(0.0, 8.0 * density, inner));
        float2 n = v / max(d, 0.001);
        // Gradually magnify the image towards the pressed tab's centre.
        shift += inside * p * (0.055 + 0.075 * pressure) / density;
        shift += n * (curved * curved * (4.5 + 2.5 * pressure));
        if (curved > bevel) {
            direction = n;
            lip = inner;
            bend = curved;
        }
    }

    // Sample once beneath text, twice at curved glass-air boundaries only.
    float2 source = position - density * shift * glowStrength;
    half3 scene = backdrop.eval(source).rgb;
    if (bend > 0.025) {
        half3 split = backdrop.eval(source + direction * (1.35 * density * bend)).rgb;
        scene = half3(scene.r, (scene.g + split.g) * 0.5, split.b);
    }
    half luminance = dot(scene, half3(0.2126, 0.7152, 0.0722));
    // Keep the dock clear over dark posters, cap brightness behind labels.
    float strength = mix(0.65, 0.26, smoothstep(0.12, 0.76, luminance));
    half3 tint = half3(0.065, 0.077, 0.104);
    half3 color = mix(tint, mix(half3(luminance), scene, 1.16), strength);
    color += half3(0.016, 0.021, 0.029) * inside;
    if (bend > 0.0) {
        float key = max(dot(direction, float2(-0.6, -0.8)), 0.0);
        float bounce = max(dot(direction, float2(0.8, 0.6)), 0.0);
        float2 delta = (position - touch.xy) / (density * 46.0);
        float spot = pressure * (1.0 - smoothstep(0.0, 1.0, dot(delta, delta)));
        float ridge = 1.0 - smoothstep(0.0, max(0.85 * density, 1.0), abs(lip - 0.45 * density));
        float light = ridge * (0.055 + 0.34 * key + 0.17 * bounce + 0.28 * spot)
            + bend * bend * (0.09 * key + 0.04 * bounce + 0.12 * spot);
        color = mix(color, half3(0.94, 0.98, 1.0), light * glowStrength);
    }
    return half4(clamp(color, 0.0, 1.0) * coverage, coverage);
}
"""
'''

surface_src = once(surface_src, 'import dev.chrisbanes.haze.HazeState',
                   'import com.nuvio.app.core.ui.jelly.JellyMotion\nimport dev.chrisbanes.haze.HazeState')
surface_src = once(surface_src, 'Color(0xFF1C1C1E)', 'Color(0xFF16181D)')
surface_src = once(surface_src, 'glowStrength: Float = 1f) {', '''glowStrength: Float = 1f,
    motion: JellyMotion? = null, count: Int = 0,
) {''')
surface_src = once(surface_src, '''        RefractedGlassBar(hazeState, modifier, glowStrength)
    } else {
        Box(''', '''        RefractedGlassBar(hazeState, modifier, glowStrength, motion, count)
    } else {
        FrostedGlassBar(hazeState, modifier, glowStrength)
    }
}

@Composable
private fun FrostedGlassBar(hazeState: HazeState?, modifier: Modifier, glowStrength: Float) {
        Box(''')
surface_src = once(surface_src, '    }\n}\n\n@RequiresApi', '}\n\n@RequiresApi')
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
surface_src = once(surface_src, '''private fun RefractedGlassBar(hazeState: HazeState, modifier: Modifier, glowStrength: Float) {
    val shader = remember { RuntimeShader(GlassBarShader) }''', '''private fun RefractedGlassBar(
    hazeState: HazeState, modifier: Modifier, glowStrength: Float, motion: JellyMotion?, count: Int,
) {
    val shader = remember {
        try { RuntimeShader(GlassBarShader) }
        catch (error: IllegalArgumentException) {
            android.util.Log.w("NuvioFold", "Using frosted dock on this renderer", error)
            null
        }
    }
    if (shader == null) {
        FrostedGlassBar(hazeState, modifier, glowStrength)
        return
    }
    val optics = remember(shader) { DockOptics(shader) }
    val snapshot = remember(shader) { DockSnapshot() }
    val clearRim = com.nuvio.app.FoldOptions.clearRim''')
# Limit the offscreen backdrop to one blur radius around the dock. The rim
# samples toward the centre. Its chromatic offset never exceeds 1.35dp.
surface_src = surface_src.replace('24.dp.roundToPx()', '8.dp.roundToPx()')
surface_src = once(surface_src, 'blurRadius = 24.dp', 'blurRadius = 8.dp')
surface_src = once(surface_src, '''                shader.setFloatUniform("resolution", size.width, size.height)''',
    '''                // Snapshot state is read during layer updates, not composition.
                // Haze supplies live content even while these uniforms stay fixed.
                val frame = motion?.frame
                val previous = snapshot.effect
                if (previous != null && snapshot.matches(size, density, count, glowStrength, clearRim, frame)) {
                    renderEffect = previous
                    return@graphicsLayer
                }
                val pad = 8.dp.roundToPx().toFloat()
                val inset = pad + 4.dp.toPx()
                val tab = (size.width - 2f * inset).coerceAtLeast(0f) / count.coerceAtLeast(1)
                val halfHeight = (size.height * 0.5f - inset).coerceAtLeast(0f)
                val centerX = inset + ((frame?.position ?: 0f) + 0.5f) * tab
                shader.setFloatUniform("lens", centerX, size.height / 2f,
                    if (count > 0 && frame != null) tab / 2f else 0f, halfHeight)
                shader.setFloatUniform("stretch", frame?.pillScaleX ?: 1f, frame?.pillScaleY ?: 1f)
                shader.setFloatUniform("touch", pad + (frame?.originX ?: 0f) * density,
                    pad + (frame?.glowY ?: 0f) * density, frame?.glowOpacity ?: 0f)
                optics.update(size, density, pad, glowStrength, clearRim)''')
surface_src = once(surface_src, '''                shader.setFloatUniform("density", density)
                shader.setFloatUniform("outset", 8.dp.roundToPx().toFloat())
                shader.setFloatUniform("glowStrength", glowStrength)
''', '')
surface_src = once(surface_src, 'renderEffect = RenderEffect.createRuntimeShaderEffect(shader, "backdrop").asComposeRenderEffect()',
    '''val effect = RenderEffect.createRuntimeShaderEffect(shader, "backdrop").asComposeRenderEffect()
                snapshot.save(effect, size, density, count, glowStrength, clearRim, frame)
                renderEffect = effect''')
surface_src += '''
// Cache only the immutable filter, never the backdrop pixels. Parent tab
// changes and panel-only spring frames can reuse it over fresh Haze content.
private class DockSnapshot {
    var effect: androidx.compose.ui.graphics.RenderEffect? = null
        private set
    private var bounds = Size.Unspecified
    private var scale = 0f
    private var tabs = 0
    private var strength = 0f
    private var clear = false
    private var last: com.nuvio.app.core.ui.jelly.JellyFrame? = null

    fun matches(size: Size, density: Float, count: Int, glow: Float, rim: Boolean,
                frame: com.nuvio.app.core.ui.jelly.JellyFrame?): Boolean {
        if (size != bounds || scale != density || tabs != count || strength != glow || clear != rim) return false
        val old = last
        if (old === frame) return true
        if (old == null || frame == null) return false
        return old.position == frame.position && old.pillScaleX == frame.pillScaleX &&
            old.pillScaleY == frame.pillScaleY && old.glowOpacity == frame.glowOpacity &&
            (frame.glowOpacity == 0f || (old.originX == frame.originX && old.glowY == frame.glowY))
    }

    fun save(filter: androidx.compose.ui.graphics.RenderEffect, size: Size, density: Float,
             count: Int, glow: Float, rim: Boolean, frame: com.nuvio.app.core.ui.jelly.JellyFrame?) {
        effect = filter
        bounds = size
        scale = density
        tabs = count
        strength = glow
        clear = rim
        last = frame
    }
}

// Keep geometry and material uniforms across spring frames. RenderEffect
// snapshots the current shader, so only the input parameters are cached.
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class DockOptics(private val shader: RuntimeShader) {
    private var lastSize = Size.Unspecified
    private var lastDensity = -1f
    private var lastStrength = -1f
    private var lastClear: Boolean? = null

    fun update(size: Size, density: Float, pad: Float, strength: Float, clear: Boolean) {
        if (lastSize != size) {
            shader.setFloatUniform("resolution", size.width, size.height)
            lastSize = size
        }
        if (lastDensity != density) {
            shader.setFloatUniform("density", density)
            shader.setFloatUniform("outset", pad)
            lastDensity = density
        }
        if (lastStrength != strength) {
            shader.setFloatUniform("glowStrength", strength)
            lastStrength = strength
        }
        if (lastClear != clear) {
            shader.setFloatUniform("clearMode", if (clear) 1f else 0f)
            lastClear = clear
        }
    }
}
'''

# Share the same mask between the selected and unselected tab content. One
# path per dock, one gradient per palette and no per-frame shader brushes.
pill_src = once(pill_src, 'import androidx.compose.ui.graphics.drawscope.clipPath',
                '''import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.Stroke
import com.nuvio.app.FoldOptions''')
pill_src = pill_src[:pill_src.index('internal fun DrawScope.drawJellyGlow(')] + '''internal class JellyLens(accent: Color, density: Float) {
    val haloRadius = 94f * density
    val halo = Brush.radialGradient(
        0f to accent.copy(alpha = 0.14f),
        0.48f to accent.copy(alpha = 0.06f),
        1f to accent.copy(alpha = 0f),
        center = Offset.Zero,
        radius = haloRadius,
    )
    val rim = Brush.verticalGradient(
        0f to Color(0x57FFFFFF),
        0.42f to Color(0x0CE8F4FF),
        0.67f to Color(0x08FFFFFF),
        1f to Color(0x38D3E8FF),
    )
    val line = Stroke(1.5f * density)
    private val shape = Path()
    // The dock remembers this instance per tab count, density and palette.
    private var previous: JellyFrame? = null
    private var bounds = Size.Zero

    fun path(frame: JellyFrame, size: Size, count: Int, density: Float): Path {
        val cached = previous
        if (bounds == size && cached != null &&
            frame.position == cached.position && frame.pillScaleX == cached.pillScaleX &&
            frame.pillScaleY == cached.pillScaleY) return shape
        previous = frame
        bounds = size
        val inset = 4f * density
        val tab = (size.width - 2f * inset).coerceAtLeast(0f) / count.coerceAtLeast(1)
        val height = (size.height - 2f * inset).coerceAtLeast(0f)
        val x = inset + (frame.position + 0.5f) * tab
        val y = size.height * 0.5f
        val w = tab * frame.pillScaleX * 0.5f
        val h = height * frame.pillScaleY * 0.5f
        val r = min(tab, height) * 0.5f
        shape.reset()
        shape.addRoundRect(RoundRect(
            left = x - w, top = y - h, right = x + w, bottom = y + h,
            cornerRadius = CornerRadius(r * frame.pillScaleX, r * frame.pillScaleY),
        ))
        return shape
    }
}

internal fun DrawScope.drawJellyGlow(frame: JellyFrame, lens: JellyLens, strength: Float) {
    if (frame.glowOpacity <= 0f || strength <= 0f) return
    translate(frame.originX.dp.toPx(), frame.glowY.dp.toPx()) {
        drawCircle(brush = lens.halo, radius = lens.haloRadius, center = Offset.Zero,
            alpha = frame.glowOpacity * strength)
    }
}

internal fun DrawScope.drawJellyPill(
    frame: JellyFrame,
    count: Int,
    surfaceColor: Color,
    lens: JellyLens,
    strength: Float,
    content: () -> Unit,
) {
    val shape = lens.path(frame, size, count, density)
    clipPath(shape) {
        drawRect(color = surfaceColor)
        if (!FoldOptions.useSolidBar && !lens.clear && strength > 0f) {
            drawPath(shape, lens.rim, style = lens.line,
                alpha = (0.62f + 0.38f * frame.glowOpacity) * strength)
        }
        content()
    }
}
'''

# Use elapsed time from the existing display callback. Retain tab dragging,
# including RTL, even when the user turns the springs off.
motion = once(motion, 'JellyMotion(initialIndex: Int, count: Int)',
              'JellyMotion(initialIndex: Int, count: Int, private val animated: Boolean = true)')
motion = once(motion, 'initialIndex.coerceAtLeast(0).toDouble(), 1000.0, 1.0',
              'initialIndex.coerceAtLeast(0).toDouble(), 850.0, 0.85')
motion = once(motion, '    private var downY = 0.0', '''    private var downY = 0.0
    private var lightY = 0.0''')
motion = once(motion, '        if (index >= 0) target = index.coerceAtMost(maxIndex).toDouble()',
              '''        if (index >= 0) target = index.coerceAtMost(maxIndex).toDouble()
        if (!animated) {
            position.snapTo(target)
            publish()
            return
        }''')
motion = once(motion, '        originX = downX.coerceIn(0.0, width)', '''        lightY = downY
        originX = downX.coerceIn(0.0, width)''')
motion = once(motion, '        dragging = true', '''        dragging = true
        if (!animated) return''')
motion = once(motion, '        shapeTarget = 1.3', '        shapeTarget = 1.075')
motion = once(motion, '        movedDistance = max(movedDistance, max(abs(dx), abs(dy)))\n','')
motion = once(motion, '        panel.snapTo(dragStartPanel + dx)', '''        movedDistance = max(movedDistance, max(abs(dx), abs(dy)))
        if (!animated) {
            position.snapTo(target)
            publish()
            return
        }
        lightY = (downY + dy).coerceIn(0.0, height)
        panel.snapTo(dragStartPanel + dx)''')
motion = once(motion, '        target = index.toDouble()', '''        if (!animated) {
            select(index)
            return index
        }
        target = index.toDouble()''')
motion = once(motion, 'if (trackX.isAtRest(1.0)) originX',
              'if (trackX.isAtRest(1.0) && glow.isAtRest(0.0)) originX')
motion = once(motion, '        val speed = velocity.value / 10',
              '''        // Symmetric stretch on either swipe direction. Keep the rim inside
        // the 4dp gutter even on the first and last tab of a wide dock.
        val speed = (abs(velocity.value) / 10.0).coerceIn(0.0, 1.0)
        val xLimit = 1.0 + 6.0 / max(tabWidth, 1.0)
        val yLimit = 1.0 + 6.0 / max(height - 8.0, 1.0)''')
motion = once(motion, 'position = position.value.toFloat(),',
              'position = position.value.coerceIn(0.0, maxIndex.toDouble()).toFloat(),')
motion = once(motion, '(scaleX.value / (1 - (speed * 0.75).coerceIn(-0.2, 0.2))).toFloat()',
              '(scaleX.value + 0.08 * speed).coerceAtMost(xLimit).toFloat()')
motion = once(motion, '(scaleY.value * (1 - (speed * 0.25).coerceIn(-0.2, 0.2))).toFloat()',
              '(scaleY.value - 0.07 * speed).coerceAtMost(yLimit).toFloat()')
motion = once(motion, 'contentScale = (1 + 0.2 * press.value)', 'contentScale = (1 + 0.065 * press.value)')
motion = once(motion, 'glowY = downY.toFloat()', 'glowY = lightY.toFloat()')

nav = once(nav, 'import com.nuvio.app.core.ui.jelly.jellyPillPath',
                'import com.nuvio.app.core.ui.jelly.JellyLens')
nav = once(nav, '    val motion = remember(items.size, isRtl) { JellyMotion(visualSelectedIndex, items.size) }',
           '''    // Compose handles the system duration scale for standard transitions.
    // The custom spring uses frame timestamps, so opt it out explicitly too.
    val animated = FoldOptions.animateTabs && (android.os.Build.VERSION.SDK_INT < 26 ||
        android.animation.ValueAnimator.areAnimatorsEnabled())
    val motion = remember(items.size, isRtl, animated) {
        JellyMotion(visualSelectedIndex, items.size, animated)
    }''')
pill_src = once(pill_src, 'JellyLens(accent: Color, density: Float)',
                'JellyLens(accent: Color, density: Float, val clear: Boolean)')
nav = once(nav, '    val selectedSurface = accentColor.copy(alpha = NuvioTokens.Opacity.selected)',
           '''    val clear = FoldOptions.clearRim && showGlow && floatingNavigationGlowSupported &&
        hazeState?.blurEnabled == true
    val selectedSurface = if (clear) androidx.compose.ui.graphics.Color(0x09FFFFFF)
        else accentColor.copy(alpha = NuvioTokens.Opacity.selected)''')
nav = once(nav, '    val density = LocalDensity.current', '''    val density = LocalDensity.current
    val lens = remember(motion, accentColor, density, clear) {
        JellyLens(if (clear) androidx.compose.ui.graphics.Color.White else accentColor, density.density, clear)
    }''')
nav = once(nav, 'LaunchedEffect(visualSelectedIndex, items.size)', 'LaunchedEffect(motion, visualSelectedIndex)')
nav = once(nav, 'LaunchedEffect(motion.running)', 'LaunchedEffect(motion, motion.running)')
nav = once(nav, 'drawJellyGlow(motion.frame, accentColor.copy(alpha = accentColor.alpha * glowStrength))',
           'drawJellyGlow(motion.frame, lens, glowStrength)')
nav = once(nav, 'GlassBarSurface(hazeState, Modifier.matchParentSize(), glowStrength)',
           '''GlassBarSurface(
                                    hazeState, Modifier.matchParentSize(), glowStrength, motion,
                                    if (selectedIndex >= 0) items.size else 0,
                                )''')
nav = once(nav, 'jellyPillPath(motion.frame, items.size)',
           'lens.path(motion.frame, size, items.size, density.density)')
nav = once(nav, '                                            accentColor.copy(alpha = accentColor.alpha * glowStrength),',
           '''                                            lens,
                                            glowStrength,''')
# A single, unmasked row for the low-cost mode. Keep the same input and
# accessibility targets as the glass dock, including visual RTL indices.
nav = once(nav, '    val solid = FoldOptions.useSolidBar', '''    val simple = FoldOptions.simpleDock
    val solid = FoldOptions.opaqueDock''')
nav = once(nav, 'targetValue = scrollState?.labelVisibility ?: 1f,',
           'targetValue = if (simple || FoldOptions.fixedLabels) 1f else scrollState?.labelVisibility ?: 1f,')
nav = once(nav, '    val currentItems by rememberUpdatedState(items)', '''    // onSizeChanged may not fire when a policy change replaces the spring.
    val measured = remember { intArrayOf(0, 0) }
    val currentItems by rememberUpdatedState(items)''')
nav = once(nav, '    LaunchedEffect(motion, visualSelectedIndex) {', '''    LaunchedEffect(motion, density, items.size) {
        if (measured[0] > 0) motion.resize(measured[0] / density.density, measured[1] / density.density, items.size)
    }
    LaunchedEffect(motion, visualSelectedIndex) {''')
nav = once(nav, '                    motion.resize(it.width', '''                    measured[0] = it.width
                    measured[1] = it.height
                    motion.resize(it.width''')
anchor = '            Box(\n                modifier = Modifier\n                    .matchParentSize()\n                    .graphicsLayer {'
nav = once(nav, anchor, '''            if (simple) {
                val surface = MaterialTheme.colorScheme.surfaceContainerHigh
                val highlight = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                val mark = MaterialTheme.colorScheme.primary
                Box(Modifier.matchParentSize()
                    .background(surface, RoundedCornerShape(50))
                    .drawWithContent {
                        if (selectedIndex >= 0) {
                            val gap = 4.dp.toPx()
                            val cell = (size.width - gap * 2).coerceAtLeast(0f) / items.size
                            val height = (size.height - gap * 2).coerceAtLeast(0f)
                            val x = gap + cell * motion.frame.position
                            drawRoundRect(highlight, androidx.compose.ui.geometry.Offset(x, gap),
                                androidx.compose.ui.geometry.Size(cell, height),
                                androidx.compose.ui.geometry.CornerRadius(height / 2f))
                            val width = minOf(16.dp.toPx(), cell / 2f)
                            drawRoundRect(mark, androidx.compose.ui.geometry.Offset(x + (cell - width) / 2f, gap),
                                androidx.compose.ui.geometry.Size(width, 2.dp.toPx()),
                                androidx.compose.ui.geometry.CornerRadius(1.dp.toPx()))
                        }
                        drawContent()
                    }) {
                    JellyTabRow(
                        items, labelHeight, labelFraction, motion, active = false,
                        iconSize = iconSize, compactSize = compactSize, modifier = Modifier.matchParentSize(),
                    )
                    JellyTabTargets(items, labelHeight, labelFraction, motion, compactSize, Modifier.matchParentSize())
                }
            } else ''' + anchor.lstrip())
# Fold panel translation, touch-pivot stretch and centred scale into one
# RenderNode. Keep the input box fixed and the selected mask in local space.
start = nav.index('            } else Box(\n                modifier = Modifier\n                    .matchParentSize()\n                    .graphicsLayer {')
body = nav.index('                        Box(\n                            Modifier.matchParentSize()\n                                .clip(RoundedCornerShape(50))', start)
end = nav.index('                    }\n                }\n            }\n        }\n    }\n}', body)
nav = nav[:start] + '''            } else Box(
                modifier = Modifier.matchParentSize().graphicsLayer {
                    val frame = motion.frame
                    val scale = frame.trackScale
                    val stretch = frame.trackScaleX
                    val pivot = frame.originX * density.density - size.width * 0.5f
                    scaleX = scale * stretch
                    scaleY = scale
                    translationX = scale * (stretch * frame.panelOffset * density.density +
                        (1f - stretch) * pivot)
                    translationY = scale * frame.trackOffsetY * density.density
                },
            ) {
''' + ''.join(line[8:] if line.startswith('        ') else line for line in nav[body:end].splitlines(True)) + nav[end + len('                    }\n                }\n'):]
nav = once(nav, 'import androidx.compose.ui.graphics.TransformOrigin\n', '')
for path, source in ((shader, shader_src), (surface, surface_src), (pill, pill_src), (spring, motion), (dock, nav)):
    path.write_text(source)
