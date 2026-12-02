package com.slidenotes.app.ui

import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import com.slidenotes.app.model.*
import com.slidenotes.app.renderer.SlideBitmapCache
import com.slidenotes.app.renderer.SlideCanvasRenderer
import java.util.UUID
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Unified hardware-accelerated View that renders:
 * 1. The PowerPoint slide (with active animations)
 * 2. Persistent S Pen / pen / highlighter ink strokes (with Multiply blending for highlighter)
 * 3. Live in-progress stroke with 120Hz/240Hz historical stylus points & pressure sensitivity
 * 4. Fading laser pointer trail
 *
 * Supports true Palm Rejection:
 * - When [stylusOnlyMode] is true: S Pen draws, S Pen side button erases, fingers zoom & pan!
 * - When [stylusOnlyMode] is false: 1 finger draws, 2 fingers zoom & pan!
 */
class SlideStageView(context: Context) : View(context) {

    // Slide & animation state
    var slide: Slide? = null
        set(value) {
            field = value
            invalidate()
        }
    var slideAspectRatio: Float = 16f / 9f
        set(value) {
            if (field != value) {
                field = value
                computeBaseSlideRect()
                invalidate()
            }
        }
    var bitmapCache: SlideBitmapCache? = null
        set(value) {
            field = value
            invalidate()
        }
    var animationModeEnabled: Boolean = true
        set(value) {
            field = value
            invalidate()
        }
    var completedStepCount: Int = 0
        set(value) {
            field = value
            invalidate()
        }
    var activeStepIndex: Int = -1
        set(value) {
            field = value
            invalidate()
        }
    var activeStepProgress: Float = 1f
        set(value) {
            field = value
            invalidate()
        }

    // Ink & tool state
    var strokes: List<InkStroke> = emptyList()
        set(value) {
            field = value
            invalidate()
        }
    var currentTool: DrawingTool = DrawingTool.PEN
    var currentColorArgb: Int = 0xFF1D4ED8.toInt()
    var penWidthRatio: Float = 0.0042f
    var highlighterWidthRatio: Float = 0.024f
    var stylusOnlyMode: Boolean = true
    var drawingEnabled: Boolean = true

    // Callbacks
    var onStrokeCommitted: ((InkStroke) -> Unit)? = null
    var onStrokeErased: ((String) -> Unit)? = null
    var onZoomChanged: ((Float) -> Unit)? = null

    // Zoom & pan transform
    private var zoomScale = 1f
    private var panX = 0f
    private var panY = 0f
    private val baseSlideRect = RectF()

    // Active stroke / eraser / laser state
    private val activePoints = mutableListOf<InkPoint>()
    private var activeToolForGesture: DrawingTool? = null
    private var isDrawingGesture = false
    private var isPanningGesture = false
    private var lastPanX = 0f
    private var lastPanY = 0f

