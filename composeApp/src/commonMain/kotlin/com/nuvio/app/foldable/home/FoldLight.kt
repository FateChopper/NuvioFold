package com.nuvio.app.foldable.home

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import com.nuvio.app.FoldOptions
import com.nuvio.app.core.ui.SampledPixels
import com.nuvio.app.core.ui.downsampleArgb
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.foldable.dock.FoldDockSide
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** The most light a page gives off, at its top: white text keeps 5.5:1 on it, and secondary text 4.5:1. */
internal const val FoldLightLuminance = 0.14f

/**
 * How a page is lit. [rememberFoldLightStyle] is the only place that chooses it: from the theme's [accent] and background and
 * from the edge the [dock] is on, so that its glass always has light to bend. On [black] the light stays near the header and the dock.
 */
@Immutable
internal data class FoldLightStyle(val accent: Color, val black: Boolean, val dock: FoldDockSide)

@Composable
internal fun rememberFoldLightStyle(): FoldLightStyle {
    val window = LocalWindowInfo.current.containerDpSize
    return FoldLightStyle(
        accent = MaterialTheme.nuvio.colors.accent,
        black = MaterialTheme.colorScheme.background == Color.Black,
        dock = if (window.width < 600.dp) FoldDockSide.Bottom else FoldOptions.dockSide,
    )
}

/** Square: it is stretched over the window. */
internal const val FoldLightSize = 256

private const val Saturation = 1.65f

/** The art keeps its large shapes behind the header and only its colours further down, where text runs over it. */
private const val HeaderColumns = 10
private const val BodyColumns = 4

/** Up to this share of the art is brighter than what the light's strength is measured by. */
private const val Highlights = 0.08f

/**
 * [art] as light for a page: its own colours where they are in the picture, richer and out of focus, as bright as [style] wants at
 * each place whether the art is dark or bright. The noise is about one step of colour; without it wide gradients show bands.
 */
internal fun foldLightPixels(art: SampledPixels, style: FoldLightStyle): SampledPixels {
    val header = LightField(downsampleArgb(art.pixels, art.width, art.height, HeaderColumns))
    val body = LightField(downsampleArgb(art.pixels, art.width, art.height, BodyColumns))
    val white = header.brightness(Highlights).coerceAtLeast(0.002f)
    val noise = Random(0)
    val color = FloatArray(3)
    val deep = FloatArray(3)
    val pixels = IntArray(FoldLightSize * FoldLightSize) { index ->
        val x = (index % FoldLightSize) / (FoldLightSize - 1f)
        val y = (index / FoldLightSize) / (FoldLightSize - 1f)
        header.sample(x, y, color)
        body.sample(x, y, deep)
        val depth = smooth(y * 1.5f)
        for (c in 0..2) color[c] += (deep[c] - color[c]) * depth
        val grey = luma(color)
        for (c in 0..2) color[c] = (grey + (color[c] - grey) * Saturation).coerceAtLeast(0.004f)
        color.warmToCoral()
        val light = squaredLuminance(color)
        val wanted = FoldLightLuminance * style.strength(x, y) * sqrt((light / white).coerceAtMost(1f))
        val gain = sqrt(wanted / light)
        val grain = noise.nextFloat()
        var argb = 0xFF
        for (c in 0..2) argb = (argb shl 8) or (color[c] * gain * 255f + grain).toInt().coerceIn(0, 255)
        argb
    }
    return SampledPixels(pixels, FoldLightSize, FoldLightSize)
}

/** How bright the page is at ([x], [y]), in fractions of the window: most at the top and beside the dock. */
private fun FoldLightStyle.strength(x: Float, y: Float): Float {
    val across = if (dock == FoldDockSide.Left) 1f - x else x
    val besideDock = if (dock == FoldDockSide.Bottom) {
        bell((y - 1f) / 0.18f) * bell((x - 0.5f) / 0.75f)
    } else {
        bell((across - 1f) / (if (black) 0.26f else 0.34f)) * bell((y - 0.55f) / 0.42f)
    }
    val value = if (black) {
        val header = bell(y / (0.17f + 0.10f * across)) * (0.62f + 0.38f * across)
        ((1f - (1f - header) * (1f - 0.85f * besideDock) - 0.20f) / 0.80f).coerceAtLeast(0f)
    } else {
        val header = (1f - 0.46f * smooth(y / 0.8f)) * (0.84f + 0.16f * across)
        1f - (1f - header) * (1f - 0.6f * besideDock)
    }
    return value * value
}

/**
 * The picture a page without art is lit by: three veils of light in [accent]'s colour and its neighbours, folded like a curtain.
 * An accent without a colour of its own gets the app's blue.
 */
