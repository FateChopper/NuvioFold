/*
 * Fold's glass lens (AGSL, API 33+).
 *
 * Generalised from upstream NuvioMobile's `core/ui/glass/GlassBarShader.kt` (GPL-3.0), which bends the backdrop
 * inside a horizontal capsule, to a rounded-rectangle signed-distance field, following the approach of
 * DavidVamaiotu/NuvioMobile-Reshaped `features/pillnav/PillGlassShader.kt` (GPL-3.0). Both are GPL-3.0, as is Nuvio Fold.
 *
 * Fold's changes: any radius and either orientation; a second lens (the selected item) over the same backdrop; colours
 * split slightly at the rim; the tint is applied after refraction, per pixel, only as strong as the luminance target asks.
 * Every sample lands inside the surface, at most 12 dp from its pixel (the hinge clearance rule).
 */
package com.nuvio.app.foldable.glass

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.MutableRect
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp

/** No sample is taken farther than this, in dp, from the pixel it colours. */
internal const val FoldGlassMaxOffsetDp = 12f

/** How far red and blue are pulled apart at the rim, as a share of the refraction offset. */
internal const val FoldGlassSplit = 0.16f

/** Packing: bounds = centre, half size; lens = bend px, band px, magnification, corner radius px; light = rim top, rim bottom, specular, lift; tint = α floor, luminance target, that target in sRGB, saturation. */
internal const val FoldGlassLensShader = """
uniform shader backdrop;
uniform float2 resolution;
uniform float density;
uniform float split;
uniform float3 tint;
uniform float4 surfaceLens;
uniform float4 surfaceLight;
uniform float4 surfaceTint;
uniform float4 pillBounds;
uniform float4 pillLens;
uniform float4 pillLight;
uniform float4 pillTint;
uniform float2 pillShadow;

const float3 Luma = float3(0.2126, 0.7152, 0.0722);

float edgeDistance(float2 p, float2 halfSize, float radius) {
    float2 q = abs(p) - halfSize + radius;
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - radius;
}

float2 edgeNormal(float2 p, float2 halfSize, float radius) {
    float2 q = abs(p) - halfSize + radius;
    float2 outward = (q.x > 0.0 && q.y > 0.0) ? normalize(q) : (q.x > q.y ? float2(1.0, 0.0) : float2(0.0, 1.0));
    return outward * float2(p.x < 0.0 ? -1.0 : 1.0, p.y < 0.0 ? -1.0 : 1.0);
}

float luminance(float3 color) {
    float3 c = clamp(color, 0.0, 1.0);
    float3 high = pow((c + 0.055) / 1.055, float3(2.4));
    return dot(Luma, mix(high, c / 12.92, step(c, float3(0.04045))));
}

float tintAlpha(float3 color, float highlight, float3 rule) {
    float3 c = color + highlight;
    float3 d = tint - color;
    float quadratic = dot(Luma, d * d);
    float linear = 2.0 * dot(Luma, c * d);
    float constant = dot(Luma, c * c) - rule.z * rule.z;
    float alpha = rule.x;
    if (constant + alpha * (linear + alpha * quadratic) > 0.0) {
        float discriminant = linear * linear - 4.0 * quadratic * constant;
        float root = (discriminant < 0.0 || quadratic < 0.00001) ? 1.0 : (-linear - sqrt(discriminant)) / (2.0 * quadratic);
        alpha = root < rule.x ? 1.0 : min(root, 1.0);
    }
    float reached = luminance(c + alpha * d);
    if (reached <= rule.y) return alpha;
    float opaque = luminance(tint + highlight);
    return opaque >= rule.y ? 1.0 : alpha + (1.0 - alpha) * (reached - rule.y) / (reached - opaque);
}

float3 glass(float2 position, float4 bounds, float d, float4 lens, float4 light, float4 rule) {
    float2 p = position - bounds.xy;
    float2 normal = edgeNormal(p, bounds.zw, lens.w);
    float t = clamp(1.0 + d / lens.y, 0.0, 1.0);
    // The bend of a rounded glass edge: none in the middle, steep at the rim.
    float profile = mix(t * t, 1.0 - sqrt(max(1.0 - t * t, 0.0)), 0.6);
    float2 shift = -normal * lens.x * profile - p * lens.z;
    float reach = length(shift) * (1.0 + split);
    float limit = $FoldGlassMaxOffsetDp * density;
    if (reach > limit) shift *= limit / reach;
    float3 color = backdrop.eval(position + shift).rgb;
    if (split > 0.0 && lens.x * profile > 0.5) {
        color.r = backdrop.eval(position + shift * (1.0 + split)).r;
        color.b = backdrop.eval(position + shift * (1.0 - split)).b;
    }
    color = max(mix(float3(dot(Luma, color)), color, rule.w), 0.0);
    color = mix(color, float3(1.0), light.w);

    float facing = dot(normal, float2(-0.4512, -0.8924));
    float catching = facing * facing * (facing > 0.0 ? 1.0 : 0.55) * light.z;
    float down = clamp(0.5 + p.y / (2.0 * bounds.w), 0.0, 1.0);
    float rim = mix(light.x, light.y, down);
    float line = 1.0 - smoothstep(0.0, 1.1 * density, -d);
    float glow = exp(min(d, 0.0) / (3.2 * density)) * (1.0 - line);
    float sheen = 0.12 * light.z * (1.0 - smoothstep(0.0, 0.45, down));
    float highlight = line * (0.5 * rim + 1.9 * catching) + glow * (0.55 * rim + 1.3 * catching) + sheen;
    // White light leaves the rim warm where it enters and cool where it comes out again.
    float3 hue = mix(float3(0.84, 0.95, 1.0), float3(1.0, 0.95, 0.86), 0.5 + 0.5 * facing);
    // The rim is clear of text, so light may gather there beyond the limit behind text.
    float room = 1.0 + 2.0 * exp(min(d, 0.0) / (1.7 * density));
    float3 finished = mix(color, tint, tintAlpha(color, highlight, float3(rule.x, rule.y * room, rule.z * sqrt(room)))) + highlight * mix(float3(1.0), hue, line + glow);
    // A thick edge: the inside darkens just before the rim, most on the side away from the light.
    float depth = exp(min(d, 0.0) / (9.0 * density)) * (1.0 - line) * (0.16 - 0.12 * facing);
    return finished * (1.0 - depth);
}

half4 main(float2 position) {
    float4 bounds = float4(resolution * 0.5, resolution * 0.5);
    float d = edgeDistance(position - bounds.xy, bounds.zw, surfaceLens.w);
    float coverage = 1.0 - smoothstep(-0.5, 0.5, d);
    if (coverage <= 0.0) return half4(0.0);

    float inside = 0.0;
    float pill = 0.0;
    if (pillBounds.z > 0.0) {
        pill = edgeDistance(position - pillBounds.xy, pillBounds.zw, pillLens.w);
        inside = 1.0 - smoothstep(-0.5, 0.5, pill);
    }
    float3 color = float3(0.0);
    if (inside < 1.0) {
        color = glass(position, bounds, d, surfaceLens, surfaceLight, surfaceTint);
        if (pillBounds.z > 0.0) color *= 1.0 - pillShadow.y * exp(-max(pill, 0.0) / max(pillShadow.x, 0.001));
    }
    if (inside > 0.0) color = mix(color, glass(position, pillBounds, pill, pillLens, pillLight, pillTint), inside);
    return half4(half3(clamp(color, 0.0, 1.0)) * half(coverage), half(coverage));
}
"""

