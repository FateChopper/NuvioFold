package com.nuviomax.tv.upscale

import android.app.ActivityManager
import android.content.Context
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLES30
import android.os.Build
import android.util.Log

private const val TAG = "UpscaleSpeedTest"
private const val PREFERENCES = "video_upscaling"
private const val KEY_SPEEDS = "speeds"

/** Raise this when the steps around the models change, so that devices measure again. */
private const val TEST_VERSION = 2
private val TestFrame = TextureSize(640, 360)
private const val WARM_UP_FRAMES = 2
private const val TIMED_FRAMES = 5

/** Measures every model on this device's GPU once and remembers the result until Android changes. */
internal object UpscaleSpeedTest {
    private var device: UpscaleDevice? = null
    private var measuredFolder: String? = null

    /** With the models in [folder], or those that came with the app when there is none or this device can run none of them. */
    @Synchronized
    fun device(context: Context, folder: String?): UpscaleDevice = device?.takeIf { folder == measuredFolder } ?: run {
        val newer = folder?.let { runCatching { measured(context, it) }.onFailure { Log.w(TAG, "No newer models", it) }.getOrNull() }
        newer?.takeIf { it.speeds.isNotEmpty() } ?: measured(context, folder = null)
    }.also {
        device = it
        measuredFolder = folder
    }

    private fun measured(context: Context, folder: String?): UpscaleDevice {
        val models = UpscaleModels.read(context, folder)
        val speeds = speeds(context, models)
        return UpscaleDevice(speeds.filterKeys { it != null }.mapKeys { it.key!! }, upscaleMemoryBytes(context), models, speeds[null])
    }

    /** By model, and FSR's own under null. */
    private fun speeds(context: Context, models: UpscaleModels): Map<UpscaleModel?, Float> {
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        val key = "$TEST_VERSION ${Build.FINGERPRINT}"
        val known = preferences.getString(KEY_SPEEDS, null)?.let { decodeSpeeds(it, key) }.orEmpty()
        val all = models.all + null
        val missing = all.filter { it.key !in known }
        val measured = if (missing.isEmpty()) emptyMap() else measureSpeeds(context, missing)
        if (missing.isNotEmpty()) Log.i(TAG, "Milliseconds per megapixel: ${measured.mapKeys { it.key?.label ?: "FSR" }}")
        val sums = all.associate { it.key to (known[it.key] ?: measured[it] ?: DOES_NOT_RUN) }
        if (missing.isNotEmpty()) preferences.edit().putString(KEY_SPEEDS, encodeSpeeds(known + sums, key)).apply()
        return all.associateWith { sums.getValue(it.key) }.filterValues { it != DOES_NOT_RUN }
    }
}

/** What a speed is saved under. FSR has a number of its own, to raise when its shaders change. */
private val UpscaleModel?.key: String get() = this?.sum ?: "fsr 1"

/** Stands for the speed of a model this GPU rejects. */
internal const val DOES_NOT_RUN = -1f

/** [speeds] by the checksum of the model's file. */
internal fun encodeSpeeds(speeds: Map<String, Float>, key: String): String =
    (listOf(key) + speeds.map { (sum, speed) -> "$sum=$speed" }).joinToString("\n")

/** Null when the saved text was measured under another [key]. */
internal fun decodeSpeeds(saved: String, key: String): Map<String, Float>? {
    val lines = saved.lines()
    if (lines.first() != key) return null
    return lines.drop(1).mapNotNull { line ->
        line.substringAfter('=').toFloatOrNull()?.let { line.substringBefore('=') to it }
    }.toMap()
}

/** The GPU shares the phone's memory with every app, so upscaling gets a small part of it. */
private fun upscaleMemoryBytes(context: Context): Long {
    val memory = ActivityManager.MemoryInfo()
    context.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
    return memory.totalMem / 24
}

private fun measureSpeeds(context: Context, models: List<UpscaleModel?>): Map<UpscaleModel?, Float> =
    runCatching {
        withOffscreenGl {
            models.mapNotNull { model ->
                runCatching { model to measure(context, model) }
                    .onFailure { Log.w(TAG, "${model?.label ?: "FSR"} does not run on this GPU", it) }
                    .getOrNull()
            }.toMap()
        }
    }.onFailure { Log.w(TAG, "No usable OpenGL ES 3 context", it) }.getOrDefault(emptyMap())

/** Milliseconds per million pixels: of the video for a [model], and of the finished picture for FSR. */
private fun measure(context: Context, model: UpscaleModel?): Float {
    val plan = if (model != null) UpscalePlan(listOf(model)) else UpscalePlan(emptyList(), UpscaleFsr(TestFrame.width * 2, TestFrame.height * 2, 100))
    val steps = plan.steps(context, TestFrame)
    val counted = if (model != null) TestFrame else steps.outputSize
    val renderer = UpscaleRenderer(steps)
    val textures = IntArray(2)
    val framebuffer = IntArray(1)
    try {
        GLES20.glGenTextures(2, textures, 0)
        listOf(TestFrame, steps.outputSize).forEachIndexed { index, size ->
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[index])
            GLES30.glTexStorage2D(GLES20.GL_TEXTURE_2D, 1, GLES30.GL_RGBA8, size.width, size.height)
        }
        GLES20.glGenFramebuffers(1, framebuffer, 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, framebuffer[0])
        GLES20.glFramebufferTexture2D(
            GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, textures[1], 0,
        )
        repeat(WARM_UP_FRAMES) { renderer.draw(textures[0]) }
        GLES20.glFinish()
        val startNs = System.nanoTime()
        repeat(TIMED_FRAMES) { renderer.draw(textures[0]) }
        GLES20.glFinish()
        val frameMs = (System.nanoTime() - startNs) / 1_000_000f / TIMED_FRAMES
        return frameMs / (counted.width * counted.height / 1_000_000f)
    } finally {
        GLES20.glDeleteFramebuffers(1, framebuffer, 0)
        GLES20.glDeleteTextures(2, textures, 0)
        renderer.release()
    }
}

/** Runs [block] with its own GL ES 3 context, apart from the player's and the app's. */
private fun <T> withOffscreenGl(block: () -> T): T {
    val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    val version = IntArray(2)
    check(EGL14.eglInitialize(display, version, 0, version, 1)) { "eglInitialize failed" }
    val configs = arrayOfNulls<EGLConfig>(1)
    val count = IntArray(1)
    val attributes = intArrayOf(
        EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
        EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
        EGL14.EGL_NONE,
    )
    check(EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, count, 0) && count[0] > 0) { "No GL ES 3 config" }
    val context: EGLContext = EGL14.eglCreateContext(
        display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0,
    )
    check(context != EGL14.EGL_NO_CONTEXT) { "eglCreateContext failed" }
    val surface: EGLSurface = EGL14.eglCreatePbufferSurface(
        display, configs[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0,
    )
    try {
        check(EGL14.eglMakeCurrent(display, surface, surface, context)) { "eglMakeCurrent failed" }
        return block()
    } finally {
        // The display is shared with the rest of the app, so it is not terminated here.
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, surface)
        EGL14.eglDestroyContext(display, context)
        EGL14.eglReleaseThread()
    }
}
