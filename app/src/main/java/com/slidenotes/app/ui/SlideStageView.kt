package com.slidenotes.app.ui

import android.content.Context
import android.graphics.*
import android.os.Build
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import com.slidenotes.app.model.*
import com.slidenotes.app.renderer.SlideBitmapCache
import com.slidenotes.app.renderer.SlideCanvasRenderer
import java.util.UUID
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

/**
 * Unified hardware-accelerated View that renders ALL slides, text, and ink strokes at
 * true 1:1 native physical screen pixel resolution (even at 500% zoom — zero upscaling pixelation!):
 * 1. PowerPoint slide / PDF page strictly clipped to view bounds
 * 2. Smooth vector Highlighter strokes with configurable opacity (MULTIPLY under dark text!)
 * 3. Smooth Bezier Pen & continuous-outline Calligraphic Fountain Pen strokes (on top of highlighter)
 * 4. Object (stroke) eraser AND Pixel (area-splitting) eraser with live circular cursor
 * 5. Smooth tapering glowing laser pointer with radiant dot tip
 */
class SlideStageView(context: Context) : View(context) {

    // Hardware-accelerated GPU RenderNode display list cache for the vector slide (API 29+)
    // Re-recorded ONLY when slide or animation state changes -> <0.2ms GPU replay during zoom/pan/drawing!
    private var slideRenderNode: RenderNode? = null
    private var slideNodeDirty: Boolean = true