internal fun foldVeils(accent: Color): SampledPixels {
    val hue = accent.hue() ?: BrandHue
    val first = hueColor(hue)
    val second = hueColor(hue + 0.10f)
    val third = hueColor(hue + 0.20f)
    val pixels = IntArray(VeilSize * VeilSize) { index ->
        val x = (index % VeilSize) / (VeilSize - 1f)
        val y = (index / VeilSize) / (VeilSize - 1f)
        val a = veil(y - 0.10f - 0.16f * sin(2.6f * x + 0.5f) - 0.05f * sin(7f * x + 1f), 0.12f, 0.34f) * (0.55f + 0.45f * x)
        val b = veil(y - 0.46f + 0.20f * sin(3.1f * x + 1.2f) + 0.04f * sin(9f * x), 0.10f, 0.30f) * (0.9f - 0.35f * x)
        val c = veil(y - 0.92f + 0.16f * sin(2.2f * x + 2.6f), 0.16f, 0.30f) * 0.7f
        fun channel(of: (Color) -> Float, base: Float) = (base + a * of(first) + b * of(second) + c * of(third)).coerceAtMost(1f)
        Color(channel(Color::red, 0.10f), channel(Color::green, 0.11f), channel(Color::blue, 0.16f)).let {
            (0xFF shl 24) or ((it.red * 255).toInt() shl 16) or ((it.green * 255).toInt() shl 8) or (it.blue * 255).toInt()
        }
    }
    return SampledPixels(pixels, VeilSize, VeilSize)
}

private const val VeilSize = 48
private const val VeilSaturation = 0.72f
private const val BrandHue = 0.60f

private fun veil(distance: Float, above: Float, below: Float) = bell(distance / if (distance < 0f) above else below)

private fun Color.hue(): Float? {
    val most = maxOf(red, green, blue)
    val range = most - minOf(red, green, blue)
    if (range < 0.12f * most.coerceAtLeast(0.01f)) return null
    val sixth = when (most) {
        red -> (green - blue) / range
        green -> 2f + (blue - red) / range
        else -> 4f + (red - green) / range
    }
    return sixth / 6f
}

private fun hueColor(turn: Float): Color = Color.hsv((turn - floor(turn)) * 360f % 360f, VeilSaturation, 1f)

/** A coarse grid of colours read as one smooth field (a cubic B-spline): soft at any size, without the grid showing. */
private class LightField(private val grid: SampledPixels) {
    private val across = FloatArray(4)
    private val down = FloatArray(4)

    fun sample(x: Float, y: Float, out: FloatArray) {
        val left = weights(x * grid.width - 0.5f, across)
        val top = weights(y * grid.height - 0.5f, down)
        out.fill(0f)
        for (row in 0..3) {
            val line = (top + row).coerceIn(0, grid.height - 1) * grid.width
            for (column in 0..3) {
                val pixel = grid.pixels[line + (left + column).coerceIn(0, grid.width - 1)]
                val weight = down[row] * across[column] / 255f
                out[0] += (pixel shr 16 and 0xFF) * weight
                out[1] += (pixel shr 8 and 0xFF) * weight
                out[2] += (pixel and 0xFF) * weight
            }
        }
    }

    /** The weights of the four cells around [at], and the index of the first. */
    private fun weights(at: Float, out: FloatArray): Int {
        val cell = floor(at)
        val t = at - cell
        out[0] = (1 - t) * (1 - t) * (1 - t) / 6
        out[1] = (3 * t * t * t - 6 * t * t + 4) / 6
        out[2] = (-3 * t * t * t + 3 * t * t + 3 * t + 1) / 6
        out[3] = t * t * t / 6
        return cell.toInt() - 1
    }

    /** The light that only [share] of the cells are brighter than. */
    fun brightness(share: Float): Float {
        val light = grid.pixels.map { pixel ->
            squaredLuminance(floatArrayOf((pixel shr 16 and 0xFF) / 255f, (pixel shr 8 and 0xFF) / 255f, (pixel and 0xFF) / 255f))
        }.sorted()
        return light[((light.size - 1) * (1f - share)).toInt()]
    }
}

/** Orange and yellow turn brown when they are dim; moved towards coral they still look like light. */
private fun FloatArray.warmToCoral() {
    val warmth = ((minOf(this[0], this[1]) - this[2]) / maxOf(this[0], this[1])).coerceAtLeast(0f)
    this[1] *= 1f - 0.32f * warmth
    this[2] += 0.45f * warmth * this[0]
}

private fun luma(color: FloatArray) = 0.2126f * color[0] + 0.7152f * color[1] + 0.0722f * color[2]

/** Squares stand in for linear light; they read a touch brighter than sRGB does, so the limit errs on the safe side. */
private fun squaredLuminance(color: FloatArray) =
    0.2126f * color[0] * color[0] + 0.7152f * color[1] * color[1] + 0.0722f * color[2] * color[2]

private fun bell(t: Float): Float = exp(-t * t)

internal fun smooth(t: Float): Float = t.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
