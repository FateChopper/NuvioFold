package com.nuviomax.tv

import android.content.res.AssetManager
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.core.graphics.PathParser

/** One of the app's own white line icons, from the same SVG files the Rust side uses. */
class Icon(assets: AssetManager, name: String) {
    private class Shape(val path: Path, val line: Float, val filled: Boolean)

    private val shapes = mutableListOf<Shape>()

    init {
        val text = assets.open("$name.svg").bufferedReader().use { it.readText() }
        val whole = attributes(text.substringAfter("<svg").substringBefore('>'))
        for (match in ELEMENT.findAll(text)) {
            val own = whole - setOf("width", "height") + attributes(match.groupValues[2])
            fun number(name: String) = own[name]?.toFloatOrNull() ?: 0f
            val path = when (match.groupValues[1]) {
                "path" -> PathParser.createPathFromPathData(own.getValue("d"))
                "circle" -> Path().apply { addCircle(number("cx"), number("cy"), number("r"), Path.Direction.CW) }
                else -> Path().apply {
                    val box = RectF(number("x"), number("y"), number("x") + number("width"), number("y") + number("height"))
                    addRoundRect(box, number("rx"), number("rx"), Path.Direction.CW)
                }
            }
            shapes += Shape(path, number("stroke-width"), own["fill"].let { it != null && it != "none" })
        }
    }

    fun draw(canvas: Canvas, paint: Paint, x: Float, y: Float, size: Float) {
        canvas.save()
        canvas.translate(x - size / 2, y - size / 2)
        canvas.scale(size / 24, size / 24)
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        for (shape in shapes) {
            paint.style = if (shape.filled) Paint.Style.FILL_AND_STROKE else Paint.Style.STROKE
            paint.strokeWidth = shape.line
            canvas.drawPath(shape.path, paint)
        }
        paint.style = Paint.Style.FILL
        canvas.restore()
    }

    private companion object {
        val ELEMENT = Regex("<(path|circle|rect)\\b([^>]*)/>")
        val ATTRIBUTE = Regex("([a-z-]+)=\"([^\"]*)\"")

        fun attributes(text: String) = ATTRIBUTE.findAll(text).associate { it.groupValues[1] to it.groupValues[2] }
    }
}
