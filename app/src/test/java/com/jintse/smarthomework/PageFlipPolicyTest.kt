package com.jintse.smarthomework

import com.jintse.smarthomework.ui.writer.PageFlipPolicy
import com.jintse.smarthomework.ui.writer.PageFlipPolicy.DragIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageFlipPolicyTest {

    private val density = 2f // 1dp = 2px
    private val viewWidth = 1200f
    private val pageWidth = 1000f

    @Test
    fun canStartTouch_rejectsZoomedStylusCooldownEdgeAndPalm() {
        // Normal center touch passes
        assertTrue(
            PageFlipPolicy.canStartTouch(
                downX = 600f,
                viewWidth = viewWidth,
                density = density,
                zoomScale = 1f,
                timeSinceStylusMs = 1500L,
                touchMajorPx = 20f,
            ),
        )

        // Zoomed in -> reject
        assertFalse(
            PageFlipPolicy.canStartTouch(
                downX = 600f,
                viewWidth = viewWidth,
                density = density,
                zoomScale = 1.2f,
                timeSinceStylusMs = 1500L,
                touchMajorPx = 20f,
            ),
        )

        // Too soon after stylus lift -> reject
        assertFalse(
            PageFlipPolicy.canStartTouch(
                downX = 600f,
                viewWidth = viewWidth,
                density = density,
                zoomScale = 1f,
                timeSinceStylusMs = 500L,
                touchMajorPx = 20f,
            ),
        )

        // Inside left or right system edge guard (< 24dp = 48px) -> reject
        assertFalse(
            PageFlipPolicy.canStartTouch(
                downX = 30f,
                viewWidth = viewWidth,
                density = density,
                zoomScale = 1f,
                timeSinceStylusMs = 1500L,
                touchMajorPx = 20f,
            ),
        )
        assertFalse(
            PageFlipPolicy.canStartTouch(
                downX = viewWidth - 30f,
                viewWidth = viewWidth,
                density = density,
                zoomScale = 1f,
                timeSinceStylusMs = 1500L,
                touchMajorPx = 20f,
            ),
        )

        // Large palm contact (> 28dp = 56px) -> reject
        assertFalse(
            PageFlipPolicy.canStartTouch(
                downX = 600f,
                viewWidth = viewWidth,
                density = density,
                zoomScale = 1f,
                timeSinceStylusMs = 1500L,
                touchMajorPx = 80f,
            ),
        )
    }

    @Test
    fun classifyDragStart_requiresDeliberateHorizontalMotion() {
        // Small accidental nudge (< 32dp = 64px)
        assertEquals(DragIntent.UNDECIDED, PageFlipPolicy.classifyDragStart(-40f, 5f, density))

        // Diagonal drag (ratio < 2.2x) stays undecided
        assertEquals(DragIntent.UNDECIDED, PageFlipPolicy.classifyDragStart(-80f, 50f, density))

        // Vertical motion cancels flip tracking
        assertEquals(DragIntent.CANCEL_VERTICAL, PageFlipPolicy.classifyDragStart(-20f, 60f, density))

        // Clear leftward drag -> next page
        assertEquals(DragIntent.FLIP_NEXT, PageFlipPolicy.classifyDragStart(-80f, 10f, density))

        // Clear rightward drag -> previous page
        assertEquals(DragIntent.FLIP_PREV, PageFlipPolicy.classifyDragStart(80f, -12f, density))
    }

    @Test
    fun computeDragProgress_dampsAtBookBoundaries() {
        val normal = PageFlipPolicy.computeDragProgress(
            dx = -360f,
            direction = 1,
            pageWidth = pageWidth,
            canFlipInDirection = true,
        )
        assertEquals(0.5f, normal, 0.01f)

        val blocked = PageFlipPolicy.computeDragProgress(
            dx = -800f,
            direction = 1,
            pageWidth = pageWidth,
            canFlipInDirection = false,
        )
        assertTrue(blocked > 0f && blocked <= PageFlipPolicy.BOUNDARY_MAX_PEEK)
    }

    @Test
    fun shouldCommitFlip_preventsShortAccidentalSwipesAndAllowsDeliberateTurns() {
        // Short slow drag (160px = 80dp, below 28% of 1000px and slow velocity) -> spring back
        assertFalse(
            PageFlipPolicy.shouldCommitFlip(
                dx = -160f,
                dy = 10f,
                direction = 1,
                pageWidth = pageWidth,
                density = density,
                durationMs = 500L,
                velocityXPxPerSec = -300f,
                canFlipInDirection = true,
            ),
        )

        // Deliberate long drag (>= 28% of 1000px = 280px) -> commit even if slow
        assertTrue(
            PageFlipPolicy.shouldCommitFlip(
                dx = -300f,
                dy = 20f,
                direction = 1,
                pageWidth = pageWidth,
                density = density,
                durationMs = 650L,
                velocityXPxPerSec = -200f,
                canFlipInDirection = true,
            ),
        )

        // Deliberate fast horizontal flick (>= 72dp = 144px, >= 900dp/s = 1800px/s, <= 450ms) -> commit
        assertTrue(
            PageFlipPolicy.shouldCommitFlip(
                dx = 160f,
                dy = 15f,
                direction = -1,
                pageWidth = pageWidth,
                density = density,
                durationMs = 180L,
                velocityXPxPerSec = 2200f,
                canFlipInDirection = true,
            ),
        )

        // Boundary blocked -> never commits
        assertFalse(
            PageFlipPolicy.shouldCommitFlip(
                dx = -400f,
                dy = 0f,
                direction = 1,
                pageWidth = pageWidth,
                density = density,
                durationMs = 200L,
                velocityXPxPerSec = -2500f,
                canFlipInDirection = false,
            ),
        )
    }
}
