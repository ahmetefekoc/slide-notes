package com.slidenotes.app.parser

import com.slidenotes.app.model.*
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset

/**
 * Android-safe, pure-Kotlin OLE2 Compound File Binary (CFB) + PowerPoint 97-2003 (.ppt) parser
 * implementing the [MS-PPT] binary structure:
 * - CurrentUserAtom -> UserEditAtom chain -> PersistDirectoryAtom (handles incremental saves!)
 * - DocumentContainer -> DocumentAtom (exact slide size / aspect ratio) + BStoreContainer (BSE -> Pictures & inline BLIPs)
 * - SlideListWithText (instance 0) -> ordered SlidePersistAtom list for ALL slides (even 300+ slide decks!)
 * - Per-slide SlideContainer (1006) -> ColorSchemeAtom (2032) + PPDrawing -> Escher SpContainer:
 *     - Sp (0xF00A) for real shape geometry & background detection (fBackground)
 *     - ClientAnchor (0xF010) for exact shape/image bounds
 *     - Opt (0xF00B) for exact BLIP picture index (pib = 0x0104), fill color, & line/stroke
 *     - ClientTextbox (0xF00D) for textbox text + StyleTextPropAtom (4001) font size, bold, italic, underline, color, alignment
 */
object PptBinaryParser {

    private val OLE2_MAGIC = byteArrayOf(
        0xD0.toByte(), 0xCF.toByte(), 0x11.toByte(), 0xE0.toByte(),
        0xA1.toByte(), 0xB1.toByte(), 0x1A.toByte(), 0xE1.toByte()
    )

    private const val FREE_SECTOR = -1

    // PowerPoint binary record types ([MS-PPT])
    private const val RT_DOCUMENT = 1000
    private const val RT_DOCUMENT_ATOM = 1001
    private const val RT_SLIDE = 1006
    private const val RT_MAIN_MASTER = 1016
    private const val RT_SLIDE_PERSIST_ATOM = 1011
    private const val RT_DRAWING_GROUP = 1035
    private const val RT_DRAWING = 1036
    private const val RT_COLOR_SCHEME_ATOM = 2032
    private const val RT_TEXT_HEADER_ATOM = 3999
    private const val RT_TEXT_CHARS_ATOM = 4000
    private const val RT_STYLE_TEXT_PROP_ATOM = 4001
    private const val RT_TEXT_BYTES_ATOM = 4008
    private const val RT_SLIDE_LIST_WITH_TEXT = 4080
    private const val RT_USER_EDIT_ATOM = 4085
    private const val RT_CURRENT_USER_ATOM = 4086
    private const val RT_PERSIST_DIRECTORY_ATOM = 6002

    // OfficeArt (Escher) record types
    private const val EA_DGG_CONTAINER = 0xF000
    private const val EA_BSTORE_CONTAINER = 0xF001
    private const val EA_DG_CONTAINER = 0xF002
    private const val EA_SPGR_CONTAINER = 0xF003
    private const val EA_SP_CONTAINER = 0xF004
    private const val EA_BSE = 0xF007
    private const val EA_SP = 0xF00A
    private const val EA_OPT = 0xF00B
    private const val EA_CLIENT_TEXTBOX = 0xF00D
    private const val EA_CLIENT_ANCHOR = 0xF010

    // OfficeArt Blip record types in "Pictures" stream (or inline in BSE)
    private const val BLIP_JPEG = 0xF01D
    private const val BLIP_PNG = 0xF01E
    private const val BLIP_DIB = 0xF01F
    private const val BLIP_JPEG2 = 0xF02A

    fun isOle2(header: ByteArray): Boolean {
        if (header.size < OLE2_MAGIC.size) return false
        for (i in OLE2_MAGIC.indices) {
            if (header[i] != OLE2_MAGIC[i]) return false
        }
        return true
    }

    fun parse(
        inputStream: InputStream,
        documentId: String,
        title: String,
        sourceUri: String
    ): Presentation {
        val raw = inputStream.readBytes()
        if (!isOle2(raw)) {
            throw IllegalArgumentException("Geçersiz .ppt (OLE2) dosyası.")
        }

        val cfb = readCompoundFile(raw)
        val pptStream = cfb["PowerPoint Document"]
            ?: throw IllegalArgumentException("PowerPoint Document akışı bulunamadı.")
        val currentUserStream = cfb["Current User"]
        val picturesStream = cfb["Pictures"]

        val buf = ByteBuffer.wrap(pptStream).order(ByteOrder.LITTLE_ENDIAN)

        // 1. Resolve persistId -> stream offset map + latest DocumentContainer offset
        val (persistMap, docOffsetFromEdit) = buildPersistMap(buf, pptStream, currentUserStream)
        val docOffset = docOffsetFromEdit ?: findLatestRecordOffset(buf, pptStream.size, RT_DOCUMENT)

        // 2. Parse DocumentContainer: slide dimensions, BSE picture table, and ordered SlidePersistAtom list
        var slideSizeX = 5760f // Classic 4:3 = 10 in * 576 master units/in = 720 pt
        var slideSizeY = 4320f // 7.5 in * 576 = 540 pt
        val bseList = mutableListOf<BseEntry>()
        val slidePersistEntries = mutableListOf<SlidePersistEntry>()

        if (docOffset != null && docOffset + 8 <= pptStream.size) {
            val docLen = buf.getInt(docOffset + 4)
            val docStart = docOffset + 8
            val docEnd = (docStart + docLen).coerceAtMost(pptStream.size)
            parseDocumentContainer(
                buf = buf,
                stream = pptStream,
                start = docStart,
                end = docEnd,
                onSlideSize = { sx, sy ->
                    if (sx > 100 && sy > 100) {
                        slideSizeX = sx.toFloat()
                        slideSizeY = sy.toFloat()
                    }
                },
                bseList = bseList,
                slidePersistEntries = slidePersistEntries
            )
        }

        // Fallback: if DocumentContainer didn't yield any SlidePersistAtoms, scan for all SlideContainer (1006) records
        if (slidePersistEntries.isEmpty()) {
            val directSlideOffsets = findAllTopLevelRecordOffsets(buf, pptStream.size, RT_SLIDE)
            directSlideOffsets.forEachIndexed { idx, off ->
                val fakeId = -(idx + 1)
                persistMap[fakeId] = off
                slidePersistEntries.add(SlidePersistEntry(persistIdRef = fakeId, placeholderTexts = mutableListOf()))
            }
        }

        // 3. Extract media from "Pictures" stream (and inline BSE BLIPs!) indexed by 1-based pib
        val mediaMap = LinkedHashMap<String, ByteArray>()
        val pibToMediaKey = HashMap<Int, String>()
        val picBuf = picturesStream?.let { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN) }

