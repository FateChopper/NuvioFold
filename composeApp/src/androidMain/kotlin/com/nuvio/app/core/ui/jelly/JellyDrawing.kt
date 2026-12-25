package com.nuvio.app.core.ui.jelly

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.MutableRect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.nuvio.app.foldable.glass.FoldGlassPill
import com.nuvio.app.foldable.glass.FoldGlassStyle
import kotlin.math.min

internal class JellyLens(accent: Color, density: Float) {
    val haloRadius = 94f * density
    val halo = Brush.radialGradient(
        0f to accent.copy(alpha = 0.14f),
        0.48f to accent.copy(alpha = 0.06f),
        1f to accent.copy(alpha = 0f),
        center = Offset.Zero,
        radius = haloRadius,
    )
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

/** Shows [content], the selected tab's icon and label, only where the glass pill is. */
internal fun DrawScope.drawInJellyPill(frame: JellyFrame, count: Int, lens: JellyLens, content: () -> Unit) {
    clipPath(lens.path(frame, size, count, density)) { content() }
}

/** The dock's selected tab: glass that follows [motion]. */
internal class JellyPill(style: FoldGlassStyle, private val motion: JellyMotion, private val count: Int) : FoldGlassPill(style) {
    override fun Density.place(size: Size, out: MutableRect) {
        val frame = motion.frame
        val inset = 4.dp.toPx()
        val tab = (size.width - 2 * inset).coerceAtLeast(0f) / count
        val x = inset + (frame.position + 0.5f) * tab
        val halfWidth = tab * frame.pillScaleX / 2
        val halfHeight = (size.height - 2 * inset).coerceAtLeast(0f) * frame.pillScaleY / 2
        out.set(x - halfWidth, size.height / 2 - halfHeight, x + halfWidth, size.height / 2 + halfHeight)
    }
}