    // Slide & animation state
    var slide: Slide? = null
        set(value) {
            if (field !== value && field != value) {
                field = value
                slideNodeDirty = true
                invalidate()
            }
        }
    var slideAspectRatio: Float = 16f / 9f
        set(value) {
            if (field != value) {
                field = value
                slideNodeDirty = true
                computeBaseSlideRect()
                invalidate()
            }
        }
    var slideWidthPt: Float = 960f
        set(value) {
            if (field != value) {
                field = value
                slideNodeDirty = true
                invalidate()
            }
        }
    var bitmapCache: SlideBitmapCache? = null
        set(value) {
            if (field !== value) {
                field = value
                slideNodeDirty = true
                invalidate()
            }
        }
    var animationModeEnabled: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                slideNodeDirty = true
                invalidate()
            }
        }
    var completedStepCount: Int = 0
        set(value) {
            if (field != value) {
                field = value
                slideNodeDirty = true
                invalidate()
            }
        }
    var activeStepIndex: Int = -1
        set(value) {
            if (field != value) {
                field = value
                slideNodeDirty = true
                invalidate()
            }
        }
    var activeStepProgress: Float = 1f
        set(value) {
            if (field != value) {
                field = value
                slideNodeDirty = true
                invalidate()
            }
        }

    // Ink & tool state
    var strokes: List<InkStroke> = emptyList()
        set(value) {
            if (field !== value) {
                field = value
                invalidate()
            }
        }
    var userImages: List<UserImageOverlay> = emptyList()
        set(value) {
            if (field !== value) {
                field = value
                invalidate()
            }
        }
    var selectedImageId: String? = null
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    var currentTool: DrawingTool = DrawingTool.PEN
        set(value) {
            if (field != value) {
                field = value
                if (value != DrawingTool.SELECT) {
                    clearLassoSelection()
                }
            }
        }
    var eraserMode: EraserMode = EraserMode.OBJECT
    var pixelEraserRadiusRatio: Float = 0.025f
    var currentColorArgb: Int = 0xFF2563EB.toInt()
    var penWidthRatio: Float = 0.0040f
    var highlighterWidthRatio: Float = 0.026f
    var tapeWidthRatio: Float = 0.032f
    var highlighterAlpha: Float = 0.45f
    var highlighterAutoTextSize: Boolean = false
    var tapeAutoTextSize: Boolean = false
    var stylusOnlyMode: Boolean = true
    var drawingEnabled: Boolean = true
    /** When true (Vertical Scroll mode), non-drawing finger drags pass through to parent LazyColumn */
    var allowParentScrollOnFinger: Boolean = false
    /** When true (Vertical Scroll mode), 2-finger pinch & horizontal pan drive shared document zoom! */
    var useExternalZoom: Boolean = false

    // Callbacks
    var onStrokeCommitted: ((InkStroke) -> Unit)? = null
    var onStrokesReplaced: ((List<InkStroke>) -> Unit)? = null
    var onTapeToggled: ((String) -> Unit)? = null
    var onImagesChanged: ((List<UserImageOverlay>) -> Unit)? = null
    var onSelectedImageChanged: ((String?) -> Unit)? = null
    var onRequestLassoRecolor: ((selectedStrokeIds: Set<String>) -> Unit)? = null
    var onZoomChanged: ((Float) -> Unit)? = null
    var onExternalZoomPan: ((scaleFactor: Float, panDxPx: Float, panDyPx: Float, focusWinX: Float, focusWinY: Float) -> Unit)? = null
    var onExternalScrollDelta: ((dxPx: Float, dyPx: Float) -> Unit)? = null
    var onExternalFling: ((velocityYPxPerSec: Float) -> Unit)? = null
    var onStylusHoverActiveChanged: ((Boolean) -> Unit)? = null
    var onTextLongPressed: ((hitText: String, allSlideText: String) -> Unit)? = null

    // Long-press text selection state
    private var longPressPending = false
    private var longPressTriggered = false
    private var longPressHitText: String? = null
    private var longPressAllText: String? = null
    private val longPressRunnable = Runnable {
        if (longPressPending) {
            longPressPending = false
            val hit = longPressHitText
            val all = longPressAllText
            if (!hit.isNullOrBlank()) {
                longPressTriggered = true
                cancelActiveDrawing()
                isExternalScrollPending = false
                isExternalScrolling = false
                isPanningGesture = false
                performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                onTextLongPressed?.invoke(hit, all ?: hit)
            }
        }
    }

    private fun cancelTextLongPress() {
        if (longPressPending) {
            longPressPending = false
            removeCallbacks(longPressRunnable)
        }
    }

    private fun scheduleLongPressIfTextAt(nx: Float, ny: Float) {
        cancelTextLongPress()
        longPressTriggered = false
        val found = findTextAt(nx, ny) ?: return
        longPressHitText = found.first
        longPressAllText = found.second
        longPressPending = true
        postDelayed(longPressRunnable, 480L)
    }

    private fun extractElementText(el: SlideElement): String = when (el) {
        is SlideElement.Shape -> el.text?.paragraphs
            ?.map { p -> p.runs.joinToString("") { it.text }.trim() }
            ?.filter { it.isNotEmpty() }
            ?.joinToString("\n")
            .orEmpty()
        is SlideElement.Table -> el.rows
            .map { row ->
                row.cells.map { cell ->
                    cell.text.paragraphs
                        .map { p -> p.runs.joinToString("") { it.text }.trim() }
                        .filter { it.isNotEmpty() }
                        .joinToString(" ")
                }.filter { it.isNotEmpty() }.joinToString(" | ")
            }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
        else -> ""
    }

    private fun findTextAt(nx: Float, ny: Float): Pair<String, String>? {
        val s = slide ?: return null
        val textElements = s.elements.mapNotNull { el ->
            val txt = extractElementText(el)
            if (txt.isNotBlank()) el to txt else null
        }
        if (textElements.isEmpty()) return null
        val allText = textElements.joinToString("\n\n") { it.second }
        val pad = 0.015f
        // First try exact bounding box (reverse z-order = topmost first)
        val exact = textElements.lastOrNull { (el, _) ->
            nx in (el.left - pad)..(el.left + el.width + pad) &&
                ny in (el.top - pad)..(el.top + el.height + pad)
        }
        if (exact != null) return exact.second to allText
        // Second try expanded downward box for spAutoFit / noAutofit textboxes that expand below XML height
        val expanded = textElements.lastOrNull { (el, _) ->
            val expH = maxOf(el.height, 0.35f)
            nx in (el.left - pad)..(el.left + el.width + pad) &&
                ny in (el.top - pad)..(el.top + expH + pad)
        }
        return expanded?.let { it.second to allText }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        cancelTextLongPress()
    }

    // Hardware S Pen hover / proximity palm rejection state
    var externalStylusHovering: Boolean = false
    private var isStylusHovering = false
    private var lastStylusActivityMs = 0L
    private val palmGraceWindowMs = 450L

    // Zoom & pan transform
    private var zoomScale = 1f
    private var panX = 0f
    private var panY = 0f
    private val baseSlideRect = RectF()
    private val zoomedSlideRect = RectF()

    // Two-finger pan tracking & external Vertical Scroll tracking
    private var isTwoFingerPanning = false
    private var lastTwoFingerX = 0f
    private var lastTwoFingerY = 0f
    private var lastTwoFingerSpan = 0f
    private var lastTwoFingerWinX = 0f
    private var lastTwoFingerWinY = 0f
    private val windowLocBuf = IntArray(2)
    private var isExternalScrollPending = false
    private var isExternalScrolling = false
    private var downRawX = 0f
    private var downRawY = 0f
    private var lastExternalRawX = 0f
    private var lastExternalRawY = 0f
    private var lastExternalMoveTimeMs = 0L
    private var externalVelocityY = 0f

    // Interactive user image drag / resize state
    private enum class ImageDragMode { NONE, MOVE, RESIZE_PROPORTIONAL, RESIZE_FREE_X, RESIZE_FREE_Y, RESIZE_FREE_XY }
    private var imageDragMode = ImageDragMode.NONE
    private var draggingImageId: String? = null
    private var dragStartNormX = 0f
    private var dragStartNormY = 0f
    private var dragOrigImage: UserImageOverlay? = null
    private var downScreenX = 0f
    private var downScreenY = 0f
    private var downTimeMs = 0L
    private val userImageBitmapCache = HashMap<String, Bitmap?>()
    private val userImagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val selFramePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xFF2563EB.toInt()
        strokeWidth = 3f
    }
    private val lockedFramePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xFFD97706.toInt()
        strokeWidth = 3f
        pathEffect = DashPathEffect(floatArrayOf(12f, 8f), 0f)
    }
    private val selHandleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFF2563EB.toInt()
    }
    private val freeHandleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFF0D9488.toInt()
    }
    private val lockHandleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFFD97706.toInt()
    }
    private val unlockHandleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFF475569.toInt()
    }
    private val delHandleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFFDC2626.toInt()
    }
    private val handleIconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.WHITE
        strokeWidth = 3f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    // Active gesture state
    private val activePoints = mutableListOf<InkPoint>()
    private var activeToolForGesture: DrawingTool? = null
    private var activeAutoWidthRatio: Float? = null
    private var isDrawingGesture = false
    private var isPanningGesture = false
    private var lastPanX = 0f
    private var lastPanY = 0f

    // Pixel eraser live state (batched into 1 undo step on ACTION_UP)
    private var pixelEraseWorkingStrokes: List<InkStroke>? = null
    private var pixelEraseModified = false
    private var eraserCursorNorm: Pair<Float, Float>? = null

    // Interactive Lasso Selection state (select strokes & images by drawing a loop!)
    private enum class LassoMode { NONE, DRAWING_LOOP, MOVING_SELECTION, SCALING_SELECTION }
    private var lassoMode = LassoMode.NONE
    private val lassoLoopPoints = mutableListOf<Pair<Float, Float>>()
    private var selectedStrokeIds = mutableSetOf<String>()
    private var lassoSelectedImageIds = mutableSetOf<String>()
    private var lassoBoundsNorm: RectF? = null
    private var lassoDragStartX = 0f
    private var lassoDragStartY = 0f
    private var lassoOrigStrokes: List<InkStroke>? = null
    private var lassoOrigImages: List<UserImageOverlay>? = null
    private var lassoOrigBounds: RectF? = null

    private val lassoPathPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xFF2563EB.toInt()
        strokeWidth = 3f
        pathEffect = DashPathEffect(floatArrayOf(12f, 8f), 0f)
    }
    private val lassoFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x1A2563EB
    }
    private val recolorHandleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFF7C3AED.toInt()
    }

    // Laser pointer state
    private data class LaserSample(val x: Float, val y: Float, val timeMs: Long)
    private val laserTrail = mutableListOf<LaserSample>()
    private val laserFadeDurationMs = 650L
    private var laserActiveTip: Pair<Float, Float>? = null

    // Hardware-accelerated crisp vector Paints (no software setShadowLayer!)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fountainFillPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val highlighterPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val tapePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.SQUARE
        strokeJoin = Paint.Join.ROUND
    }
    private val tapeAccentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.BUTT
        strokeJoin = Paint.Join.ROUND
        pathEffect = DashPathEffect(floatArrayOf(14f, 10f), 0f)
    }
    private val highlighterLayerPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cardBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0x24000000
        strokeWidth = 2f
    }
    private val cardShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x14000000
    }
    private val laserGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val laserDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val eraserCursorFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x22EF4444
    }
    private val eraserCursorStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xCCDC2626.toInt()
        strokeWidth = 2.5f
    }

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                if (useExternalZoom) return true
                val prev = zoomScale
                zoomScale = (zoomScale * detector.scaleFactor).coerceIn(1f, 5f)
                val factor = zoomScale / prev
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
        val margin = 14f * resources.displayMetrics.density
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

    private fun computeZoomedSlideRect() {
        val cx = width / 2f
        val cy = height / 2f
        val left = (baseSlideRect.left - cx) * zoomScale + cx + panX
        val top = (baseSlideRect.top - cy) * zoomScale + cy + panY
        val w = baseSlideRect.width() * zoomScale
        val h = baseSlideRect.height() * zoomScale
        zoomedSlideRect.set(left, top, left + w, top + h)
    }

    private fun clampPan() {
        if (zoomScale <= 1.01f) {
            panX = 0f
            panY = 0f
            return
        }
        val maxPanX = (baseSlideRect.width() * zoomScale - width * 0.20f).coerceAtLeast(0f) / 2f
        val maxPanY = (baseSlideRect.height() * zoomScale - height * 0.20f).coerceAtLeast(0f) / 2f
        panX = panX.coerceIn(-maxPanX, maxPanX)
        panY = panY.coerceIn(-maxPanY, maxPanY)
    }

    private fun screenToNormalized(sx: Float, sy: Float): Pair<Float, Float> {
        computeZoomedSlideRect()
        val nx = (sx - zoomedSlideRect.left) / zoomedSlideRect.width().coerceAtLeast(1f)
        val ny = (sy - zoomedSlideRect.top) / zoomedSlideRect.height().coerceAtLeast(1f)
        return nx to ny
    }

    private fun isPalmShieldActive(): Boolean {
        return externalStylusHovering || isStylusHovering || (System.currentTimeMillis() - lastStylusActivityMs) < palmGraceWindowMs
    }

    /**
     * Detects Samsung S Pen Air View hover dot (ACTION_HOVER_ENTER / MOVE / EXIT).
     * The instant the S Pen hover dot appears, ALL finger/palm touches on the page are disabled!
     */
    override fun onHoverEvent(event: MotionEvent): Boolean {
        val toolType = event.getToolType(0)
        val isStylus = toolType == MotionEvent.TOOL_TYPE_STYLUS || toolType == MotionEvent.TOOL_TYPE_ERASER
        if (isStylus) {
            when (event.actionMasked) {
                MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> {
                    isStylusHovering = true
                    lastStylusActivityMs = System.currentTimeMillis()
                    parent?.requestDisallowInterceptTouchEvent(true)
                    onStylusHoverActiveChanged?.invoke(true)
                }
                MotionEvent.ACTION_HOVER_EXIT -> {
                    isStylusHovering = false
                    lastStylusActivityMs = System.currentTimeMillis()
                    onStylusHoverActiveChanged?.invoke(false)
                }
            }
            return true
        }
        return super.onHoverEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        // Scan ALL active pointers so even if palm is pointer 0 and S Pen is pointer 1, S Pen wins!
        var stylusIdx = -1
        for (i in 0 until event.pointerCount) {
            val tt = event.getToolType(i)
            if (tt == MotionEvent.TOOL_TYPE_STYLUS || tt == MotionEvent.TOOL_TYPE_ERASER) {
                stylusIdx = i
                break
            }
        }
        val isStylus = stylusIdx >= 0
        val ptrIdx = if (isStylus) stylusIdx else 0
        val toolType = event.getToolType(ptrIdx)
        val isStylusEraser = toolType == MotionEvent.TOOL_TYPE_ERASER ||
            (isStylus && (event.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0)

        if (isStylus) {
            lastStylusActivityMs = System.currentTimeMillis()
            parent?.requestDisallowInterceptTouchEvent(true)
            onStylusHoverActiveChanged?.invoke(true)
            isExternalScrollPending = false
            isExternalScrolling = false
            isTwoFingerPanning = false
        } else {
            // ALWAYS keep parent LazyColumn from stealing/cancelling this touch stream!
            // If Compose's PointerInteropFilter sees ACTION_CANCEL or return false on ACTION_DOWN,
            // it enters NotDispatching and drops the incoming 1st S Pen stroke while palm is down!
            if (allowParentScrollOnFinger || useExternalZoom) {
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            val touchMajor = event.getTouchMajor(ptrIdx)
            val isLargePalm = stylusOnlyMode && touchMajor > 42f * resources.displayMetrics.density
            if (isPalmShieldActive() || isLargePalm) {
                // S Pen hover dot is visible or a broad palm is resting -> silently absorb palm
                // and keep this touch stream alive so an incoming S Pen pointer draws on stroke 1!
                parent?.requestDisallowInterceptTouchEvent(true)
                isExternalScrollPending = false
                isExternalScrolling = false
                isTwoFingerPanning = false
                return true
            }
        }

        val eventX = event.getX(ptrIdx)
        val eventY = event.getY(ptrIdx)
        val eventPressure = event.getPressure(ptrIdx)

        // Multi-touch: Simultaneous 2-finger pinch-zoom AND 2-finger pan! (Only when NO S Pen is hovering/touching!)
        if (!isStylus) {
            if (useExternalZoom) {
                // In Vertical Scroll mode, handle 2-finger focal-point zoom & pan right here (NEVER return false!)
                if (event.pointerCount >= 2) {
                    cancelTextLongPress()
                    cancelActiveDrawing()
                    imageDragMode = ImageDragMode.NONE
                    isPanningGesture = false
                    isExternalScrollPending = false
                    isExternalScrolling = false

                    getLocationInWindow(windowLocBuf)
                    val x0 = event.getX(0) + windowLocBuf[0]
                    val y0 = event.getY(0) + windowLocBuf[1]
                    val x1 = event.getX(1) + windowLocBuf[0]
                    val y1 = event.getY(1) + windowLocBuf[1]
                    val midX = (x0 + x1) * 0.5f
                    val midY = (y0 + y1) * 0.5f
                    val span = hypot(x1 - x0, y1 - y0)

                    when (event.actionMasked) {
                        MotionEvent.ACTION_POINTER_DOWN -> {
                            isTwoFingerPanning = true
                            lastTwoFingerSpan = span
                            lastTwoFingerWinX = midX
                            lastTwoFingerWinY = midY
                        }
                        MotionEvent.ACTION_MOVE -> {
                            if (isTwoFingerPanning) {
                                val sf = if (lastTwoFingerSpan > 16f && span > 16f) {
                                    (span / lastTwoFingerSpan).coerceIn(0.8f, 1.25f)
                                } else 1f
                                val dx = midX - lastTwoFingerWinX
                                val dy = midY - lastTwoFingerWinY
                                if (abs(sf - 1f) > 0.002f || abs(dx) > 0.5f || abs(dy) > 0.5f) {
                                    onExternalZoomPan?.invoke(sf, dx, dy, midX, midY)
                                }
                            }
                            lastTwoFingerSpan = span
                            lastTwoFingerWinX = midX
                            lastTwoFingerWinY = midY
                            isTwoFingerPanning = true
                        }
                        MotionEvent.ACTION_POINTER_UP -> {
                            isTwoFingerPanning = false
                            lastTwoFingerSpan = 0f
                        }
                    }
                    return true
                } else if (isTwoFingerPanning) {
                    if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                        isTwoFingerPanning = false
                        lastTwoFingerSpan = 0f
                    }
                    return true
                }
            } else {
                if (event.pointerCount >= 2) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                scaleDetector.onTouchEvent(event)
                if (event.pointerCount >= 2) {
                    cancelTextLongPress()
                    cancelActiveDrawing()
                    imageDragMode = ImageDragMode.NONE
                    isPanningGesture = false

                    val midX = (event.getX(0) + event.getX(1)) * 0.5f
                    val midY = (event.getY(0) + event.getY(1)) * 0.5f
                    when (event.actionMasked) {
                        MotionEvent.ACTION_POINTER_DOWN -> {
                            isTwoFingerPanning = true
                            lastTwoFingerX = midX
                            lastTwoFingerY = midY
                        }
                        MotionEvent.ACTION_MOVE -> {
                            if (isTwoFingerPanning) {
                                panX += midX - lastTwoFingerX
                                panY += midY - lastTwoFingerY
                                clampPan()
                                invalidate()
                            }
                            lastTwoFingerX = midX
                            lastTwoFingerY = midY
                            isTwoFingerPanning = true
                        }
                        MotionEvent.ACTION_POINTER_UP -> {
                            isTwoFingerPanning = false
                        }
                    }
                    return true
                } else if (isTwoFingerPanning || scaleDetector.isInProgress) {
                    if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                        isTwoFingerPanning = false
                        parent?.requestDisallowInterceptTouchEvent(false)
                    }
                    return true
                }
            }
        }

        val shouldDraw = drawingEnabled && (isStylus || !stylusOnlyMode)

        // Map ACTION_POINTER_DOWN/UP when stylus is secondary pointer (e.g., palm is pointer 0!)
        // AND if stylus arrives mid-stream on ACTION_MOVE before drawing started, immediately start on frame 1!
        val rawEffectiveAction = when {
            isStylus && event.actionMasked == MotionEvent.ACTION_POINTER_DOWN && event.actionIndex == ptrIdx ->
                MotionEvent.ACTION_DOWN
            isStylus && event.actionMasked == MotionEvent.ACTION_POINTER_UP && event.actionIndex == ptrIdx ->
                MotionEvent.ACTION_UP
            isStylus && (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN || event.actionMasked == MotionEvent.ACTION_POINTER_UP) ->
                MotionEvent.ACTION_MOVE
            else -> event.actionMasked
        }
        val effectiveAction = if (
            isStylus &&
            rawEffectiveAction == MotionEvent.ACTION_MOVE &&
            !isDrawingGesture &&
            lassoMode == LassoMode.NONE &&
            imageDragMode == ImageDragMode.NONE
        ) {
            isPanningGesture = false
            MotionEvent.ACTION_DOWN
        } else {
            rawEffectiveAction
        }

        when (effectiveAction) {
            MotionEvent.ACTION_DOWN -> {
                downScreenX = eventX
                downScreenY = eventY
                downTimeMs = System.currentTimeMillis()
                val (nx, ny) = screenToNormalized(eventX, eventY)
                if (selectedImageId == null && lassoBoundsNorm == null) {
                    scheduleLongPressIfTextAt(nx, ny)
                }

                // 1. Check if interacting with a currently selected UserImageOverlay (delete / lock / resize / move)
                val selId = selectedImageId
                if (selId != null) {
                    val selImg = userImages.firstOrNull { it.id == selId }
                    if (selImg != null) {
                        val handleTolX = 24f * resources.displayMetrics.density / zoomedSlideRect.width().coerceAtLeast(1f)
                        val handleTolY = 24f * resources.displayMetrics.density / zoomedSlideRect.height().coerceAtLeast(1f)
                        val right = selImg.left + selImg.width
                        val bottom = selImg.top + selImg.height
                        val midX = selImg.left + selImg.width * 0.5f
                        val midY = selImg.top + selImg.height * 0.5f

                        // Top-right red DELETE handle (works even when locked!)
                        if (abs(nx - right) <= handleTolX && abs(ny - selImg.top) <= handleTolY) {
                            val updated = userImages.filterNot { it.id == selId }
                            onSelectedImageChanged?.invoke(null)
                            onImagesChanged?.invoke(updated)
                            return true
                        }
                        // Top-left LOCK / UNLOCK handle
                        if (abs(nx - selImg.left) <= handleTolX && abs(ny - selImg.top) <= handleTolY) {
                            val toggled = userImages.map {
                                if (it.id == selId) it.copy(locked = !it.locked) else it
                            }
                            userImages = toggled
                            onImagesChanged?.invoke(toggled)
                            invalidate()
                            return true
                        }
                        if (!selImg.locked) {
                            // Bottom-right blue circle -> PROPORTIONAL resize (aspect ratio locked)
                            if (abs(nx - right) <= handleTolX && abs(ny - bottom) <= handleTolY) {
                                imageDragMode = ImageDragMode.RESIZE_PROPORTIONAL
                                draggingImageId = selId
                                dragStartNormX = nx
                                dragStartNormY = ny
                                dragOrigImage = selImg
                                return true
                            }
                            // Bottom-left teal circle -> FREE 2D resize (width & height independent!)
                            if (abs(nx - selImg.left) <= handleTolX && abs(ny - bottom) <= handleTolY) {
                                imageDragMode = ImageDragMode.RESIZE_FREE_XY
                                draggingImageId = selId
                                dragStartNormX = nx
                                dragStartNormY = ny
                                dragOrigImage = selImg
                                return true
                            }
                            // Right-edge middle pill -> FREE horizontal resize (width only)
                            if (abs(nx - right) <= handleTolX && abs(ny - midY) <= handleTolY) {
                                imageDragMode = ImageDragMode.RESIZE_FREE_X
                                draggingImageId = selId
                                dragStartNormX = nx
                                dragStartNormY = ny
                                dragOrigImage = selImg
                                return true
                            }
                            // Bottom-edge middle pill -> FREE vertical resize (height only)
                            if (abs(nx - midX) <= handleTolX && abs(ny - bottom) <= handleTolY) {
                                imageDragMode = ImageDragMode.RESIZE_FREE_Y
                                draggingImageId = selId
                                dragStartNormX = nx
                                dragStartNormY = ny
                                dragOrigImage = selImg
                                return true
                            }
                            // Inside selected unlocked image -> MOVE
                            if (nx in selImg.left..right && ny in selImg.top..bottom) {
                                imageDragMode = ImageDragMode.MOVE
                                draggingImageId = selId
                                dragStartNormX = nx
                                dragStartNormY = ny
                                dragOrigImage = selImg
                                return true
                            }
                        } else if (nx in selImg.left..right && ny in selImg.top..bottom) {
                            // Locked image tapped inside -> keep selected (don't move!)
                            return true
                        }
                        // Tapped outside -> deselect image
                        onSelectedImageChanged?.invoke(null)
                    }
                }

                // 2. If SELECT tool is active:
                //    a) Interact with active Lasso selection box (delete / recolor / scale / move)
                //    b) Tap Tape to toggle, tap Image to select, OR drag anywhere to draw a Lasso loop!
                if (currentTool == DrawingTool.SELECT) {
                    val lBounds = lassoBoundsNorm
                    if (lBounds != null && (selectedStrokeIds.isNotEmpty() || lassoSelectedImageIds.isNotEmpty())) {
                        val handleTolX = 24f * resources.displayMetrics.density / zoomedSlideRect.width().coerceAtLeast(1f)
                        val handleTolY = 24f * resources.displayMetrics.density / zoomedSlideRect.height().coerceAtLeast(1f)

                        // Top-right red DELETE handle -> delete all selected strokes & images
                        if (abs(nx - lBounds.right) <= handleTolX && abs(ny - lBounds.top) <= handleTolY) {
                            if (selectedStrokeIds.isNotEmpty()) {
                                val remaining = strokes.filterNot { it.id in selectedStrokeIds }
                                onStrokesReplaced?.invoke(remaining)
                            }
                            if (lassoSelectedImageIds.isNotEmpty()) {
                                val remainingImgs = userImages.filterNot { it.id in lassoSelectedImageIds }
                                onImagesChanged?.invoke(remainingImgs)
                            }
                            clearLassoSelection()
                            return true
                        }
                        // Top-left purple RECOLOR handle -> recolor all selected strokes!
                        if (selectedStrokeIds.isNotEmpty() && abs(nx - lBounds.left) <= handleTolX && abs(ny - lBounds.top) <= handleTolY) {
                            onRequestLassoRecolor?.invoke(selectedStrokeIds.toSet())
                            return true
                        }
                        // Bottom-right blue SCALE handle -> proportionally scale all selected strokes & images!
                        if (abs(nx - lBounds.right) <= handleTolX && abs(ny - lBounds.bottom) <= handleTolY) {
                            parent?.requestDisallowInterceptTouchEvent(true)
                            lassoMode = LassoMode.SCALING_SELECTION
                            lassoDragStartX = nx
                            lassoDragStartY = ny
                            lassoOrigStrokes = strokes
                            lassoOrigImages = userImages
                            lassoOrigBounds = RectF(lBounds)
                            return true
                        }
                        // Inside lasso bounding box -> MOVE all selected strokes & images together!
                        if (nx in lBounds.left..lBounds.right && ny in lBounds.top..lBounds.bottom) {
                            parent?.requestDisallowInterceptTouchEvent(true)
                            lassoMode = LassoMode.MOVING_SELECTION
                            lassoDragStartX = nx
                            lassoDragStartY = ny
                            lassoOrigStrokes = strokes
                            lassoOrigImages = userImages
                            lassoOrigBounds = RectF(lBounds)
                            return true
                        }
                        // Tapped outside lasso box -> clear selection
                        clearLassoSelection()
                    }

                    // If stylusOnlyMode is ON and a finger touches in SELECT mode on vertical scroll, drive smooth external scroll!
                    if (!isStylus && stylusOnlyMode && allowParentScrollOnFinger && zoomScale <= 1.02f) {
                        parent?.requestDisallowInterceptTouchEvent(true)
                        isExternalScrollPending = true
                        isExternalScrolling = false
                        downRawX = event.rawX
                        downRawY = event.rawY
                        lastExternalRawX = event.rawX
                        lastExternalRawY = event.rawY
                        lastExternalMoveTimeMs = System.currentTimeMillis()
                        externalVelocityY = 0f
                        return true
                    }

                    // Start drawing a Lasso loop (if user just taps without dragging, ACTION_UP handles Tape/Image tap!)
                    if (nx in -0.02f..1.02f && ny in -0.02f..1.02f) {
                        parent?.requestDisallowInterceptTouchEvent(true)
                        lassoMode = LassoMode.DRAWING_LOOP
                        lassoLoopPoints.clear()
                        lassoLoopPoints.add(nx.coerceIn(0f, 1f) to ny.coerceIn(0f, 1f))
                        invalidate()
                        return true
                    }
                    isPanningGesture = true
                    lastPanX = event.x
                    lastPanY = event.y
                    return true
                }

                if (shouldDraw) {
                    val effectiveTool = if (isStylusEraser) DrawingTool.ERASER else currentTool
                    if (nx in -0.02f..1.02f && ny in -0.02f..1.02f) {
                        parent?.requestDisallowInterceptTouchEvent(true)
                        isDrawingGesture = true
                        activeToolForGesture = effectiveTool
                        activePoints.clear()
                        activeAutoWidthRatio = when {
                            effectiveTool == DrawingTool.HIGHLIGHTER && highlighterAutoTextSize ->
                                detectUnderlyingTextWidthRatio(nx.coerceIn(0f, 1f), ny.coerceIn(0f, 1f))
                            effectiveTool == DrawingTool.TAPE && tapeAutoTextSize ->
                                detectUnderlyingTextWidthRatio(nx.coerceIn(0f, 1f), ny.coerceIn(0f, 1f))
                            else -> null
                        }
                        if (effectiveTool == DrawingTool.ERASER) {
                            pixelEraseWorkingStrokes = strokes
                            pixelEraseModified = false
                        }
                        val pressure = if (isStylus) eventPressure.coerceIn(0.15f, 1f) else 0.5f
                        handleDrawPoint(effectiveTool, nx, ny, pressure)
                        invalidate()
                        return true
                    }
                }
                if (allowParentScrollOnFinger && zoomScale <= 1.02f) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    isExternalScrollPending = true
                    isExternalScrolling = false
                    downRawX = event.rawX
                    downRawY = event.rawY
                    lastExternalRawX = event.rawX
                    lastExternalRawY = event.rawY
                    lastExternalMoveTimeMs = System.currentTimeMillis()
                    externalVelocityY = 0f
                    return true
                }
                isPanningGesture = true
                lastPanX = eventX
                lastPanY = eventY
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (longPressTriggered) return true
                if (longPressPending && hypot(eventX - downScreenX, eventY - downScreenY) > 12f * resources.displayMetrics.density) {
                    cancelTextLongPress()
                }
                if (lassoMode != LassoMode.NONE) {
                    val (nx, ny) = screenToNormalized(eventX, eventY)
                    val cx = nx.coerceIn(0f, 1f)
                    val cy = ny.coerceIn(0f, 1f)
                    when (lassoMode) {
                        LassoMode.DRAWING_LOOP -> {
                            val last = lassoLoopPoints.lastOrNull()
                            if (last == null || hypot(cx - last.first, cy - last.second) > 0.004f) {
                                lassoLoopPoints.add(cx to cy)
                                invalidate()
                            }
                        }
                        LassoMode.MOVING_SELECTION -> {
                            val dx = cx - lassoDragStartX
                            val dy = cy - lassoDragStartY
                            val origSt = lassoOrigStrokes
                            val origIm = lassoOrigImages
                            val origB = lassoOrigBounds
                            if (origSt != null && selectedStrokeIds.isNotEmpty()) {
                                strokes = origSt.map { st ->
                                    if (st.id in selectedStrokeIds) {
                                        st.copy(points = st.points.map { pt ->
                                            pt.copy(x = (pt.x + dx).coerceIn(0f, 1f), y = (pt.y + dy).coerceIn(0f, 1f))
                                        })
                                    } else st
                                }
                            }
                            if (origIm != null && lassoSelectedImageIds.isNotEmpty()) {
                                userImages = origIm.map { im ->
                                    if (im.id in lassoSelectedImageIds) {
                                        im.copy(
                                            left = (im.left + dx).coerceIn(0f, (1f - im.width).coerceAtLeast(0f)),
                                            top = (im.top + dy).coerceIn(0f, (1f - im.height).coerceAtLeast(0f))
                                        )
                                    } else im
                                }
                            }
                            if (origB != null) {
                                lassoBoundsNorm = RectF(
                                    origB.left + dx, origB.top + dy,
                                    origB.right + dx, origB.bottom + dy
                                )
                            }
                            invalidate()
                        }
                        LassoMode.SCALING_SELECTION -> {
                            val origB = lassoOrigBounds
                            val origSt = lassoOrigStrokes
                            val origIm = lassoOrigImages
                            if (origB != null) {
                                val origW = origB.width().coerceAtLeast(0.02f)
                                val newW = (cx - origB.left).coerceAtLeast(0.02f)
                                val scale = (newW / origW).coerceIn(0.3f, 3.5f)
                                val anchorX = origB.left
                                val anchorY = origB.top
                                if (origSt != null && selectedStrokeIds.isNotEmpty()) {
                                    strokes = origSt.map { st ->
                                        if (st.id in selectedStrokeIds) {
                                            st.copy(
                                                widthRatio = (st.widthRatio * scale).coerceIn(0.001f, 0.08f),
                                                points = st.points.map { pt ->
                                                    pt.copy(
                                                        x = (anchorX + (pt.x - anchorX) * scale).coerceIn(0f, 1f),
                                                        y = (anchorY + (pt.y - anchorY) * scale).coerceIn(0f, 1f)
                                                    )
                                                }
                                            )
                                        } else st
                                    }
                                }
                                if (origIm != null && lassoSelectedImageIds.isNotEmpty()) {
                                    userImages = origIm.map { im ->
                                        if (im.id in lassoSelectedImageIds) {
                                            im.copy(
                                                left = (anchorX + (im.left - anchorX) * scale).coerceIn(0f, 0.95f),
                                                top = (anchorY + (im.top - anchorY) * scale).coerceIn(0f, 0.95f),
                                                width = (im.width * scale).coerceIn(0.06f, 1f),
                                                height = (im.height * scale).coerceIn(0.05f, 1f)
                                            )
                                        } else im
                                    }
                                }
                                lassoBoundsNorm = RectF(
                                    anchorX,
                                    anchorY,
                                    anchorX + origB.width() * scale,
                                    anchorY + origB.height() * scale
                                )
                                invalidate()
                            }
                        }
                        LassoMode.NONE -> {}
                    }
                    return true
                }
                if (imageDragMode != ImageDragMode.NONE) {
                    val orig = dragOrigImage
                    val id = draggingImageId
                    if (orig != null && id != null && !orig.locked) {
                        val (nx, ny) = screenToNormalized(eventX, eventY)
                        val dx = nx - dragStartNormX
                        val dy = ny - dragStartNormY
                        val updatedImg = when (imageDragMode) {
                            ImageDragMode.MOVE -> orig.copy(
                                left = (orig.left + dx).coerceIn(0f, (1f - orig.width).coerceAtLeast(0f)),
                                top = (orig.top + dy).coerceIn(0f, (1f - orig.height).coerceAtLeast(0f))
                            )
                            ImageDragMode.RESIZE_PROPORTIONAL -> {
                                val aspect = (orig.width / orig.height.coerceAtLeast(0.01f))
                                val newW = (orig.width + dx).coerceIn(0.08f, (1f - orig.left).coerceAtLeast(0.08f))
                                val newH = (newW / aspect).coerceIn(0.06f, (1f - orig.top).coerceAtLeast(0.06f))
                                orig.copy(width = newW, height = newH)
                            }
                            ImageDragMode.RESIZE_FREE_X -> {
                                val newW = (orig.width + dx).coerceIn(0.06f, (1f - orig.left).coerceAtLeast(0.06f))
                                orig.copy(width = newW)
                            }
                            ImageDragMode.RESIZE_FREE_Y -> {
                                val newH = (orig.height + dy).coerceIn(0.05f, (1f - orig.top).coerceAtLeast(0.05f))
                                orig.copy(height = newH)
                            }
                            ImageDragMode.RESIZE_FREE_XY -> {
                                val newLeft = (orig.left + dx).coerceIn(0f, (orig.left + orig.width - 0.06f).coerceAtLeast(0f))
                                val newW = (orig.left + orig.width - newLeft).coerceAtLeast(0.06f)
                                val newH = (orig.height + dy).coerceIn(0.05f, (1f - orig.top).coerceAtLeast(0.05f))
                                orig.copy(left = newLeft, width = newW, height = newH)
                            }
                            ImageDragMode.NONE -> orig
                        }
                        userImages = userImages.map { if (it.id == id) updatedImg else it }
                        invalidate()
                    }
                    return true
                }
                if (isDrawingGesture) {
                    val tool = activeToolForGesture ?: currentTool
                    for (h in 0 until event.historySize) {
                        val (hnx, hny) = screenToNormalized(event.getHistoricalX(ptrIdx, h), event.getHistoricalY(ptrIdx, h))
                        val hp = if (isStylus) event.getHistoricalPressure(ptrIdx, h).coerceIn(0.15f, 1f) else 0.5f
                        handleDrawPoint(tool, hnx, hny, hp)
                    }
                    val (nx, ny) = screenToNormalized(eventX, eventY)
                    val p = if (isStylus) eventPressure.coerceIn(0.15f, 1f) else 0.5f
                    handleDrawPoint(tool, nx, ny, p)
                    invalidate()
                    return true
                } else if (isExternalScrollPending || isExternalScrolling) {
                    val rawX = event.rawX
                    val rawY = event.rawY
                    val now = System.currentTimeMillis()
                    if (!isExternalScrolling) {
                        val moved = hypot(rawX - downRawX, rawY - downRawY)
                        if (moved > 8f * resources.displayMetrics.density) {
                            isExternalScrolling = true
                            lastExternalRawX = rawX
                            lastExternalRawY = rawY
                            lastExternalMoveTimeMs = now
                        }
                        return true
                    }
                    val dx = rawX - lastExternalRawX
                    val dy = rawY - lastExternalRawY
                    val dtSec = ((now - lastExternalMoveTimeMs).coerceAtLeast(1L)) / 1000f
                    if (dtSec < 0.15f) {
                        val instVy = dy / dtSec
                        externalVelocityY = externalVelocityY * 0.55f + instVy * 0.45f
                    }
                    lastExternalRawX = rawX
                    lastExternalRawY = rawY
                    lastExternalMoveTimeMs = now
                    onExternalScrollDelta?.invoke(dx, dy)
                    return true
                } else if (isPanningGesture && zoomScale > 1.01f) {
                    panX += eventX - lastPanX
                    panY += eventY - lastPanY
                    lastPanX = eventX
                    lastPanY = eventY
                    clampPan()
                    invalidate()
                    return true
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                cancelTextLongPress()
                if (longPressTriggered) {
                    longPressTriggered = false
                    return true
                }
                if (lassoMode != LassoMode.NONE) {
                    when (lassoMode) {
                        LassoMode.DRAWING_LOOP -> {
                            val movedPx = hypot(eventX - downScreenX, eventY - downScreenY)
                            if (lassoLoopPoints.size < 4 || movedPx < 14f * resources.displayMetrics.density) {
                                // Short tap in SELECT mode -> toggle Tape or select Image!
                                val (nx, ny) = screenToNormalized(eventX, eventY)
                                lassoLoopPoints.clear()
                                val hitTape = findTapeAt(nx, ny)
                                if (hitTape != null) {
                                    onTapeToggled?.invoke(hitTape.id)
                                } else {
                                    val hitImg = userImages.lastOrNull { img ->
                                        nx in img.left..(img.left + img.width) && ny in img.top..(img.top + img.height)
                                    }
                                    onSelectedImageChanged?.invoke(hitImg?.id)
                                }
                            } else {
                                finalizeLassoSelection()
                            }
                        }
                        LassoMode.MOVING_SELECTION, LassoMode.SCALING_SELECTION -> {
                            if (selectedStrokeIds.isNotEmpty()) {
                                onStrokesReplaced?.invoke(strokes)
                            }
                            if (lassoSelectedImageIds.isNotEmpty()) {
                                onImagesChanged?.invoke(userImages)
                            }
                            lassoOrigStrokes = null
                            lassoOrigImages = null
                            lassoOrigBounds = null
                        }
                        LassoMode.NONE -> {}
                    }
                    lassoMode = LassoMode.NONE
                    invalidate()
                    return true
                }
                if (imageDragMode != ImageDragMode.NONE) {
                    imageDragMode = ImageDragMode.NONE
                    draggingImageId = null
                    dragOrigImage = null
                    onImagesChanged?.invoke(userImages)
                    return true
                }
                if (isDrawingGesture) {
                    val tool = activeToolForGesture ?: currentTool
                    val movedPx = hypot(eventX - downScreenX, eventY - downScreenY)
                    val elapsedMs = System.currentTimeMillis() - downTimeMs

                    // Quick tap (no drag): 1) Toggle Study Tape reveal/hide! 2) Re-select unlocked image!
                    if (tool != DrawingTool.ERASER && tool != DrawingTool.LASER && movedPx < 12f * resources.displayMetrics.density && elapsedMs < 280L) {
                        val (nx, ny) = screenToNormalized(eventX, eventY)
                        val tappedTape = findTapeAt(nx, ny)
                        if (tappedTape != null) {
                            activePoints.clear()
                            isDrawingGesture = false
                            activeToolForGesture = null
                            onTapeToggled?.invoke(tappedTape.id)
                            invalidate()
                            return true
                        }
                        val tappedImg = userImages.lastOrNull { img ->
                            !img.locked && nx in img.left..(img.left + img.width) && ny in img.top..(img.top + img.height)
                        }
                        if (tappedImg != null) {
                            activePoints.clear()
                            isDrawingGesture = false
                            activeToolForGesture = null
                            onSelectedImageChanged?.invoke(tappedImg.id)
                            invalidate()
                            return true
                        }
                    }
                    if (tool == DrawingTool.ERASER) {
                        if (pixelEraseModified) {
                            pixelEraseWorkingStrokes?.let { updated ->
                                onStrokesReplaced?.invoke(updated)
                            }
                        }
                        pixelEraseWorkingStrokes = null
                        pixelEraseModified = false
                        eraserCursorNorm = null
                    } else if (tool != DrawingTool.LASER && activePoints.isNotEmpty()) {
                        val finalPoints = if (tool == DrawingTool.TAPE) {
                            filterValidFreehandTapePoints(activePoints)
                        } else {
                            activePoints.toList()
                        }
                        if (tool == DrawingTool.TAPE && finalPoints.size < 2) {
                            // Ignore tiny accidental tape taps that weren't dragged far enough
                            activePoints.clear()
                        } else {
                            val widthRatio = when (tool) {
                                DrawingTool.HIGHLIGHTER -> activeAutoWidthRatio ?: highlighterWidthRatio
                                DrawingTool.TAPE -> activeAutoWidthRatio ?: tapeWidthRatio
                                DrawingTool.FOUNTAIN_PEN -> penWidthRatio * 1.15f
                                else -> penWidthRatio
                            }
                            val alpha = if (tool == DrawingTool.HIGHLIGHTER) highlighterAlpha else 1f
                            val committed = InkStroke(
                                id = UUID.randomUUID().toString(),
                                tool = tool,
                                colorArgb = currentColorArgb,
                                widthRatio = widthRatio,
                                alpha = alpha,
                                points = finalPoints,
                                revealed = false
                            )
                            activePoints.clear()
                            onStrokeCommitted?.invoke(committed)
                        }
                    } else {
                        activePoints.clear()
                    }
                    isDrawingGesture = false
                    activeToolForGesture = null
                    activeAutoWidthRatio = null
                    laserActiveTip = null
                    invalidate()
                    return true
                }
                if (isExternalScrollPending || isExternalScrolling) {
                    val wasScrolling = isExternalScrolling
                    val flingVy = externalVelocityY
                    isExternalScrollPending = false
                    isExternalScrolling = false
                    externalVelocityY = 0f
                    if (wasScrolling) {
                        if (effectiveAction == MotionEvent.ACTION_UP && abs(flingVy) > 180f) {
                            onExternalFling?.invoke(-flingVy)
                        }
                    } else if (effectiveAction == MotionEvent.ACTION_UP) {
                        val movedPx = hypot(eventX - downScreenX, eventY - downScreenY)
                        val elapsedMs = System.currentTimeMillis() - downTimeMs
                        if (movedPx < 12f * resources.displayMetrics.density && elapsedMs < 300L) {
                            val (nx, ny) = screenToNormalized(eventX, eventY)
                            val tappedTape = findTapeAt(nx, ny)
                            if (tappedTape != null) {
                                onTapeToggled?.invoke(tappedTape.id)
                            } else {
                                val tappedImg = userImages.lastOrNull { img ->
                                    !img.locked && nx in img.left..(img.left + img.width) && ny in img.top..(img.top + img.height)
                                }
                                if (tappedImg != null) {
                                    onSelectedImageChanged?.invoke(tappedImg.id)
                                }
                            }
                        }
                    }
                    return true
                }
                isPanningGesture = false
                laserActiveTip = null
                eraserCursorNorm = null
                return true
            }
        }
        return true
    }

    private fun cancelActiveDrawing() {
        isDrawingGesture = false
        activeToolForGesture = null
        lassoMode = LassoMode.NONE
        lassoLoopPoints.clear()
        laserActiveTip = null
        eraserCursorNorm = null
        pixelEraseWorkingStrokes = null
        pixelEraseModified = false
        activePoints.clear()
        invalidate()
    }

    fun clearLassoSelection() {
        selectedStrokeIds.clear()
        lassoSelectedImageIds.clear()
        lassoBoundsNorm = null
        lassoLoopPoints.clear()
        lassoMode = LassoMode.NONE
        invalidate()
    }

    private fun finalizeLassoSelection() {
        val poly = lassoLoopPoints.toList()
        lassoLoopPoints.clear()
        selectedStrokeIds.clear()
        lassoSelectedImageIds.clear()
        if (poly.size < 3) {
            lassoBoundsNorm = null
            return
        }

        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE

        for (st in strokes) {
            val inside = st.points.any { pt -> isPointInPolygon(pt.x, pt.y, poly) }
            if (inside) {
                selectedStrokeIds.add(st.id)
                for (pt in st.points) {
                    if (pt.x < minX) minX = pt.x
                    if (pt.y < minY) minY = pt.y
                    if (pt.x > maxX) maxX = pt.x
                    if (pt.y > maxY) maxY = pt.y
                }
            }
        }
        for (im in userImages) {
            if (im.locked) continue
            val cx = im.left + im.width * 0.5f
            val cy = im.top + im.height * 0.5f
            if (isPointInPolygon(cx, cy, poly)) {
                lassoSelectedImageIds.add(im.id)
                if (im.left < minX) minX = im.left
                if (im.top < minY) minY = im.top
                if (im.left + im.width > maxX) maxX = im.left + im.width
                if (im.top + im.height > maxY) maxY = im.top + im.height
            }
        }

        if (selectedStrokeIds.isNotEmpty() || lassoSelectedImageIds.isNotEmpty()) {
            val pad = 0.015f
            lassoBoundsNorm = RectF(
                (minX - pad).coerceIn(0f, 1f),
                (minY - pad).coerceIn(0f, 1f),
                (maxX + pad).coerceIn(0f, 1f),
                (maxY + pad).coerceIn(0f, 1f)
            )
        } else {
            lassoBoundsNorm = null
        }
    }

    /** Standard ray-casting point-in-polygon test. */
    private fun isPointInPolygon(px: Float, py: Float, poly: List<Pair<Float, Float>>): Boolean {
        var inside = false
        var j = poly.lastIndex
        for (i in poly.indices) {
            val xi = poly[i].first
            val yi = poly[i].second
            val xj = poly[j].first
            val yj = poly[j].second
            val intersect = ((yi > py) != (yj > py)) &&
                (px < (xj - xi) * (py - yi) / ((yj - yi).takeIf { abs(it) > 1e-6f } ?: 1e-6f) + xi)
            if (intersect) inside = !inside
            j = i
        }
        return inside
    }

    private fun handleDrawPoint(tool: DrawingTool, nx: Float, ny: Float, pressure: Float) {
        val cx = nx.coerceIn(0f, 1f)
        val cy = ny.coerceIn(0f, 1f)
        when (tool) {
            DrawingTool.ERASER -> {
                eraserCursorNorm = cx to cy
                val currentList = pixelEraseWorkingStrokes ?: strokes
                if (eraserMode == EraserMode.OBJECT) {
                    val hitRadius = 0.020f / zoomScale.coerceAtLeast(1f)
                    val filtered = currentList.filterNot { st -> strokeHitsPoint(st, cx, cy, hitRadius) }
                    if (filtered.size != currentList.size) {
                        pixelEraseWorkingStrokes = filtered
                        pixelEraseModified = true
                    }
                } else {
                    val r = pixelEraserRadiusRatio
                    val aspect = slideAspectRatio.coerceIn(0.3f, 3.0f)
                    val updated = applyPixelErase(currentList, cx, cy, r, aspect)
                    if (updated !== currentList) {
                        pixelEraseWorkingStrokes = updated
                        pixelEraseModified = true
                    }
                }
            }
            DrawingTool.LASER -> {
                laserActiveTip = cx to cy
                val last = laserTrail.lastOrNull()
                if (last == null || hypot(cx - last.x, cy - last.y) > 0.002f) {
                    laserTrail.add(LaserSample(cx, cy, System.currentTimeMillis()))
                    if (laserTrail.size > 48) laserTrail.removeAt(0)
                }
            }
            else -> {
                val last = activePoints.lastOrNull()
                // Finer minimum distance when zoomed in so zoomed handwriting is ultra-detailed!
                val minDist = 0.0010f / zoomScale.coerceAtLeast(1f)
                if (last == null || hypot(cx - last.x, cy - last.y) > minDist) {
                    activePoints.add(InkPoint(cx, cy, pressure))
                }
            }
        }
    }

    /**
     * Allows natural freehand Study Tape drawing while suppressing the initial micro-wobble
     * before the user drags at least ~8dp (prevents weird sideways start blobs!).
     */
    private fun filterValidFreehandTapePoints(rawPts: List<InkPoint>): List<InkPoint> {
        if (rawPts.size < 2) return emptyList()
        val w = zoomedSlideRect.width().coerceAtLeast(1f)
        val h = zoomedSlideRect.height().coerceAtLeast(1f)
        val minDragPx = 8f * resources.displayMetrics.density
        var totalLen = 0f
        for (i in 1 until rawPts.size) {
            totalLen += hypot((rawPts[i].x - rawPts[i - 1].x) * w, (rawPts[i].y - rawPts[i - 1].y) * h)
            if (totalLen >= minDragPx) return rawPts.toList()
        }
        return emptyList()
    }

    /**
     * Detects the height of underlying text (PPTX/PPT text shapes, notebook template lines,
     * or nearby handwritten ink strokes) so Highlighter & Tape can auto-match text height!
     */
    private fun detectUnderlyingTextWidthRatio(nx: Float, ny: Float): Float {
        val currentSlide = slide
        // 1. Check PPTX/PPT text shapes or tables at (nx, ny)
        if (currentSlide != null) {
            val safeWidthPt = slideWidthPt.coerceIn(360f, 2000f)
            for (el in currentSlide.elements.asReversed()) {
                if (nx in el.left..(el.left + el.width) && ny in el.top..(el.top + el.height)) {
                    when (el) {
                        is SlideElement.Shape -> {
                            val rt = el.text ?: continue
                            val runs = rt.paragraphs.flatMap { it.runs }
                            if (runs.isNotEmpty()) {
                                val avgPt = runs.map { it.fontSizePt }.average().toFloat()
                                val ratio = (avgPt / safeWidthPt) * 1.38f
                                return ratio.coerceIn(0.014f, 0.075f)
                            }
                        }
                        is SlideElement.Table -> {
                            val runs = el.rows.flatMap { it.cells }.flatMap { it.text.paragraphs }.flatMap { it.runs }
                            if (runs.isNotEmpty()) {
                                val avgPt = runs.map { it.fontSizePt }.average().toFloat()
                                val ratio = (avgPt / safeWidthPt) * 1.38f
                                return ratio.coerceIn(0.014f, 0.060f)
                            }
                        }
                        else -> {}
                    }
                }
            }
        }

        // 2. Check nearby handwritten Pen/Fountain Pen strokes on the same horizontal band!
        val aspect = slideAspectRatio.coerceIn(0.3f, 3.0f)
        val bandY = 0.045f
        val bandX = 0.14f
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        var foundInk = false
        for (st in strokes) {
            if (st.tool != DrawingTool.PEN && st.tool != DrawingTool.FOUNTAIN_PEN) continue
            for (pt in st.points) {
                if (abs(pt.x - nx) <= bandX && abs(pt.y - ny) <= bandY) {
                    if (pt.y < minY) minY = pt.y
                    if (pt.y > maxY) maxY = pt.y
                    foundInk = true
                }
            }
        }
        if (foundInk && maxY > minY) {
            // Convert normalized Y-height to normalized X-width ratio (since widthRatio is relative to sw)
            val inkHeightAsWidthRatio = ((maxY - minY) / aspect) * 1.25f
            if (inkHeightAsWidthRatio in 0.012f..0.070f) {
                return inkHeightAsWidthRatio
            }
        }

        // 3. Check notebook page template row spacing (lined/grid/dotted)!
        if (currentSlide != null && currentSlide.pageTemplate != PageTemplate.BLANK) {
            return when (currentSlide.pageTemplate) {
                PageTemplate.LINED_NARROW -> 0.030f
                PageTemplate.LINED_MEDIUM -> 0.044f
                PageTemplate.LINED_WIDE -> 0.060f
                PageTemplate.GRID_NARROW -> 0.026f
                PageTemplate.GRID_MEDIUM -> 0.038f
                PageTemplate.GRID_WIDE -> 0.055f
                PageTemplate.DOTTED -> 0.034f
                PageTemplate.BLANK -> 0.026f
            }
        }

        // 4. Smart default for PDF / blank pages
        return if (slideAspectRatio < 1.0f) 0.022f else 0.030f
    }

    private fun findTapeAt(nx: Float, ny: Float): InkStroke? {
        val aspect = slideAspectRatio.coerceIn(0.3f, 3.0f)
        for (i in strokes.indices.reversed()) {
            val st = strokes[i]
            if (st.tool != DrawingTool.TAPE || st.points.isEmpty()) continue
            val tol = max(0.018f, st.widthRatio * 0.65f)
            if (st.points.size == 1) {
                val dx = st.points[0].x - nx
                val dy = (st.points[0].y - ny) / aspect
                if (hypot(dx, dy) <= tol) return st
            } else {
                // Exact point-to-segment distance so tapping ANYWHERE along a straight tape works!
                for (j in 1 until st.points.size) {
                    val a = st.points[j - 1]
                    val b = st.points[j]
                    val dist = pointToSegmentDist(
                        px = nx, py = ny / aspect,
                        ax = a.x, ay = a.y / aspect,
                        bx = b.x, by = b.y / aspect
                    )
                    if (dist <= tol) return st
                }
            }
        }
        return null
    }

    private fun pointToSegmentDist(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val abx = bx - ax
        val aby = by - ay
        val lenSq = abx * abx + aby * aby
        if (lenSq < 1e-8f) return hypot(px - ax, py - ay)
        val t = (((px - ax) * abx + (py - ay) * aby) / lenSq).coerceIn(0f, 1f)
        val projX = ax + t * abx
        val projY = ay + t * aby
        return hypot(px - projX, py - projY)
    }

    private fun strokeHitsPoint(st: InkStroke, nx: Float, ny: Float, radius: Float): Boolean {
        val tol = max(radius, st.widthRatio * 0.65f)
        val aspect = slideAspectRatio.coerceIn(0.3f, 3.0f)
        for (pt in st.points) {
            val dx = pt.x - nx
            val dy = (pt.y - ny) / aspect
            if (hypot(dx, dy) <= tol) return true
        }
        return false
    }

    private fun applyPixelErase(
        list: List<InkStroke>,
        ex: Float,
        ey: Float,
        radiusX: Float,
        aspect: Float
    ): List<InkStroke> {
        var changed = false
        val result = ArrayList<InkStroke>(list.size)

        for (st in list) {
            val hitTol = radiusX + st.widthRatio * 0.35f
            var touches = false
            for (pt in st.points) {
                val dx = pt.x - ex
                val dy = (pt.y - ey) / aspect
                if (hypot(dx, dy) <= hitTol) {
                    touches = true
                    break
                }
            }
            if (!touches) {
                result.add(st)
                continue
            }

            changed = true
            val dense = densifyPoints(st.points, maxStep = (radiusX * 0.45f).coerceAtLeast(0.0025f))
            val currentRun = mutableListOf<InkPoint>()
            for (pt in dense) {
                val dx = pt.x - ex
                val dy = (pt.y - ey) / aspect
                val inside = hypot(dx, dy) <= hitTol
                if (!inside) {
                    currentRun.add(pt)
                } else if (currentRun.isNotEmpty()) {
                    if (currentRun.size >= 2) {
                        result.add(st.copy(id = UUID.randomUUID().toString(), points = currentRun.toList()))
                    }
                    currentRun.clear()
                }
            }
            if (currentRun.size >= 2) {
                result.add(st.copy(id = UUID.randomUUID().toString(), points = currentRun.toList()))
            }
        }
        return if (changed) result else list
    }

    private fun densifyPoints(pts: List<InkPoint>, maxStep: Float): List<InkPoint> {
        if (pts.size < 2) return pts
        val out = ArrayList<InkPoint>(pts.size * 2)
        out.add(pts[0])
        for (i in 1 until pts.size) {
            val a = pts[i - 1]
            val b = pts[i]
            val dist = hypot(b.x - a.x, b.y - a.y)
            if (dist > maxStep) {
                val steps = (dist / maxStep).toInt().coerceAtMost(28)
                for (s in 1 until steps) {
                    val t = s.toFloat() / steps
                    out.add(
                        InkPoint(
                            x = a.x + (b.x - a.x) * t,
                            y = a.y + (b.y - a.y) * t,
                            pressure = a.pressure + (b.pressure - a.pressure) * t
                        )
                    )
                }
            }
            out.add(b)
        }
        return out
    }

    private fun isSlideBackgroundDark(slide: Slide): Boolean {
        return when (val bg = slide.background) {
            is SlideBackground.Solid -> isDarkColor(bg.color)
            is SlideBackground.Gradient -> isDarkColor(bg.startColor) && isDarkColor(bg.endColor)
            is SlideBackground.Image -> false
        }
    }

    private fun isDarkColor(argb: Int): Boolean {
        val r = ColorUtil.red(argb)
        val g = ColorUtil.green(argb)
        val b = ColorUtil.blue(argb)
        return (0.299 * r + 0.587 * g + 0.114 * b) < 95.0
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (baseSlideRect.isEmpty) computeBaseSlideRect()
        val currentSlide = slide ?: return
        val cache = bitmapCache ?: return

        computeZoomedSlideRect()

        // Strictly clip to viewport so zoomed slides NEVER overlap fixed toolbars!
        val outerSave = canvas.save()
        canvas.clipRect(0f, 0f, width.toFloat(), height.toFloat())

        // Crisp hardware-accelerated subtle drop shadow & border (no software setShadowLayer!)
        val shadowOffset = 4f * resources.displayMetrics.density
        canvas.drawRect(
            zoomedSlideRect.left + shadowOffset * 0.4f,
            zoomedSlideRect.top + shadowOffset,
            zoomedSlideRect.right + shadowOffset * 0.4f,
            zoomedSlideRect.bottom + shadowOffset,
            cardShadowPaint
        )
        canvas.drawRect(zoomedSlideRect, cardBorderPaint)

        // Translate to zoomedSlideRect WITHOUT canvas.scale -> 100% 1:1 native screen pixel vector rendering!
        canvas.save()
        canvas.translate(zoomedSlideRect.left, zoomedSlideRect.top)
        val sw = zoomedSlideRect.width()
        val sh = zoomedSlideRect.height()
        // Intersect clip with both slide bounds and visible viewport (so saveLayer is small & sharp!)
        val visLeft = (-zoomedSlideRect.left).coerceIn(0f, sw)
        val visTop = (-zoomedSlideRect.top).coerceIn(0f, sh)
        val visRight = (width - zoomedSlideRect.left).coerceIn(0f, sw)
        val visBottom = (height - zoomedSlideRect.top).coerceIn(0f, sh)
        canvas.clipRect(visLeft, visTop, visRight, visBottom)

        // 1. Render Slide / PDF Page in a FIXED logical coordinate space (1920px wide) scaled to zoomed rect.
        // On API 29+ (hardware-accelerated Canvas), cache the entire vector slide inside a GPU RenderNode
        // so zoom, pan, scroll, and S Pen drawing replay in <0.2ms without rebuilding StaticLayouts every frame!
        val logicalW = 1920f
        val logicalH = logicalW / slideAspectRatio.coerceIn(0.3f, 3.0f)
        canvas.save()
        canvas.scale(sw / logicalW, sh / logicalH)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && canvas.isHardwareAccelerated) {
            val node = slideRenderNode ?: RenderNode("SlideStageContent").also { slideRenderNode = it }
            val lwInt = logicalW.toInt().coerceAtLeast(1)
            val lhInt = logicalH.toInt().coerceAtLeast(1)
            if (slideNodeDirty || !node.hasDisplayList() || node.width != lwInt || node.height != lhInt) {
                node.setPosition(0, 0, lwInt, lhInt)
                val rec = node.beginRecording(lwInt, lhInt)
                try {
                    SlideCanvasRenderer.drawSlide(
                        canvas = rec,
                        slide = currentSlide,
                        slideWidth = logicalW,
                        slideHeight = logicalH,
                        slideWidthPt = slideWidthPt,
                        bitmapCache = cache,
                        animationModeEnabled = animationModeEnabled,
                        completedStepCount = completedStepCount,
                        activeStepIndex = activeStepIndex,
                        activeStepProgress = activeStepProgress
                    )
                } finally {
                    node.endRecording()
                }
                slideNodeDirty = false
            }
            canvas.drawRenderNode(node)
        } else {
            SlideCanvasRenderer.drawSlide(
                canvas = canvas,
                slide = currentSlide,
                slideWidth = logicalW,
                slideHeight = logicalH,
                slideWidthPt = slideWidthPt,
                bitmapCache = cache,
                animationModeEnabled = animationModeEnabled,
                completedStepCount = completedStepCount,
                activeStepIndex = activeStepIndex,
                activeStepProgress = activeStepProgress
            )
        }
        canvas.restore()

        // 1.5 Render user-inserted images (above slide content, below pen/highlighter ink!)
        drawUserImages(canvas, sw, sh)

        val renderStrokes = pixelEraseWorkingStrokes ?: strokes
        val liveTool = activeToolForGesture
        val hasLiveStroke = isDrawingGesture && liveTool != null &&
            liveTool != DrawingTool.ERASER && liveTool != DrawingTool.LASER && activePoints.isNotEmpty()
        val darkBg = isSlideBackgroundDark(currentSlide)

        // 2. Render ALL HIGHLIGHTER strokes FIRST (underneath pen ink & dark slide/PDF text!)
        for (st in renderStrokes) {
            if (st.tool == DrawingTool.HIGHLIGHTER) {
                drawHighlighterStroke(canvas, st, sw, sh, visLeft, visTop, visRight, visBottom, darkBg)
            }
        }
        if (hasLiveStroke && liveTool == DrawingTool.HIGHLIGHTER) {
            drawHighlighterStroke(
                canvas,
                InkStroke("live", DrawingTool.HIGHLIGHTER, currentColorArgb, activeAutoWidthRatio ?: highlighterWidthRatio, highlighterAlpha, activePoints),
                sw, sh, visLeft, visTop, visRight, visBottom, darkBg
            )
        }

        // 3. Render ALL PEN & FOUNTAIN PEN strokes ON TOP at razor-sharp 1:1 vector resolution!
        for (st in renderStrokes) {
            if (st.tool != DrawingTool.HIGHLIGHTER && st.tool != DrawingTool.TAPE) {
                drawPenOrFountainStroke(canvas, st, sw, sh)
            }
        }
        if (hasLiveStroke && liveTool != DrawingTool.HIGHLIGHTER && liveTool != DrawingTool.TAPE) {
            val widthRatio = if (liveTool == DrawingTool.FOUNTAIN_PEN) penWidthRatio * 1.15f else penWidthRatio
            drawPenOrFountainStroke(
                canvas,
                InkStroke("live", liveTool!!, currentColorArgb, widthRatio, 1f, activePoints),
                sw, sh
            )
        }

        // 3.5 Render ALL STUDY TAPE strokes ON TOP of everything (tap to reveal/hide!)
        for (st in renderStrokes) {
            if (st.tool == DrawingTool.TAPE) {
                drawTapeStroke(canvas, st, sw, sh, visLeft, visTop, visRight, visBottom)
            }
        }
        if (hasLiveStroke && liveTool == DrawingTool.TAPE) {
            val validLive = filterValidFreehandTapePoints(activePoints)
            if (validLive.size >= 2) {
                drawTapeStroke(
                    canvas,
                    InkStroke("live", DrawingTool.TAPE, currentColorArgb, activeAutoWidthRatio ?: tapeWidthRatio, 1f, validLive, revealed = false),
                    sw, sh, visLeft, visTop, visRight, visBottom
                )
            }
        }

        // 4. Render smooth glowing laser pointer
        drawLaserPointer(canvas, sw, sh)

        // 5. Render live circular cursor when using Pixel Eraser
        val cursor = eraserCursorNorm
        if (isDrawingGesture && activeToolForGesture == DrawingTool.ERASER && eraserMode == EraserMode.PIXEL && cursor != null) {
            val rx = pixelEraserRadiusRatio * sw
            val px = cursor.first * sw
            val py = cursor.second * sh
            canvas.drawCircle(px, py, rx, eraserCursorFillPaint)
            canvas.drawCircle(px, py, rx, eraserCursorStrokePaint)
        }

        // 6. Render Lasso loop (while drawing) OR active Lasso Selection box (move / scale / recolor / delete!)
        drawLassoOverlay(canvas, sw, sh)

        canvas.restore()
        canvas.restoreToCount(outerSave)
    }

    private fun drawLassoOverlay(canvas: Canvas, sw: Float, sh: Float) {
        if (lassoMode == LassoMode.DRAWING_LOOP && lassoLoopPoints.size >= 2) {
            val path = Path()
            path.moveTo(lassoLoopPoints[0].first * sw, lassoLoopPoints[0].second * sh)
            for (i in 1 until lassoLoopPoints.size) {
                path.lineTo(lassoLoopPoints[i].first * sw, lassoLoopPoints[i].second * sh)
            }
            path.close()
            canvas.drawPath(path, lassoFillPaint)
            canvas.drawPath(path, lassoPathPaint)
            return
        }

        val b = lassoBoundsNorm ?: return
        if (selectedStrokeIds.isEmpty() && lassoSelectedImageIds.isEmpty()) return

        val rect = RectF(b.left * sw, b.top * sh, b.right * sw, b.bottom * sh)
        canvas.drawRect(rect, lassoFillPaint)
        canvas.drawRect(rect, lassoPathPaint)

        val handleR = 13f * resources.displayMetrics.density

        // Top-right red DELETE handle
        canvas.drawCircle(rect.right, rect.top, handleR, delHandleFillPaint)
        val xOff = handleR * 0.42f
        canvas.drawLine(rect.right - xOff, rect.top - xOff, rect.right + xOff, rect.top + xOff, handleIconPaint)
        canvas.drawLine(rect.right + xOff, rect.top - xOff, rect.right - xOff, rect.top + xOff, handleIconPaint)

        // Top-left purple RECOLOR handle (when strokes are selected)
        if (selectedStrokeIds.isNotEmpty()) {
            canvas.drawCircle(rect.left, rect.top, handleR, recolorHandleFillPaint)
            val cOff = handleR * 0.36f
            canvas.drawCircle(rect.left, rect.top, cOff, handleIconPaint)
        }

        // Bottom-right blue SCALE handle
        canvas.drawCircle(rect.right, rect.bottom, handleR, selHandleFillPaint)
        val rOff = handleR * 0.38f
        canvas.drawLine(rect.right - rOff, rect.bottom - rOff, rect.right + rOff, rect.bottom + rOff, handleIconPaint)
        canvas.drawLine(rect.right + rOff, rect.bottom, rect.right + rOff, rect.bottom + rOff, handleIconPaint)
        canvas.drawLine(rect.right, rect.bottom + rOff, rect.right + rOff, rect.bottom + rOff, handleIconPaint)
    }

    private fun getUserImageBitmap(path: String): Bitmap? {
        if (userImageBitmapCache.containsKey(path)) return userImageBitmapCache[path]
        val bmp = try {
            BitmapFactory.decodeFile(path)
        } catch (_: Exception) {
            null
        }
        userImageBitmapCache[path] = bmp
        return bmp
    }

    private fun drawUserImages(canvas: Canvas, sw: Float, sh: Float) {
        if (userImages.isEmpty()) return
        val handleR = 13f * resources.displayMetrics.density
        for (img in userImages) {
            val bmp = getUserImageBitmap(img.filePath) ?: continue
            val rect = RectF(
                img.left * sw,
                img.top * sh,
                (img.left + img.width) * sw,
                (img.top + img.height) * sh
            )
            canvas.drawBitmap(bmp, null, rect, userImagePaint)

            if (img.id == selectedImageId) {
                canvas.drawRect(rect, if (img.locked) lockedFramePaint else selFramePaint)

                // Top-left LOCK / UNLOCK handle
                canvas.drawCircle(rect.left, rect.top, handleR, if (img.locked) lockHandleFillPaint else unlockHandleFillPaint)
                val lBoxW = handleR * 0.44f
                val lBoxH = handleR * 0.36f
                // Padlock body
                canvas.drawRect(rect.left - lBoxW, rect.top - lBoxH * 0.1f, rect.left + lBoxW, rect.top + lBoxH * 1.15f, handleIconPaint)
                // Padlock shackle arc
                val shackleTop = if (img.locked) rect.top - lBoxH * 0.95f else rect.top - lBoxH * 1.2f
                canvas.drawArc(
                    RectF(rect.left - lBoxW * 0.65f, shackleTop, rect.left + lBoxW * 0.65f, rect.top + lBoxH * 0.4f),
                    180f, if (img.locked) 180f else 135f, false, handleIconPaint
                )

                // Top-right red DELETE (X) handle
                canvas.drawCircle(rect.right, rect.top, handleR, delHandleFillPaint)
                val xOff = handleR * 0.42f
                canvas.drawLine(rect.right - xOff, rect.top - xOff, rect.right + xOff, rect.top + xOff, handleIconPaint)
                canvas.drawLine(rect.right + xOff, rect.top - xOff, rect.right - xOff, rect.top + xOff, handleIconPaint)

                if (!img.locked) {
                    // Bottom-right blue circle -> PROPORTIONAL resize (aspect ratio locked)
                    canvas.drawCircle(rect.right, rect.bottom, handleR, selHandleFillPaint)
                    val rOff = handleR * 0.38f
                    canvas.drawLine(rect.right - rOff, rect.bottom - rOff, rect.right + rOff, rect.bottom + rOff, handleIconPaint)
                    canvas.drawLine(rect.right + rOff, rect.bottom, rect.right + rOff, rect.bottom + rOff, handleIconPaint)
                    canvas.drawLine(rect.right, rect.bottom + rOff, rect.right + rOff, rect.bottom + rOff, handleIconPaint)

                    // Bottom-left teal circle -> FREE 2D resize (no aspect lock)
                    canvas.drawCircle(rect.left, rect.bottom, handleR * 0.88f, freeHandleFillPaint)
                    val fOff = handleR * 0.32f
                    canvas.drawLine(rect.left - fOff, rect.bottom + fOff, rect.left + fOff, rect.bottom - fOff, handleIconPaint)

                    // Right-edge middle pill -> FREE horizontal resize
                    val pillLong = handleR * 0.95f
                    val pillShort = handleR * 0.42f
                    canvas.drawRoundRect(
                        RectF(rect.right - pillShort, rect.centerY() - pillLong, rect.right + pillShort, rect.centerY() + pillLong),
                        pillShort, pillShort, freeHandleFillPaint
                    )
                    // Bottom-edge middle pill -> FREE vertical resize
                    canvas.drawRoundRect(
                        RectF(rect.centerX() - pillLong, rect.bottom - pillShort, rect.centerX() + pillLong, rect.bottom + pillShort),
                        pillShort, pillShort, freeHandleFillPaint
                    )
                }
            }
        }
    }

    private fun drawTapeStroke(
        canvas: Canvas,
        stroke: InkStroke,
        sw: Float,
        sh: Float,
        visL: Float,
        visT: Float,
        visR: Float,
        visB: Float
    ) {
        val pts = stroke.points
        if (pts.isEmpty()) return
        val baseWidthPx = (stroke.widthRatio * sw).coerceAtLeast(8f)
        val path = buildSmoothPath(pts, sw, sh)

        if (stroke.revealed) {
            // Revealed (transparent) state: ~18% translucent so hidden text is clearly readable!
            val layerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { alpha = 48 }
            val save = canvas.saveLayer(visL, visT, visR, visB, layerPaint)
            tapePaint.color = ColorUtil.withAlpha(stroke.colorArgb, 255)
            tapePaint.strokeWidth = baseWidthPx
            if (pts.size == 1) {
                canvas.drawPoint(pts[0].x * sw, pts[0].y * sh, tapePaint)
            } else {
                canvas.drawPath(path, tapePaint)
            }
            canvas.restoreToCount(save)

            // Crisp dashed center guide so user knows tape is there and can tap to re-cover
            tapeAccentPaint.color = ColorUtil.withAlpha(stroke.colorArgb, 165)
            tapeAccentPaint.strokeWidth = (baseWidthPx * 0.10f).coerceIn(1.5f, 4f)
            if (pts.size >= 2) {
                canvas.drawPath(path, tapeAccentPaint)
            }
        } else {
            // Covered (opaque) state: 100% opaque study tape with subtle white dashed masking-tape stripe!
            tapePaint.color = ColorUtil.withAlpha(stroke.colorArgb, 255)
            tapePaint.strokeWidth = baseWidthPx
            if (pts.size == 1) {
                canvas.drawPoint(pts[0].x * sw, pts[0].y * sh, tapePaint)
            } else {
                canvas.drawPath(path, tapePaint)
            }

            tapeAccentPaint.color = 0x55FFFFFF
            tapeAccentPaint.strokeWidth = (baseWidthPx * 0.14f).coerceIn(2f, 5f)
            if (pts.size >= 2) {
                canvas.drawPath(path, tapeAccentPaint)
            }
        }
    }

    private fun drawHighlighterStroke(
        canvas: Canvas,
        stroke: InkStroke,
        sw: Float,
        sh: Float,
        visL: Float,
        visT: Float,
        visR: Float,
        visB: Float,
        darkBg: Boolean
    ) {
        val pts = stroke.points
        if (pts.isEmpty()) return
        val baseWidthPx = (stroke.widthRatio * sw).coerceAtLeast(3f)
        val userAlpha = stroke.alpha.coerceIn(0.12f, 0.90f)

        // On light slides & PDFs (API 29+), MULTIPLY puts highlighter cleanly UNDER black/dark text.
        // We honor user's chosen opacity slider by scaling alpha directly!
        if (!darkBg && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            highlighterLayerPaint.blendMode = BlendMode.MULTIPLY
            // In MULTIPLY mode, map 0.15..0.85 -> rich visible 0.25..1.0 alpha
            highlighterLayerPaint.alpha = ((userAlpha * 1.18f).coerceIn(0.18f, 1f) * 255f).toInt()
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                highlighterLayerPaint.blendMode = BlendMode.SRC_OVER
            }
            highlighterLayerPaint.alpha = (userAlpha * 255f).toInt().coerceIn(30, 220)
        }

        // Allocate saveLayer ONLY for the visible viewport at 1:1 native screen pixel resolution!
        val save = canvas.saveLayer(visL, visT, visR, visB, highlighterLayerPaint)
        val path = buildSmoothPath(pts, sw, sh)
        highlighterPaint.color = ColorUtil.withAlpha(stroke.colorArgb, 255)
        highlighterPaint.strokeWidth = baseWidthPx
        if (pts.size == 1) {
            canvas.drawPoint(pts[0].x * sw, pts[0].y * sh, highlighterPaint)
        } else {
            canvas.drawPath(path, highlighterPaint)
        }
        canvas.restoreToCount(save)
    }

    private fun drawPenOrFountainStroke(canvas: Canvas, stroke: InkStroke, sw: Float, sh: Float) {
        val pts = stroke.points
        if (pts.isEmpty()) return
        val baseWidthPx = (stroke.widthRatio * sw).coerceAtLeast(1.4f)

        if (stroke.tool == DrawingTool.FOUNTAIN_PEN) {
            drawCalligraphicFountainStroke(canvas, stroke, baseWidthPx, sw, sh)
            return
        }

        // Smooth single-Path quadratic Bezier vector rendering for Pen!
        strokePaint.color = stroke.colorArgb
        if (pts.size == 1) {
            strokePaint.strokeWidth = baseWidthPx * (0.75f + 0.5f * pts[0].pressure)
            canvas.drawPoint(pts[0].x * sw, pts[0].y * sh, strokePaint)
            return
        }

        // Check if pressure actually varies (stylus) vs uniform (finger/light touch)
        var minP = 1f
        var maxP = 0f
        for (pt in pts) {
            if (pt.pressure < minP) minP = pt.pressure
            if (pt.pressure > maxP) maxP = pt.pressure
        }
        if (maxP - minP < 0.08f) {
            // Single silky-smooth continuous vector Bezier Path
            val avgP = (minP + maxP) * 0.5f
            strokePaint.strokeWidth = baseWidthPx * (0.75f + 0.5f * avgP)
            canvas.drawPath(buildSmoothPath(pts, sw, sh), strokePaint)
        } else {
            // Smooth quadratic Bezier segments with variable S Pen pressure
            val segPath = Path()
            var prevMidX = pts[0].x * sw
            var prevMidY = pts[0].y * sh
            for (i in 1 until pts.size) {
                val p0 = pts[i - 1]
                val p1 = pts[i]
                val ctrlX = p0.x * sw
                val ctrlY = p0.y * sh
                val midX = if (i == pts.lastIndex) p1.x * sw else (ctrlX + p1.x * sw) * 0.5f
                val midY = if (i == pts.lastIndex) p1.y * sh else (ctrlY + p1.y * sh) * 0.5f

                segPath.reset()
                segPath.moveTo(prevMidX, prevMidY)
                segPath.quadTo(ctrlX, ctrlY, midX, midY)
                val avgP = (p0.pressure + p1.pressure) * 0.5f
                strokePaint.strokeWidth = baseWidthPx * (0.65f + 0.70f * avgP)
                canvas.drawPath(segPath, strokePaint)

                prevMidX = midX
                prevMidY = midY
            }
        }
    }

    /**
     * Authentic, zero-gap Calligraphic Fountain Pen (Dolma Kalem):
     * Sweeps a tilted 42° calligraphic oval nib densely along the smooth quadratic Bezier spine.
     * Rotating the canvas once by -42° and stamping axis-aligned ovals gives:
     * - ZERO gaps or self-intersection cutouts on loops, corners, or sharp turns
     * - Classic thick downstrokes & crisp hairline cross-strokes
     * - Razor-sharp 1:1 native screen pixel rendering at any zoom level!
     */
    private fun drawCalligraphicFountainStroke(
        canvas: Canvas,
        stroke: InkStroke,
        baseWidthPx: Float,
        sw: Float,
        sh: Float
    ) {
        val pts = stroke.points
        fountainFillPaint.color = stroke.colorArgb
        val nibAngleDeg = -42f
        val rad = Math.toRadians((-nibAngleDeg).toDouble()) // +42° for inverse point transform
        val cosA = cos(rad).toFloat()
        val sinA = sin(rad).toFloat()

        canvas.save()
        canvas.rotate(nibAngleDeg)

        fun stampNib(sx: Float, sy: Float, pressure: Float, taper: Float) {
            val u = sx * cosA - sy * sinA
            val v = sx * sinA + sy * cosA
            val pFactor = 0.60f + 0.85f * pressure
            val rx = (baseWidthPx * 0.72f * pFactor * taper).coerceAtLeast(1.1f)
            val ry = (baseWidthPx * 0.22f * pFactor * taper).coerceAtLeast(0.55f)
            canvas.drawOval(u - rx, v - ry, u + rx, v + ry, fountainFillPaint)
        }

        if (pts.size == 1) {
            stampNib(pts[0].x * sw, pts[0].y * sh, pts[0].pressure, 1f)
            canvas.restore()
            return
        }

        // Dense step spacing (~0.75 * minor axis, at most 1.4px) guarantees a 100% solid continuous stroke
        val stepPx = (baseWidthPx * 0.16f).coerceIn(0.75f, 1.4f)

        var prevX = pts[0].x * sw
        var prevY = pts[0].y * sh
        stampNib(prevX, prevY, pts[0].pressure, 0.7f)

        val totalSegs = (pts.size - 1).coerceAtLeast(1)
        for (i in 1 until pts.size) {
            val ctrlX = pts[i - 1].x * sw
            val ctrlY = pts[i - 1].y * sh
            val endX = if (i == pts.lastIndex) pts[i].x * sw else (ctrlX + pts[i].x * sw) * 0.5f
            val endY = if (i == pts.lastIndex) pts[i].y * sh else (ctrlY + pts[i].y * sh) * 0.5f
            val p0 = pts[i - 1].pressure
            val p1 = pts[i].pressure

            val approxLen = hypot(ctrlX - prevX, ctrlY - prevY) + hypot(endX - ctrlX, endY - ctrlY)
            val subSteps = (approxLen / stepPx).toInt().coerceIn(2, 64)
            for (s in 1..subSteps) {
                val t = s.toFloat() / subSteps
                val inv = 1f - t
                val x = inv * inv * prevX + 2f * inv * t * ctrlX + t * t * endX
                val y = inv * inv * prevY + 2f * inv * t * ctrlY + t * t * endY
                val p = p0 + (p1 - p0) * t

                val globalProg = ((i - 1) + t) / totalSegs
                val taper = when {
                    globalProg < 0.05f -> 0.65f + 0.35f * (globalProg / 0.05f)
                    globalProg > 0.92f -> 0.55f + 0.45f * ((1f - globalProg) / 0.08f)
                    else -> 1f
                }
                stampNib(x, y, p, taper)
            }
            prevX = endX
            prevY = endY
        }

        canvas.restore()
    }

    private fun drawLaserPointer(canvas: Canvas, sw: Float, sh: Float) {
        val now = System.currentTimeMillis()
        laserTrail.removeAll { now - it.timeMs > laserFadeDurationMs }

        if (laserTrail.size >= 2) {
            val count = laserTrail.size
            for (i in 1 until count) {
                val p0 = laserTrail[i - 1]
                val p1 = laserTrail[i]
                val ageFactor = (1f - (now - p1.timeMs).toFloat() / laserFadeDurationMs).coerceIn(0f, 1f)
                val posFactor = i.toFloat() / (count - 1).coerceAtLeast(1)
                val strength = ageFactor * posFactor

                val x0 = p0.x * sw
                val y0 = p0.y * sh
                val x1 = p1.x * sw
                val y1 = p1.y * sh

                laserGlowPaint.color = Color.argb((strength * 95).toInt(), 255, 23, 68)
                laserGlowPaint.strokeWidth = (sw * 0.014f * strength).coerceAtLeast(1.5f)
                canvas.drawLine(x0, y0, x1, y1, laserGlowPaint)

                laserGlowPaint.color = Color.argb((strength * 235).toInt(), 255, 235, 238)
                laserGlowPaint.strokeWidth = (sw * 0.0045f * strength).coerceAtLeast(0.8f)
                canvas.drawLine(x0, y0, x1, y1, laserGlowPaint)
            }
        }

        val tip = laserActiveTip ?: laserTrail.lastOrNull()?.let {
            val age = (1f - (now - it.timeMs).toFloat() / laserFadeDurationMs).coerceIn(0f, 1f)
            if (age > 0.05f) it.x to it.y else null
        }
        if (tip != null) {
            val tx = tip.first * sw
            val ty = tip.second * sh
            val haloRadius = (sw * 0.018f).coerceAtLeast(10f)
            val coreRadius = (sw * 0.006f).coerceAtLeast(3.5f)
            laserDotPaint.shader = RadialGradient(
                tx, ty, haloRadius,
                intArrayOf(
                    0xFFFFFFFF.toInt(),
                    0xEEFF1744.toInt(),
                    0x66FF1744,
                    0x00FF1744
                ),
                floatArrayOf(0f, 0.30f, 0.65f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(tx, ty, haloRadius, laserDotPaint)
            laserDotPaint.shader = null
            laserDotPaint.color = Color.WHITE
            canvas.drawCircle(tx, ty, coreRadius * 0.55f, laserDotPaint)
        }

        if (laserTrail.isNotEmpty() || laserActiveTip != null) {
            postInvalidateOnAnimation()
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
