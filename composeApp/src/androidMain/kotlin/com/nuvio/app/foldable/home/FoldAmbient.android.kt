package com.nuvio.app.foldable.home

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.nuvio.app.core.ui.SampledPixels

internal actual fun foldAmbientBitmap(source: SampledPixels): ImageBitmap =
    Bitmap.createBitmap(source.pixels, source.width, source.height, Bitmap.Config.ARGB_8888).asImageBitmap()
