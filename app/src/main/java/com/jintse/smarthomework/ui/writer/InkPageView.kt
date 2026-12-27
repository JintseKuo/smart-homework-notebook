package com.jintse.smarthomework.ui.writer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import com.jintse.smarthomework.model.InkStroke
import com.jintse.smarthomework.model.PenColor
import com.jintse.smarthomework.model.PenThickness
import com.jintse.smarthomework.model.StrokePoint
import com.jintse.smarthomework.model.WritingTool
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

/**
 * High-responsiveness S Pen writing & textbook reading view.
 *
 * - Renders the textbook page bitmap and normalized [InkStroke]s in a unified zoom/pan space.
 * - Uses S Pen (TOOL_TYPE_STYLUS / TOOL_TYPE_ERASER) for writing & erasing with palm rejection.
 * - Supports S Pen barrel button (BUTTON_STYLUS_PRIMARY) to temporarily erase.
 * - Uses finger gestures for pinch-to-zoom, panning, and double-tap zoom reset.
 */
class InkPageView(context: Context) : View(context) {

    var pageBitmap: Bitmap? = null
        set(value) {
            field = value
            resetViewport()
            invalidate()
        }

    var strokes: List<InkStroke> = emptyList()
        set(value) {
            field = value
            invalidate()
        }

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
                if (!readOnlyMode || zoomScale > 1.05f) return false
                if (e.x < width * 0.2f) onPageSwipe?.invoke(-1)
                if (e.x > width * 0.8f) onPageSwipe?.invoke(1)
                return true
            }
        },
    )

    private var swipeX = 0f
    private var swipeY = 0f
    private var multiTouch = false
    private var lastStylusTime = 0L

    /** One quick horizontal stroke on an unzoomed page turns it. */
    private fun trackSwipe(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                swipeX = event.x
                swipeY = event.y
                multiTouch = false
            }
            MotionEvent.ACTION_POINTER_DOWN -> multiTouch = true
            MotionEvent.ACTION_UP -> {
                val dx = event.x - swipeX
                val dy = event.y - swipeY
                if (!multiTouch && zoomScale <= 1.05f &&
                    event.eventTime - event.downTime < 700 &&
                    event.downTime - lastStylusTime > 600 &&
                    kotlin.math.abs(dx) > 48f * resources.displayMetrics.density &&
                    kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.5f
                ) {
                    onPageSwipe?.invoke(if (dx < 0) 1 else -1)
                }
            }
        }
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
        val aspect = if (bmp != null && bmp.height > 0) {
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
        val toolType = event.getToolType(0)
        val isStylus = toolType == MotionEvent.TOOL_TYPE_STYLUS ||
            toolType == MotionEvent.TOOL_TYPE_ERASER

        // Finger input: pinch-zoom, double-tap, and pan (palm rejection when stylusOnlyMode=true)
        if (!isStylus && (stylusOnlyMode || event.pointerCount > 1 || readOnlyMode)) {
            if (isDrawingStroke || isErasingWithStylus) {
                // Cancel accidental touch interruption
                return true
            }
            scaleDetector.onTouchEvent(event)
            gestureDetector.onTouchEvent(event)
            handleFingerPan(event)
            trackSwipe(event)
            return true
        }

        if (isStylus) lastStylusTime = event.eventTime

        if (readOnlyMode) {
            lastStylusTime = 0L
            trackSwipe(event)
            // In read-only mode even stylus pans smoothly
            gestureDetector.onTouchEvent(event)
            handleFingerPan(event)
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
        // Allow slight margin (-0.02..1.02) so strokes near page edges don't clip awkwardly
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

        // Subtle drop shadow behind textbook page
        canvas.drawRect(
            rect.left + 4f,
            rect.top + 6f,
            rect.right + 4f,
            rect.bottom + 6f,
            pageShadowPaint,
        )
        canvas.drawRect(rect, pageBgPaint)

        pageBitmap?.let { bmp ->
            if (!bmp.isRecycled) {
                canvas.drawBitmap(bmp, null, rect, bitmapPaint)
            }
        }

        // Render saved (or currently erasing) strokes
        val listToDraw = if (isErasingWithStylus) workingStrokes else strokes
        for (stroke in listToDraw) {
            drawInkStroke(canvas, stroke, rect)
        }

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
            hoverPaint.color = if (isEraser) 0x99D32F2F.toInt() else (activeColor.argb.toInt() and 0x00FFFFFF) or 0x88000000.toInt()
            val radius = if (isEraser) {
                max(10f, rect.width() * 0.015f)
            } else {
                max(4f, rect.width() * activeThickness.widthRatio * 0.7f)
            }
            canvas.drawCircle(hoverX, hoverY, radius, hoverPaint)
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