/**
 * Creates the process's one lens [RuntimeShader]. A named seam: tests swap [create] for a failing one; [log] records the
 * one failure line. Production compiles [FoldGlassLensShader].
 */
internal object FoldGlassShaderFactory {
    internal val defaultCreate: () -> Any = { compileFoldGlassLens(FoldGlassLensShader) }

    internal val defaultLog: (String, Throwable) -> Unit = { message, error -> Log.w("FoldGlass", message, error) }

    internal var create: () -> Any = defaultCreate
    internal var log: (String, Throwable) -> Unit = defaultLog
}

/**
 * Compiles [source], sets every uniform once and builds one effect from it, so a compile error, a uniform name mismatch
 * or a platform without runtime-shader effects fails here (Frosted, logged once) and never inside a draw.
 */
internal fun compileFoldGlassLens(source: String): Any {
    check(Build.VERSION.SDK_INT >= 33) { "The lens needs API 33" }
    return RuntimeShader(source).apply {
        applyUniforms(Size(1f, 1f), 1f, FoldGlassTokens.E2, FoldGlassTokens.Pill, Rect.Zero, calm = 0f)
        RenderEffect.createRuntimeShaderEffect(this, "backdrop")
    }
}

/** The one shader: null until the first frame after a Liquid request, then the shader or a failure (logged once). */
internal object FoldGlassShaderCache {
    private sealed interface Entry
    private data object Pending : Entry
    private class Ready(val shader: Any) : Entry
    private data object Failed : Entry

    private val entry = mutableStateOf<Entry>(Pending)

    /** The shader, or null while pending or after a failure. Snapshot-observable. */
    val shader: Any? get() = (entry.value as? Ready)?.shader

    val failed: Boolean get() = entry.value == Failed

    val pending: Boolean get() = entry.value == Pending

