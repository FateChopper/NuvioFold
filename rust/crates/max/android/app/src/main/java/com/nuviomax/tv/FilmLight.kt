package com.nuviomax.tv

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import kotlin.math.exp
import kotlin.math.max

/**
 * The film behind the glass of [Controls]: a tiny, soft copy of its picture, a few times a second. Stretched over
 * the screen it is the blur, so it costs next to nothing. Protected films and some TVs give no copy.
 */
class FilmLight(private val film: () -> SurfaceView?) {
    /** What the glass is painted with, or nothing. */
    var shader: BitmapShader? = null
        private set
    private val copy = Bitmap.createBitmap(WIDE, HIGH, Bitmap.Config.ARGB_8888)
    private val glass = Bitmap.createBitmap(WIDE, HIGH, Bitmap.Config.ARGB_8888)
    private val pixels = IntArray(WIDE * HIGH)
    private val shades = Array(3) { FloatArray(WIDE * HIGH) }
    private val rough = FloatArray(WIDE * HIGH)
    private val main = Handler(Looper.getMainLooper())
    private val place = Matrix()
    private var asked = 0L
    private var busy = false
    private var every = SHORTEST
    private var failures = 0
    /** Counts the videos, so that a late copy of the one before isn't used. */
    private var video = 0

    /** For a new video. */
    fun forget() {
        shader = null
        failures = 0
        every = SHORTEST
        video++
    }

    /** Asks for a new copy when it is time. Call while glass is on the screen. */
    fun look(over: View, now: Long) {
        if (busy || failures >= PATIENCE || now - asked < every) return
        val from = film() ?: return
        if (!from.holder.surface.isValid || from.width == 0) return
        busy = true
        asked = now
        val mine = video
        try {
            PixelCopy.request(from, copy, { result ->
                busy = false
                if (mine != video) return@request
                val took = android.os.SystemClock.uptimeMillis() - now
                // A slow TV has better things to do.
                every = max(SHORTEST, took * 6)
                if (result == PixelCopy.SUCCESS) {
                    failures = 0
                    place.setScale(from.width / WIDE.toFloat(), from.height / HIGH.toFloat())
                    place.postTranslate(from.x, from.y)
                    take(copy, place)
                    over.invalidate()
                } else if (++failures >= PATIENCE) {
                    shader = null
                }
            }, main)
        } catch (_: IllegalArgumentException) {
            // The surface went away in this moment.
            busy = false
            failures++
        }
    }

    /** Makes glass of a copy that lies at [place] on the screen. */
    fun take(copy: Bitmap, place: Matrix) {
        copy.getPixels(pixels, 0, WIDE, 0, 0, WIDE, HIGH)
        val fresh = shader == null
        for ((channel, shade) in shades.withIndex()) {
            val shift = 16 - 8 * channel
            for (at in pixels.indices) rough[at] = (pixels[at] shr shift and 0xFF) / 255f
            soften()
            // Half of what was there stays, so that it flows instead of stepping.
            for (at in rough.indices) shade[at] = if (fresh) rough[at] else (shade[at] + rough[at]) / 2
        }
        val (reds, greens, blues) = shades
        for (at in pixels.indices) {
            // As in film_glass.glsl, never so bright that white signs get lost. A little darker, for a dark room.
            val light = 0.299f * reds[at] + 0.587f * greens[at] + 0.114f * blues[at]
            val scale = 0.40f * (1 - exp(-light * 3.4f)) / max(light, 0.02f)
            fun tone(value: Float, dark: Float): Int {
                val lively = max(0f, light + (value - light) * 1.25f) * scale * 0.88f
                return ((lively * 0.74f + dark * 0.26f) * 255).toInt().coerceIn(0, 255)
            }
            pixels[at] = 0xFF shl 24 or (tone(reds[at], 0.075f) shl 16) or (tone(greens[at], 0.068f) shl 8) or tone(blues[at], 0.10f)
        }
        glass.setPixels(pixels, 0, WIDE, 0, 0, WIDE, HIGH)
        // A shader keeps the picture it was made with.
        shader = BitmapShader(glass, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(place) }
    }

    /** Each pixel becomes the middle of its neighbours, across and then down, twice. */
    private fun soften() {
        repeat(2) {
            for (row in 0 until HIGH) blur(row * WIDE, 1, WIDE)
            for (column in 0 until WIDE) blur(column, WIDE, HIGH)
        }
    }

    private fun blur(start: Int, step: Int, count: Int) {
        var before = rough[start]
        for (index in 0 until count) {
            val at = start + index * step
            val here = rough[at]
            val after = if (index + 1 < count) rough[at + step] else here
            rough[at] = (before + 2 * here + after) / 4
            before = here
        }
    }

    private companion object {
        const val WIDE = 64
        const val HIGH = 36
        /** The least time between two copies, in milliseconds. */
        const val SHORTEST = 90L
        /** How many copies may fail before the glass stays plain. */
        const val PATIENCE = 3
    }
}
