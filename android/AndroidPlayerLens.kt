// SPDX-License-Identifier: GPL-3.0-only
package com.nuvio.app.features.player

import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas

internal fun installPlayerLens() {
    if (Build.VERSION.SDK_INT >= 33) {
        PlayerLens.factory = { if (failed) null else try {
            OpticalSurface()
        } catch (e: IllegalArgumentException) {
            failed = true
            Log.w("FoldLens", "Using the non-shader player surface", e)
            null
        } }
    }
}

private var failed = false

// Tabletop sits on an unlit panel, not on the video. Refract an environment
// light instead of copying decoder frames or sampling a protected SurfaceView.
@android.annotation.TargetApi(33)
private class OpticalSurface : PlayerLens {
    private val lens = RuntimeShader(OPTICS)
    private val paint = Paint().apply { shader = lens }
    private var lastWidth = 0f
    private var lastHeight = 0f
    private var lastDensity = 0f
    private var lastTouch = Offset.Unspecified
    private var lastPressure = -1f
    private var lastSelected: Boolean? = null

    override fun draw(layer: DrawScope, point: Offset, pressure: Float, selected: Boolean): Boolean {
        val canvas = layer.drawContext.canvas.nativeCanvas
        if (!canvas.isHardwareAccelerated || failed) return false
        val w = layer.size.width
        val h = layer.size.height
        if (w <= 0f || h <= 0f) return false
        if (lastWidth != w || lastHeight != h || lastDensity != layer.density) {
            lastWidth = w
            lastHeight = h
            lastDensity = layer.density
            lens.setFloatUniform("boundsPx", w, h)
            lens.setFloatUniform("pixel", lastDensity)
            // A reflected cool strip light, two dark bands and a warm fill.
            lens.setInputShader("environment", LinearGradient(
                0f, 0f, w * .18f, h,
                intArrayOf(0xFF8FBAD8.toInt(), 0xFF323E54.toInt(), 0xFF141B29.toInt(),
                    0xFF111623.toInt(), 0xFF36374A.toInt(), 0xFF978AA6.toInt()),
                floatArrayOf(0f, .13f, .34f, .66f, .91f, 1f), Shader.TileMode.MIRROR,
            ))
        }
        if (lastTouch != point || lastPressure != pressure || lastSelected != selected) {
            lens.setFloatUniform("contact", point.x, point.y, pressure, if (selected) 1f else 0f)
            lastTouch = point
            lastPressure = pressure
            lastSelected = selected
        }
        canvas.drawRect(0f, 0f, w, h, paint)
        return true
    }
}

private const val OPTICS = """
uniform shader environment;
uniform float2 boundsPx;
uniform float pixel;
uniform float4 contact;
half4 main(float2 xy) {
    float2 halfSize = 0.5 * boundsPx;
    float radius = min(20.0 * pixel, min(halfSize.x, halfSize.y));
    float2 p = xy - halfSize;
    float2 q = abs(p) - halfSize + radius;
    float2 corner = max(q, 0.0);
    float d = max(radius - length(corner) - min(max(q.x, q.y), 0.0), 0.0) / pixel;
    float2 normal = (length(corner) > 0.001 ? corner / max(0.001, length(corner)) :
        (q.x > q.y ? float2(1,0) : float2(0,1))) * sign(p);
    float2 delta = (xy - contact.xy) / pixel;
    float press = contact.z / (1.0 + dot(delta, delta) * 0.00055);
    float bevel = 1.0 - smoothstep(0.0, 11.0, d);
    float bend = bevel * bevel * (12.0 + press * 5.0);
    float2 sampleAt = xy - pixel * (normal * bend + delta * press * 0.28);
    half3 light = environment.eval(sampleAt).rgb;
    half3 dark = half3(0.038,0.053,0.085);
    half3 material = mix(dark, light, 0.36 + 0.27 * bevel);
    material += half3(0.041,0.095,0.18) * contact.w;
    float glint = 1.0 - smoothstep(0.0, 1.08, abs(d - 0.53));
    float spec = max(dot(normal, float2(-0.48,-0.877)), 0.0);
    float edge = glint * (0.13 + spec * 0.55 + press * 0.36);
    material += half3(0.81,0.91,1.0) * (edge + 0.082 * bevel * spec + 0.13 * press);
    return half4(clamp(material, 0.0, 1.0), 1.0);
}
"""