        if (bseList.isNotEmpty()) {
            bseList.forEachIndexed { idx, bse ->
                val pib = idx + 1 // 1-based BLIP index in OfficeArt
                val img = when {
                    bse.inlineBlipOffset != null -> extractPictureAt(buf, pptStream, bse.inlineBlipOffset)
                    picBuf != null && picturesStream != null -> extractPictureAt(picBuf, picturesStream, bse.foDelay)
                    else -> null
                }
                if (img != null) {
                    val key = "ppt_media/blip_$pib.${img.ext}"
                    mediaMap[key] = img.bytes
                    pibToMediaKey[pib] = key
                }
            }
        }

        val sequentialImages = if (picturesStream != null && mediaMap.isEmpty()) {
            extractPicturesSequential(picturesStream)
        } else {
            emptyList()
        }
        if (mediaMap.isEmpty() && sequentialImages.isNotEmpty()) {
            sequentialImages.forEachIndexed { idx, img ->
                mediaMap["ppt_media/image_${idx + 1}.${img.ext}"] = img.bytes
            }
        }

        // Extract default MainMaster background & color scheme if available
        val masterOffset = findLatestRecordOffset(buf, pptStream.size, RT_MAIN_MASTER)
        val masterData = if (masterOffset != null && masterOffset + 8 <= pptStream.size) {
            parseSlideOrMasterContainer(
                buf = buf,
                stream = pptStream,
                containerOffset = masterOffset,
                expectedType = RT_MAIN_MASTER,
                slideSizeX = slideSizeX,
                slideSizeY = slideSizeY,
                pibToMediaKey = pibToMediaKey,
                fallbackScheme = DEFAULT_COLOR_SCHEME
            )
        } else {
            ParsedSlideContainer()
        }
        val masterScheme = masterData.colorScheme ?: DEFAULT_COLOR_SCHEME
        val masterBg = masterData.background ?: SlideBackground.Solid(masterScheme[0])

        // 4. Build EVERY slide from SlidePersistEntries + its SlideContainer (1006)
        val slides = slidePersistEntries.mapIndexed { index, entry ->
            val slideOffset = persistMap[entry.persistIdRef]
            val containerData = if (slideOffset != null && slideOffset + 8 <= pptStream.size) {
                parseSlideOrMasterContainer(
                    buf = buf,
                    stream = pptStream,
                    containerOffset = slideOffset,
                    expectedType = RT_SLIDE,
                    slideSizeX = slideSizeX,
                    slideSizeY = slideSizeY,
                    pibToMediaKey = pibToMediaKey,
                    fallbackScheme = masterScheme
                )
            } else {
                ParsedSlideContainer()
            }

            val scheme = containerData.colorScheme ?: masterScheme
            val slideBg = containerData.background ?: masterBg
            val elements = mutableListOf<SlideElement>()

            // Add anchored images from SlideContainer first
            containerData.images.forEachIndexed { imgIdx, imgBox ->
                elements.add(
                    SlideElement.Image(
                        id = "ppt_${index}_img_$imgIdx",
                        left = imgBox.left,
                        top = imgBox.top,
                        width = imgBox.width,
                        height = imgBox.height,
                        mediaPath = imgBox.mediaPath
                    )
                )
            }

            // Add anchored shapes & textboxes from SlideContainer
            val seenTexts = HashSet<String>()
            var slideTitleCandidate: String? = null

            containerData.shapes.forEachIndexed { shIdx, sh ->
                val cleaned = sh.text.trim()
                if (cleaned.isNotEmpty()) {
                    seenTexts.add(normalizeForDedup(cleaned))
                    if (slideTitleCandidate == null) {
                        slideTitleCandidate = cleaned.lineSequence().firstOrNull()?.trim()
                    }
                }
                val isTitle = sh.textType == 0 || sh.textType == 6 || (shIdx == 0 && sh.top < 0.22f && cleaned.length in 1..120)
                val richText = if (cleaned.isNotEmpty()) {
                    buildRichText(
                        text = cleaned,
                        style = sh.textStyle,
                        isTitle = isTitle,
                        scheme = scheme,
                        bgIsDark = isDarkBackground(slideBg)
                    )
                } else null

                if (richText != null || sh.fillArgb != null || sh.strokeArgb != null) {
                    elements.add(
                        SlideElement.Shape(
                            id = "ppt_${index}_sh_$shIdx",
                            left = sh.left,
                            top = sh.top,
                            width = sh.width,
                            height = sh.height,
                            geometry = sh.geometry,
                            fill = sh.fillArgb?.let { FillStyle.Solid(it) } ?: FillStyle.None,
                            stroke = sh.strokeArgb?.let { StrokeStyle(color = it, widthPt = sh.strokeWidthPt) },
                            text = richText,
                            placeholderType = if (isTitle) "title" else "body"
                        )
                    )
                }
            }

            // Add any SlideListWithText placeholder texts that weren't already inside SlideContainer textboxes
            val extraPlaceholders = entry.placeholderTexts.filter { blk ->
                val norm = normalizeForDedup(blk.text)
                norm.isNotEmpty() && seenTexts.add(norm)
            }
            if (extraPlaceholders.isNotEmpty()) {
                val titleBlock = extraPlaceholders.firstOrNull { it.type == 0 || it.type == 6 }
                    ?: if (containerData.shapes.none { it.text.isNotBlank() }) extraPlaceholders.firstOrNull() else null
                val bodyBlocks = extraPlaceholders.filter { it !== titleBlock }

                val titleText = titleBlock?.text?.replace('\r', ' ')?.replace('\n', ' ')?.trim().orEmpty()
                if (titleText.isNotEmpty() && slideTitleCandidate == null) {
                    slideTitleCandidate = titleText
                }

                val darkBg = isDarkBackground(slideBg)
                var bodyTop = 0.07f
                if (titleText.isNotEmpty()) {
                    elements.add(
                        SlideElement.Shape(
                            id = "ppt_${index}_title",
                            left = 0.06f,
                            top = 0.05f,
                            width = 0.88f,
                            height = 0.16f,
                            geometry = ShapeGeometry.RECT,
                            fill = FillStyle.None,
                            text = buildRichText(
                                text = titleText,
                                style = titleBlock?.style,
                                isTitle = true,
                                scheme = scheme,
                                bgIsDark = darkBg
                            ),
                            placeholderType = "title"
                        )
                    )
                    bodyTop = 0.23f
                }

                val allBodyParagraphs = mutableListOf<TextParagraph>()
                for (block in bodyBlocks) {
                    val rt = buildRichText(
                        text = block.text,
                        style = block.style,
                        isTitle = false,
                        scheme = scheme,
                        bgIsDark = darkBg
                    )
                    allBodyParagraphs.addAll(rt.paragraphs)
                }
                if (allBodyParagraphs.isNotEmpty()) {
                    val hasAnchoredImg = containerData.images.isNotEmpty()
                    elements.add(
                        SlideElement.Shape(
                            id = "ppt_${index}_body",
                            left = 0.06f,
                            top = bodyTop,
                            width = if (hasAnchoredImg) 0.52f else 0.88f,
                            height = (0.93f - bodyTop).coerceAtLeast(0.25f),
                            geometry = ShapeGeometry.RECT,
                            fill = FillStyle.None,
                            text = RichText(paragraphs = allBodyParagraphs),
                            placeholderType = "body"
                        )
                    )
                }
            }

            // If BSE mapping was unavailable and we fell back to sequential images, attach 1-to-1
            if (containerData.images.isEmpty() && sequentialImages.isNotEmpty()) {
                val seqKey = mediaMap.keys.firstOrNull { it.startsWith("ppt_media/image_${index + 1}.") }
                if (seqKey != null) {
                    elements.add(
                        SlideElement.Image(
                            id = "ppt_${index}_seq_img",
                            left = if (elements.isNotEmpty()) 0.60f else 0.05f,
                            top = if (elements.isNotEmpty()) 0.22f else 0.05f,
                            width = if (elements.isNotEmpty()) 0.35f else 0.90f,
                            height = if (elements.isNotEmpty()) 0.70f else 0.90f,
                            mediaPath = seqKey
                        )
                    )
                }
            }

            val slideTitle = (slideTitleCandidate ?: "Slayt ${index + 1}").take(60)
            Slide(
                index = index,
                title = slideTitle,
                background = slideBg,
                elements = elements
            )
        }

