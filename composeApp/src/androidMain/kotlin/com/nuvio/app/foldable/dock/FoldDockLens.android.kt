package com.nuvio.app.foldable.dock

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import com.nuvio.app.foldable.glass.FoldGlassCalm
import com.nuvio.app.foldable.glass.FoldGlassTokens

/**
 * The dock as one piece of liquid glass. The capsule and the bubble are one distance field, so they run together while
 * [neck] is up; the drop is a second lens inside it. Order: bend the backdrop, light it, cap its luminance, then the rim.
 * The cap comes after every light that can sit under text; the rim stays within 2 dp of the edge, clear of text.
 */
internal const val FoldDockShader = """
uniform shader backdrop;
uniform float density;
uniform float4 capsule;
uniform float3 bubble;
uniform float neck;
uniform float4 drop;
uniform float dropRadius;
uniform float press;
uniform float2 center;
uniform float growth;
uniform float calm;
uniform float4 glow;

float roundBox(float2 p, float2 halfSize, float radius) {
    float2 q = abs(p) - halfSize + radius;
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - radius;
}

float dock(float2 at) {
    float2 p = center + (at - center) / growth;
    float a = roundBox(p - capsule.xy, capsule.zw, capsule.z);
    float b = length(p - bubble.xy) - bubble.z;
    float h = max(neck - abs(a - b), 0.0);
    return min(a, b) - h * h / (4.0 * max(neck, 0.001));
}

float droplet(float2 at) {
    float2 p = center + (at - center) / growth;
    return roundBox(p - drop.xy, drop.zw, min(dropRadius, min(drop.z, drop.w)));
}

// How far a rounded glass edge bends light, 0 inside to 1 at the edge.
float bend(float depth, float bevel) {
    float t = clamp(1.0 - depth / bevel, 0.0, 1.0);
    return 1.0 - sqrt(max(1.0 - t * t, 0.0));
}

float edgeLight(float2 normal, float depth) {
    float line = 1.0 - smoothstep(0.0, 0.9 * density, abs(depth - 0.6 * density));
    float facing = dot(normal, float2(-0.45, -0.893));
    return line * (0.20 + 0.80 * pow(max(facing, 0.0), 1.8) + 0.55 * pow(max(-facing, 0.0), 2.4));
}

half4 main(float2 p) {
    float d = dock(p);
    float shadow = 0.36 * exp(-max(dock(p - float2(0.0, 5.0 * density)), 0.0) / (6.0 * density));
    if (d > 0.75) return half4(0.0, 0.0, 0.0, half(shadow));

    float cover = 1.0 - smoothstep(-0.75, 0.75, d);
    float2 n = normalize(float2(dock(p + float2(1.0, 0.0)) - d, dock(p + float2(0.0, 1.0)) - d) + 0.00001);
    float depth = max(-d, 0.0);
    float outer = bend(depth, 20.0 * density);

    float dd = droplet(p);
    float inside = 1.0 - smoothstep(-0.75, 0.75, dd);
    float inner = 0.0;
    float2 m = float2(0.0);
    if (inside > 0.0) {
        m = normalize(float2(droplet(p + float2(1.0, 0.0)) - dd, droplet(p + float2(0.0, 1.0)) - dd) + 0.00001);
        inner = inside * bend(max(-dd, 0.0), 13.0 * density);
    }

    // Calm glass, while the page scrolls: a slighter bend, no magnifying and no colour split.
    float lively = 1.0 - calm;
    float2 shift = (n * outer * 22.0 + m * inner * 12.0) * density * (0.3 + 0.7 * lively)
        + (p - drop.xy) * inside * (0.10 + 0.08 * press) * lively;
    float2 split = (n * outer + m * inner) * 4.6 * density * lively;
    float2 source = p - shift;
    half3 color = backdrop.eval(source).rgb;
    if (dot(split, split) > 0.1) {
        color.r = backdrop.eval(source - split).r;
        color.b = backdrop.eval(source + split).b;
    }

    // Glass keeps colour: a little more of it, a thin smoke, and enough body to show on black.
    half grey = dot(color, half3(0.2126, 0.7152, 0.0722));
    color = max(mix(half3(grey), color, 1.30), half3(0.0));
    color = mix(color, half3(0.13, 0.135, 0.155), 0.14) + half3(0.012);
    // Light gathers inside a thick rim, most where it faces the light and again where it leaves on the far side.
    float facing = dot(n, float2(-0.45, -0.893));
    color *= half(1.0 - exp(-depth / (11.0 * density)) * (0.22 - 0.16 * facing));
    color += half3(half(exp(-depth / (3.4 * density)) * (0.10 + 0.42 * facing * facing)))
        * mix(half3(0.80, 0.93, 1.0), half3(1.0, 0.95, 0.86), half(0.5 + 0.5 * facing));
    if (inside > 0.0) {
        float within = max(-dd, 0.0);
        float dropFacing = dot(m, float2(-0.45, -0.893));
        float gathered = exp(-within / (7.0 * density)) * (0.07 + 0.16 * dropFacing * dropFacing);
        color += half3(half(inside * (0.055 + gathered + 0.05 * press)));
        float2 away = (p - drop.xy + float2(0.0, 0.75 * drop.w)) / drop.zw;
        color += half3(glow.rgb) * half(0.15 * inside * glow.a * exp(-1.6 * dot(away, away)));
    }

    // Squares stand in for linear light; they read a touch brighter than sRGB does, so the cap errs on the safe side.
    // It is higher right at the edge, where no text is, so light can gather there.
    // It bends over from 60 % of the limit, so bright art flattens gradually and leaves no band.
    float level = dot(float3(color * color), float3(0.2126, 0.7152, 0.0722)) / (CAP * (1.0 + 2.4 * exp(-depth / (2.6 * density))));
    if (level > 0.6) color *= half(sqrt((1.0 - 0.4 * exp((0.6 - level) / 0.4)) / level));

    float light = edgeLight(n, depth);
    if (inside > 0.0) light = max(light, 0.8 * inside * edgeLight(m, max(-dd, 0.0)));
    half3 rim = mix(half3(0.86, 0.95, 1.0), half3(1.0, 0.98, 0.94), half(0.5 + 0.5 * facing));
    color = mix(color, rim, half(clamp(light, 0.0, 1.0)));
    return half4(color * half(cover), half(cover + shadow * (1.0 - cover)));
}
"""

