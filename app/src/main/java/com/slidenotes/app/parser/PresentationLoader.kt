package com.slidenotes.app.parser

import com.slidenotes.app.model.*
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.security.MessageDigest

/**
 * Unified presentation loader supporting .pptx (OOXML ZIP) and .ppt (OLE2 binary),
 * plus a built-in interactive demo deck with animations for quick testing.
 */
object PresentationLoader {

    fun load(
        inputStream: InputStream,
        fileName: String,
        sourceUri: String
    ): Presentation {
        val bytes = inputStream.readBytes()
        val docId = sha256Short(bytes)
        val cleanTitle = fileName.substringBeforeLast('.').ifBlank { "Sunum" }

        return when {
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
                "Desteklenmeyen dosya formatı. Lütfen .pptx veya .ppt dosyası seçin."
            )
        }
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