        // Convert master units (576 units/inch, 8 units/pt) to logical px & pt
        val slideWidthPt = (slideSizeX / 8f).coerceIn(360f, 1920f)
        val slideHeightPt = (slideSizeY / 8f).coerceIn(240f, 1440f)
        val aspect = (slideWidthPt / slideHeightPt).coerceIn(0.5f, 2.5f)
        val slideWidthPx = 960f
        val slideHeightPx = slideWidthPx / aspect

        return Presentation(
            id = documentId,
            title = title,
            sourceUri = sourceUri,
            format = PresentationFormat.PPT,
            slideWidthPx = slideWidthPx,
            slideHeightPx = slideHeightPx,
            slideWidthPt = slideWidthPt,
            slides = if (slides.isEmpty()) {
                listOf(
                    Slide(
                        index = 0,
                        title = title,
                        elements = listOf(
                            SlideElement.Shape(
                                id = "ppt_empty",
                                left = 0.1f,
                                top = 0.35f,
                                width = 0.8f,
                                height = 0.3f,
                                text = RichText(
                                    paragraphs = listOf(
                                        TextParagraph(
                                            runs = listOf(
                                                TextRun(
                                                    text = "Bu .ppt dosyasından slayt içeriği okunamadı.",
                                                    fontSizePt = 20f
                                                )
                                            ),
                                            alignment = TextAlign.CENTER
                                        )
                                    )
                                )
                            )
                        )
                    )
                )
            } else {
                slides
            },
            media = mediaMap
        )
    }

    private val DEFAULT_COLOR_SCHEME = intArrayOf(
        0xFFFFFFFF.toInt(), // 0: background
        0xFF1E293B.toInt(), // 1: text & lines
        0xFF64748B.toInt(), // 2: shadow
        0xFF0F172A.toInt(), // 3: title text
        0xFFE2E8F0.toInt(), // 4: fills
        0xFF2563EB.toInt(), // 5: accent
        0xFF1D4ED8.toInt(), // 6: accent & hyperlink
        0xFF7C3AED.toInt()  // 7: followed hyperlink
    )

    private data class PptTextStyle(
        val fontSizePt: Float? = null,
        val bold: Boolean? = null,
        val italic: Boolean? = null,
        val underline: Boolean? = null,
        val colorRaw: Int? = null,
        val alignment: TextAlign? = null,
        val hasBullet: Boolean? = null
    )

    private data class PptTextBlock(
        val type: Int,
        val text: String,
        val style: PptTextStyle? = null
    )

    private data class ExtractedImage(val ext: String, val bytes: ByteArray)
    private data class BseEntry(val foDelay: Int, val size: Int, val inlineBlipOffset: Int? = null)
    private data class SlidePersistEntry(
        val persistIdRef: Int,
        val placeholderTexts: MutableList<PptTextBlock>
    )

    private data class AnchoredShape(
        val left: Float,
        val top: Float,
        val width: Float,
        val height: Float,
        val geometry: ShapeGeometry,
        val text: String,
        val textType: Int,
        val textStyle: PptTextStyle?,
        val fillArgb: Int?,
        val strokeArgb: Int?,
        val strokeWidthPt: Float
    )

    private data class AnchoredImageBox(
        val left: Float,
        val top: Float,
        val width: Float,
        val height: Float,
        val mediaPath: String
    )

    private data class ParsedSlideContainer(
        val shapes: List<AnchoredShape> = emptyList(),
        val images: List<AnchoredImageBox> = emptyList(),
        val background: SlideBackground? = null,
        val colorScheme: IntArray? = null
    )

    private fun normalizeForDedup(s: String): String =
        s.replace(Regex("\\s+"), " ").trim()

    private fun isDarkColor(argb: Int): Boolean {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        val lum = 0.299 * r + 0.587 * g + 0.114 * b
        return lum < 128.0
    }

    private fun isDarkBackground(bg: SlideBackground): Boolean = when (bg) {
        is SlideBackground.Solid -> isDarkColor(bg.color)
        is SlideBackground.Gradient -> isDarkColor(bg.startColor)
        else -> false
    }

    private fun resolvePptColor(rawColor: Int, scheme: IntArray): Int? {
        val flag = (rawColor ushr 24) and 0xFF
        val r = rawColor and 0xFF
        val g = (rawColor ushr 8) and 0xFF
        val b = (rawColor ushr 16) and 0xFF
        return when {
            flag == 0xFE || flag == 0x00 || flag == 0x02 -> (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            flag == 0x08 -> scheme.getOrNull(r) ?: scheme[1]
            flag in 0..7 -> scheme[flag]
            else -> null
        }
    }

    private fun buildRichText(
        text: String,
        style: PptTextStyle?,
        isTitle: Boolean,
        scheme: IntArray,
        bgIsDark: Boolean
    ): RichText {
        val lines = text.split('\r', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        val defaultColor = if (bgIsDark) ColorUtil.WHITE else if (isTitle) scheme[3] else scheme[1]
        val resolvedColor = style?.colorRaw?.let { resolvePptColor(it, scheme) } ?: defaultColor
        val fontSize = (style?.fontSizePt ?: if (isTitle) 24f else 15f).coerceIn(9f, 72f)
        val isBold = style?.bold ?: isTitle
        val isItalic = style?.italic ?: false
        val isUnderline = style?.underline ?: false
        val align = style?.alignment ?: TextAlign.LEFT
        val showBullets = style?.hasBullet ?: (!isTitle && lines.size > 1)

        val paragraphs = lines.map { line ->
            TextParagraph(
                runs = listOf(
                    TextRun(
                        text = line,
                        fontSizePt = fontSize,
                        color = resolvedColor,
                        bold = isBold,
                        italic = isItalic,
                        underline = isUnderline
                    )
                ),
                alignment = align,
                bullet = if (showBullets) "•" else null,
                spaceAfterPt = 3f
            )
        }
        return RichText(
            paragraphs = paragraphs,
            verticalAlign = if (isTitle) VerticalAlign.MIDDLE else VerticalAlign.TOP
        )
    }

    /**
     * Parses StyleTextPropAtom (4001) to extract paragraph alignment/bullet and character fontSize/bold/italic/underline/color.
     */
    private fun parseStyleTextPropAtom(buf: ByteBuffer, start: Int, end: Int, textLen: Int): PptTextStyle? {
        if (start + 10 > end) return null
        var pos = start
        val targetChars = textLen + 1

        var alignment: TextAlign? = null
        var hasBullet: Boolean? = null

        // 1. Paragraph formatting runs (rgTextPFRun)
        var pfCount = 0
        var guard = 0
        while (pfCount < targetChars && pos + 10 <= end && guard < 128) {
            guard++
            val chars = buf.getInt(pos).coerceAtLeast(1)
            pos += 4
            pos += 2 // indentLevel
            val mask = buf.getInt(pos)
            pos += 4

            if ((mask and 0x000F) != 0) {
                if (pos + 2 > end) break
                val bFlags = buf.getShort(pos).toInt() and 0xFFFF
                if (hasBullet == null && (mask and 0x0001) != 0) {
                    hasBullet = (bFlags and 0x0001) != 0
                }
                pos += 2
            }
            if ((mask and 0x0080) != 0) pos += 2 // bulletChar
            if ((mask and 0x0010) != 0) pos += 2 // bulletFontRef
            if ((mask and 0x0040) != 0) pos += 2 // bulletSize
            if ((mask and 0x0020) != 0) pos += 4 // bulletColor
            if ((mask and 0x0800) != 0) {
                if (pos + 2 > end) break
                val al = buf.getShort(pos).toInt() and 0xFFFF
                if (alignment == null) {
                    alignment = when (al) {
                        1 -> TextAlign.CENTER
                        2 -> TextAlign.RIGHT
                        3 -> TextAlign.JUSTIFY
                        else -> TextAlign.LEFT
                    }
                }
                pos += 2
            }
            if ((mask and 0x1000) != 0) pos += 2 // lineSpacing
            if ((mask and 0x2000) != 0) pos += 2 // spaceBefore
            if ((mask and 0x4000) != 0) pos += 2 // spaceAfter
            if ((mask and 0x0100) != 0) pos += 2 // leftMargin
            if ((mask and 0x0400) != 0) pos += 2 // indent
            if ((mask and 0x8000) != 0) pos += 2 // defaultTabSize
            if ((mask and 0x100000) != 0) {
                if (pos + 2 > end) break
                val tabCount = buf.getShort(pos).toInt() and 0xFFFF
                pos += 2 + tabCount * 4
            }
            if ((mask and 0x10000) != 0) pos += 2 // fontAlign
            if ((mask and 0xE0000) != 0) pos += 2 // wrapFlags
            if ((mask and 0x200000) != 0) pos += 2 // textDirection
            pfCount += chars
        }

        // 2. Character formatting runs (rgTextCFRun)
        var fontSizePt: Float? = null
        var bold: Boolean? = null
        var italic: Boolean? = null
        var underline: Boolean? = null
        var colorRaw: Int? = null

        var cfCount = 0
        guard = 0
        while (cfCount < targetChars && pos + 8 <= end && guard < 128) {
            guard++
            val chars = buf.getInt(pos).coerceAtLeast(1)
            pos += 4
            val mask = buf.getInt(pos)
            pos += 4

            if ((mask and 0x0000FFFF) != 0) {
                if (pos + 2 > end) break
                val flags = buf.getShort(pos).toInt() and 0xFFFF
                if (bold == null && (mask and 0x0001) != 0) bold = (flags and 0x0001) != 0
                if (italic == null && (mask and 0x0002) != 0) italic = (flags and 0x0002) != 0
                if (underline == null && (mask and 0x0004) != 0) underline = (flags and 0x0004) != 0
                pos += 2
            }
            if ((mask and 0x00010000) != 0) pos += 2 // fontRef
            if ((mask and 0x00200000) != 0) pos += 2 // oldEAFontRef
            if ((mask and 0x00400000) != 0) pos += 2 // ansiFontRef
            if ((mask and 0x00800000) != 0) pos += 2 // symbolFontRef
            if ((mask and 0x00020000) != 0) {
                if (pos + 2 > end) break
                val sz = buf.getShort(pos).toInt() and 0xFFFF
                if (fontSizePt == null && sz in 6..144) {
                    fontSizePt = sz.toFloat()
                }
                pos += 2
            }
            if ((mask and 0x00040000) != 0) {
                if (pos + 4 > end) break
                val c = buf.getInt(pos)
                if (colorRaw == null) colorRaw = c
                pos += 4
            }
            if ((mask and 0x00080000) != 0) pos += 2 // position
            cfCount += chars
        }

        if (fontSizePt == null && bold == null && italic == null && underline == null && colorRaw == null && alignment == null && hasBullet == null) {
            return null
        }
        return PptTextStyle(
            fontSizePt = fontSizePt,
            bold = bold,
            italic = italic,
            underline = underline,
            colorRaw = colorRaw,
            alignment = alignment,
            hasBullet = hasBullet
        )
    }

    /**
     * Reads CurrentUserAtom -> walks UserEditAtom chain (newest to oldest) -> builds persistId -> stream offset map.
     */
    private fun buildPersistMap(
        pptBuf: ByteBuffer,
        pptStream: ByteArray,
        currentUserStream: ByteArray?
    ): Pair<HashMap<Int, Int>, Int?> {
        val persistMap = HashMap<Int, Int>()
        var docPersistId: Int? = null

        var userEditOffset = -1
        if (currentUserStream != null && currentUserStream.size >= 24) {
            val cuBuf = ByteBuffer.wrap(currentUserStream).order(ByteOrder.LITTLE_ENDIAN)
            val recType = cuBuf.getShort(2).toInt() and 0xFFFF
            if (recType == RT_CURRENT_USER_ATOM) {
                val off = cuBuf.getInt(8 + 8)
                if (off >= 0 && off + 8 <= pptStream.size) {
                    userEditOffset = off
                }
            }
        }

        if (userEditOffset < 0) {
            userEditOffset = findLatestRecordOffset(pptBuf, pptStream.size, RT_USER_EDIT_ATOM) ?: -1
        }

        val visitedEdits = HashSet<Int>()
        var curEdit = userEditOffset
        while (curEdit >= 0 && curEdit + 28 <= pptStream.size && visitedEdits.add(curEdit)) {
            val recType = pptBuf.getShort(curEdit + 2).toInt() and 0xFFFF
            val recLen = pptBuf.getInt(curEdit + 4)
            if (recType != RT_USER_EDIT_ATOM || recLen < 20) break

            val body = curEdit + 8
            val offsetLastEdit = pptBuf.getInt(body + 8)
            val offsetPersistDir = pptBuf.getInt(body + 12)
            val docRef = pptBuf.getInt(body + 16)
            if (docPersistId == null && docRef > 0) {
                docPersistId = docRef
            }

            if (offsetPersistDir >= 0 && offsetPersistDir + 8 <= pptStream.size) {
                parsePersistDirectoryAtom(pptBuf, pptStream.size, offsetPersistDir, persistMap)
            }

            curEdit = if (offsetLastEdit > 0 && offsetLastEdit != curEdit) offsetLastEdit else -1
        }

        val docOffset = docPersistId?.let { persistMap[it] }
        return persistMap to docOffset
    }

    private fun parsePersistDirectoryAtom(
        buf: ByteBuffer,
        streamSize: Int,
        offset: Int,
        persistMap: HashMap<Int, Int>
    ) {
        val recType = buf.getShort(offset + 2).toInt() and 0xFFFF
        val recLen = buf.getInt(offset + 4)
        if (recType != RT_PERSIST_DIRECTORY_ATOM || recLen <= 0) return
        var pos = offset + 8
        val end = (pos + recLen).coerceAtMost(streamSize)
        while (pos + 4 <= end) {
            val header = buf.getInt(pos)
            pos += 4
            val startId = header and 0x000FFFFF
            val count = (header ushr 20) and 0x0FFF
            for (i in 0 until count) {
                if (pos + 4 > end) return
                val itemOff = buf.getInt(pos)
                pos += 4
                if (!persistMap.containsKey(startId + i)) {
                    persistMap[startId + i] = itemOff
                }
            }
        }
    }

    private fun findLatestRecordOffset(buf: ByteBuffer, size: Int, targetType: Int): Int? {
        var pos = 0
        var lastFound: Int? = null
        while (pos + 8 <= size) {
            val recType = buf.getShort(pos + 2).toInt() and 0xFFFF
            val recLen = buf.getInt(pos + 4)
            if (recLen < 0 || pos + 8 + recLen > size) break
            if (recType == targetType) {
                lastFound = pos
            }
            pos += 8 + recLen
        }
        return lastFound
    }

    private fun findAllTopLevelRecordOffsets(buf: ByteBuffer, size: Int, targetType: Int): List<Int> {
        val list = mutableListOf<Int>()
        var pos = 0
        while (pos + 8 <= size) {
            val recType = buf.getShort(pos + 2).toInt() and 0xFFFF
            val recLen = buf.getInt(pos + 4)
            if (recLen < 0 || pos + 8 + recLen > size) break
            if (recType == targetType) {
                list.add(pos)
            }
            pos += 8 + recLen
        }
        return list
    }

    private fun parseDocumentContainer(
        buf: ByteBuffer,
        stream: ByteArray,
        start: Int,
        end: Int,
        onSlideSize: (Int, Int) -> Unit,
        bseList: MutableList<BseEntry>,
        slidePersistEntries: MutableList<SlidePersistEntry>
    ) {
        fun walk(s: Int, e: Int, insideSlideList: Boolean) {
            var pos = s
            var currentTextType = 4
            while (pos + 8 <= e) {
                val verInst = buf.getShort(pos).toInt() and 0xFFFF
                val recVer = verInst and 0x0F
                val recType = buf.getShort(pos + 2).toInt() and 0xFFFF
                val recLen = buf.getInt(pos + 4)
                pos += 8
                if (recLen < 0 || pos + recLen > e) break

                val isContainer = recVer == 0x0F
                when {
                    recType == RT_DOCUMENT_ATOM && recLen >= 8 -> {
                        val sx = buf.getInt(pos)
                        val sy = buf.getInt(pos + 4)
                        onSlideSize(sx, sy)
                    }
                    recType == RT_DRAWING_GROUP && isContainer -> {
                        walkBStore(buf, pos, pos + recLen, bseList)
                    }
                    recType == RT_SLIDE_LIST_WITH_TEXT && isContainer -> {
                        val instance = verInst ushr 4
                        if (instance == 0) {
                            walk(pos, pos + recLen, true)
                        }
                    }
                    insideSlideList && recType == RT_SLIDE_PERSIST_ATOM && recLen >= 4 -> {
                        val persistIdRef = buf.getInt(pos)
                        slidePersistEntries.add(SlidePersistEntry(persistIdRef, mutableListOf()))
                    }
                    insideSlideList && recType == RT_TEXT_HEADER_ATOM && recLen >= 4 -> {
                        currentTextType = buf.getInt(pos)
                    }
                    insideSlideList && recType == RT_TEXT_CHARS_ATOM -> {
                        val txt = String(stream, pos, recLen, Charsets.UTF_16LE).trim()
                        if (txt.isNotEmpty() && slidePersistEntries.isNotEmpty()) {
                            slidePersistEntries.last().placeholderTexts.add(PptTextBlock(currentTextType, txt))
                        }
                    }
                    insideSlideList && recType == RT_TEXT_BYTES_ATOM -> {
                        val txt = String(stream, pos, recLen, Charset.forName("windows-1252")).trim()
                        if (txt.isNotEmpty() && slidePersistEntries.isNotEmpty()) {
                            slidePersistEntries.last().placeholderTexts.add(PptTextBlock(currentTextType, txt))
                        }
                    }
                    insideSlideList && recType == RT_STYLE_TEXT_PROP_ATOM && slidePersistEntries.isNotEmpty() -> {
                        val list = slidePersistEntries.last().placeholderTexts
                        if (list.isNotEmpty()) {
                            val lastBlk = list.last()
                            val parsedStyle = parseStyleTextPropAtom(buf, pos, pos + recLen, lastBlk.text.length)
                            if (parsedStyle != null) {
                                list[list.lastIndex] = lastBlk.copy(style = parsedStyle)
                            }
                        }
                    }
                    isContainer -> {
                        walk(pos, pos + recLen, insideSlideList)
                    }
                }
                pos += recLen
            }
        }
        walk(start, end, false)
    }

    private fun walkBStore(buf: ByteBuffer, start: Int, end: Int, bseList: MutableList<BseEntry>) {
        var pos = start
        while (pos + 8 <= end) {
            val verInst = buf.getShort(pos).toInt() and 0xFFFF
            val recVer = verInst and 0x0F
            val recType = buf.getShort(pos + 2).toInt() and 0xFFFF
            val recLen = buf.getInt(pos + 4)
            pos += 8
            if (recLen < 0 || pos + recLen > end) break

            when {
                recType == EA_BSE && recLen >= 36 -> {
                    val size = buf.getInt(pos + 20)
                    val foDelay = buf.getInt(pos + 28)
                    val cbName = buf.get(pos + 33).toInt() and 0xFF
                    val inlineOff = if (recLen > 36 + cbName + 8) pos + 36 + cbName else null
                    bseList.add(BseEntry(foDelay = foDelay, size = size, inlineBlipOffset = inlineOff))
                }
                recType == EA_DGG_CONTAINER || recType == EA_BSTORE_CONTAINER || recVer == 0x0F -> {
                    walkBStore(buf, pos, pos + recLen, bseList)
                }
            }
            pos += recLen
        }
    }

    private fun mapMsosptGeometry(shapeType: Int): ShapeGeometry = when (shapeType) {
        2 -> ShapeGeometry.ROUND_RECT
        3 -> ShapeGeometry.ELLIPSE
        4 -> ShapeGeometry.DIAMOND
        5, 6 -> ShapeGeometry.TRIANGLE
        13, 66, 67, 68 -> ShapeGeometry.RIGHT_ARROW
        else -> ShapeGeometry.RECT
    }

    private fun parseSlideOrMasterContainer(
        buf: ByteBuffer,
        stream: ByteArray,
        containerOffset: Int,
        expectedType: Int,
        slideSizeX: Float,
        slideSizeY: Float,
        pibToMediaKey: Map<Int, String>,
        fallbackScheme: IntArray
    ): ParsedSlideContainer {
        val recType = buf.getShort(containerOffset + 2).toInt() and 0xFFFF
        val recLen = buf.getInt(containerOffset + 4)
        if (recType != expectedType || recLen <= 0 || containerOffset + 8 + recLen > stream.size) {
            return ParsedSlideContainer()
        }

        val containerStart = containerOffset + 8
        val containerEnd = containerStart + recLen

        // Pass 1: find ColorSchemeAtom (2032) if present
        var colorScheme: IntArray? = null
        run {
            var p = containerStart
            while (p + 8 <= containerEnd) {
                val rType = buf.getShort(p + 2).toInt() and 0xFFFF
                val rLen = buf.getInt(p + 4)
                p += 8
                if (rLen < 0 || p + rLen > containerEnd) break
                if (rType == RT_COLOR_SCHEME_ATOM && rLen >= 32) {
                    val arr = IntArray(8)
                    for (i in 0 until 8) {
                        val raw = buf.getInt(p + i * 4)
                        val r = raw and 0xFF
                        val g = (raw ushr 8) and 0xFF
                        val b = (raw ushr 16) and 0xFF
                        arr[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    }
                    colorScheme = arr
                    break
                }
                p += rLen
            }
        }
        val activeScheme = colorScheme ?: fallbackScheme

        val shapes = mutableListOf<AnchoredShape>()
        val images = mutableListOf<AnchoredImageBox>()
        var slideBackground: SlideBackground? = null

        fun parseSpContainer(s: Int, e: Int) {
            var pos = s
            var shapeType = 1
            var isBackgroundShape = false
            var pib = -1
            var fillArgb: Int? = null
            var strokeArgb: Int? = null
            var strokeWidthPt = 1f
            var hasAnchor = false
            var left = 0.06f
            var top = 0.12f
            var width = 0.88f
            var height = 0.72f
            val localTexts = mutableListOf<PptTextBlock>()

            while (pos + 8 <= e) {
                val verInst = buf.getShort(pos).toInt() and 0xFFFF
                val recVer = verInst and 0x0F
                val rType = buf.getShort(pos + 2).toInt() and 0xFFFF
                val rLen = buf.getInt(pos + 4)
                pos += 8
                if (rLen < 0 || pos + rLen > e) break

                when (rType) {
                    EA_SP -> {
                        shapeType = verInst ushr 4
                        if (rLen >= 8) {
                            val flags = buf.getInt(pos + 4)
                            if ((flags and 0x0400) != 0) {
                                isBackgroundShape = true
                            }
                        }
                    }
                    EA_OPT -> {
                        val numProps = verInst ushr 4
                        var p = pos
                        val optEnd = (pos + rLen).coerceAtMost(e)
                        var rawFillColor: Int? = null
                        var isFilled: Boolean? = null
                        var rawLineColor: Int? = null
                        var hasLine: Boolean? = null
                        for (i in 0 until numProps) {
                            if (p + 6 > optEnd) break
                            val propIdRaw = buf.getShort(p).toInt() and 0xFFFF
                            val propId = propIdRaw and 0x3FFF
                            val propVal = buf.getInt(p + 2)
                            p += 6
                            when (propId) {
                                0x0104 -> pib = propVal // pib (1-based BLIP index)
                                0x0181 -> rawFillColor = propVal
                                0x01BF -> {
                                    if ((propVal and 0x100000) != 0) {
                                        isFilled = (propVal and 0x10) != 0
                                    }
                                }
                                0x01C0 -> rawLineColor = propVal
                                0x01CB -> {
                                    // Line width in EMUs (12700 EMUs = 1 pt)
                                    val pt = propVal / 12700f
                                    if (pt in 0.25f..16f) strokeWidthPt = pt
                                }
                                0x01FF -> {
                                    if ((propVal and 0x080000) != 0) {
                                        hasLine = (propVal and 0x08) != 0
                                    }
                                }
                            }
                        }
                        if (isFilled != false && rawFillColor != null) {
                            fillArgb = resolvePptColor(rawFillColor, activeScheme)
                        }
                        if (hasLine == true && rawLineColor != null) {
                            strokeArgb = resolvePptColor(rawLineColor, activeScheme)
                        }
                    }
                    EA_CLIENT_ANCHOR -> {
                        if (rLen == 8) {
                            val t = buf.getShort(pos).toInt().toFloat()
                            val l = buf.getShort(pos + 2).toInt().toFloat()
                            val r = buf.getShort(pos + 4).toInt().toFloat()
                            val b = buf.getShort(pos + 6).toInt().toFloat()
                            val nl = (minOf(l, r) / slideSizeX).coerceIn(0f, 0.98f)
                            val nt = (minOf(t, b) / slideSizeY).coerceIn(0f, 0.98f)
                            val nr = (maxOf(l, r) / slideSizeX).coerceIn(nl + 0.02f, 1f)
                            val nb = (maxOf(t, b) / slideSizeY).coerceIn(nt + 0.02f, 1f)
                            left = nl; top = nt; width = nr - nl; height = nb - nt
                            hasAnchor = true
                        } else if (rLen == 16) {
                            val t = buf.getInt(pos).toFloat()
                            val l = buf.getInt(pos + 4).toFloat()
                            val r = buf.getInt(pos + 8).toFloat()
                            val b = buf.getInt(pos + 12).toFloat()
                            val nl = (minOf(l, r) / slideSizeX).coerceIn(0f, 0.98f)
                            val nt = (minOf(t, b) / slideSizeY).coerceIn(0f, 0.98f)
                            val nr = (maxOf(l, r) / slideSizeX).coerceIn(nl + 0.02f, 1f)
                            val nb = (maxOf(t, b) / slideSizeY).coerceIn(nt + 0.02f, 1f)
                            left = nl; top = nt; width = nr - nl; height = nb - nt
                            hasAnchor = true
                        }
                    }
                    EA_CLIENT_TEXTBOX -> {
                        if (recVer == 0x0F || rLen >= 8) {
                            extractTextsFromRange(buf, stream, pos, pos + rLen, localTexts)
                        }
                    }
                }
                pos += rLen
            }

            if (isBackgroundShape) {
                val bgMediaKey = if (pib > 0) pibToMediaKey[pib] else null
                slideBackground = when {
                    bgMediaKey != null -> SlideBackground.Image(bgMediaKey)
                    fillArgb != null -> SlideBackground.Solid(fillArgb!!)
                    else -> slideBackground
                }
                return
            }

            if (pib > 0) {
                val mediaKey = pibToMediaKey[pib]
                if (mediaKey != null) {
                    images.add(
                        AnchoredImageBox(
                            left = if (hasAnchor) left else 0.05f,
                            top = if (hasAnchor) top else 0.05f,
                            width = if (hasAnchor) width else 0.90f,
                            height = if (hasAnchor) height else 0.90f,
                            mediaPath = mediaKey
                        )
                    )
                    return
                }
            }

            val combined = localTexts.joinToString("\n") { it.text }.trim()
            if (combined.isNotEmpty() || (hasAnchor && (fillArgb != null || strokeArgb != null))) {
                shapes.add(
                    AnchoredShape(
                        left = left,
                        top = top,
                        width = width,
                        height = height,
                        geometry = mapMsosptGeometry(shapeType),
                        text = combined,
                        textType = localTexts.firstOrNull()?.type ?: 4,
                        textStyle = localTexts.firstOrNull()?.style,
                        fillArgb = fillArgb,
                        strokeArgb = strokeArgb,
                        strokeWidthPt = strokeWidthPt
                    )
                )
            }
        }

        fun walkDrawing(s: Int, e: Int) {
            var pos = s
            while (pos + 8 <= e) {
                val verInst = buf.getShort(pos).toInt() and 0xFFFF
                val recVer = verInst and 0x0F
                val rType = buf.getShort(pos + 2).toInt() and 0xFFFF
                val rLen = buf.getInt(pos + 4)
                pos += 8
                if (rLen < 0 || pos + rLen > e) break

                when {
                    rType == EA_SP_CONTAINER -> parseSpContainer(pos, pos + rLen)
                    rType == RT_DRAWING || rType == EA_DG_CONTAINER || rType == EA_SPGR_CONTAINER || recVer == 0x0F -> {
                        walkDrawing(pos, pos + rLen)
                    }
                }
                pos += rLen
            }
        }

        walkDrawing(containerStart, containerEnd)
        return ParsedSlideContainer(
            shapes = shapes,
            images = images,
            background = slideBackground,
            colorScheme = colorScheme
        )
    }

    private fun extractTextsFromRange(
        buf: ByteBuffer,
        stream: ByteArray,
        start: Int,
        end: Int,
        out: MutableList<PptTextBlock>
    ) {
        var pos = start
        var curType = 4
        while (pos + 8 <= end) {
            val verInst = buf.getShort(pos).toInt() and 0xFFFF
            val recVer = verInst and 0x0F
            val rType = buf.getShort(pos + 2).toInt() and 0xFFFF
            val rLen = buf.getInt(pos + 4)
            pos += 8
            if (rLen < 0 || pos + rLen > end) break

            when {
                rType == RT_TEXT_HEADER_ATOM && rLen >= 4 -> curType = buf.getInt(pos)
                rType == RT_TEXT_CHARS_ATOM -> {
                    val txt = String(stream, pos, rLen, Charsets.UTF_16LE).trim()
                    if (txt.isNotEmpty()) out.add(PptTextBlock(curType, txt))
                }
                rType == RT_TEXT_BYTES_ATOM -> {
                    val txt = String(stream, pos, rLen, Charset.forName("windows-1252")).trim()
                    if (txt.isNotEmpty()) out.add(PptTextBlock(curType, txt))
                }
                rType == RT_STYLE_TEXT_PROP_ATOM && out.isNotEmpty() -> {
                    val last = out.last()
                    val parsed = parseStyleTextPropAtom(buf, pos, pos + rLen, last.text.length)
                    if (parsed != null) {
                        out[out.lastIndex] = last.copy(style = parsed)
                    }
                }
                recVer == 0x0F -> extractTextsFromRange(buf, stream, pos, pos + rLen, out)
            }
            pos += rLen
        }
    }

    private fun extractPictureAt(
        picBuf: ByteBuffer,
        picturesStream: ByteArray,
        offset: Int
    ): ExtractedImage? {
        if (offset < 0 || offset + 8 > picturesStream.size) return null
        val verInst = picBuf.getShort(offset).toInt() and 0xFFFF
        val recType = picBuf.getShort(offset + 2).toInt() and 0xFFFF
        val recLen = picBuf.getInt(offset + 4)
        val bodyStart = offset + 8
        if (recLen <= 0 || bodyStart + recLen > picturesStream.size) return null

        val instance = verInst ushr 4
        return when (recType) {
            BLIP_PNG, BLIP_JPEG, BLIP_JPEG2 -> {
                val extraHeader = when {
                    recType == BLIP_PNG && instance == 0x6E1 -> 33
                    (recType == BLIP_JPEG || recType == BLIP_JPEG2) && (instance == 0x46B || instance == 0x6E3) -> 33
                    else -> 17
                }
                if (recLen > extraHeader) {
                    val imgBytes = picturesStream.copyOfRange(bodyStart + extraHeader, bodyStart + recLen)
                    val ext = if (recType == BLIP_PNG) "png" else "jpg"
                    ExtractedImage(ext, imgBytes)
                } else null
            }
            BLIP_DIB -> {
                val extraHeader = if (instance == 0x7A9) 33 else 17
                if (recLen > extraHeader + 12) {
                    val dibBytes = picturesStream.copyOfRange(bodyStart + extraHeader, bodyStart + recLen)
                    ExtractedImage("bmp", wrapDibAsBmp(dibBytes))
                } else null
            }
            else -> null
        }
    }

    private fun extractPicturesSequential(picturesStream: ByteArray): List<ExtractedImage> {
        val result = mutableListOf<ExtractedImage>()
        val buf = ByteBuffer.wrap(picturesStream).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 0
        while (pos + 8 <= picturesStream.size) {
            val recLen = buf.getInt(pos + 4)
            if (recLen <= 0 || pos + 8 + recLen > picturesStream.size) break
            extractPictureAt(buf, picturesStream, pos)?.let { result.add(it) }
            pos += 8 + recLen
        }
        return result
    }

    private fun wrapDibAsBmp(dib: ByteArray): ByteArray {
        val fileSize = 14 + dib.size
        val headerSize = if (dib.size >= 4) {
            ByteBuffer.wrap(dib, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int
        } else 40
        val bmp = ByteArray(fileSize)
        val bb = ByteBuffer.wrap(bmp).order(ByteOrder.LITTLE_ENDIAN)
        bmp[0] = 'B'.code.toByte()
        bmp[1] = 'M'.code.toByte()
        bb.putInt(2, fileSize)
        bb.putInt(6, 0)
        bb.putInt(10, 14 + headerSize.coerceIn(12, dib.size))
        System.arraycopy(dib, 0, bmp, 14, dib.size)
        return bmp
    }

    /**
     * Minimal OLE2 Compound File Binary reader returning named streams.
     */
    private fun readCompoundFile(data: ByteArray): Map<String, ByteArray> {
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val sectorShift = buf.getShort(30).toInt() and 0xFFFF
        val miniSectorShift = buf.getShort(32).toInt() and 0xFFFF
        val sectorSize = 1 shl sectorShift
        val miniSectorSize = 1 shl miniSectorShift

        val firstDirSector = buf.getInt(48)
        val miniStreamCutoff = buf.getInt(56)
        val firstMiniFatSector = buf.getInt(60)
        val firstDifatSector = buf.getInt(68)
        val numDifatSectors = buf.getInt(72)

        fun sectorOffset(secId: Int): Int = (secId + 1) * sectorSize

        // 1. Collect FAT sector IDs from header DIFAT (109 entries at offset 76) + DIFAT chain
        val fatSectors = mutableListOf<Int>()
        for (i in 0 until 109) {
            val s = buf.getInt(76 + i * 4)
            if (s >= 0) fatSectors.add(s)
        }
        var difatSec = firstDifatSector
        var difatCount = 0
        while (difatSec >= 0 && difatCount < numDifatSectors && difatCount < 4096) {
            val off = sectorOffset(difatSec)
            if (off < 0 || off + sectorSize > data.size) break
            val entriesPerSec = (sectorSize / 4) - 1
            for (i in 0 until entriesPerSec) {
                val s = buf.getInt(off + i * 4)
                if (s >= 0) fatSectors.add(s)
            }
            difatSec = buf.getInt(off + entriesPerSec * 4)
            difatCount++
        }

        // 2. Build FAT table
        val entriesPerFatSec = sectorSize / 4
        val fat = IntArray(fatSectors.size * entriesPerFatSec) { FREE_SECTOR }
        fatSectors.forEachIndexed { idx, secId ->
            val off = sectorOffset(secId)
            if (off >= 0 && off + sectorSize <= data.size) {
                for (i in 0 until entriesPerFatSec) {
                    fat[idx * entriesPerFatSec + i] = buf.getInt(off + i * 4)
                }
            }
        }

        fun readChain(startSec: Int, expectedSize: Int = -1): ByteArray {
            val out = ByteArrayOutputStream()
            var cur = startSec
            val visited = HashSet<Int>()
            while (cur >= 0 && cur < fat.size && visited.add(cur)) {
                val off = sectorOffset(cur)
                if (off < 0 || off + sectorSize > data.size) break
                out.write(data, off, sectorSize)
                if (expectedSize >= 0 && out.size() >= expectedSize) break
                cur = fat[cur]
            }
            val bytes = out.toByteArray()
            return if (expectedSize in 0 until bytes.size) bytes.copyOf(expectedSize) else bytes
        }

        // 3. Read MiniFAT
        val miniFatBytes = if (firstMiniFatSector >= 0) readChain(firstMiniFatSector) else ByteArray(0)
        val miniFat = IntArray(miniFatBytes.size / 4) { i ->
            ByteBuffer.wrap(miniFatBytes, i * 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
        }

        // 4. Read Directory entries
        val dirBytes = readChain(firstDirSector)
        val dirBuf = ByteBuffer.wrap(dirBytes).order(ByteOrder.LITTLE_ENDIAN)
        val entryCount = dirBytes.size / 128

        var rootMiniStream = ByteArray(0)
        val streams = LinkedHashMap<String, ByteArray>()

        // First locate root entry (type 5) for mini-stream container
        for (i in 0 until entryCount) {
            val base = i * 128
            val objType = dirBytes[base + 66].toInt() and 0xFF
            if (objType == 5) {
                val startSec = dirBuf.getInt(base + 116)
                val size = dirBuf.getInt(base + 120)
                if (startSec >= 0 && size > 0) {
                    rootMiniStream = readChain(startSec, size)
                }
                break
            }
        }

        fun readMiniChain(startSec: Int, size: Int): ByteArray {
            val out = ByteArrayOutputStream()
            var cur = startSec
            val visited = HashSet<Int>()
            while (cur >= 0 && cur < miniFat.size && visited.add(cur)) {
                val off = cur * miniSectorSize
                if (off < 0 || off + miniSectorSize > rootMiniStream.size) break
                out.write(rootMiniStream, off, miniSectorSize)
                if (out.size() >= size) break
                cur = miniFat[cur]
            }
            val bytes = out.toByteArray()
            return if (size in 0 until bytes.size) bytes.copyOf(size) else bytes
        }

        for (i in 0 until entryCount) {
            val base = i * 128
            val nameLen = (dirBuf.getShort(base + 64).toInt() and 0xFFFF).coerceIn(0, 64)
            val objType = dirBytes[base + 66].toInt() and 0xFF
            if (objType == 2 && nameLen >= 2) {
                val name = String(dirBytes, base, nameLen - 2, Charsets.UTF_16LE)
                val startSec = dirBuf.getInt(base + 116)
                val size = dirBuf.getInt(base + 120)
                if (startSec >= 0 && size > 0) {
                    val content = if (size < miniStreamCutoff && rootMiniStream.isNotEmpty()) {
                        readMiniChain(startSec, size)
                    } else {
                        readChain(startSec, size)
                    }
                    streams[name] = content
                }
            }
        }
        return streams
    }
}
