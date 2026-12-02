package com.slidenotes.app.parser

import com.slidenotes.app.model.*
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset

/**
 * Lightweight, Android-safe OLE2 Compound File Binary (CFB) + PowerPoint 97-2003 (.ppt) parser.
 * Extracts:
 * - Slide text blocks (UTF-16LE TextCharsAtom & Latin-1 TextBytesAtom) grouped per slide
 * - Embedded images (JPEG / PNG) from the "Pictures" stream
 * - Slide titles and clean layout positioning
 */
object PptBinaryParser {

    private val OLE2_MAGIC = byteArrayOf(
        0xD0.toByte(), 0xCF.toByte(), 0x11.toByte(), 0xE0.toByte(),
        0xA1.toByte(), 0xB1.toByte(), 0x1A.toByte(), 0xE1.toByte()
    )

    private const val END_OF_CHAIN = -2
    private const val FREE_SECTOR = -1

    // PowerPoint binary record types
    private const val RT_DOCUMENT = 1000
    private const val RT_SLIDE_LIST_WITH_TEXT = 4080
    private const val RT_SLIDE_PERSIST_ATOM = 1011
    private const val RT_TEXT_HEADER_ATOM = 3999
    private const val RT_TEXT_CHARS_ATOM = 4000
    private const val RT_TEXT_BYTES_ATOM = 4008

    // OfficeArt Blip record types in "Pictures" stream
    private const val BLIP_JPEG = 0xF01D
    private const val BLIP_PNG = 0xF01E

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
        val picturesStream = cfb["Pictures"]

        val extractedImages = if (picturesStream != null) extractPictures(picturesStream) else emptyList()
        val slideTextGroups = extractSlideTextGroups(pptStream)

        val mediaMap = LinkedHashMap<String, ByteArray>()
        extractedImages.forEachIndexed { idx, img ->
            mediaMap["ppt_media/image_${idx + 1}.${img.ext}"] = img.bytes
        }

