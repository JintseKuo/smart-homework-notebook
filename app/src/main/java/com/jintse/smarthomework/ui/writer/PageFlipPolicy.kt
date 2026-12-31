package com.jintse.smarthomework.ui.writer

import kotlin.math.abs
import kotlin.math.max

/**
 * Pure gesture policy for interactive left/right book-flip page turning with strong
 * anti-accidental-trigger safeguards (stylus cooldown, edge guard, palm-area rejection,
 * horizontal deadzone, and commit distance/velocity thresholds).
 */
object PageFlipPolicy {

    const val STYLUS_COOLDOWN_MS = 900L
    const val EDGE_GUARD_DP = 24f
    const val MAX_FINGER_TOUCH_MAJOR_DP = 28f

    const val START_DRAG_DP = 32f
    const val START_HORIZONTAL_RATIO = 2.2f
    const val VERTICAL_CANCEL_DP = 24f
    const val VERTICAL_CANCEL_RATIO = 1.15f

    const val COMMIT_MIN_DISTANCE_DP = 110f
    const val COMMIT_PAGE_WIDTH_FRACTION = 0.28f

    const val FLING_MIN_DISTANCE_DP = 72f
    const val FLING_MIN_VELOCITY_DP_PER_SEC = 900f
    const val FLING_MAX_DURATION_MS = 450L
    const val FLING_HORIZONTAL_RATIO = 2.0f

    const val BOUNDARY_MAX_PEEK = 0.12f

    enum class DragIntent {
        UNDECIDED,
        FLIP_NEXT,
        FLIP_PREV,
        CANCEL_VERTICAL,
    }

    /**
     * Checks whether a single-finger ACTION_DOWN is eligible to begin tracking a page flip.
     */
    fun canStartTouch(
        downX: Float,
        viewWidth: Float,
        density: Float,
        zoomScale: Float,
        timeSinceStylusMs: Long,
        touchMajorPx: Float,
    ): Boolean {
        if (zoomScale > 1.05f) return false
        if (timeSinceStylusMs in 0L until STYLUS_COOLDOWN_MS) return false
        if (touchMajorPx > 0f && touchMajorPx > MAX_FINGER_TOUCH_MAJOR_DP * density) return false
        val edgeGuardPx = EDGE_GUARD_DP * density
        if (viewWidth > edgeGuardPx * 2f && (downX < edgeGuardPx || downX > viewWidth - edgeGuardPx)) {
            return false
        }
        return true
    }

    /**
     * Decides whether accumulated finger movement has crossed the intentional horizontal
     * flip threshold, should be locked out due to vertical motion, or is still undecided.
     */
    fun classifyDragStart(dx: Float, dy: Float, density: Float): DragIntent {
        val absDx = abs(dx)
        val absDy = abs(dy)
        if (absDy >= VERTICAL_CANCEL_DP * density && absDy >= absDx * VERTICAL_CANCEL_RATIO) {
            return DragIntent.CANCEL_VERTICAL
        }
        if (absDx >= START_DRAG_DP * density && absDx >= absDy * START_HORIZONTAL_RATIO) {
            return if (dx < 0f) DragIntent.FLIP_NEXT else DragIntent.FLIP_PREV
        }
        return DragIntent.UNDECIDED
    }

    /**
     * Maps horizontal drag distance to a normalized [0f, 1f] book-flip progress.
     * Applies damped elastic resistance when dragging past the first or last page.
     */
    fun computeDragProgress(
        dx: Float,
        direction: Int,
        pageWidth: Float,
        canFlipInDirection: Boolean,
    ): Float {
        if (direction == 0) return 0f
        val directionalDx = if (direction > 0) -dx else dx
        if (directionalDx <= 0f) return 0f
        val effectiveWidth = max(pageWidth * 0.72f, 1f)
        val raw = (directionalDx / effectiveWidth).coerceIn(0f, 1f)
        return if (canFlipInDirection) {
            raw
        } else {
            (raw * 0.18f).coerceIn(0f, BOUNDARY_MAX_PEEK)
        }
    }

    /**
     * Decides on ACTION_UP whether the gesture should complete the page turn or spring back.
     */
    fun shouldCommitFlip(
        dx: Float,
        dy: Float,
        direction: Int,
        pageWidth: Float,
        density: Float,
        durationMs: Long,
        velocityXPxPerSec: Float,
        canFlipInDirection: Boolean,
    ): Boolean {
        if (!canFlipInDirection || direction == 0) return false
        val directionalDx = if (direction > 0) -dx else dx
        if (directionalDx <= 0f) return false

        val minDragCommitPx = max(
            COMMIT_MIN_DISTANCE_DP * density,
            pageWidth * COMMIT_PAGE_WIDTH_FRACTION,
        )
        if (directionalDx >= minDragCommitPx) {
            return true
        }

        val directionalVelocity = if (direction > 0) -velocityXPxPerSec else velocityXPxPerSec
        return directionalDx >= FLING_MIN_DISTANCE_DP * density &&
            durationMs in 1L..FLING_MAX_DURATION_MS &&
            directionalVelocity >= FLING_MIN_VELOCITY_DP_PER_SEC * density &&
            abs(dx) >= abs(dy) * FLING_HORIZONTAL_RATIO
    }
}
