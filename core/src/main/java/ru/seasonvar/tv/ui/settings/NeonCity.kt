package ru.seasonvar.tv.ui.settings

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

data class CityPosition(val x: Float, val lastColumn: Int, val y: Float, val lastRow: Int) {
    companion object {
        val Origin = CityPosition(0f, 0, 0f, 0)
    }
}

class NeonCity {
    private val horizontal = CameraAxis()
    private val vertical = CameraAxis()

    fun horizontal(position: CityPosition) = horizontal.sample(position.x, position.lastColumn)
    fun vertical(position: CityPosition) = vertical.sample(position.y, position.lastRow)
}