/** Room around the dock for its shadow and for the neck, in the lens layer only. */
private val Outset = 20.dp

@Composable
internal actual fun rememberFoldDockLens(
    geometry: FoldDockGeometry,
    droplet: FoldDockDroplet,
    glow: Color,
    slide: () -> Dp,
): Modifier? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
    val lens = remember {
        try {
            FoldDockLens(RuntimeShader(FoldDockShader.replace("CAP", FoldGlassTokens.TextLuminance.toString())))
        } catch (error: IllegalArgumentException) {
            Log.w("NuvioFold", "Using frosted dock on this renderer", error)
            null
        }
    } ?: return null
    val currentSlide by rememberUpdatedState(slide)
    return remember(lens, geometry, droplet, glow) {
        Modifier
            .layout { measurable, constraints ->
                val outset = Outset.roundToPx()
                val placeable = measurable.measure(constraints.offset(outset * 2, outset * 2))
                layout(placeable.width - outset * 2, placeable.height - outset * 2) { placeable.place(-outset, -outset) }
            }
            .graphicsLayer { renderEffect = lens.effect(LensInput.of(geometry, droplet, glow, currentSlide(), this)) }
    }
}

/** Everything the shader is told, in px of the outset layer. */
private data class LensInput(
    val density: Float,
    val geometry: FoldDockGeometry,
    val drop: FoldDropletBounds,
    val neck: Float,
    val press: Float,
    val calm: Float,
    val glow: Color,
    val slide: Float,
) {
    companion object {
        /** How strongly the capsule and the bubble pull together at the middle of a crossing. */
        private val Neck = 34.dp

        fun of(geometry: FoldDockGeometry, droplet: FoldDockDroplet, glow: Color, slide: Dp, density: Density) = LensInput(
            density = density.density,
            geometry = geometry,
            drop = droplet.bounds(geometry, density),
            neck = with(density) { Neck.toPx() } * droplet.crossing(geometry.count),
            press = droplet.press,
            calm = FoldGlassCalm.amount,
            glow = glow,
            slide = with(density) { slide.toPx() },
        )
    }
}

/** Owns the shader; a new effect is made only when its input changed, so a resting dock costs no allocation. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class FoldDockLens(private val shader: RuntimeShader) {
    private var input: LensInput? = null
    private var effect: androidx.compose.ui.graphics.RenderEffect? = null

    fun effect(next: LensInput): androidx.compose.ui.graphics.RenderEffect {
        effect?.takeIf { next == input }?.let { return it }
        with(Density(next.density)) {
            val outset = Outset.roundToPx().toFloat()
            val halfWidth = FoldDockGeometry.Width.toPx() / 2
            val centerX = outset + halfWidth + next.slide
            val capsule = next.geometry.capsuleHeight.toPx() / 2
            shader.setFloatUniform("density", next.density)
            shader.setFloatUniform("capsule", centerX, outset + capsule, halfWidth, capsule)
            shader.setFloatUniform("bubble", centerX, outset + next.geometry.bubbleCenter.toPx(), halfWidth)
            shader.setFloatUniform("neck", next.neck)
            shader.setFloatUniform("drop", centerX, outset + next.drop.centerY, next.drop.halfWidth, next.drop.halfHeight)
            shader.setFloatUniform("dropRadius", FoldDockDropletRadius.toPx())
            shader.setFloatUniform("press", next.press)
            shader.setFloatUniform("center", centerX, outset + next.geometry.height.toPx() / 2)
            shader.setFloatUniform("growth", 1f + FoldDockPressGrowth * next.press)
            shader.setFloatUniform("calm", next.calm)
            shader.setFloatUniform("glow", next.glow.red, next.glow.green, next.glow.blue, next.glow.alpha)
        }
        input = next
        return RenderEffect.createRuntimeShaderEffect(shader, "backdrop").asComposeRenderEffect().also { effect = it }
    }
}
