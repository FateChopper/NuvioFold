package com.nuvio.app.foldable.home

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import com.nuvio.app.core.ui.SampledPixels
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo

internal actual fun foldAmbientBitmap(source: SampledPixels): ImageBitmap {
    val bytes = ByteArray(source.pixels.size * 4)
    source.pixels.forEachIndexed { index, pixel ->
        bytes[index * 4] = (pixel shr 16).toByte()
        bytes[index * 4 + 1] = (pixel shr 8).toByte()
        bytes[index * 4 + 2] = pixel.toByte()
        bytes[index * 4 + 3] = 0xFF.toByte()
    }
    val info = ImageInfo(source.width, source.height, ColorType.RGBA_8888, ColorAlphaType.OPAQUE)
    return Bitmap().apply { installPixels(info, bytes, source.width * 4) }.asComposeImageBitmap()
}
