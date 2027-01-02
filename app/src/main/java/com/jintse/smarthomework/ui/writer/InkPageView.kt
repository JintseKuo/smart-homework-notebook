package com.jintse.smarthomework.ui.writer

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.VelocityTracker
import android.view.View
import android.view.animation.PathInterpolator
import com.jintse.smarthomework.model.InkStroke
import com.jintse.smarthomework.model.PenColor
import com.jintse.smarthomework.model.PenThickness
import com.jintse.smarthomework.model.StrokePoint
import com.jintse.smarthomework.model.WritingTool
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max

/**
 * High-responsiveness S Pen writing & textbook reading view.
 *
 * - Renders the textbook page bitmap and normalized [InkStroke]s in a unified zoom/pan space.
 * - Uses S Pen (TOOL_TYPE_STYLUS / TOOL_TYPE_ERASER) for writing & erasing with palm rejection.
 * - Supports S Pen barrel button (BUTTON_STYLUS_PRIMARY) to temporarily erase.
 * - Uses finger gestures for pinch-to-zoom, panning, double-tap zoom reset, and
 *   anti-accidental-trigger interactive 3D book page-turn swipes.
 */
class InkPageView(context: Context) : View(context) {

    var pageBitmap: Bitmap? = null
        set(value) {
            field = value
            resetViewport()
            computeBasePageRect()
            invalidate()
        }

    var strokes: List<InkStroke> = emptyList()
        set(value) {
            field = value
            invalidate()
        }

    var prevPageBitmap: Bitmap? = null
        set(value) {
            field = value
            if (flipDirection < 0) invalidate()
        }

    var prevPageStrokes: List<InkStroke> = emptyList()
        set(value) {
            field = value
            if (flipDirection < 0) invalidate()
        }

    var nextPageBitmap: Bitmap? = null
        set(value) {
            field = value
            if (flipDirection > 0) invalidate()
        }

    var nextPageStrokes: List<InkStroke> = emptyList()
        set(value) {
            field = value
            if (flipDirection > 0) invalidate()
        }

    var canGoPrev: Boolean = false
    var canGoNext: Boolean = false

    var activeTool: WritingTool = WritingTool.PEN
    var activeColor: PenColor = PenColor.BLACK
    var activeThickness: PenThickness = PenThickness.MEDIUM
    var readOnlyMode: Boolean = false
    var stylusOnlyMode: Boolean = true

    var onStrokesChanged: ((List<InkStroke>) -> Unit)? = null
    var onPageSwipe: ((delta: Int) -> Unit)? = null

    private var zoomScale = 1f
    private var panX = 0f
    private var panY = 0f
    private val minZoom = 1f
    private val maxZoom = 4.5f

    private val basePageRect = RectF()
    private val transformedPageRect = RectF()

