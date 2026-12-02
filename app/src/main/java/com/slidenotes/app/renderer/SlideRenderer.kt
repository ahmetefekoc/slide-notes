package com.slidenotes.app.renderer

import android.graphics.*
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import com.slidenotes.app.model.*
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Decodes and caches slide media bitmaps to avoid repeated decoding during 60/120fps animations.
 */
class SlideBitmapCache(private val media: Map<String, ByteArray>) {
    private val cache = HashMap<String, Bitmap?>()

    fun getBitmap(path: String): Bitmap? {
        if (cache.containsKey(path)) return cache[path]
        val bytes = media[path] ?: return null
        val bmp = try {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (_: Exception) {
            null
        }
        cache[path] = bmp
        return bmp
    }

    fun clear() {
        cache.values.forEach { it?.recycle() }
        cache.clear()
    }
}

/**
 * Hardware-accelerated Android Canvas renderer for Slide models with animation support.
 */
object SlideCanvasRenderer {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    fun drawSlide(
        canvas: Canvas,
        slide: Slide,
        slideWidth: Float,
        slideHeight: Float,
        bitmapCache: SlideBitmapCache,
        animationModeEnabled: Boolean,
        completedStepCount: Int,
        activeStepIndex: Int,
        activeStepProgress: Float
    ) {
        if (slideWidth <= 1f || slideHeight <= 1f) return

        // 1. Background
        drawBackground(canvas, slide.background, slideWidth, slideHeight, bitmapCache)

        // 2. Elements in z-order with animation evaluation
        for (element in slide.elements) {
            val anim = SlideAnimationEngine.evaluateElement(
                elementId = element.id,
                steps = slide.animationSteps,
                animationModeEnabled = animationModeEnabled,
                completedStepCount = completedStepCount,
                activeStepIndex = activeStepIndex,
                activeStepProgress = activeStepProgress
            )
            if (!anim.visible) continue

            val left = (element.left + anim.translateXRatio) * slideWidth
            val top = (element.top + anim.translateYRatio) * slideHeight
            val width = element.width * slideWidth
            val height = element.height * slideHeight
            val cx = left + width / 2f
            val cy = top + height / 2f

            val needsLayer = anim.alpha < 0.995f
            val saveCount = if (needsLayer) {
                canvas.saveLayerAlpha(
                    0f, 0f, slideWidth, slideHeight,
                    (anim.alpha * 255f).roundToInt().coerceIn(0, 255)
                )
            } else {
                canvas.save()
            }

            if (anim.scale != 1f) {
                canvas.scale(anim.scale, anim.scale, cx, cy)
            }
            val totalRot = element.rotationDeg + anim.rotationDeltaDeg
            if (totalRot != 0f) {
                canvas.rotate(totalRot, cx, cy)
            }
            if (element.flipH || element.flipV) {
                canvas.scale(
                    if (element.flipH) -1f else 1f,
                    if (element.flipV) -1f else 1f,
                    cx, cy
                )
            }

            val rect = RectF(left, top, left + width, top + height)
            when (element) {
                is SlideElement.Shape -> drawShape(canvas, element, rect, slideWidth, bitmapCache)
                is SlideElement.Image -> drawImage(canvas, element, rect, bitmapCache)
                is SlideElement.Connector -> drawConnector(canvas, element, rect, slideWidth)
                is SlideElement.Table -> drawTable(canvas, element, rect, slideWidth)
            }

            canvas.restoreToCount(saveCount)
        }
    }

    private fun drawBackground(
        canvas: Canvas,
        bg: SlideBackground,
        w: Float,
        h: Float,
        bitmapCache: SlideBitmapCache
    ) {
        when (bg) {
            is SlideBackground.Solid -> {
                fillPaint.shader = null
                fillPaint.color = bg.color
                canvas.drawRect(0f, 0f, w, h, fillPaint)
            }
            is SlideBackground.Gradient -> {
                val rad = Math.toRadians(bg.angleDeg.toDouble())
                val dx = cos(rad).toFloat() * w / 2f
                val dy = sin(rad).toFloat() * h / 2f
                fillPaint.shader = LinearGradient(
                    w / 2f - dx, h / 2f - dy,
                    w / 2f + dx, h / 2f + dy,
                    bg.startColor, bg.endColor,
                    Shader.TileMode.CLAMP
                )
                canvas.drawRect(0f, 0f, w, h, fillPaint)
                fillPaint.shader = null
            }
            is SlideBackground.Image -> {
                val bmp = bitmapCache.getBitmap(bg.mediaPath)
                if (bmp != null) {
                    canvas.drawBitmap(bmp, null, RectF(0f, 0f, w, h), bitmapPaint)
                } else {
                    fillPaint.shader = null
                    fillPaint.color = Color.WHITE
                    canvas.drawRect(0f, 0f, w, h, fillPaint)
                }
            }
        }
    }

