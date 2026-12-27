package com.jintse.smarthomework.ui.writer

import com.jintse.smarthomework.model.InkStroke
import com.jintse.smarthomework.model.StrokePoint
import kotlin.math.hypot

/**
 * Pure geometry helpers for normalized [0f, 1f] stroke coordinates and stroke-eraser hit testing.
 */
object InkGeometry {

    /**
     * Returns true if the normalized point ([nx], [ny]) is within [eraserRadiusNorm] of any
     * segment in [stroke].
     */
    fun isPointNearStroke(
        stroke: InkStroke,
        nx: Float,
        ny: Float,
        eraserRadiusNorm: Float,
    ): Boolean {
        val pts = stroke.points
        if (pts.isEmpty()) return false
        val threshold = eraserRadiusNorm + stroke.widthRatio * 0.6f
        if (pts.size == 1) {
            return hypot(nx - pts[0].x, ny - pts[0].y) <= threshold
        }
        for (i in 0 until pts.size - 1) {
            val dist = distancePointToSegment(
                px = nx,
                py = ny,
                ax = pts[i].x,
                ay = pts[i].y,
                bx = pts[i + 1].x,
                by = pts[i + 1].y,
            )
            if (dist <= threshold) return true
        }
        return false
    }

    fun distancePointToSegment(
        px: Float,
        py: Float,
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float,
    ): Float {
        val dx = bx - ax
        val dy = by - ay
        val lenSq = dx * dx + dy * dy
        if (lenSq <= 1e-9f) {
            return hypot(px - ax, py - ay)
        }
        val t = (((px - ax) * dx + (py - ay) * dy) / lenSq).coerceIn(0f, 1f)
        val projX = ax + t * dx
        val projY = ay + t * dy
        return hypot(px - projX, py - projY)
    }

    /**
     * Downsamples consecutive points that are closer than [minDistNorm] to keep stroke JSON compact
     * while preserving smooth handwriting curves.
     */
    fun shouldAppendPoint(
        last: StrokePoint?,
        nx: Float,
        ny: Float,
        minDistNorm: Float = 0.0012f,
    ): Boolean {
        if (last == null) return true
        return hypot(nx - last.x, ny - last.y) >= minDistNorm
    }
}
