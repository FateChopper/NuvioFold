package com.nuvio.app.foldable.glass

import androidx.compose.ui.graphics.Color
import kotlin.math.pow
import kotlin.math.sqrt

private const val LumaRed = 0.2126f
private const val LumaGreen = 0.7152f
private const val LumaBlue = 0.0722f

/** WCAG relative luminance of an sRGB colour, channels clamped to 0..1. */
internal fun foldGlassLuminance(red: Float, green: Float, blue: Float): Float =
    LumaRed * linear(red) + LumaGreen * linear(green) + LumaBlue * linear(blue)

private fun linear(channel: Float): Float {
    val c = channel.coerceIn(0f, 1f)
    return if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
}

/** The sRGB value of a grey of [luminance]. */
internal fun foldGlassEncoded(luminance: Float): Float = 1.055f * luminance.pow(1 / 2.4f) - 0.055f

/**
 * The smallest α ≥ [floor] of [tint] over the backdrop colour ([red], [green], [blue]) that keeps the finished pixel, with
 * [highlight] added on top, at most [target] bright; 1 when even the opaque tint is brighter.
 *
 * No search: with squared sRGB values standing in for linear light, the luminance is quadratic in α and its root is exact
 * for greys. Real luminance is convex in α, so the chord from that root to the opaque tint corrects saturated colours and
 * never undershoots. The lens shader's `tintAlpha` is the same maths.
 */
internal fun foldGlassTintAlpha(
    red: Float,
    green: Float,
    blue: Float,
    tint: Color,
    floor: Float,
    target: Float,
    highlight: Float = 0f,
): Float {
    val r = red + highlight
    val g = green + highlight
    val b = blue + highlight
    val dr = tint.red - red
    val dg = tint.green - green
    val db = tint.blue - blue
    val encoded = foldGlassEncoded(target)
    val quadratic = LumaRed * dr * dr + LumaGreen * dg * dg + LumaBlue * db * db
    val linear = 2 * (LumaRed * r * dr + LumaGreen * g * dg + LumaBlue * b * db)
    val constant = LumaRed * r * r + LumaGreen * g * g + LumaBlue * b * b - encoded * encoded
    var alpha = floor
    if (constant + floor * (linear + floor * quadratic) > 0f) {
        val discriminant = linear * linear - 4 * quadratic * constant
        val root = if (discriminant < 0f || quadratic < 1e-5f) 1f else (-linear - sqrt(discriminant)) / (2 * quadratic)
        alpha = if (root < floor) 1f else root.coerceAtMost(1f)
    }
    val reached = foldGlassLuminance(r + alpha * dr, g + alpha * dg, b + alpha * db)
    if (reached <= target) return alpha
    val opaque = foldGlassLuminance(tint.red + highlight, tint.green + highlight, tint.blue + highlight)
    return if (opaque >= target) 1f else alpha + (1 - alpha) * (reached - target) / (reached - opaque)
}