        val totalSlides = maxOf(slideTextGroups.size, if (extractedImages.isNotEmpty()) 1 else 0)
        val slides = (0 until totalSlides).map { index ->
            val texts = slideTextGroups.getOrNull(index).orEmpty()
            val elements = mutableListOf<SlideElement>()

            val slideTitle = texts.firstOrNull { it.type == 0 || it.type == 6 }?.text
                ?: texts.firstOrNull()?.text?.lineSequence()?.firstOrNull()?.trim()
                ?: "Slayt ${index + 1}"

            val imgKey = "ppt_media/image_${index + 1}"
            val matchedMediaKey = mediaMap.keys.firstOrNull { it.startsWith(imgKey) }
            val hasImage = matchedMediaKey != null

            // Separate title block from body blocks so text NEVER overlaps
            val titleBlock = texts.firstOrNull { it.type == 0 || it.type == 6 } ?: texts.firstOrNull()
            val bodyBlocks = texts.filter { it !== titleBlock }

            val titleText = titleBlock?.text?.replace('\r', ' ')?.replace('\n', ' ')?.trim().orEmpty()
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
                        text = RichText(
                            paragraphs = listOf(
                                TextParagraph(
                                    runs = listOf(
                                        TextRun(
                                            text = titleText,
                                            fontSizePt = 26f,
                                            color = 0xFF1E293B.toInt(),
                                            bold = true
                                        )
                                    ),
                                    alignment = TextAlign.LEFT
                                )
                            ),
                            verticalAlign = VerticalAlign.MIDDLE
                        ),
                        placeholderType = "title"
                    )
                )
                bodyTop = 0.23f
            }

            // Combine all body paragraphs into a single flowing text container (auto-fitted, zero overlap!)
            val allBodyParagraphs = mutableListOf<TextParagraph>()
            for (block in bodyBlocks) {
                val lines = block.text.split('\r', '\n').map { it.trim() }.filter { it.isNotEmpty() }
                for (line in lines) {
                    allBodyParagraphs.add(
                        TextParagraph(
                            runs = listOf(
                                TextRun(
                                    text = line,
                                    fontSizePt = 15f,
                                    color = ColorUtil.DARK_TEXT
                                )
                            ),
                            alignment = TextAlign.LEFT,
                            bullet = if (lines.size > 1 || bodyBlocks.size > 1) "•" else null,
                            spaceAfterPt = 4f
                        )
                    )
                }
            }
            if (allBodyParagraphs.isNotEmpty()) {
                elements.add(
                    SlideElement.Shape(
                        id = "ppt_${index}_body",
                        left = 0.06f,
                        top = bodyTop,
                        width = if (hasImage) 0.52f else 0.88f,
                        height = (0.93f - bodyTop).coerceAtLeast(0.25f),
                        geometry = ShapeGeometry.RECT,
                        fill = FillStyle.None,
                        text = RichText(paragraphs = allBodyParagraphs),
                        placeholderType = "body"
                    )
                )
            }

            if (matchedMediaKey != null) {
                elements.add(
                    SlideElement.Image(
                        id = "ppt_${index}_img",
                        left = if (allBodyParagraphs.isNotEmpty()) 0.61f else 0.15f,
                        top = bodyTop,
                        width = if (allBodyParagraphs.isNotEmpty()) 0.34f else 0.70f,
                        height = (0.92f - bodyTop).coerceAtLeast(0.30f),
                        mediaPath = matchedMediaKey
                    )
                )
            }

            Slide(
                index = index,
                title = slideTitle.take(60),
                background = SlideBackground.Solid(ColorUtil.WHITE),
                elements = elements
            )
        }

        return Presentation(
            id = documentId,
            title = title,
            sourceUri = sourceUri,
            format = PresentationFormat.PPT,
            slideWidthPx = 960f,
            slideHeightPx = 720f, // Classic 4:3 for legacy PPT
            slideWidthPt = 720f,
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
                                                    text = "Bu .ppt dosyasından metin içeriği okunamadı.",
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

    private data class PptTextBlock(val type: Int, val text: String)
    private data class ExtractedImage(val ext: String, val bytes: ByteArray)

    private fun extractSlideTextGroups(stream: ByteArray): List<List<PptTextBlock>> {
        val groups = mutableListOf<MutableList<PptTextBlock>>()
        val buf = ByteBuffer.wrap(stream).order(ByteOrder.LITTLE_ENDIAN)

        fun walk(start: Int, end: Int, insideSlideList: Boolean) {
            var pos = start
            var currentTextType = 4 // body
            while (pos + 8 <= end) {
                val verInst = buf.getShort(pos).toInt() and 0xFFFF
                val recVer = verInst and 0x0F
                val recType = buf.getShort(pos + 2).toInt() and 0xFFFF
                val recLen = buf.getInt(pos + 4)
                pos += 8
                if (recLen < 0 || pos + recLen > end) break

                val isContainer = recVer == 0x0F
                when {
                    recType == RT_SLIDE_LIST_WITH_TEXT && isContainer -> {
                        // Instance 0 = slides (instance 1 = masters, instance 2 = notes)
                        val instance = verInst ushr 4
                        if (instance == 0) {
                            walk(pos, pos + recLen, true)
                        }
                    }
                    insideSlideList && recType == RT_SLIDE_PERSIST_ATOM -> {
                        groups.add(mutableListOf())
                    }
                    insideSlideList && recType == RT_TEXT_HEADER_ATOM && recLen >= 4 -> {
                        currentTextType = buf.getInt(pos)
                    }
                    insideSlideList && recType == RT_TEXT_CHARS_ATOM -> {
                        val txt = String(stream, pos, recLen, Charsets.UTF_16LE).trim()
                        if (txt.isNotEmpty()) {
                            if (groups.isEmpty()) groups.add(mutableListOf())
                            groups.last().add(PptTextBlock(currentTextType, txt))
                        }
                    }
                    insideSlideList && recType == RT_TEXT_BYTES_ATOM -> {
                        val txt = String(stream, pos, recLen, Charset.forName("windows-1252")).trim()
                        if (txt.isNotEmpty()) {
                            if (groups.isEmpty()) groups.add(mutableListOf())
                            groups.last().add(PptTextBlock(currentTextType, txt))
                        }
                    }
                    isContainer -> {
                        walk(pos, pos + recLen, insideSlideList)
                    }
                }
                pos += recLen
            }
        }

        walk(0, stream.size, false)

        // Fallback: if SlideListWithText wasn't found, collect all TextCharsAtom / TextBytesAtom globally
        if (groups.isEmpty()) {
            val fallbackBlocks = mutableListOf<PptTextBlock>()
            var pos = 0
            while (pos + 8 <= stream.size) {
                val verInst = buf.getShort(pos).toInt() and 0xFFFF
                val recVer = verInst and 0x0F
                val recType = buf.getShort(pos + 2).toInt() and 0xFFFF
                val recLen = buf.getInt(pos + 4)
                pos += 8
                if (recLen < 0 || pos + recLen > stream.size) break
                if (recVer != 0x0F) {
                    if (recType == RT_TEXT_CHARS_ATOM) {
                        val txt = String(stream, pos, recLen, Charsets.UTF_16LE).trim()
                        if (txt.isNotEmpty()) fallbackBlocks.add(PptTextBlock(4, txt))
                    } else if (recType == RT_TEXT_BYTES_ATOM) {
                        val txt = String(stream, pos, recLen, Charset.forName("windows-1252")).trim()
                        if (txt.isNotEmpty()) fallbackBlocks.add(PptTextBlock(4, txt))
                    }
                    pos += recLen
                }
            }
            if (fallbackBlocks.isNotEmpty()) {
                groups.add(fallbackBlocks)
            }
        }

        return groups.filter { it.isNotEmpty() }
    }

    private fun extractPictures(picturesStream: ByteArray): List<ExtractedImage> {
        val result = mutableListOf<ExtractedImage>()
        val buf = ByteBuffer.wrap(picturesStream).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 0
        while (pos + 8 <= picturesStream.size) {
            val verInst = buf.getShort(pos).toInt() and 0xFFFF
            val recType = buf.getShort(pos + 2).toInt() and 0xFFFF
            val recLen = buf.getInt(pos + 4)
            pos += 8
            if (recLen <= 0 || pos + recLen > picturesStream.size) break

            val instance = verInst ushr 4
            if (recType == BLIP_PNG || recType == BLIP_JPEG) {
                // 17 bytes header (16-byte UID + 1-byte tag), or 33 bytes if two UIDs
                val extraHeader = when {
                    recType == BLIP_PNG && (instance == 0x6E1) -> 33
                    recType == BLIP_JPEG && (instance == 0x46B || instance == 0x6E3) -> 33
                    else -> 17
                }
                if (recLen > extraHeader) {
                    val imgBytes = picturesStream.copyOfRange(pos + extraHeader, pos + recLen)
                    val ext = if (recType == BLIP_PNG) "png" else "jpg"
                    result.add(ExtractedImage(ext, imgBytes))
                }
            }
            pos += recLen
        }
        return result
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
        while (difatSec >= 0 && difatCount < numDifatSectors && difatCount < 1024) {
            val off = sectorOffset(difatSec)
            if (off + sectorSize > data.size) break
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
            if (off + sectorSize <= data.size) {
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
                if (off + sectorSize > data.size) break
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
                if (off + miniSectorSize > rootMiniStream.size) break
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