    private data class LaserSample(val x: Float, val y: Float, val timeMs: Long)
    private val laserTrail = mutableListOf<LaserSample>()
    private val laserFadeDurationMs = 1400L

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val highlighterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.SQUARE
        strokeJoin = Paint.Join.ROUND
        xfermode = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
    }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        setShadowLayer(18f, 0f, 6f, 0x33000000)
    }
    private val laserGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val prev = zoomScale
                zoomScale = (zoomScale * detector.scaleFactor).coerceIn(1f, 5f)
                val factor = zoomScale / prev
                // Zoom around focus point
                val fx = detector.focusX - width / 2f
                val fy = detector.focusY - height / 2f
                panX = (panX - fx) * factor + fx
                panY = (panY - fy) * factor + fy
                clampPan()
                onZoomChanged?.invoke(zoomScale)
                invalidate()
                return true
            }
        }
    )

    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    fun resetZoom() {
        zoomScale = 1f
        panX = 0f
        panY = 0f
        onZoomChanged?.invoke(1f)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        computeBaseSlideRect()
        clampPan()
    }

    private fun computeBaseSlideRect() {
        if (width <= 0 || height <= 0) return
        val margin = 16f * resources.displayMetrics.density
        val availW = (width - margin * 2f).coerceAtLeast(100f)
        val availH = (height - margin * 2f).coerceAtLeast(100f)
        val viewRatio = availW / availH
        val slideW: Float
        val slideH: Float
        if (viewRatio > slideAspectRatio) {
            slideH = availH
            slideW = slideH * slideAspectRatio
        } else {
            slideW = availW
            slideH = slideW / slideAspectRatio
        }
        val left = (width - slideW) / 2f
        val top = (height - slideH) / 2f
        baseSlideRect.set(left, top, left + slideW, top + slideH)
    }

    private fun clampPan() {
        if (zoomScale <= 1.01f) {
            panX = 0f
            panY = 0f
            return
        }
        val maxPanX = (baseSlideRect.width() * zoomScale - width * 0.4f).coerceAtLeast(0f) / 2f
        val maxPanY = (baseSlideRect.height() * zoomScale - height * 0.4f).coerceAtLeast(0f) / 2f
        panX = panX.coerceIn(-maxPanX, maxPanX)
        panY = panY.coerceIn(-maxPanY, maxPanY)
    }

    /** Convert screen coordinates to normalized slide coordinates (0..1, 0..1). */
    private fun screenToNormalized(sx: Float, sy: Float): Pair<Float, Float> {
        val cx = width / 2f
        val cy = height / 2f
        val unpannedX = (sx - cx - panX) / zoomScale + cx
        val unpannedY = (sy - cy - panY) / zoomScale + cy
        val nx = (unpannedX - baseSlideRect.left) / baseSlideRect.width().coerceAtLeast(1f)
        val ny = (unpannedY - baseSlideRect.top) / baseSlideRect.height().coerceAtLeast(1f)
        return nx to ny
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val toolType = event.getToolType(0)
        val isStylus = toolType == MotionEvent.TOOL_TYPE_STYLUS || toolType == MotionEvent.TOOL_TYPE_ERASER
        val isStylusEraser = toolType == MotionEvent.TOOL_TYPE_ERASER ||
            (event.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0

        // Multi-touch pinch zoom always takes priority for fingers
        if (!isStylus) {
            scaleDetector.onTouchEvent(event)
            if (event.pointerCount >= 2 || scaleDetector.isInProgress) {
                cancelActiveDrawing()
                isPanningGesture = false
                return true
            }
        }

        val shouldDraw = drawingEnabled && (isStylus || !stylusOnlyMode)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (shouldDraw) {
                    val effectiveTool = if (isStylusEraser) DrawingTool.ERASER else currentTool
                    val (nx, ny) = screenToNormalized(event.x, event.y)
                    if (nx in -0.02f..1.02f && ny in -0.02f..1.02f) {
                        isDrawingGesture = true
                        activeToolForGesture = effectiveTool
                        activePoints.clear()
                        val pressure = if (isStylus) event.pressure.coerceIn(0.15f, 1f) else 0.5f
                        handleDrawPoint(effectiveTool, nx, ny, pressure)
                        invalidate()
                        return true
                    }
                }
                // Otherwise pan when zoomed
                isPanningGesture = true
                lastPanX = event.x
                lastPanY = event.y
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (isDrawingGesture) {
                    val tool = activeToolForGesture ?: currentTool
                    // Process high-frequency historical points for smooth S Pen ink!
                    for (h in 0 until event.historySize) {
                        val (hnx, hny) = screenToNormalized(event.getHistoricalX(0, h), event.getHistoricalY(0, h))
                        val hp = if (isStylus) event.getHistoricalPressure(0, h).coerceIn(0.15f, 1f) else 0.5f
                        handleDrawPoint(tool, hnx, hny, hp)
                    }
                    val (nx, ny) = screenToNormalized(event.x, event.y)
                    val p = if (isStylus) event.pressure.coerceIn(0.15f, 1f) else 0.5f
                    handleDrawPoint(tool, nx, ny, p)
                    invalidate()
                    return true
                } else if (isPanningGesture && zoomScale > 1.01f) {
                    panX += event.x - lastPanX
                    panY += event.y - lastPanY
                    lastPanX = event.x
                    lastPanY = event.y
                    clampPan()
                    invalidate()
                    return true
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (isDrawingGesture) {
                    val tool = activeToolForGesture ?: currentTool
                    if (tool != DrawingTool.ERASER && tool != DrawingTool.LASER && activePoints.isNotEmpty()) {
                        val widthRatio = when (tool) {
                            DrawingTool.HIGHLIGHTER -> highlighterWidthRatio
                            DrawingTool.FOUNTAIN_PEN -> penWidthRatio * 1.25f
                            else -> penWidthRatio
                        }
                        val alpha = if (tool == DrawingTool.HIGHLIGHTER) 0.45f else 1f
                        val committed = InkStroke(
                            id = UUID.randomUUID().toString(),
                            tool = tool,
                            colorArgb = currentColorArgb,
                            widthRatio = widthRatio,
                            alpha = alpha,
                            points = activePoints.toList()
                        )
                        activePoints.clear()
                        onStrokeCommitted?.invoke(committed)
                    } else {
                        activePoints.clear()
                    }
                    isDrawingGesture = false
                    activeToolForGesture = null
                    invalidate()
                    return true
                }
                isPanningGesture = false
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun cancelActiveDrawing() {
        isDrawingGesture = false
        activeToolForGesture = null
        activePoints.clear()
        invalidate()
    }

    private fun handleDrawPoint(tool: DrawingTool, nx: Float, ny: Float, pressure: Float) {
        val cx = nx.coerceIn(0f, 1f)
        val cy = ny.coerceIn(0f, 1f)
        when (tool) {
            DrawingTool.ERASER -> {
                val hitRadius = 0.022f / zoomScale.coerceAtLeast(1f)
                val hit = findStrokeAt(cx, cy, hitRadius)
                if (hit != null) {
                    onStrokeErased?.invoke(hit.id)
                }
            }
            DrawingTool.LASER -> {
                laserTrail.add(LaserSample(cx, cy, System.currentTimeMillis()))
                if (laserTrail.size > 80) laserTrail.removeAt(0)
            }
            else -> {
                val last = activePoints.lastOrNull()
                if (last == null || hypot(cx - last.x, cy - last.y) > 0.0012f) {
                    activePoints.add(InkPoint(cx, cy, pressure))
                }
            }
        }
    }

    private fun findStrokeAt(nx: Float, ny: Float, radius: Float): InkStroke? {
        for (i in strokes.indices.reversed()) {
            val st = strokes[i]
            val tol = max(radius, st.widthRatio * 0.7f)
            for (pt in st.points) {
                if (hypot(pt.x - nx, pt.y - ny) <= tol) {
                    return st
                }
            }
        }
        return null
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (baseSlideRect.isEmpty) computeBaseSlideRect()
        val currentSlide = slide ?: return
        val cache = bitmapCache ?: return

        canvas.save()
        val cx = width / 2f
        val cy = height / 2f
        canvas.translate(cx + panX, cy + panY)
        canvas.scale(zoomScale, zoomScale)
        canvas.translate(-cx, -cy)

        // Subtle slide drop shadow card
        canvas.drawRect(baseSlideRect, shadowPaint)

        // Clip everything to slide bounds
        canvas.save()
        canvas.translate(baseSlideRect.left, baseSlideRect.top)
        canvas.clipRect(0f, 0f, baseSlideRect.width(), baseSlideRect.height())

        val sw = baseSlideRect.width()
        val sh = baseSlideRect.height()

        // 1. Render PowerPoint Slide + Animations
        SlideCanvasRenderer.drawSlide(
            canvas = canvas,
            slide = currentSlide,
            slideWidth = sw,
            slideHeight = sh,
            bitmapCache = cache,
            animationModeEnabled = animationModeEnabled,
            completedStepCount = completedStepCount,
            activeStepIndex = activeStepIndex,
            activeStepProgress = activeStepProgress
        )

        // 2. Render committed strokes
        for (st in strokes) {
            drawInkStroke(canvas, st, sw, sh)
        }

        // 3. Render live active stroke
        val liveTool = activeToolForGesture
        if (isDrawingGesture && liveTool != null && liveTool != DrawingTool.ERASER && liveTool != DrawingTool.LASER && activePoints.isNotEmpty()) {
            val widthRatio = when (liveTool) {
                DrawingTool.HIGHLIGHTER -> highlighterWidthRatio
                DrawingTool.FOUNTAIN_PEN -> penWidthRatio * 1.25f
                else -> penWidthRatio
            }
            val liveStroke = InkStroke(
                id = "live",
                tool = liveTool,
                colorArgb = currentColorArgb,
                widthRatio = widthRatio,
                alpha = if (liveTool == DrawingTool.HIGHLIGHTER) 0.45f else 1f,
                points = activePoints
            )
            drawInkStroke(canvas, liveStroke, sw, sh)
        }

        // 4. Render fading laser pointer trail
        if (laserTrail.isNotEmpty()) {
            val now = System.currentTimeMillis()
            laserTrail.removeAll { now - it.timeMs > laserFadeDurationMs }
            if (laserTrail.size >= 2) {
                for (i in 1 until laserTrail.size) {
                    val p0 = laserTrail[i - 1]
                    val p1 = laserTrail[i]
                    val age = (now - p1.timeMs).toFloat() / laserFadeDurationMs
                    val alpha = ((1f - age).coerceIn(0f, 1f) * 255).toInt()
                    laserGlowPaint.color = Color.argb((alpha * 0.45f).toInt(), 239, 68, 68)
                    laserGlowPaint.strokeWidth = sw * 0.016f
                    canvas.drawLine(p0.x * sw, p0.y * sh, p1.x * sw, p1.y * sh, laserGlowPaint)

                    laserGlowPaint.color = Color.argb(alpha, 255, 255, 255)
                    laserGlowPaint.strokeWidth = sw * 0.0055f
                    canvas.drawLine(p0.x * sw, p0.y * sh, p1.x * sw, p1.y * sh, laserGlowPaint)
                }
                postInvalidateOnAnimation()
            } else if (laserTrail.size == 1) {
                val p = laserTrail.first()
                laserGlowPaint.color = Color.RED
                laserGlowPaint.strokeWidth = sw * 0.014f
                canvas.drawPoint(p.x * sw, p.y * sh, laserGlowPaint)
                postInvalidateOnAnimation()
            }
        }

        canvas.restore()
        canvas.restore()
    }

    private fun drawInkStroke(canvas: Canvas, stroke: InkStroke, sw: Float, sh: Float) {
        val pts = stroke.points
        if (pts.isEmpty()) return
        val baseWidthPx = (stroke.widthRatio * sw).coerceAtLeast(1.5f)

        if (stroke.tool == DrawingTool.HIGHLIGHTER) {
            // Use saveLayer + MULTIPLY so highlighter tints without obscuring dark slide text!
            val save = canvas.saveLayer(0f, 0f, sw, sh, null)
            val path = buildSmoothPath(pts, sw, sh)
            highlighterPaint.color = ColorUtil.withAlpha(stroke.colorArgb, (stroke.alpha * 255).toInt())
            highlighterPaint.strokeWidth = baseWidthPx
            if (pts.size == 1) {
                canvas.drawPoint(pts[0].x * sw, pts[0].y * sh, highlighterPaint)
            } else {
                canvas.drawPath(path, highlighterPaint)
            }
            canvas.restoreToCount(save)
            return
        }

        strokePaint.color = stroke.colorArgb
        if (pts.size == 1) {
            strokePaint.strokeWidth = baseWidthPx * (0.6f + 0.8f * pts[0].pressure)
            canvas.drawPoint(pts[0].x * sw, pts[0].y * sh, strokePaint)
            return
        }

        // Variable-pressure smooth segments for Pen & Fountain Pen
        val pressureGain = if (stroke.tool == DrawingTool.FOUNTAIN_PEN) 1.35f else 0.85f
        val minFactor = if (stroke.tool == DrawingTool.FOUNTAIN_PEN) 0.35f else 0.55f

        for (i in 1 until pts.size) {
            val p0 = pts[i - 1]
            val p1 = pts[i]
            val avgPressure = (p0.pressure + p1.pressure) * 0.5f
            strokePaint.strokeWidth = baseWidthPx * (minFactor + pressureGain * avgPressure)
            canvas.drawLine(p0.x * sw, p0.y * sh, p1.x * sw, p1.y * sh, strokePaint)
        }
    }

    private fun buildSmoothPath(pts: List<InkPoint>, sw: Float, sh: Float): Path {
        val path = Path()
        path.moveTo(pts[0].x * sw, pts[0].y * sh)
        for (i in 1 until pts.size) {
            val prev = pts[i - 1]
            val cur = pts[i]
            val midX = ((prev.x + cur.x) * 0.5f) * sw
            val midY = ((prev.y + cur.y) * 0.5f) * sh
            path.quadTo(prev.x * sw, prev.y * sh, midX, midY)
        }
        val last = pts.last()
        path.lineTo(last.x * sw, last.y * sh)
        return path
    }
}
