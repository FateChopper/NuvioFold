package com.nuvio.app.features.player.upscale

import android.content.Context
import java.io.File
import java.io.IOException

private const val MODEL_FOLDER = "upscale"

internal fun UpscaleModel.steps(context: Context, frameSize: TextureSize): UpscaleSteps =
    buildUpscaleSteps(parseShaderHooks(context.assets.open("$MODEL_FOLDER/$fileName").bufferedReader().use { it.readText() }), frameSize)

/** The model as a file, for libmpv, which only loads shaders by path. */
@Throws(IOException::class)
internal fun UpscaleModel.file(context: Context): File {
    val file = File(context.filesDir, "$MODEL_FOLDER/$fileName")
    val bytes = context.assets.open("$MODEL_FOLDER/$fileName").use { it.readBytes() }
    // Rewritten when an app update changes the model.
    if (!file.isFile || !file.readBytes().contentEquals(bytes)) {
        file.parentFile?.mkdirs()
        file.writeBytes(bytes)
    }
    return file
}