    private fun drawShape(
        canvas: Canvas,
        shape: SlideElement.Shape,
        rect: RectF,
        slideWidth: Float,
        bitmapCache: SlideBitmapCache
    ) {
        val path = buildGeometryPath(shape.geometry, rect)

        // Fill
        when (val fill = shape.fill) {
            is FillStyle.Solid -> {
                fillPaint.shader = null
                fillPaint.color = fill.color
                canvas.drawPath(path, fillPaint)
            }
            is FillStyle.Gradient -> {
                val rad = Math.toRadians(fill.angleDeg.toDouble())
                val cx = rect.centerX()
                val cy = rect.centerY()
                val dx = cos(rad).toFloat() * rect.width() / 2f
                val dy = sin(rad).toFloat() * rect.height() / 2f
                fillPaint.shader = LinearGradient(
                    cx - dx, cy - dy, cx + dx, cy + dy,
                    fill.startColor, fill.endColor, Shader.TileMode.CLAMP
                )
                canvas.drawPath(path, fillPaint)
                fillPaint.shader = null
            }
            is FillStyle.Image -> {
                val bmp = bitmapCache.getBitmap(fill.mediaPath)
                if (bmp != null) {
                    val save = canvas.save()
                    canvas.clipPath(path)
                    canvas.drawBitmap(bmp, null, rect, bitmapPaint)
                    canvas.restoreToCount(save)
                }
            }
            FillStyle.None -> {}
        }

        // Stroke
        shape.stroke?.let { st ->
            strokePaint.color = st.color
            strokePaint.strokeWidth = (st.widthPt * slideWidth / 720f).coerceAtLeast(1f)
            strokePaint.pathEffect = if (st.dashed) DashPathEffect(floatArrayOf(12f, 8f), 0f) else null
            canvas.drawPath(path, strokePaint)
            strokePaint.pathEffect = null
        }

        // Rich Text
        shape.text?.let { richText ->
            drawRichText(canvas, richText, rect, slideWidth)
        }
    }

    private fun drawImage(
        canvas: Canvas,
        image: SlideElement.Image,
        rect: RectF,
        bitmapCache: SlideBitmapCache
    ) {
        val bmp = bitmapCache.getBitmap(image.mediaPath) ?: return
        val src = Rect(
            (bmp.width * image.cropLeft).roundToInt().coerceIn(0, bmp.width - 1),
            (bmp.height * image.cropTop).roundToInt().coerceIn(0, bmp.height - 1),
            (bmp.width * (1f - image.cropRight)).roundToInt().coerceIn(1, bmp.width),
            (bmp.height * (1f - image.cropBottom)).roundToInt().coerceIn(1, bmp.height)
        )
        if (image.cornerRadiusRatio > 0f) {
            val save = canvas.save()
            val radius = min(rect.width(), rect.height()) * image.cornerRadiusRatio
            val clipPath = Path().apply { addRoundRect(rect, radius, radius, Path.Direction.CW) }
            canvas.clipPath(clipPath)
            canvas.drawBitmap(bmp, src, rect, bitmapPaint)
            canvas.restoreToCount(save)
        } else {
            canvas.drawBitmap(bmp, src, rect, bitmapPaint)
        }
    }

    private fun drawConnector(
        canvas: Canvas,
        cxn: SlideElement.Connector,
        rect: RectF,
        slideWidth: Float
    ) {
        strokePaint.color = cxn.stroke.color
        strokePaint.strokeWidth = (cxn.stroke.widthPt * slideWidth / 720f).coerceAtLeast(1.5f)
        strokePaint.pathEffect = if (cxn.stroke.dashed) DashPathEffect(floatArrayOf(12f, 8f), 0f) else null
        canvas.drawLine(rect.left, rect.top, rect.right, rect.bottom, strokePaint)
        strokePaint.pathEffect = null

        val arrowSize = (strokePaint.strokeWidth * 4.5f).coerceIn(8f, 24f)
        if (cxn.hasEndArrow) {
            drawArrowHead(canvas, rect.left, rect.top, rect.right, rect.bottom, arrowSize, cxn.stroke.color)
        }
        if (cxn.hasStartArrow) {
            drawArrowHead(canvas, rect.right, rect.bottom, rect.left, rect.top, arrowSize, cxn.stroke.color)
        }
    }

    private fun drawArrowHead(
        canvas: Canvas,
        fromX: Float, fromY: Float,
        toX: Float, toY: Float,
        size: Float,
        color: Int
    ) {
        val angle = atan2((toY - fromY).toDouble(), (toX - fromX).toDouble())
        val p = Path().apply {
            moveTo(toX, toY)
            lineTo(
                (toX - size * cos(angle - Math.PI / 6)).toFloat(),
                (toY - size * sin(angle - Math.PI / 6)).toFloat()
            )
            lineTo(
                (toX - size * cos(angle + Math.PI / 6)).toFloat(),
                (toY - size * sin(angle + Math.PI / 6)).toFloat()
            )
            close()
        }
        fillPaint.shader = null
        fillPaint.color = color
        canvas.drawPath(p, fillPaint)
    }

