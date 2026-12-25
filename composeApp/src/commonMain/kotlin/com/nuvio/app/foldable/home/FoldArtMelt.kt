package com.nuvio.app.foldable.home

import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Where the art starts to melt, as a fraction of the hero's height. It is gone at the bottom. */
private const val MeltStart = 0.60f
private const val Stops = 24
private const val MaskSize = 64

/** The shade behind the text fades out over these distances, above it and beside it. */
private val ShadeAbove = 120.dp
private val ShadeBeside = 180.dp

/**
 * Hero art that melts into the ambient image behind it over its lower part, and is shaded where [text] sits if it is too
 * bright for it, down to [luminance]. [placement] is how the art is cropped and [zoom] how much it is enlarged from its centre.
 */
internal fun Modifier.foldArtMelt(
    light: FoldArtLight?,
    placement: Alignment,
    zoom: Float,
    luminance: Float = HeroTextLuminance,
    text: () -> Rect,
): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithCache {
        val area = text()
        val shade = light?.shadeBehindText(foldArtRegion(light.size, size, area, placement, zoom, layoutDirection), luminance) ?: Color.Transparent
        val shadeMask = textShade(area, shade)
        val melt = melt()
        onDrawWithContent {
            drawContent()
            drawImage(shadeMask, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), blendMode = BlendMode.SrcAtop)
            drawRect(melt, blendMode = BlendMode.DstIn)
        }
    }

/** Fades out over the lower part as the hero's art does, for what stands in for it. */
internal fun Modifier.foldMelt(): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithCache {
        val melt = melt()
        onDrawWithContent {
            drawContent()
            drawRect(melt, blendMode = BlendMode.DstIn)
        }
    }

private fun CacheDrawScope.melt() =
    Brush.verticalGradient(ramp(Color.Black).asReversed(), startY = size.height * MeltStart, endY = size.height)

/** [color] behind [area] and below it, easing out above and beside it. Small, to be stretched over the hero. */
private fun CacheDrawScope.textShade(area: Rect, color: Color): ImageBitmap {
    val above = ShadeAbove.toPx()
    val beside = ShadeBeside.toPx()
    val down = Brush.verticalGradient(ramp(color), startY = area.top - above, endY = area.top)
    val across = if (layoutDirection == LayoutDirection.Ltr) {
        Brush.horizontalGradient(ramp(Color.Black).asReversed(), startX = area.right, endX = area.right + beside)
    } else {
        Brush.horizontalGradient(ramp(Color.Black), startX = area.left - beside, endX = area.left)
    }
    val hero = size
    return ImageBitmap(MaskSize, MaskSize).also { mask ->
        CanvasDrawScope().draw(this, layoutDirection, Canvas(mask), Size(MaskSize.toFloat(), MaskSize.toFloat())) {
            scale(MaskSize / hero.width, MaskSize / hero.height, pivot = Offset.Zero) {
                drawRect(down, size = hero)
                drawRect(across, size = hero, blendMode = BlendMode.DstIn)
            }
        }
    }
}

/** [color], eased in from clear. */
private fun ramp(color: Color): List<Color> = List(Stops + 1) { color.copy(alpha = color.alpha * smooth(it / Stops.toFloat())) }

/** [area] of a [hero] in fractions of the art that fills it (`ContentScale.Crop`). */
internal fun foldArtRegion(art: IntSize, hero: Size, area: Rect, placement: Alignment, zoom: Float, direction: LayoutDirection): Rect {
    val scale = maxOf(hero.width / art.width, hero.height / art.height)
    val drawn = IntSize((art.width * scale).roundToInt(), (art.height * scale).roundToInt())
    val space = IntSize(hero.width.roundToInt(), hero.height.roundToInt())
    val corner = placement.align(drawn, space, direction)
    fun x(at: Float) = ((at - hero.width / 2) / zoom + hero.width / 2 - corner.x) / drawn.width
    fun y(at: Float) = ((at - hero.height / 2) / zoom + hero.height / 2 - corner.y) / drawn.height
    return Rect(x(area.left), y(area.top), x(area.right), y(area.bottom))
}
