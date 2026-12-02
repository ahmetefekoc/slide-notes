package com.slidenotes.app.renderer

import android.graphics.*
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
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
import android.util.LruCache
import com.slidenotes.app.model.*
import java.io.File
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Decodes and caches slide media bitmaps AND renders native Android PDF pages on demand
 * via android.graphics.pdf.PdfRenderer (native PDFium).
 */
class SlideBitmapCache(
    private val media: Map<String, ByteArray>,
    pdfCachePath: String? = null
) {
    private val cache = LruCache<String, Bitmap>(24)
    private var pdfFd: ParcelFileDescriptor? = null
    private var pdfRenderer: PdfRenderer? = null

    init {
        if (!pdfCachePath.isNullOrBlank()) {
            try {
                val file = File(pdfCachePath)
                if (file.exists()) {
                    pdfFd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                    pdfRenderer = pdfFd?.let { PdfRenderer(it) }
                }
            } catch (_: Exception) {
            }
        }
    }

    fun getBitmap(path: String): Bitmap? {
        cache.get(path)?.let { if (!it.isRecycled) return it }

        if (path.startsWith("pdf://page/")) {
            val pageIdx = path.removePrefix("pdf://page/").toIntOrNull() ?: return null
            val bmp = renderPdfPage(pageIdx) ?: return null
            cache.put(path, bmp)
            return bmp
        }

        val bytes = media[path] ?: return null
        val bmp = try {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (_: Exception) {
            null
        }
        if (bmp != null) {
            cache.put(path, bmp)
        }
        return bmp
    }

    @Synchronized
    private fun renderPdfPage(pageIndex: Int): Bitmap? {
        val renderer = pdfRenderer ?: return null
        if (pageIndex < 0 || pageIndex >= renderer.pageCount) return null
        return try {
            renderer.openPage(pageIndex).use { page ->
                // Render at crisp high-DPI (~2160px on longest side) for sharp zooming
                val maxDim = 2160f
                val scale = (maxDim / maxOf(page.width, page.height).coerceAtLeast(1)).coerceIn(1.5f, 3.5f)
                val outW = (page.width * scale).roundToInt().coerceAtLeast(1)
                val outH = (page.height * scale).roundToInt().coerceAtLeast(1)
                val bitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                canvas.drawColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bitmap
            }
        } catch (_: Exception) {
            null
        }
    }

    fun clear() {
        cache.evictAll()
        try {
            pdfRenderer?.close()
        } catch (_: Exception) {
        }
        try {
            pdfFd?.close()
        } catch (_: Exception) {
        }
        pdfRenderer = null
        pdfFd = null
    }
}

/**
 * Hardware-accelerated Android Canvas renderer for Slide models (PPTX, PPT, PDF) with animation support.
 */
object SlideCanvasRenderer {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val templateLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xFFD5DCE6.toInt()
    }
    private val templateMarginPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xFFFCA5A5.toInt()
    }
    private val templateDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFF94A3B8.toInt()
    }

    /**
     * Renders a crisp thumbnail Bitmap of a slide/PDF page (including user-added images!)
     * for visual previews in the slide drawer and Home cover cards.
     */
    fun renderThumbnail(
        slide: Slide,
        aspectRatio: Float,
        slideWidthPt: Float,
        bitmapCache: SlideBitmapCache,
        thumbWidthPx: Int = 300,
        userImages: List<UserImageOverlay> = emptyList()
    ): Bitmap {
        val safeAspect = aspectRatio.coerceIn(0.4f, 2.5f)
        val w = thumbWidthPx.coerceIn(120, 480)
        val h = (w / safeAspect).roundToInt().coerceIn(80, 480)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val logicalW = 1280f
        val logicalH = logicalW / safeAspect
        canvas.save()
        canvas.scale(w.toFloat() / logicalW, h.toFloat() / logicalH)
        drawSlide(
            canvas = canvas,
            slide = slide,
            slideWidth = logicalW,
            slideHeight = logicalH,
            slideWidthPt = slideWidthPt,
            bitmapCache = bitmapCache,
            animationModeEnabled = false,
            completedStepCount = slide.animationSteps.size,
            activeStepIndex = -1,
            activeStepProgress = 1f
        )
        canvas.restore()

        // Draw user-inserted images directly onto the thumbnail preview
        for (img in userImages) {
            try {
                val imgBmp = BitmapFactory.decodeFile(img.filePath) ?: continue
                val dst = RectF(
                    img.left * w,
                    img.top * h,
                    (img.left + img.width) * w,
                    (img.top + img.height) * h
                )
                canvas.drawBitmap(imgBmp, null, dst, bitmapPaint)
                imgBmp.recycle()
            } catch (_: Exception) {
            }
        }
        return bmp
    }

    fun drawSlide(
        canvas: Canvas,
        slide: Slide,
        slideWidth: Float,
        slideHeight: Float,
        slideWidthPt: Float,
        bitmapCache: SlideBitmapCache,
        animationModeEnabled: Boolean,
        completedStepCount: Int,
        activeStepIndex: Int,
        activeStepProgress: Float
    ) {
        if (slideWidth <= 1f || slideHeight <= 1f) return
        val safeWidthPt = slideWidthPt.coerceIn(360f, 2000f)

        // 1. Background (includes PDF page bitmaps!)
        drawBackground(canvas, slide.background, slideWidth, slideHeight, bitmapCache)

        // 1.5 Page Template (Lined / Grid / Dotted)
        if (slide.pageTemplate != PageTemplate.BLANK) {
            drawPageTemplate(canvas, slide.pageTemplate, slideWidth, slideHeight)
        }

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
                is SlideElement.Shape -> drawShape(canvas, element, rect, slideWidth, safeWidthPt, bitmapCache)
                is SlideElement.Image -> drawImage(canvas, element, rect, bitmapCache)
                is SlideElement.Connector -> drawConnector(canvas, element, rect, slideWidth, safeWidthPt)
                is SlideElement.Table -> drawTable(canvas, element, rect, slideWidth, safeWidthPt)
            }

            canvas.restoreToCount(saveCount)
        }
    }

    private fun drawPageTemplate(
        canvas: Canvas,
        template: PageTemplate,
        w: Float,
        h: Float
    ) {
        val lineStroke = (w / 1100f).coerceIn(1f, 2.5f)
        templateLinePaint.strokeWidth = lineStroke
        templateMarginPaint.strokeWidth = lineStroke * 1.15f

        when (template) {
            PageTemplate.BLANK -> return
            PageTemplate.LINED_NARROW, PageTemplate.LINED_MEDIUM, PageTemplate.LINED_WIDE -> {
                val spacing = when (template) {
                    PageTemplate.LINED_NARROW -> w * 0.032f
                    PageTemplate.LINED_MEDIUM -> w * 0.046f
                    else -> w * 0.064f
                }
                val topMargin = h * 0.07f
                var y = topMargin
                while (y < h - spacing * 0.4f) {
                    canvas.drawLine(0f, y, w, y, templateLinePaint)
                    y += spacing
                }
                // Classic subtle notebook vertical margin line
                val marginX = w * 0.095f
                canvas.drawLine(marginX, 0f, marginX, h, templateMarginPaint)
            }
            PageTemplate.GRID_NARROW, PageTemplate.GRID_MEDIUM, PageTemplate.GRID_WIDE -> {
                val cell = when (template) {
                    PageTemplate.GRID_NARROW -> w * 0.026f
                    PageTemplate.GRID_MEDIUM -> w * 0.040f
                    else -> w * 0.058f
                }
                var x = cell
                while (x < w) {
                    canvas.drawLine(x, 0f, x, h, templateLinePaint)
                    x += cell
                }
                var y = cell
                while (y < h) {
                    canvas.drawLine(0f, y, w, y, templateLinePaint)
                    y += cell
                }
            }
            PageTemplate.DOTTED -> {
                val step = w * 0.036f
                val dotRadius = (w / 620f).coerceIn(1.4f, 3.2f)
                var y = step
                while (y < h - step * 0.3f) {
                    var x = step
                    while (x < w - step * 0.3f) {
                        canvas.drawCircle(x, y, dotRadius, templateDotPaint)
                        x += step
                    }
                    y += step
                }
            }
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
        slideWidthPt: Float,
        bitmapCache: SlideBitmapCache
    ) {
        val path = buildGeometryPath(shape.geometry, rect)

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

        shape.stroke?.let { st ->
            strokePaint.color = st.color
            strokePaint.strokeWidth = (st.widthPt * slideWidth / slideWidthPt).coerceAtLeast(1f)
            strokePaint.pathEffect = if (st.dashed) DashPathEffect(floatArrayOf(12f, 8f), 0f) else null
            canvas.drawPath(path, strokePaint)
            strokePaint.pathEffect = null
        }

        shape.text?.let { richText ->
            drawRichText(canvas, richText, rect, slideWidth, slideWidthPt)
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
        slideWidth: Float,
        slideWidthPt: Float
    ) {
        strokePaint.color = cxn.stroke.color
        strokePaint.strokeWidth = (cxn.stroke.widthPt * slideWidth / slideWidthPt).coerceAtLeast(1.5f)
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
        slideWidth: Float,
        slideWidthPt: Float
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
                strokePaint.strokeWidth = (slideWidth / slideWidthPt).coerceAtLeast(1f)
                canvas.drawRect(cellRect, strokePaint)

                drawRichText(canvas, cell.text, cellRect, slideWidth, slideWidthPt)

                curX += cellW
                colIdx += span
            }
            curY += rowH
        }
    }

    private data class MeasuredParagraph(
        val layout: StaticLayout?,
        val indentPx: Float,
        val spaceBeforePx: Float,
        val spaceAfterPx: Float,
        val emptyHeightPx: Float
    )

    private fun buildParagraphLayouts(
        richText: RichText,
        availW: Int,
        ptScale: Float
    ): Pair<List<MeasuredParagraph>, Float> {
        val result = mutableListOf<MeasuredParagraph>()
        var totalHeight = 0f

        for (para in richText.paragraphs) {
            val spcBef = para.spaceBeforePt * ptScale
            val spcAft = para.spaceAfterPt * ptScale

            val ssb = SpannableStringBuilder()
            val indentPx = (para.level * 14f * ptScale).roundToInt()

            if (!para.bullet.isNullOrEmpty() && para.runs.isNotEmpty()) {
                val firstRun = para.runs.first()
                val start = ssb.length
                ssb.append(para.bullet).append(" ")
                val end = ssb.length
                ssb.setSpan(
                    AbsoluteSizeSpan((firstRun.fontSizePt * ptScale).roundToInt().coerceAtLeast(6), false),
                    start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                ssb.setSpan(ForegroundColorSpan(firstRun.color), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }

            for (run in para.runs) {
                val start = ssb.length
                ssb.append(run.text)
                val end = ssb.length
                if (end > start) {
                    val sizePx = (run.fontSizePt * ptScale).roundToInt().coerceAtLeast(6)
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
                val emptyH = 8f * ptScale
                result.add(MeasuredParagraph(null, 0f, spcBef, 0f, emptyH))
                totalHeight += spcBef + emptyH
                continue
            }

            val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = 14f * ptScale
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

            result.add(MeasuredParagraph(sl, indentPx.toFloat(), spcBef, spcAft, 0f))
            totalHeight += spcBef + sl.height + spcAft
        }

        return result to totalHeight
    }

    private fun drawRichText(
        canvas: Canvas,
        richText: RichText,
        rect: RectF,
        slideWidth: Float,
        slideWidthPt: Float
    ) {
        if (richText.paragraphs.isEmpty()) return
        val padL = slideWidth * richText.paddingLeftRatio
        val padT = slideWidth * richText.paddingTopRatio
        val padR = slideWidth * richText.paddingRightRatio
        val padB = slideWidth * richText.paddingBottomRatio
        val availW = (rect.width() - padL - padR).roundToInt().coerceAtLeast(16)
        val availH = (rect.height() - padT - padB).coerceAtLeast(8f)

        // Exact typographic pt -> slide canvas px scale
        var effectivePtScale = slideWidth / slideWidthPt
        var (measured, totalHeight) = buildParagraphLayouts(richText, availW, effectivePtScale)

        // Automatic shrink-to-fit if text overflows its bounding shape (prevents overlapping/clipping!)
        var shrinkAttempts = 0
        while (totalHeight > availH * 1.03f && shrinkAttempts < 3) {
            val ratio = (availH / totalHeight).coerceIn(0.60f, 0.92f)
            effectivePtScale *= ratio
            val next = buildParagraphLayouts(richText, availW, effectivePtScale)
            measured = next.first
            totalHeight = next.second
            shrinkAttempts++
        }

        val startY = when (richText.verticalAlign) {
            VerticalAlign.MIDDLE -> rect.top + padT + ((availH - totalHeight) / 2f).coerceAtLeast(0f)
            VerticalAlign.BOTTOM -> rect.top + padT + (availH - totalHeight).coerceAtLeast(0f)
            VerticalAlign.TOP -> rect.top + padT
        }

        val save = canvas.save()
        canvas.clipRect(rect)
        var y = startY
        for (mp in measured) {
            y += mp.spaceBeforePx
            val sl = mp.layout
            if (sl != null) {
                canvas.save()
                canvas.translate(rect.left + padL + mp.indentPx, y)
                sl.draw(canvas)
                canvas.restore()
                y += sl.height + mp.spaceAfterPx
            } else {
                y += mp.emptyHeightPx
            }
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
