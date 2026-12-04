package com.slidenotes.app.parser

import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.slidenotes.app.model.*
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/**
 * Unified document loader supporting .pptx (OOXML ZIP), .ppt (OLE2 binary), and .pdf (native Android PdfRenderer),
 * plus a built-in interactive demo deck with animations for quick testing.
 */
object PresentationLoader {

    fun load(
        inputStream: InputStream,
        fileName: String,
        sourceUri: String,
        pdfCacheDir: File? = null
    ): Presentation {
        val bytes = inputStream.readBytes()
        return loadFromBytes(
            bytes = bytes,
            fileName = fileName,
            sourceUri = sourceUri,
            pdfCacheDir = pdfCacheDir
        )
    }

    fun loadFromBytes(
        bytes: ByteArray,
        fileName: String,
        sourceUri: String,
        pdfCacheDir: File? = null,
        existingPdfFile: File? = null,
        overrideTitle: String? = null,
        overrideDocumentId: String? = null
    ): Presentation {
        val docId = overrideDocumentId?.takeIf { it.isNotBlank() } ?: sha256Short(bytes)
        val cleanTitle = overrideTitle?.takeIf { it.isNotBlank() }
            ?: fileName.substringBeforeLast('.').ifBlank { "Belge" }

        return when {
            isPdf(bytes) -> loadPdf(bytes, docId, cleanTitle, sourceUri, pdfCacheDir, existingPdfFile)
            isZip(bytes) -> PptxParser.parse(
                inputStream = ByteArrayInputStream(bytes),
                documentId = docId,
                title = cleanTitle,
                sourceUri = sourceUri
            )
            PptBinaryParser.isOle2(bytes) -> PptBinaryParser.parse(
                inputStream = ByteArrayInputStream(bytes),
                documentId = docId,
                title = cleanTitle,
                sourceUri = sourceUri
            )
            else -> throw IllegalArgumentException(
                "Desteklenmeyen dosya formatı. Lütfen .pptx, .ppt veya .pdf dosyası seçin."
            )
        }
    }

    fun loadFromFile(
        file: File,
        displayTitle: String,
        sourceUri: String,
        pdfCacheDir: File? = null,
        overrideDocumentId: String? = null
    ): Presentation {
        val bytes = file.readBytes()
        val existingPdf = if (isPdf(bytes)) file else null
        return loadFromBytes(
            bytes = bytes,
            fileName = file.name,
            sourceUri = sourceUri,
            pdfCacheDir = pdfCacheDir,
            existingPdfFile = existingPdf,
            overrideTitle = displayTitle,
            overrideDocumentId = overrideDocumentId
        )
    }

