package com.nuviomax.tv.upscale

import android.content.Context
import java.io.File
import java.io.IOException
import java.io.InputStream
import org.json.JSONArray
import org.json.JSONObject

/** A neural network that doubles the picture. */
data class UpscaleModel(
    val label: String,
    internal val fileName: String,
    /** Its GPU memory per video pixel. */
    internal val bytesPerPixel: Int,
    /** The file's checksum: the same file is equally fast in every set. */
    internal val sum: String,
    /** Where a model from the website is. Null for one that came with the app. */
    internal val folder: String?,
)

/** The models to choose from, best first. */
data class UpscaleModels(val film: List<UpscaleModel>, val anime: List<UpscaleModel>) {
    val all: List<UpscaleModel> get() = (film + anime).distinct()

    companion object {
        /** The models in [folder], which `models.rs` loaded and checked, or those that came with the app. */
        internal fun read(context: Context, folder: String?): UpscaleModels {
            val list = JSONObject(open(context, "catalogue.json", folder).bufferedReader().use { it.readText() })
            val models = list.getJSONArray("models")
            val byId = (0 until models.length()).map(models::getJSONObject).associate { model ->
                val file = model.getString("file")
                val sum = list.getJSONObject("files").getJSONObject(file).getString("sha256")
                model.getString("id") to UpscaleModel(model.getString("label"), file, model.getInt("memory"), sum, folder)
            }
            fun named(ids: JSONArray) = (0 until ids.length()).map { byId.getValue(ids.getString(it)) }
            return UpscaleModels(named(list.getJSONArray("film")), named(list.getJSONArray("anime")))
        }
    }
}

@Throws(IOException::class)
private fun open(context: Context, file: String, folder: String?): InputStream =
    if (folder != null) File(folder, file).inputStream() else context.assets.open(file)

/** A model as GLSL ES steps for frames of [frameSize]. */
@Throws(IOException::class)
internal fun UpscaleModel.steps(context: Context, frameSize: TextureSize): UpscaleSteps =
    buildUpscaleSteps(parseShaderHooks(open(context, fileName, folder).bufferedReader().use { it.readText() }), frameSize)