    private val pageShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x22000000
        style = Paint.Style.FILL
    }
    private val pageBgPaint = Paint().apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val hoverPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
    }

    // Layered paper sheet page-turn rendering tools & state
    private val flipInterpolator = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    private val flipShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val flipShadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val flipEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFD8D2C7.toInt()
        style = Paint.Style.STROKE
    }

    private var flipDirection = 0 // +1 = next page, -1 = previous page, 0 = idle
    private var flipProgress = 0f // 0f..1f
    private var isDraggingFlip = false
    private var isAnimatingFlip = false
    private var flipEligible = false
    private var flipLockedOut = false
    private var flipAnimator: ValueAnimator? = null
    private var velocityTracker: VelocityTracker? = null

    private val activePath = Path()
    private var activePoints = mutableListOf<StrokePoint>()
    private var isDrawingStroke = false
    private var isErasingWithStylus = false
    private var didEraseAnything = false
    private var workingStrokes = mutableListOf<InkStroke>()

    private var hoverX = -1f
    private var hoverY = -1f
    private var isHovering = false

    private var lastPanX = 0f
    private var lastPanY = 0f
    private var isPanningWithFinger = false

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val oldScale = zoomScale
                val newScale = (zoomScale * detector.scaleFactor).coerceIn(minZoom, maxZoom)
                val factor = newScale / oldScale
                val focusX = detector.focusX
                val focusY = detector.focusY
                panX = focusX - (focusX - panX) * factor
                panY = focusY - (focusY - panY) * factor
                zoomScale = newScale
                clampPan()
                invalidate()
                return true
            }
        },
    )

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (isDraggingFlip || isAnimatingFlip) return false
                if (zoomScale > 1.1f) {
                    resetViewport()
                } else {
                    val target = 2.2f
                    val factor = target / zoomScale
                    panX = e.x - (e.x - panX) * factor
                    panY = e.y - (e.y - panY) * factor
                    zoomScale = target
                    clampPan()
                }
                invalidate()
                return true
            }

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (!readOnlyMode || zoomScale > 1.05f || isDraggingFlip || isAnimatingFlip) {
                    return false
                }
                if (e.x < width * 0.2f) {
                    animatePageTurn(-1)
                    return true
                }
                if (e.x > width * 0.8f) {
                    animatePageTurn(1)
                    return true
                }
                return false
            }
        },
    )

    private var swipeStartX = 0f
    private var swipeStartY = 0f
    private var dragOriginX = 0f
    private var swipeDownTime = 0L
    private var lastStylusTime = 0L

    /**
     * Plays a smooth 3D book page-turn animation (used by toolbar buttons and read-only edge taps).
     */
    fun animatePageTurn(delta: Int) {
        if (delta != 1 && delta != -1) return
        if (isAnimatingFlip) return
        val allowed = if (delta > 0) canGoNext else canGoPrev
        if (!allowed) return
        if (zoomScale > 1.05f) {
            resetViewport()
        }
        flipAnimator?.cancel()
        isDraggingFlip = false
        flipDirection = delta
        flipProgress = 0f
        startFlipAnimation(targetProgress = 1f, commitOnEnd = true, durationMs = 300L)
    }

    private fun handleFlipGesture(event: MotionEvent) {
        val density = resources.displayMetrics.density
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (isAnimatingFlip) return
                flipAnimator?.cancel()
                if (flipDirection != 0) {
                    flipDirection = 0
                    flipProgress = 0f
                    invalidate()
                }
                swipeStartX = event.x
                swipeStartY = event.y
                swipeDownTime = event.downTime
                isDraggingFlip = false
                flipLockedOut = false
                val timeSinceStylus = if (lastStylusTime == 0L) Long.MAX_VALUE else event.downTime - lastStylusTime
                flipEligible = PageFlipPolicy.canStartTouch(
                    downX = event.x,
                    viewWidth = width.toFloat(),
                    density = density,
                    zoomScale = zoomScale,
                    timeSinceStylusMs = timeSinceStylus,
                    touchMajorPx = event.touchMajor,
                )
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain().also { it.addMovement(event) }
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                // Multi-touch (pinch-to-zoom) immediately aborts any page-turn drag.
                flipLockedOut = true
                flipEligible = false
                if (isDraggingFlip) {
                    isDraggingFlip = false
                    startFlipAnimation(targetProgress = 0f, commitOnEnd = false, durationMs = 200L)
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (isAnimatingFlip) return
                velocityTracker?.addMovement(event)
                if (!flipEligible || flipLockedOut || event.pointerCount > 1 || scaleDetector.isInProgress || zoomScale > 1.05f) {
                    return
                }
                // Reject if palm widens mid-gesture before flip starts
                if (!isDraggingFlip && event.touchMajor > 0f &&
                    event.touchMajor > PageFlipPolicy.MAX_FINGER_TOUCH_MAJOR_DP * density
                ) {
                    flipLockedOut = true
                    return
                }
                val dx = event.x - swipeStartX
                val dy = event.y - swipeStartY
                if (!isDraggingFlip) {
                    when (PageFlipPolicy.classifyDragStart(dx, dy, density)) {
                        PageFlipPolicy.DragIntent.UNDECIDED -> return
                        PageFlipPolicy.DragIntent.CANCEL_VERTICAL -> {
                            flipLockedOut = true
                            return
                        }
                        PageFlipPolicy.DragIntent.FLIP_NEXT -> {
                            isDraggingFlip = true
                            flipDirection = 1
                            dragOriginX = event.x
                            isPanningWithFinger = false
                        }
                        PageFlipPolicy.DragIntent.FLIP_PREV -> {
                            isDraggingFlip = true
                            flipDirection = -1
                            dragOriginX = event.x
                            isPanningWithFinger = false
                        }
                    }
                }
                if (isDraggingFlip) {
                    val dragDx = event.x - dragOriginX
                    val allowed = if (flipDirection > 0) canGoNext else canGoPrev
                    flipProgress = PageFlipPolicy.computeDragProgress(
                        dx = dragDx,
                        direction = flipDirection,
                        pageWidth = max(basePageRect.width(), 1f),
                        canFlipInDirection = allowed,
                    )
                    invalidate()
                }
            }

            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                val tracker = velocityTracker
                var velocityX = 0f
                if (tracker != null) {
                    tracker.addMovement(event)
                    tracker.computeCurrentVelocity(1000)
                    velocityX = tracker.xVelocity
                    tracker.recycle()
                    velocityTracker = null
                }

                if (isDraggingFlip) {
                    isDraggingFlip = false
                    val dx = event.x - swipeStartX
                    val dy = event.y - swipeStartY
                    val durationMs = (event.eventTime - swipeDownTime).coerceAtLeast(1L)
                    val allowed = if (flipDirection > 0) canGoNext else canGoPrev
                    val commit = event.actionMasked == MotionEvent.ACTION_UP &&
                        !flipLockedOut &&
                        PageFlipPolicy.shouldCommitFlip(
                            dx = dx,
                            dy = dy,
                            direction = flipDirection,
                            pageWidth = max(basePageRect.width(), 1f),
                            density = density,
                            durationMs = durationMs,
                            velocityXPxPerSec = velocityX,
                            canFlipInDirection = allowed,
                        )
                    val target = if (commit) 1f else 0f
                    val remaining = abs(target - flipProgress)
                    val animDuration = (180L + (remaining * 180f).toLong()).coerceIn(160L, 340L)
                    startFlipAnimation(targetProgress = target, commitOnEnd = commit, durationMs = animDuration)
                }
                flipEligible = false
                flipLockedOut = false
            }
        }
    }

    private fun startFlipAnimation(targetProgress: Float, commitOnEnd: Boolean, durationMs: Long) {
        flipAnimator?.cancel()
        val directionSnapshot = flipDirection
        val startProgress = flipProgress
        isAnimatingFlip = true

        val animator = ValueAnimator.ofFloat(startProgress, targetProgress).apply {
            duration = durationMs
            interpolator = flipInterpolator
            addUpdateListener { anim ->
                flipProgress = anim.animatedValue as Float
                invalidate()
            }
            addListener(
                object : AnimatorListenerAdapter() {
                    private var cancelled = false

                    override fun onAnimationCancel(animation: Animator) {
                        cancelled = true
                        isAnimatingFlip = false
                    }

                    override fun onAnimationEnd(animation: Animator) {
                        isAnimatingFlip = false
                        flipAnimator = null
                        if (cancelled) return
                        flipDirection = 0
                        flipProgress = 0f
                        if (commitOnEnd && directionSnapshot != 0) {
                            // Optimistically swap to the preloaded adjacent page to avoid any 1-frame flicker
                            // before Compose recomposes with the new currentPageIndex.
                            val nextBmp = nextPageBitmap
                            val prevBmp = prevPageBitmap
                            if (directionSnapshot > 0 && nextBmp != null && !nextBmp.isRecycled) {
                                pageBitmap = nextBmp
                                strokes = nextPageStrokes
                            } else if (directionSnapshot < 0 && prevBmp != null && !prevBmp.isRecycled) {
                                pageBitmap = prevBmp
                                strokes = prevPageStrokes
                            }
                            onPageSwipe?.invoke(directionSnapshot)
                        }
                        invalidate()
                    }
                },
            )
        }
        flipAnimator = animator
        animator.start()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        flipAnimator?.cancel()
        flipAnimator = null
        velocityTracker?.recycle()
        velocityTracker = null
    }

    fun resetViewport() {
        zoomScale = 1f
        panX = 0f
        panY = 0f
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        computeBasePageRect()
        clampPan()
    }

    private fun computeBasePageRect() {
        val vw = width.toFloat()
        val vh = height.toFloat()
        if (vw <= 0f || vh <= 0f) return

        val bmp = pageBitmap
        val aspect = if (bmp != null && !bmp.isRecycled && bmp.height > 0) {
            bmp.width.toFloat() / bmp.height.toFloat()
        } else {
            0.707f // A4 portrait fallback
        }

        val pad = 16f * resources.displayMetrics.density
        val availW = max(1f, vw - pad * 2f)
        val availH = max(1f, vh - pad * 2f)

        val rectW: Float
        val rectH: Float
        if (availW / availH > aspect) {
            rectH = availH
            rectW = rectH * aspect
        } else {
            rectW = availW
            rectH = rectW / aspect
        }
        val left = (vw - rectW) / 2f
        val top = (vh - rectH) / 2f
        basePageRect.set(left, top, left + rectW, top + rectH)
    }

    private fun updateTransformedPageRect() {
        if (basePageRect.isEmpty) computeBasePageRect()
        transformedPageRect.set(
            basePageRect.left * zoomScale + panX,
            basePageRect.top * zoomScale + panY,
            basePageRect.right * zoomScale + panX,
            basePageRect.bottom * zoomScale + panY,
        )
    }

    private fun clampPan() {
        if (basePageRect.isEmpty) return
        if (zoomScale <= 1.01f) {
            zoomScale = 1f
            panX = 0f
            panY = 0f
            return
        }
        val vw = width.toFloat()
        val vh = height.toFloat()
        val scaledW = basePageRect.width() * zoomScale
        val scaledH = basePageRect.height() * zoomScale

        val minX = vw - (basePageRect.left * zoomScale + scaledW) - 48f
        val maxX = -(basePageRect.left * zoomScale) + 48f
        val minY = vh - (basePageRect.top * zoomScale + scaledH) - 48f
        val maxY = -(basePageRect.top * zoomScale) + 48f

        panX = if (minX <= maxX) panX.coerceIn(minX, maxX) else 0f
        panY = if (minY <= maxY) panY.coerceIn(minY, maxY) else 0f
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        val toolType = event.getToolType(0)
        if (toolType != MotionEvent.TOOL_TYPE_STYLUS && toolType != MotionEvent.TOOL_TYPE_ERASER) {
            return super.onHoverEvent(event)
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER,
            MotionEvent.ACTION_HOVER_MOVE -> {
                hoverX = event.x
                hoverY = event.y
                isHovering = true
                invalidate()
            }
            MotionEvent.ACTION_HOVER_EXIT -> {
                isHovering = false
                invalidate()
            }
        }
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (isAnimatingFlip) return true

        val toolType = event.getToolType(0)
        val isStylus = toolType == MotionEvent.TOOL_TYPE_STYLUS ||
            toolType == MotionEvent.TOOL_TYPE_ERASER

        // Finger input: pinch-zoom, double-tap, pan, and interactive book-flip swipe
        if (!isStylus && (stylusOnlyMode || event.pointerCount > 1 || readOnlyMode)) {
            if (isDrawingStroke || isErasingWithStylus) {
                // Cancel accidental touch interruption
                return true
            }
            scaleDetector.onTouchEvent(event)
            gestureDetector.onTouchEvent(event)
            handleFlipGesture(event)
            if (!isDraggingFlip) {
                handleFingerPan(event)
            }
            return true
        }

        if (isStylus) lastStylusTime = event.eventTime

        if (readOnlyMode) {
            lastStylusTime = 0L
            gestureDetector.onTouchEvent(event)
            handleFlipGesture(event)
            if (!isDraggingFlip) {
                handleFingerPan(event)
            }
            return true
        }

        // Stylus (or finger when stylusOnlyMode=false)
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            requestUnbufferedDispatch(event)
            isHovering = false
        }

        val barrelEraser = (event.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0
        val useEraser = toolType == MotionEvent.TOOL_TYPE_ERASER ||
            barrelEraser ||
            activeTool == WritingTool.ERASER

        updateTransformedPageRect()

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (useEraser) {
                    isErasingWithStylus = true
                    didEraseAnything = false
                    workingStrokes = strokes.toMutableList()
                    eraseAtScreenPoint(event.x, event.y)
                } else {
                    isDrawingStroke = true
                    activePoints = mutableListOf()
                    appendScreenPoint(event.x, event.y, event.pressure)
                }
                invalidate()
            }

            MotionEvent.ACTION_MOVE -> {
                if (isErasingWithStylus) {
                    for (h in 0 until event.historySize) {
                        eraseAtScreenPoint(event.getHistoricalX(h), event.getHistoricalY(h))
                    }
                    eraseAtScreenPoint(event.x, event.y)
                    invalidate()
                } else if (isDrawingStroke) {
                    for (h in 0 until event.historySize) {
                        appendScreenPoint(
                            event.getHistoricalX(h),
                            event.getHistoricalY(h),
                            event.getHistoricalPressure(h),
                        )
                    }
                    appendScreenPoint(event.x, event.y, event.pressure)
                    invalidate()
                }
            }

            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                if (isErasingWithStylus) {
                    isErasingWithStylus = false
                    if (didEraseAnything) {
                        val updated = workingStrokes.toList()
                        strokes = updated
                        onStrokesChanged?.invoke(updated)
                    }
                    workingStrokes.clear()
                    invalidate()
                } else if (isDrawingStroke) {
                    isDrawingStroke = false
                    if (activePoints.isNotEmpty()) {
                        val newStroke = InkStroke(
                            id = UUID.randomUUID().toString(),
                            colorArgb = activeColor.argb,
                            widthRatio = activeThickness.widthRatio,
                            points = activePoints.toList(),
                        )
                        val updated = strokes + newStroke
                        strokes = updated
                        onStrokesChanged?.invoke(updated)
                    }
                    activePoints.clear()
                    invalidate()
                }
            }
        }
        return true
    }

    private fun handleFingerPan(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastPanX = event.x
                lastPanY = event.y
                isPanningWithFinger = true
            }
            MotionEvent.ACTION_MOVE -> {
                if (isPanningWithFinger && !scaleDetector.isInProgress && event.pointerCount == 1) {
                    val dx = event.x - lastPanX
                    val dy = event.y - lastPanY
                    panX += dx
                    panY += dy
                    clampPan()
                    lastPanX = event.x
                    lastPanY = event.y
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                isPanningWithFinger = false
            }
        }
    }

    private fun screenToNormalized(sx: Float, sy: Float): Pair<Float, Float>? {
        val rect = transformedPageRect
        if (rect.width() <= 1f || rect.height() <= 1f) return null
        val nx = (sx - rect.left) / rect.width()
        val ny = (sy - rect.top) / rect.height()
        // Allow slight margin (-0.05..1.05) so strokes near page edges don't clip awkwardly
        if (nx < -0.05f || nx > 1.05f || ny < -0.05f || ny > 1.05f) return null
        return nx.coerceIn(0f, 1f) to ny.coerceIn(0f, 1f)
    }

    private fun appendScreenPoint(sx: Float, sy: Float, pressure: Float) {
        val norm = screenToNormalized(sx, sy) ?: return
        val last = activePoints.lastOrNull()
        if (InkGeometry.shouldAppendPoint(last, norm.first, norm.second)) {
            activePoints.add(
                StrokePoint(
                    x = norm.first,
                    y = norm.second,
                    pressure = pressure.coerceIn(0.2f, 1.0f),
                ),
            )
        }
    }

    private fun eraseAtScreenPoint(sx: Float, sy: Float) {
        val norm = screenToNormalized(sx, sy) ?: return
        val eraserRadiusNorm = 0.018f / zoomScale.coerceAtLeast(1f)
        val removed = workingStrokes.removeAll { stroke ->
            InkGeometry.isPointNearStroke(stroke, norm.first, norm.second, eraserRadiusNorm)
        }
        if (removed) {
            didEraseAnything = true
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        updateTransformedPageRect()
        val rect = transformedPageRect

        if (flipDirection != 0 && flipProgress > 0.001f) {
            drawBookFlip(canvas, basePageRect)
            return
        }

        val listToDraw = if (isErasingWithStylus) workingStrokes else strokes
        drawPageContent(canvas, rect, pageBitmap, listToDraw, drawDropShadow = true)

        // Render in-progress stroke
        if (isDrawingStroke && activePoints.isNotEmpty()) {
            val preview = InkStroke(
                id = "preview",
                colorArgb = activeColor.argb,
                widthRatio = activeThickness.widthRatio,
                points = activePoints,
            )
            drawInkStroke(canvas, preview, rect)
        }

        // Render subtle S Pen hover cursor
        if (isHovering && !readOnlyMode) {
            val isEraser = activeTool == WritingTool.ERASER
            hoverPaint.color = if (isEraser) {
                0x99D32F2F.toInt()
            } else {
                (activeColor.argb.toInt() and 0x00FFFFFF) or 0x88000000.toInt()
            }
            val radius = if (isEraser) {
                max(10f, rect.width() * 0.015f)
            } else {
                max(4f, rect.width() * activeThickness.widthRatio * 0.7f)
            }
            canvas.drawCircle(hoverX, hoverY, radius, hoverPaint)
        }
    }

    private fun drawBookFlip(canvas: Canvas, rect: RectF) {
        if (rect.isEmpty) return
        val progress = flipProgress.coerceIn(0f, 1f)
        val density = resources.displayMetrics.density
        val shadowWidth = (28f * density).coerceAtMost(rect.width() * 0.12f)
        // Travel far enough so both the sheet and its right-edge shadow clear the viewport cleanly.
        val travelWidth = rect.right + shadowWidth

        if (flipDirection > 0) {
            if (canGoNext) {
                // Next page resting underneath: gently rises into focus as top sheet glides away.
                val underScale = 0.975f + 0.025f * progress
                val dimAlpha = (38f * (1f - progress)).toInt().coerceIn(0, 48)
                drawUnderneathPage(canvas, rect, nextPageBitmap, nextPageStrokes, underScale, dimAlpha)

                // Current page sliding smoothly left like lifting a top sheet off a stack.
                val offsetX = -progress * travelWidth
                drawSlidingTopSheet(canvas, rect, pageBitmap, strokes, offsetX, shadowWidth, progress)
            } else {
                // Gentle damped rubber-band resistance on the last page.
                val pullX = -progress * rect.width() * 0.45f
                canvas.save()
                canvas.translate(pullX, 0f)
                drawPageContent(canvas, rect, pageBitmap, strokes, drawDropShadow = true)
                canvas.restore()
            }
        } else {
            if (canGoPrev) {
                // Current page resting underneath: gently recesses as previous sheet glides back in.
                val underScale = 1f - 0.025f * progress
                val dimAlpha = (38f * progress).toInt().coerceIn(0, 48)
                drawUnderneathPage(canvas, rect, pageBitmap, strokes, underScale, dimAlpha)

                // Previous page gliding smoothly in from the left over the current page.
                val offsetX = -(1f - progress) * travelWidth
                drawSlidingTopSheet(canvas, rect, prevPageBitmap, prevPageStrokes, offsetX, shadowWidth, 1f - progress)
            } else {
                // Gentle damped rubber-band resistance on the first page.
                val pullX = progress * rect.width() * 0.45f
                canvas.save()
                canvas.translate(pullX, 0f)
                drawPageContent(canvas, rect, pageBitmap, strokes, drawDropShadow = true)
                canvas.restore()
            }
        }
    }

    private fun drawUnderneathPage(
        canvas: Canvas,
        rect: RectF,
        bmp: Bitmap?,
        pageStrokes: List<InkStroke>,
        scale: Float,
        dimAlpha: Int,
    ) {
        canvas.save()
        canvas.scale(scale, scale, rect.centerX(), rect.centerY())
        drawPageContent(canvas, rect, bmp, pageStrokes, drawDropShadow = true)
        if (dimAlpha > 0) {
            flipShadePaint.color = Color.argb(dimAlpha, 24, 20, 16)
            canvas.drawRect(rect, flipShadePaint)
        }
        canvas.restore()
    }

    private fun drawSlidingTopSheet(
        canvas: Canvas,
        rect: RectF,
        bmp: Bitmap?,
        pageStrokes: List<InkStroke>,
        offsetX: Float,
        shadowWidth: Float,
        liftFraction: Float,
    ) {
        val density = resources.displayMetrics.density
        val sheetRight = rect.right + offsetX

        // Soft multi-stop cast shadow anchored directly to the sliding sheet's right edge.
        if (sheetRight > rect.left && sheetRight < rect.right + shadowWidth) {
            val shadowStrength = (1f - liftFraction * 0.35f).coerceIn(0.35f, 1f)
            val shadowAlpha = (76f * shadowStrength).toInt().coerceIn(0, 96)
            val shadowMidAlpha = (24f * shadowStrength).toInt().coerceIn(0, 40)
            val shadowEnd = (sheetRight + shadowWidth).coerceAtMost(rect.right)
            if (shadowEnd > sheetRight + 1f) {
                flipShadowPaint.shader = LinearGradient(
                    sheetRight,
                    rect.top,
                    shadowEnd,
                    rect.top,
                    intArrayOf(
                        Color.argb(shadowAlpha, 0, 0, 0),
                        Color.argb(shadowMidAlpha, 0, 0, 0),
                        Color.TRANSPARENT,
                    ),
                    floatArrayOf(0f, 0.38f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawRect(
                    sheetRight.coerceAtLeast(rect.left),
                    rect.top,
                    shadowEnd,
                    rect.bottom,
                    flipShadowPaint,
                )
                flipShadowPaint.shader = null
            }
        }

        canvas.save()
        canvas.translate(offsetX, 0f)
        drawPageContent(canvas, rect, bmp, pageStrokes, drawDropShadow = false)

        // Subtle warm paper-edge highlight along the right edge of the moving sheet.
        flipEdgePaint.strokeWidth = 1.25f * density
        canvas.drawLine(rect.right, rect.top, rect.right, rect.bottom, flipEdgePaint)
        canvas.restore()
    }

    private fun drawPageContent(
        canvas: Canvas,
        rect: RectF,
        bmp: Bitmap?,
        pageStrokes: List<InkStroke>,
        drawDropShadow: Boolean,
    ) {
        if (drawDropShadow) {
            canvas.drawRect(
                rect.left + 4f,
                rect.top + 6f,
                rect.right + 4f,
                rect.bottom + 6f,
                pageShadowPaint,
            )
        }
        canvas.drawRect(rect, pageBgPaint)

        if (bmp != null && !bmp.isRecycled) {
            canvas.drawBitmap(bmp, null, rect, bitmapPaint)
        }

        for (stroke in pageStrokes) {
            drawInkStroke(canvas, stroke, rect)
        }
    }

    private fun drawInkStroke(canvas: Canvas, stroke: InkStroke, rect: RectF) {
        val pts = stroke.points
        if (pts.isEmpty()) return

        strokePaint.color = stroke.colorArgb.toInt()
        val baseWidth = max(1.5f, rect.width() * stroke.widthRatio)
        strokePaint.strokeWidth = baseWidth

        if (pts.size == 1) {
            val px = rect.left + pts[0].x * rect.width()
            val py = rect.top + pts[0].y * rect.height()
            strokePaint.style = Paint.Style.FILL
            canvas.drawCircle(px, py, baseWidth / 2f, strokePaint)
            strokePaint.style = Paint.Style.STROKE
            return
        }

        activePath.reset()
        var prevX = rect.left + pts[0].x * rect.width()
        var prevY = rect.top + pts[0].y * rect.height()
        activePath.moveTo(prevX, prevY)

        for (i in 1 until pts.size) {
            val curX = rect.left + pts[i].x * rect.width()
            val curY = rect.top + pts[i].y * rect.height()
            val midX = (prevX + curX) / 2f
            val midY = (prevY + curY) / 2f
            activePath.quadTo(prevX, prevY, midX, midY)
            prevX = curX
            prevY = curY
        }
        activePath.lineTo(prevX, prevY)
        canvas.drawPath(activePath, strokePaint)
    }
}