    private fun drawTable(
        canvas: Canvas,
        table: SlideElement.Table,
        rect: RectF,
        slideWidth: Float
    ) {
        var curY = rect.top
        for (row in table.rows) {
            val rowH = rect.height() * row.heightRatio
            var curX = rect.left
            var colIdx = 0
            for (cell in row.cells) {
                val span = cell.colSpan.coerceAtLeast(1)
                var cellW = 0f
                for (s in 0 until span) {
                    cellW += rect.width() * (table.colWidths.getOrNull(colIdx + s) ?: (1f / table.colWidths.size.coerceAtLeast(1)))
                }
                val cellRect = RectF(curX, curY, curX + cellW, curY + rowH)
                if (cell.fillColor != null) {
                    fillPaint.shader = null
                    fillPaint.color = cell.fillColor
                    canvas.drawRect(cellRect, fillPaint)
                }
                strokePaint.color = cell.borderColor
                strokePaint.strokeWidth = (slideWidth / 960f).coerceAtLeast(1f)
                canvas.drawRect(cellRect, strokePaint)

                drawRichText(canvas, cell.text, cellRect, slideWidth)

                curX += cellW
                colIdx += span
            }
            curY += rowH
        }
    }

    private fun drawRichText(
        canvas: Canvas,
        richText: RichText,
        rect: RectF,
        slideWidth: Float
    ) {
        if (richText.paragraphs.isEmpty()) return
        val padL = slideWidth * richText.paddingLeftRatio
        val padT = slideWidth * richText.paddingTopRatio
        val padR = slideWidth * richText.paddingRightRatio
        val padB = slideWidth * richText.paddingBottomRatio
        val availW = (rect.width() - padL - padR).roundToInt().coerceAtLeast(16)
        val availH = (rect.height() - padT - padB).coerceAtLeast(8f)

        // PowerPoint standard 10in = 720pt width -> scale factor from pt to current slideWidth px
        val ptScale = slideWidth / 720f

        val layouts = mutableListOf<Pair<StaticLayout, Float>>()
        var totalHeight = 0f

        for (para in richText.paragraphs) {
            val ssb = SpannableStringBuilder()
            val indentPx = (para.level * 14f * ptScale).roundToInt()

            if (!para.bullet.isNullOrEmpty() && para.runs.isNotEmpty()) {
                val firstRun = para.runs.first()
                val start = ssb.length
                ssb.append(para.bullet).append(" ")
                val end = ssb.length
                ssb.setSpan(
                    AbsoluteSizeSpan((firstRun.fontSizePt * ptScale).roundToInt().coerceAtLeast(8), false),
                    start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                ssb.setSpan(ForegroundColorSpan(firstRun.color), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }

            for (run in para.runs) {
                val start = ssb.length
                ssb.append(run.text)
                val end = ssb.length
                if (end > start) {
                    val sizePx = (run.fontSizePt * ptScale).roundToInt().coerceAtLeast(8)
                    ssb.setSpan(AbsoluteSizeSpan(sizePx, false), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    ssb.setSpan(ForegroundColorSpan(run.color), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    val style = when {
                        run.bold && run.italic -> Typeface.BOLD_ITALIC
                        run.bold -> Typeface.BOLD
                        run.italic -> Typeface.ITALIC
                        else -> Typeface.NORMAL
                    }
                    if (style != Typeface.NORMAL) {
                        ssb.setSpan(StyleSpan(style), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    if (run.underline) {
                        ssb.setSpan(UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    if (run.strikethrough) {
                        ssb.setSpan(StrikethroughSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
            }

            if (ssb.isEmpty()) {
                totalHeight += 10f * ptScale
                continue
            }

            val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = 16f * ptScale
                color = ColorUtil.DARK_TEXT
            }
            val align = when (para.alignment) {
                TextAlign.CENTER -> Layout.Alignment.ALIGN_CENTER
                TextAlign.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
                else -> Layout.Alignment.ALIGN_NORMAL
            }
            val paraWidth = (availW - indentPx).coerceAtLeast(16)
            val sl = StaticLayout.Builder.obtain(ssb, 0, ssb.length, tp, paraWidth)
                .setAlignment(align)
                .setLineSpacing(0f, para.lineSpacingMultiplier)
                .setIncludePad(false)
                .build()

            layouts.add(sl to indentPx.toFloat())
            totalHeight += sl.height + (para.spaceAfterPt * ptScale)
        }

        val startY = when (richText.verticalAlign) {
            VerticalAlign.MIDDLE -> rect.top + padT + ((availH - totalHeight) / 2f).coerceAtLeast(0f)
            VerticalAlign.BOTTOM -> rect.top + padT + (availH - totalHeight).coerceAtLeast(0f)
            VerticalAlign.TOP -> rect.top + padT
        }

        val save = canvas.save()
        canvas.clipRect(rect)
        var y = startY
        for ((sl, indentPx) in layouts) {
            canvas.save()
            canvas.translate(rect.left + padL + indentPx, y)
            sl.draw(canvas)
            canvas.restore()
            y += sl.height + (4f * ptScale)
        }
        canvas.restoreToCount(save)
    }

    private fun buildGeometryPath(geometry: ShapeGeometry, rect: RectF): Path {
        val path = Path()
        when (geometry) {
            ShapeGeometry.RECT -> path.addRect(rect, Path.Direction.CW)
            ShapeGeometry.ROUND_RECT -> {
                val r = min(rect.width(), rect.height()) * 0.14f
                path.addRoundRect(rect, r, r, Path.Direction.CW)
            }
            ShapeGeometry.ELLIPSE -> path.addOval(rect, Path.Direction.CW)
            ShapeGeometry.TRIANGLE -> {
                path.moveTo(rect.centerX(), rect.top)
                path.lineTo(rect.right, rect.bottom)
                path.lineTo(rect.left, rect.bottom)
                path.close()
            }
            ShapeGeometry.DIAMOND -> {
                path.moveTo(rect.centerX(), rect.top)
                path.lineTo(rect.right, rect.centerY())
                path.lineTo(rect.centerX(), rect.bottom)
                path.lineTo(rect.left, rect.centerY())
                path.close()
            }
            ShapeGeometry.RIGHT_ARROW -> {
                val headX = rect.left + rect.width() * 0.65f
                val bodyTop = rect.top + rect.height() * 0.25f
                val bodyBot = rect.bottom - rect.height() * 0.25f
                path.moveTo(rect.left, bodyTop)
                path.lineTo(headX, bodyTop)
                path.lineTo(headX, rect.top)
                path.lineTo(rect.right, rect.centerY())
                path.lineTo(headX, rect.bottom)
                path.lineTo(headX, bodyBot)
                path.lineTo(rect.left, bodyBot)
                path.close()
            }
            ShapeGeometry.LEFT_ARROW -> {
                val headX = rect.left + rect.width() * 0.35f
                val bodyTop = rect.top + rect.height() * 0.25f
                val bodyBot = rect.bottom - rect.height() * 0.25f
                path.moveTo(rect.right, bodyTop)
                path.lineTo(headX, bodyTop)
                path.lineTo(headX, rect.top)
                path.lineTo(rect.left, rect.centerY())
                path.lineTo(headX, rect.bottom)
                path.lineTo(headX, bodyBot)
                path.lineTo(rect.right, bodyBot)
                path.close()
            }
            ShapeGeometry.UP_ARROW -> {
                val headY = rect.top + rect.height() * 0.35f
                val bodyL = rect.left + rect.width() * 0.25f
                val bodyR = rect.right - rect.width() * 0.25f
                path.moveTo(bodyL, rect.bottom)
                path.lineTo(bodyL, headY)
                path.lineTo(rect.left, headY)
                path.lineTo(rect.centerX(), rect.top)
                path.lineTo(rect.right, headY)
                path.lineTo(bodyR, headY)
                path.lineTo(bodyR, rect.bottom)
                path.close()
            }
            ShapeGeometry.DOWN_ARROW -> {
                val headY = rect.top + rect.height() * 0.65f
                val bodyL = rect.left + rect.width() * 0.25f
                val bodyR = rect.right - rect.width() * 0.25f
                path.moveTo(bodyL, rect.top)
                path.lineTo(bodyL, headY)
                path.lineTo(rect.left, headY)
                path.lineTo(rect.centerX(), rect.bottom)
                path.lineTo(rect.right, headY)
                path.lineTo(bodyR, headY)
                path.lineTo(bodyR, rect.top)
                path.close()
            }
            ShapeGeometry.STAR -> {
                val cx = rect.centerX()
                val cy = rect.centerY()
                val outerR = min(rect.width(), rect.height()) / 2f
                val innerR = outerR * 0.42f
                for (i in 0 until 10) {
                    val r = if (i % 2 == 0) outerR else innerR
                    val ang = Math.toRadians((i * 36 - 90).toDouble())
                    val px = cx + (r * cos(ang)).toFloat()
                    val py = cy + (r * sin(ang)).toFloat()
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                path.close()
            }
            ShapeGeometry.LINE -> {
                path.moveTo(rect.left, rect.top)
                path.lineTo(rect.right, rect.bottom)
            }
        }
        return path
    }
}