    private fun loadPdf(
        bytes: ByteArray,
        docId: String,
        title: String,
        sourceUri: String,
        pdfCacheDir: File?,
        existingPdfFile: File? = null
    ): Presentation {
        val pdfFile = if (existingPdfFile != null && existingPdfFile.exists() && existingPdfFile.length() == bytes.size.toLong()) {
            existingPdfFile
        } else {
            val dir = pdfCacheDir ?: throw IllegalStateException("PDF önbellek klasörü bulunamadı.")
            dir.mkdirs()
            val cachedFile = File(dir, "$docId.pdf")
            if (!cachedFile.exists() || cachedFile.length() != bytes.size.toLong()) {
                cachedFile.writeBytes(bytes)
            }
            cachedFile
        }

        var firstWidth = 595f
        var firstHeight = 842f
        val pageCount: Int
        ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                pageCount = renderer.pageCount
                if (pageCount > 0) {
                    renderer.openPage(0).use { p ->
                        firstWidth = p.width.toFloat().coerceAtLeast(100f)
                        firstHeight = p.height.toFloat().coerceAtLeast(100f)
                    }
                }
            }
        }

        val slides = (0 until pageCount).map { idx ->
            Slide(
                index = idx,
                title = "Sayfa ${idx + 1}",
                background = SlideBackground.Image("pdf://page/$idx")
            )
        }

        return Presentation(
            id = docId,
            title = title,
            sourceUri = sourceUri,
            format = PresentationFormat.PDF,
            slideWidthPx = firstWidth,
            slideHeightPx = firstHeight,
            slideWidthPt = firstWidth,
            slides = slides,
            pdfCachePath = pdfFile.absolutePath
        )
    }

    private fun isPdf(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        // Allow optional leading whitespace/BOM before %PDF
        val limit = minOf(bytes.size - 4, 64)
        for (i in 0..limit) {
            if (bytes[i] == 0x25.toByte() &&
                bytes[i + 1] == 0x50.toByte() &&
                bytes[i + 2] == 0x44.toByte() &&
                bytes[i + 3] == 0x46.toByte()
            ) {
                return true
            }
        }
        return false
    }

    private fun isZip(bytes: ByteArray): Boolean {
        return bytes.size >= 4 &&
            bytes[0] == 0x50.toByte() &&
            bytes[1] == 0x4B.toByte() &&
            bytes[2] == 0x03.toByte() &&
            bytes[3] == 0x04.toByte()
    }

    private fun sha256Short(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }

    /**
     * Creates a standalone blank notebook (with N pages, Portrait/Landscape orientation, & per-page templates).
     */
    fun createBlankNotebook(
        documentId: String,
        title: String,
        pageCount: Int = 1,
        defaultTemplate: PageTemplate = PageTemplate.BLANK,
        pageTemplates: Map<Int, PageTemplate> = emptyMap(),
        orientation: PageOrientation = PageOrientation.PORTRAIT
    ): Presentation {
        val count = pageCount.coerceAtLeast(1)
        val slides = (0 until count).map { idx ->
            Slide(
                index = idx,
                title = "Sayfa ${idx + 1}",
                background = SlideBackground.Solid(ColorUtil.WHITE),
                pageTemplate = pageTemplates[idx] ?: defaultTemplate
            )
        }
        val isLandscape = orientation == PageOrientation.LANDSCAPE
        return Presentation(
            id = documentId,
            title = title,
            sourceUri = "blank://$documentId",
            format = PresentationFormat.NOTE,
            slideWidthPx = if (isLandscape) 1280f else 960f,
            slideHeightPx = if (isLandscape) 720f else 1280f,
            slideWidthPt = if (isLandscape) 960f else 720f,
            slides = slides
        )
    }

    /**
     * Built-in sample deck demonstrating animations + S Pen / highlighter annotating.
     */
    fun createDemoPresentation(): Presentation {
        val slide1 = Slide(
            index = 0,
            title = "SlideNotes'a Hoş Geldiniz",
            background = SlideBackground.Gradient(
                startColor = 0xFF0F172A.toInt(),
                endColor = 0xFF1E3A5F.toInt(),
                angleDeg = 135f
            ),
            transition = SlideTransition.Fade(350),
            elements = listOf(
                SlideElement.Shape(
                    id = "demo_1_title",
                    left = 0.08f,
                    top = 0.16f,
                    width = 0.84f,
                    height = 0.22f,
                    text = RichText(
                        paragraphs = listOf(
                            TextParagraph(
                                runs = listOf(
                                    TextRun(
                                        text = "SlideNotes — Sunum & Kalem",
                                        fontSizePt = 36f,
                                        color = ColorUtil.WHITE,
                                        bold = true
                                    )
                                ),
                                alignment = TextAlign.CENTER
                            )
                        ),
                        verticalAlign = VerticalAlign.MIDDLE
                    ),
                    placeholderType = "title"
                ),
                SlideElement.Shape(
                    id = "demo_1_sub",
                    left = 0.14f,
                    top = 0.42f,
                    width = 0.72f,
                    height = 0.16f,
                    geometry = ShapeGeometry.ROUND_RECT,
                    fill = FillStyle.Solid(0x3338BDF8),
                    stroke = StrokeStyle(color = 0xFF38BDF8.toInt(), widthPt = 1.5f),
                    text = RichText(
                        paragraphs = listOf(
                            TextParagraph(
                                runs = listOf(
                                    TextRun(
                                        text = "PPTX / PPT dosyalarını PDF'e çevirmeden açın, animasyonları oynatın ve S Pen ile not alın.",
                                        fontSizePt = 18f,
                                        color = 0xFFE2E8F0.toInt()
                                    )
                                ),
                                alignment = TextAlign.CENTER
                            )
                        ),
                        verticalAlign = VerticalAlign.MIDDLE
                    )
                ),
                SlideElement.Shape(
                    id = "demo_1_hint",
                    left = 0.20f,
                    top = 0.68f,
                    width = 0.60f,
                    height = 0.14f,
                    geometry = ShapeGeometry.ROUND_RECT,
                    fill = FillStyle.Solid(0xFFF97316.toInt()),
                    text = RichText(
                        paragraphs = listOf(
                            TextParagraph(
                                runs = listOf(
                                    TextRun(
                                        text = "Animasyonu oynatmak için sağ alttaki İleri butonuna dokunun →",
                                        fontSizePt = 15f,
                                        color = ColorUtil.WHITE,
                                        bold = true
                                    )
                                ),
                                alignment = TextAlign.CENTER
                            )
                        ),
                        verticalAlign = VerticalAlign.MIDDLE
                    )
                )
            ),
            animationSteps = listOf(
                AnimationStep(
                    stepIndex = 0,
                    effects = listOf(
                        AnimationEffect(
                            targetElementId = "demo_1_sub",
                            animClass = AnimationClass.ENTRANCE,
                            type = AnimationType.FLOAT_IN,
                            direction = AnimationDirection.BOTTOM,
                            durationMs = 500
                        )
                    )
                ),
                AnimationStep(
                    stepIndex = 1,
                    effects = listOf(
                        AnimationEffect(
                            targetElementId = "demo_1_hint",
                            animClass = AnimationClass.ENTRANCE,
                            type = AnimationType.ZOOM,
                            durationMs = 450
                        )
                    )
                )
            )
        )

        val slide2 = Slide(
            index = 1,
            title = "Kalem, Fosforlu Kalem ve Animasyonlar",
            background = SlideBackground.Solid(0xFFF8FAFC.toInt()),
            transition = SlideTransition.Push(AnimationDirection.LEFT, 380),
            elements = listOf(
                SlideElement.Shape(
                    id = "demo_2_hdr",
                    left = 0.06f,
                    top = 0.06f,
                    width = 0.88f,
                    height = 0.14f,
                    text = RichText(
                        paragraphs = listOf(
                            TextParagraph(
                                runs = listOf(
                                    TextRun(
                                        text = "Bu Slaytta Deneyebilecekleriniz",
                                        fontSizePt = 28f,
                                        color = 0xFF0F172A.toInt(),
                                        bold = true
                                    )
                                )
                            )
                        )
                    ),
                    placeholderType = "title"
                ),
                SlideElement.Shape(
                    id = "demo_2_card1",
                    left = 0.06f,
                    top = 0.25f,
                    width = 0.42f,
                    height = 0.28f,
                    geometry = ShapeGeometry.ROUND_RECT,
                    fill = FillStyle.Solid(0xFFDBEAFE.toInt()),
                    stroke = StrokeStyle(color = 0xFF3B82F6.toInt(), widthPt = 1.5f),
                    text = RichText(
                        paragraphs = listOf(
                            TextParagraph(
                                runs = listOf(
                                    TextRun("1. S Pen & Avuç İçi Reddi", 18f, 0xFF1E3A8A.toInt(), bold = true)
                                )
                            ),
                            TextParagraph(
                                runs = listOf(
                                    TextRun("S Pen ile basınç hassasiyetli yazın, yan tuşa basılı tutup anında silin.", 14f, 0xFF1E40AF.toInt())
                                )
                            )
                        )
                    )
                ),
                SlideElement.Shape(
                    id = "demo_2_card2",
                    left = 0.52f,
                    top = 0.25f,
                    width = 0.42f,
                    height = 0.28f,
                    geometry = ShapeGeometry.ROUND_RECT,
                    fill = FillStyle.Solid(0xFFFEF3C7.toInt()),
                    stroke = StrokeStyle(color = 0xFFF59E0B.toInt(), widthPt = 1.5f),
                    text = RichText(
                        paragraphs = listOf(
                            TextParagraph(
                                runs = listOf(
                                    TextRun("2. Fosforlu Kalem", 18f, 0xFF78350F.toInt(), bold = true)
                                )
                            ),
                            TextParagraph(
                                runs = listOf(
                                    TextRun("Metinlerin üstünü kapatmadan şeffaf fosforlu çizim yapın.", 14f, 0xFF92400E.toInt())
                                )
                            )
                        )
                    )
                ),
                SlideElement.Shape(
                    id = "demo_2_card3",
                    left = 0.06f,
                    top = 0.58f,
                    width = 0.88f,
                    height = 0.28f,
                    geometry = ShapeGeometry.ROUND_RECT,
                    fill = FillStyle.Solid(0xFFDCFCE7.toInt()),
                    stroke = StrokeStyle(color = 0xFF22C55E.toInt(), widthPt = 1.5f),
                    text = RichText(
                        paragraphs = listOf(
                            TextParagraph(
                                runs = listOf(
                                    TextRun("3. Otomatik Not Kaydı & Animasyonlar", 18f, 0xFF14532D.toInt(), bold = true)
                                )
                            ),
                            TextParagraph(
                                runs = listOf(
                                    TextRun("Her slayttaki çizimleriniz otomatik kaydedilir; sunumu tekrar açtığınızda aynen geri gelir.", 14f, 0xFF166534.toInt())
                                )
                            )
                        )
                    )
                )
            ),
            animationSteps = listOf(
                AnimationStep(
                    0,
                    listOf(AnimationEffect("demo_2_card1", AnimationClass.ENTRANCE, AnimationType.FLY_IN, AnimationDirection.LEFT, 450))
                ),
                AnimationStep(
                    1,
                    listOf(AnimationEffect("demo_2_card2", AnimationClass.ENTRANCE, AnimationType.FLY_IN, AnimationDirection.RIGHT, 450))
                ),
                AnimationStep(
                    2,
                    listOf(AnimationEffect("demo_2_card3", AnimationClass.ENTRANCE, AnimationType.FLOAT_IN, AnimationDirection.BOTTOM, 500))
                ),
                AnimationStep(
                    3,
                    listOf(AnimationEffect("demo_2_card3", AnimationClass.EMPHASIS, AnimationType.PULSE, durationMs = 500))
                )
            )
        )

        return Presentation(
            id = "builtin_demo_v1",
            title = "Örnek Sunum (Animasyonlu)",
            sourceUri = "demo://builtin",
            format = PresentationFormat.PPTX,
            slideWidthPx = 960f,
            slideHeightPx = 540f,
            slides = listOf(slide1, slide2)
        )
    }
}
