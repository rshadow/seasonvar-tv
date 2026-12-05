package ru.seasonvar.tv.ui.settings

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import kotlin.math.max
import kotlin.math.min

/** Viewport fractions. Keep the current crop anchored when another page arrives. */
private class CameraAxis {
    private var previousEnd = -1
    private var previousPosition = 0f
    private var offset = 0f
    private var anchor = 0f
    private var anchorOffset = 0f

    fun sample(position: Float, end: Int): Float {
        val reach = min(.10f, end * .0042f)
        if (previousEnd != end) {
            anchor = if (end > previousEnd) previousPosition.coerceIn(0f, end.toFloat()) else 0f
            anchorOffset = if (anchor > 0) offset.coerceAtMost(reach) else 0f
            previousEnd = end
        }
        val p = position.coerceIn(0f, end.toFloat())
        offset = when {
            p <= 0f -> 0f
            p < anchor -> anchorOffset * p / anchor
            end <= anchor -> anchorOffset
            else -> anchorOffset + (reach - anchorOffset) * (p - anchor) / (end - anchor)
        }
        previousPosition = p
        return offset
    }
}

class NeonCity(private val bitmap: Bitmap) {
    private val horizontal = CameraAxis()
    private val vertical = CameraAxis()
    private val target = RectF()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = 172 }

    fun draw(canvas: Canvas, width: Float, height: Float, x: Float, lastColumn: Int, y: Float, lastRow: Int) {
        val scale = 1.10f * max(width / bitmap.width, height / bitmap.height)
        val w = bitmap.width * scale
        val h = bitmap.height * scale
        val left = (width - w) / 2 + width * (.05f - horizontal.sample(x, lastColumn))
        val top = (height - h) / 2 + height * (.05f - vertical.sample(y, lastRow))
        target.set(left, top, left + w, top + h)
        val saved = canvas.save()
        canvas.clipRect(0f, 0f, width, height)
        canvas.drawBitmap(bitmap, null, target, paint)
        canvas.restoreToCount(saved)
    }
}