    fun createIfPending() {
        if (entry.value != Pending) return
        entry.value = try {
            Ready(FoldGlassShaderFactory.create())
        } catch (error: Throwable) {
            FoldGlassShaderFactory.log("Glass lens shader failed; drawing Frosted", error)
            Failed
        }
    }

    /** Tests only: forget the shader so the next Liquid request creates it again through [FoldGlassShaderFactory]. */
    internal fun resetForTest() {
        entry.value = Pending
    }
}

@Composable
internal actual fun rememberFoldGlassLens(style: FoldGlassStyle, pill: FoldGlassPill?): Modifier? {
    if (Build.VERSION.SDK_INT < 33) return null
    if (FoldGlassShaderCache.pending) {
        LaunchedEffect(Unit) {
            withFrameNanos { }
            FoldGlassShaderCache.createIfPending()
        }
    }
    val shader = FoldGlassShaderCache.shader as? RuntimeShader ?: return null
    return remember(shader, style, pill) {
        val lens = FoldGlassLensEffect(shader, style, pill)
        Modifier.graphicsLayer {
            foldGlassTraceBegin(FoldGlassTier.Liquid)
            renderEffect = lens.effectFor(size, this)
            foldGlassTraceEnd()
        }
    }
}

/**
 * One surface's lens [RenderEffect], rebuilt only when its size, its pill or the calm amount changes. All three are read
 * in the layer block, so none recomposes. The shader is shared: a RenderEffect keeps the uniforms it was created with.
 */
@RequiresApi(33)
private class FoldGlassLensEffect(
    private val shader: RuntimeShader,
    private val style: FoldGlassStyle,
    private val pill: FoldGlassPill?,
) {
    private var size = Size.Unspecified
    private var density = 0f
    private var calm = 0f
    private var place = Rect.Zero
    private val nextPlace = MutableRect(0f, 0f, 0f, 0f)
    private var effect: androidx.compose.ui.graphics.RenderEffect? = null

    fun effectFor(size: Size, density: Density): androidx.compose.ui.graphics.RenderEffect {
        val calm = FoldGlassCalm.amount
        if (pill != null) with(pill) { density.place(size, nextPlace) }
        val current = effect
        val samePlace = place.left == nextPlace.left && place.top == nextPlace.top &&
            place.right == nextPlace.right && place.bottom == nextPlace.bottom
        if (current != null && size == this.size && density.density == this.density && calm == this.calm && samePlace) return current
        this.size = size
        this.density = density.density
        this.calm = calm
        place = Rect(nextPlace.left, nextPlace.top, nextPlace.right, nextPlace.bottom)
        shader.applyUniforms(size, density.density, style, pill?.style ?: FoldGlassTokens.Pill, place, calm)
        return RenderEffect.createRuntimeShaderEffect(shader, "backdrop").asComposeRenderEffect().also { effect = it }
    }
}

/** Calm glass keeps its blur, tint and rim, bends at most [CalmLens] and neither magnifies nor splits colours. */
private val CalmLens = 4.dp

@RequiresApi(33)
private fun RuntimeShader.applyUniforms(
    size: Size,
    density: Float,
    style: FoldGlassStyle,
    pillStyle: FoldGlassStyle,
    pill: Rect,
    calm: Float,
) {
    setFloatUniform("resolution", size.width, size.height)
    setFloatUniform("density", density)
    setFloatUniform("split", FoldGlassSplit * (1 - calm))
    setFloatUniform("tint", style.tint.red, style.tint.green, style.tint.blue)
    applyLens("surface", style, size.width / 2, size.height / 2, density, calm)
    setFloatUniform("pillBounds", pill.center.x, pill.center.y, pill.width / 2, pill.height / 2)
    applyLens("pill", pillStyle, pill.width / 2, pill.height / 2, density, calm)
    setFloatUniform("pillShadow", pillStyle.shadowRadius.value * density, pillStyle.shadowAlpha)
}

@RequiresApi(33)
private fun RuntimeShader.applyLens(name: String, style: FoldGlassStyle, halfWidth: Float, halfHeight: Float, density: Float, calm: Float) {
    val halfShort = minOf(halfWidth, halfHeight)
    val lens = lerp(style.lens, minOf(style.lens, CalmLens), calm).value * density
    val band = (style.lensBand.value * density).coerceAtMost(halfShort).coerceAtLeast(1f)
    setFloatUniform("${name}Lens", lens, band, style.magnification * (1 - calm), minOf(style.cornerRadius.value * density, halfShort))
    setFloatUniform("${name}Light", style.rimTopAlpha, style.rimBottomAlpha, style.specular, style.lift)
    setFloatUniform("${name}Tint", style.alphaFloor, style.lumTarget, foldGlassEncoded(style.lumTarget), style.saturation)
}
