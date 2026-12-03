package com.slidenotes.app.parser

import com.slidenotes.app.model.*
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.max

/**
 * Native Kotlin OOXML (.pptx) parser supporting:
 * - Exact slide dimensions in points (960pt 16:9, 720pt 4:3, custom)
 * - Themes, Slide Masters (txStyles + decorative shapes), Slide Layouts (placeholders + decorations)
 * - Shapes, groups, images, connectors, tables, rich text, bullets, normAutofit, paragraph spacing
 * - PowerPoint animations (p:timing -> Entrance, Exit, Emphasis, click steps)
 * - Slide transitions (p:transition)
 */
object PptxParser {

    private const val DEFAULT_WIDTH_EMU = 12192000L  // 13.333 in (16:9 modern PowerPoint = 960pt)
    private const val DEFAULT_HEIGHT_EMU = 6858000L  // 7.5 in
    private const val EMU_PER_POINT = 12700f

    private data class LevelStyle(
        val fontSizePt: Float? = null,
        val color: Int? = null,
        val bold: Boolean? = null,
        val alignment: TextAlign? = null,
        val bullet: String? = null,
        val bulletColor: Int? = null
    )

    private data class MasterTextStyles(
        val titleLevels: Map<Int, LevelStyle> = emptyMap(),
        val bodyLevels: Map<Int, LevelStyle> = emptyMap(),
        val otherLevels: Map<Int, LevelStyle> = emptyMap()
    )

    private data class PlaceholderInfo(
        val rect: NormRect,
        val levels: Map<Int, LevelStyle> = emptyMap()
    )

    private data class MasterData(
        val background: SlideBackground?,
        val placeholders: Map<String, PlaceholderInfo>,
        val txStyles: MasterTextStyles,
        val staticElements: List<SlideElement>,
        val mappedTheme: Map<String, Int>
    )

    private data class LayoutData(
        val background: SlideBackground?,
        val placeholders: Map<String, PlaceholderInfo>,
        val txStyles: MasterTextStyles,
        val staticElements: List<SlideElement>,
        val mappedTheme: Map<String, Int>
    )

    private data class NormRect(
        val left: Float,
        val top: Float,
        val width: Float,
        val height: Float
    )

    private data class Transform2D(
        val offsetX: Float,
        val offsetY: Float,
        val scaleX: Float,
        val scaleY: Float
    ) {
        fun mapX(x: Float) = offsetX + x * scaleX
        fun mapY(y: Float) = offsetY + y * scaleY
        fun mapW(w: Float) = w * scaleX
        fun mapH(h: Float) = h * scaleY

        companion object {
            val IDENTITY = Transform2D(0f, 0f, 1f, 1f)
        }
    }

    fun parse(
        inputStream: InputStream,
        documentId: String,
        title: String,
        sourceUri: String
    ): Presentation {
        val entries = readZipEntries(inputStream)
        val docFactory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            try {
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", false)
            } catch (_: Exception) {
            }
        }

        fun parseXml(path: String): Element? {
            val bytes = entries[path] ?: return null
            return try {
                docFactory.newDocumentBuilder()
                    .parse(ByteArrayInputStream(bytes))
                    .documentElement
            } catch (_: Exception) {
                null
            }
        }

        val themeColors = parseThemeColors(entries, ::parseXml)

        val presDoc = parseXml("ppt/presentation.xml")
        var slideWidthEmu = DEFAULT_WIDTH_EMU
        var slideHeightEmu = DEFAULT_HEIGHT_EMU
        if (presDoc != null) {
            val sldSz = firstDescendant(presDoc, "sldSz")
            if (sldSz != null) {
                slideWidthEmu = sldSz.getAttribute("cx").toLongOrNull() ?: DEFAULT_WIDTH_EMU
                slideHeightEmu = sldSz.getAttribute("cy").toLongOrNull() ?: DEFAULT_HEIGHT_EMU
            }
        }
        val slideWidthPt = (slideWidthEmu / EMU_PER_POINT).coerceIn(360f, 2000f)

        val presRels = parseRels(parseXml("ppt/_rels/presentation.xml.rels"), "ppt/")
        val slidePaths = mutableListOf<String>()
        if (presDoc != null) {
            val sldIdLst = firstDescendant(presDoc, "sldIdLst")
            if (sldIdLst != null) {
                for (node in childElements(sldIdLst, "sldId")) {
                    val rId = getRelId(node)
                    val target = presRels[rId]
                    if (target != null && entries.containsKey(target)) {
                        slidePaths.add(target)
                    }
                }
            }
        }
        if (slidePaths.isEmpty()) {
            entries.keys
                .filter { it.matches(Regex("ppt/slides/slide\\d+\\.xml")) }
                .sortedBy { it.replace(Regex("\\D+"), "").toIntOrNull() ?: 0 }
                .forEach { slidePaths.add(it) }
        }

        val layoutCache = mutableMapOf<String, LayoutData>()
        val masterCache = mutableMapOf<String, MasterData>()

        fun getMaster(masterPath: String): MasterData {
            return masterCache.getOrPut(masterPath) {
                val masterXml = parseXml(masterPath)
                val masterRels = parseRels(parseXml(relsPathFor(masterPath)), parentDir(masterPath))
                val mappedTheme = applyClrMap(themeColors, masterXml?.let { firstDescendant(it, "clrMap") })
                val bg = masterXml?.let { parseBackground(it, masterRels, mappedTheme) }
                val txStyles = masterXml?.let { parseMasterTxStyles(it, mappedTheme) } ?: MasterTextStyles()
                val placeholders = masterXml?.let {
                    parsePlaceholderInfo(it, slideWidthEmu, slideHeightEmu, mappedTheme)
                } ?: emptyMap()
                val staticEls = mutableListOf<SlideElement>()
                masterXml?.let { xml ->
                    val spTree = firstDescendant(xml, "cSld")?.let { firstChild(it, "spTree") }
                    if (spTree != null) {
                        parseShapeTree(
                            container = spTree,
                            slideW = slideWidthEmu.toFloat(),
                            slideH = slideHeightEmu.toFloat(),
                            transform = Transform2D.IDENTITY,
                            rels = masterRels,
                            theme = mappedTheme,
                            placeholders = emptyMap(),
                            txStyles = txStyles,
                            skipPlaceholders = true,
                            out = staticEls
                        )
                    }
                }
                MasterData(bg, placeholders, txStyles, staticEls, mappedTheme)
            }
        }

        fun getLayout(layoutPath: String): LayoutData {
            return layoutCache.getOrPut(layoutPath) {
                val layoutXml = parseXml(layoutPath)
                val layoutRels = parseRels(parseXml(relsPathFor(layoutPath)), parentDir(layoutPath))
                val masterPath = layoutRels.values.firstOrNull { it.contains("slideMasters/") }
                val master = masterPath?.let { getMaster(it) }
                val baseTheme = master?.mappedTheme ?: themeColors
                val layoutTheme = applyClrMap(baseTheme, layoutXml?.let { firstDescendant(it, "overrideClrMapping") })
                val txStyles = master?.txStyles ?: MasterTextStyles()
                val bg = layoutXml?.let { parseBackground(it, layoutRels, layoutTheme) } ?: master?.background
                val placeholders = (master?.placeholders.orEmpty()) +
                    (layoutXml?.let { parsePlaceholderInfo(it, slideWidthEmu, slideHeightEmu, layoutTheme) }.orEmpty())

                val showMasterSp = layoutXml?.getAttribute("showMasterSp") != "0"
                val staticEls = mutableListOf<SlideElement>()
                if (showMasterSp && master != null) {
                    staticEls.addAll(master.staticElements)
                }
                layoutXml?.let { xml ->
                    val spTree = firstDescendant(xml, "cSld")?.let { firstChild(it, "spTree") }
                    if (spTree != null) {
                        parseShapeTree(
                            container = spTree,
                            slideW = slideWidthEmu.toFloat(),
                            slideH = slideHeightEmu.toFloat(),
                            transform = Transform2D.IDENTITY,
                            rels = layoutRels,
                            theme = layoutTheme,
                            placeholders = emptyMap(),
                            txStyles = txStyles,
                            skipPlaceholders = true,
                            out = staticEls
                        )
                    }
                }
                LayoutData(bg, placeholders, txStyles, staticEls, layoutTheme)
            }
        }

        val slides = slidePaths.mapIndexed { index, slidePath ->
            val slideXml = parseXml(slidePath)
            val slideRels = parseRels(parseXml(relsPathFor(slidePath)), parentDir(slidePath))
            val layoutPath = slideRels.values.firstOrNull { it.contains("slideLayouts/") }
            val layout = layoutPath?.let { getLayout(it) }
            val slideTheme = applyClrMap(
                layout?.mappedTheme ?: themeColors,
                slideXml?.let { firstDescendant(it, "overrideClrMapping") }
            )

            val bg = slideXml?.let { parseBackground(it, slideRels, slideTheme) }
                ?: layout?.background
                ?: SlideBackground.Solid(slideTheme["bg1"] ?: ColorUtil.WHITE)

            val elements = mutableListOf<SlideElement>()
            val showMasterSp = slideXml?.getAttribute("showMasterSp") != "0"
            if (showMasterSp && layout != null) {
                layout.staticElements.forEachIndexed { idx, el ->
                    elements.add(prefixElementId(el, "bg_${index}_${idx}_"))
                }
            }

            if (slideXml != null) {
                val cSld = firstDescendant(slideXml, "cSld")
                val spTree = cSld?.let { firstChild(it, "spTree") }
                if (spTree != null) {
                    parseShapeTree(
                        container = spTree,
                        slideW = slideWidthEmu.toFloat(),
                        slideH = slideHeightEmu.toFloat(),
                        transform = Transform2D.IDENTITY,
                        rels = slideRels,
                        theme = slideTheme,
                        placeholders = layout?.placeholders.orEmpty(),
                        txStyles = layout?.txStyles ?: MasterTextStyles(),
                        skipPlaceholders = false,
                        out = elements
                    )
                }
            }

            val animations = slideXml?.let { parseAnimations(it) } ?: emptyList()
            val transition = slideXml?.let { parseTransition(it) } ?: SlideTransition.None

            val notesPath = slideRels.values.firstOrNull { it.contains("notesSlides/") }
            val notesText = notesPath?.let { parseXml(it) }?.let { extractAllText(it) } ?: ""

            val slideTitle = elements.filterIsInstance<SlideElement.Shape>()
                .firstOrNull { it.placeholderType == "title" || it.placeholderType == "ctrTitle" }
                ?.text?.paragraphs?.joinToString(" ") { p -> p.runs.joinToString("") { it.text } }
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: "Slayt ${index + 1}"

            Slide(
                index = index,
                title = slideTitle,
                background = bg,
                elements = elements,
                animationSteps = animations,
                transition = transition,
                notesText = notesText
            )
        }

        val media = entries.filterKeys { it.startsWith("ppt/media/") }
        val logicalWidth = 960f
        val logicalHeight = logicalWidth * (slideHeightEmu.toFloat() / max(1L, slideWidthEmu).toFloat())

        return Presentation(
            id = documentId,
            title = title,
            sourceUri = sourceUri,
            format = PresentationFormat.PPTX,
            slideWidthPx = logicalWidth,
            slideHeightPx = logicalHeight,
            slideWidthPt = slideWidthPt,
            slides = slides,
            media = media
        )
    }

    private fun prefixElementId(el: SlideElement, prefix: String): SlideElement = when (el) {
        is SlideElement.Shape -> el.copy(id = prefix + el.id)
        is SlideElement.Image -> el.copy(id = prefix + el.id)
        is SlideElement.Connector -> el.copy(id = prefix + el.id)
        is SlideElement.Table -> el.copy(id = prefix + el.id)
    }

    private fun parseMasterTxStyles(masterXml: Element, theme: Map<String, Int>): MasterTextStyles {
        val txStyles = firstDescendant(masterXml, "txStyles") ?: return MasterTextStyles()
        return MasterTextStyles(
            titleLevels = firstChild(txStyles, "titleStyle")?.let { parseLevelStyles(it, theme) } ?: emptyMap(),
            bodyLevels = firstChild(txStyles, "bodyStyle")?.let { parseLevelStyles(it, theme) } ?: emptyMap(),
            otherLevels = firstChild(txStyles, "otherStyle")?.let { parseLevelStyles(it, theme) } ?: emptyMap()
        )
    }

    private fun mapBulletSymbol(rawChar: String?, buFont: String?): String? {
        if (rawChar.isNullOrEmpty()) return rawChar
        val fontLower = buFont?.lowercase().orEmpty()
        val isSymbolFont = fontLower.contains("wingding") ||
            fontLower.contains("symbol") ||
            fontLower.contains("webding") ||
            fontLower.contains("zapf")
        val ch = rawChar[0]
        return when {
            ch == '\uF0B7' || ch == '\u2022' -> "•"
            ch == '\uF0A7' || ch == '§' -> "▪"
            ch == '\uF06E' || (isSymbolFont && (ch == 'n' || ch == 'p')) -> "▪"
            ch == '\uF071' || (isSymbolFont && (ch == 'q' || ch == 'o')) -> "▫"
            ch == '\uF06C' || (isSymbolFont && ch == 'l') -> "•"
            ch == '\uF076' || ch == '\uF075' || (isSymbolFont && (ch == 'v' || ch == 'u' || ch == 'w')) -> "◆"
            ch == '\uF0D8' || (isSymbolFont && ch == 'Ø') -> "➢"
            ch == '\uF0FC' || (isSymbolFont && ch == 'ü') -> "✓"
            ch == '\uF0E0' || ch == '\uF0E8' || (isSymbolFont && (ch == 'à' || ch == 'è')) -> "➔"
            ch in '\uF000'..'\uF0FF' -> "•"
            else -> rawChar
        }
    }

    private fun parseLevelStyles(container: Element, theme: Map<String, Int>): Map<Int, LevelStyle> {
        val map = mutableMapOf<Int, LevelStyle>()
        fun parsePPr(pPr: Element): LevelStyle {
            val defRPr = firstChild(pPr, "defRPr")
            val sz = defRPr?.getAttribute("sz")?.toFloatOrNull()?.div(100f)
            val color = defRPr?.let { firstChild(it, "solidFill") }?.let { parseColorNode(it, theme) }
            val bold = defRPr?.getAttribute("b")?.takeIf { it.isNotBlank() }?.let { it == "1" || it == "true" }
            val algn = when (pPr.getAttribute("algn")) {
                "ctr" -> TextAlign.CENTER
                "r" -> TextAlign.RIGHT
                "just" -> TextAlign.JUSTIFY
                "l" -> TextAlign.LEFT
                else -> null
            }
            val buFont = firstChild(pPr, "buFont")?.getAttribute("typeface")
            val bullet = when {
                firstChild(pPr, "buNone") != null -> ""
                else -> mapBulletSymbol(firstChild(pPr, "buChar")?.getAttribute("char"), buFont)
            }
            val bulletColor = firstChild(pPr, "buClr")?.let { parseColorNode(it, theme) }
            return LevelStyle(sz, color, bold, algn, bullet, bulletColor)
        }
        firstChild(container, "defPPr")?.let { map[0] = parsePPr(it) }
        for (lvl in 1..9) {
            val pPr = firstChild(container, "lvl${lvl}pPr") ?: continue
            map[lvl - 1] = parsePPr(pPr)
        }
        return map
    }

    private fun readZipEntries(inputStream: InputStream): Map<String, ByteArray> {
        val map = LinkedHashMap<String, ByteArray>()
        ZipInputStream(inputStream).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val normalized = entry.name.replace('\\', '/').trimStart('/')
                    map[normalized] = zis.readBytes()
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return map
    }

    private fun parseThemeColors(
        entries: Map<String, ByteArray>,
        parseXml: (String) -> Element?
    ): Map<String, Int> {
        val colors = mutableMapOf(
            "dk1" to ColorUtil.BLACK,
            "tx1" to ColorUtil.BLACK,
            "lt1" to ColorUtil.WHITE,
            "bg1" to ColorUtil.WHITE,
            "dk2" to 0xFF44546A.toInt(),
            "tx2" to 0xFF44546A.toInt(),
            "lt2" to 0xFFE7E6E6.toInt(),
            "bg2" to 0xFFE7E6E6.toInt(),
            "accent1" to 0xFF4472C4.toInt(),
            "accent2" to 0xFFED7D31.toInt(),
            "accent3" to 0xFFA5A5A5.toInt(),
            "accent4" to 0xFFFFC000.toInt(),
            "accent5" to 0xFF5B9BD5.toInt(),
            "accent6" to 0xFF70AD47.toInt(),
            "hlink" to 0xFF0563C1.toInt(),
            "folHlink" to 0xFF954F72.toInt()
        )
        val themePath = entries.keys.firstOrNull { it.startsWith("ppt/theme/theme") && it.endsWith(".xml") }
            ?: return colors
        val themeXml = parseXml(themePath) ?: return colors
        val clrScheme = firstDescendant(themeXml, "clrScheme") ?: return colors
        for (child in childElements(clrScheme)) {
            val name = child.localName ?: continue
            val srgb = firstChild(child, "srgbClr")
            val sysClr = firstChild(child, "sysClr")
            val hex = srgb?.getAttribute("val")
                ?: sysClr?.getAttribute("lastClr")
                ?: sysClr?.getAttribute("val")
            if (!hex.isNullOrBlank()) {
                val parsed = ColorUtil.parseHexRgb(hex)
                colors[name] = parsed
                when (name) {
                    "dk1" -> colors["tx1"] = parsed
                    "lt1" -> colors["bg1"] = parsed
                    "dk2" -> colors["tx2"] = parsed
                    "lt2" -> colors["bg2"] = parsed
                }
            }
        }
        return colors
    }

    private fun parseRels(relsDoc: Element?, baseDir: String): Map<String, String> {
        if (relsDoc == null) return emptyMap()
        val map = mutableMapOf<String, String>()
        for (rel in childElements(relsDoc, "Relationship")) {
            val id = rel.getAttribute("Id")
            val target = rel.getAttribute("Target")
            if (id.isNotBlank() && target.isNotBlank()) {
                map[id] = resolveRelativePath(baseDir, target)
            }
        }
        return map
    }

    private fun resolveRelativePath(baseDir: String, target: String): String {
        if (target.startsWith("/")) return target.trimStart('/')
        val parts = (baseDir.trimEnd('/') + "/" + target).split("/").filter { it.isNotEmpty() }
        val stack = ArrayDeque<String>()
        for (p in parts) {
            when (p) {
                "." -> {}
                ".." -> if (stack.isNotEmpty()) stack.removeLast()
                else -> stack.addLast(p)
            }
        }
        return stack.joinToString("/")
    }

    private fun parentDir(path: String): String {
        val idx = path.lastIndexOf('/')
        return if (idx >= 0) path.substring(0, idx + 1) else ""
    }

    private fun relsPathFor(xmlPath: String): String {
        val idx = xmlPath.lastIndexOf('/')
        return if (idx >= 0) {
            xmlPath.substring(0, idx + 1) + "_rels/" + xmlPath.substring(idx + 1) + ".rels"
        } else {
            "_rels/$xmlPath.rels"
        }
    }

    private fun parseBackground(
        slideOrLayout: Element,
        rels: Map<String, String>,
        theme: Map<String, Int>
    ): SlideBackground? {
        val cSld = firstDescendant(slideOrLayout, "cSld") ?: return null
        val bg = firstChild(cSld, "bg") ?: return null
        val bgPr = firstChild(bg, "bgPr")
        if (bgPr != null) {
            val fill = parseFillStyle(bgPr, rels, theme)
            return when (fill) {
                is FillStyle.Solid -> SlideBackground.Solid(fill.color)
                is FillStyle.Gradient -> SlideBackground.Gradient(fill.startColor, fill.endColor, fill.angleDeg)
                is FillStyle.Image -> SlideBackground.Image(fill.mediaPath)
                FillStyle.None -> null
            }
        }
        val bgRef = firstChild(bg, "bgRef")
        if (bgRef != null) {
            val color = parseColorNode(bgRef, theme)
            if (color != null) return SlideBackground.Solid(color)
        }
        return null
    }

    private fun parsePlaceholderInfo(
        layoutOrMaster: Element,
        slideW: Long,
        slideH: Long,
        theme: Map<String, Int>
    ): Map<String, PlaceholderInfo> {
        val map = mutableMapOf<String, PlaceholderInfo>()
        val cSld = firstDescendant(layoutOrMaster, "cSld") ?: return map
        val spTree = firstChild(cSld, "spTree") ?: return map
        for (sp in childElements(spTree, "sp")) {
            val ph = firstDescendant(sp, "ph") ?: continue
            val type = ph.getAttribute("type").ifBlank { "body" }
            val idx = ph.getAttribute("idx")
            val xfrm = firstDescendant(sp, "xfrm") ?: continue
            val rect = readRect(xfrm, slideW.toFloat(), slideH.toFloat(), Transform2D.IDENTITY) ?: continue
            val lstStyle = firstChild(sp, "txBody")?.let { firstChild(it, "lstStyle") }
            val levels = lstStyle?.let { parseLevelStyles(it, theme) } ?: emptyMap()
            val info = PlaceholderInfo(rect, levels)
            if (idx.isNotBlank()) {
                map["idx:$idx"] = info
                map["$type:$idx"] = info
            }
            map.putIfAbsent(type, info)
        }
        return map
    }

    private fun parseShapeTree(
        container: Element,
        slideW: Float,
        slideH: Float,
        transform: Transform2D,
        rels: Map<String, String>,
        theme: Map<String, Int>,
        placeholders: Map<String, PlaceholderInfo>,
        txStyles: MasterTextStyles,
        skipPlaceholders: Boolean,
        out: MutableList<SlideElement>
    ) {
        for (child in childElements(container)) {
            when (child.localName) {
                "sp" -> {
                    if (skipPlaceholders && firstDescendant(child, "ph") != null) continue
                    parseShape(child, slideW, slideH, transform, rels, theme, placeholders, txStyles)?.let { out.add(it) }
                }
                "pic" -> parsePicture(child, slideW, slideH, transform, rels)?.let { out.add(it) }
                "cxnSp" -> parseConnector(child, slideW, slideH, transform, theme)?.let { out.add(it) }
                "graphicFrame" -> parseGraphicFrame(child, slideW, slideH, transform, theme)?.let { out.add(it) }
                "grpSp" -> parseGroup(child, slideW, slideH, transform, rels, theme, placeholders, txStyles, skipPlaceholders, out)
            }
        }
    }

    private fun parseGroup(
        grpSp: Element,
        slideW: Float,
        slideH: Float,
        parentTransform: Transform2D,
        rels: Map<String, String>,
        theme: Map<String, Int>,
        placeholders: Map<String, PlaceholderInfo>,
        txStyles: MasterTextStyles,
        skipPlaceholders: Boolean,
        out: MutableList<SlideElement>
    ) {
        val grpSpPr = firstChild(grpSp, "grpSpPr")
        val xfrm = grpSpPr?.let { firstChild(it, "xfrm") }
        val nextTransform = if (xfrm != null) {
            val off = firstChild(xfrm, "off")
            val ext = firstChild(xfrm, "ext")
            val chOff = firstChild(xfrm, "chOff")
            val chExt = firstChild(xfrm, "chExt")
            val gx = (off?.getAttribute("x")?.toFloatOrNull() ?: 0f) / slideW
            val gy = (off?.getAttribute("y")?.toFloatOrNull() ?: 0f) / slideH
            val gw = (ext?.getAttribute("cx")?.toFloatOrNull() ?: slideW) / slideW
            val gh = (ext?.getAttribute("cy")?.toFloatOrNull() ?: slideH) / slideH
            val cx = (chOff?.getAttribute("x")?.toFloatOrNull() ?: 0f) / slideW
            val cy = (chOff?.getAttribute("y")?.toFloatOrNull() ?: 0f) / slideH
            val cw = (chExt?.getAttribute("cx")?.toFloatOrNull() ?: slideW).coerceAtLeast(1f) / slideW
            val ch = (chExt?.getAttribute("cy")?.toFloatOrNull() ?: slideH).coerceAtLeast(1f) / slideH

            val sx = parentTransform.scaleX * (gw / cw)
            val sy = parentTransform.scaleY * (gh / ch)
            val ox = parentTransform.mapX(gx) - cx * sx
            val oy = parentTransform.mapY(gy) - cy * sy
            Transform2D(ox, oy, sx, sy)
        } else {
            parentTransform
        }

        val grpId = firstChild(grpSp, "nvGrpSpPr")
            ?.let { firstChild(it, "cNvPr") }
            ?.getAttribute("id")
            ?.ifBlank { null }

        val grpChildren = mutableListOf<SlideElement>()
        parseShapeTree(grpSp, slideW, slideH, nextTransform, rels, theme, placeholders, txStyles, skipPlaceholders, grpChildren)
        if (grpId != null) {
            for (el in grpChildren) {
                out.add(addGroupId(el, grpId))
            }
        } else {
            out.addAll(grpChildren)
        }
    }

    private fun addGroupId(el: SlideElement, grpId: String): SlideElement = when (el) {
        is SlideElement.Shape -> el.copy(groupIds = el.groupIds + grpId)
        is SlideElement.Image -> el.copy(groupIds = el.groupIds + grpId)
        is SlideElement.Connector -> el.copy(groupIds = el.groupIds + grpId)
        is SlideElement.Table -> el.copy(groupIds = el.groupIds + grpId)
    }

    private fun parseShape(
        sp: Element,
        slideW: Float,
        slideH: Float,
        transform: Transform2D,
        rels: Map<String, String>,
        theme: Map<String, Int>,
        placeholders: Map<String, PlaceholderInfo>,
        txStyles: MasterTextStyles
    ): SlideElement.Shape? {
        val nvSpPr = firstChild(sp, "nvSpPr")
        val cNvPr = nvSpPr?.let { firstChild(it, "cNvPr") }
        val id = cNvPr?.getAttribute("id")?.ifBlank { null } ?: "sp_${System.nanoTime()}"
        val ph = nvSpPr?.let { firstDescendant(it, "ph") }
        val rawPhType = ph?.getAttribute("type")?.ifBlank { null }
        val phType = rawPhType ?: if (ph != null) "body" else null
        val phIdx = ph?.getAttribute("idx")?.ifBlank { null }

        // Match placeholder by idx first (most specific), then type:idx, then type
        val phInfo = (if (phIdx != null) placeholders["idx:$phIdx"] else null)
            ?: (if (phType != null && phIdx != null) placeholders["$phType:$phIdx"] else null)
            ?: (if (phType != null) placeholders[phType] else null)

        val spPr = firstChild(sp, "spPr")
        val xfrm = spPr?.let { firstChild(it, "xfrm") }
        val rect = xfrm?.let { readRect(it, slideW, slideH, transform) }
            ?: phInfo?.rect
            ?: return null

        if (rect.width <= 0.0005f && rect.height <= 0.0005f) return null

        val rotation = (xfrm?.getAttribute("rot")?.toFloatOrNull() ?: 0f) / 60000f
        val flipH = xfrm?.getAttribute("flipH") == "1"
        val flipV = xfrm?.getAttribute("flipV") == "1"

        val prstGeom = spPr?.let { firstChild(it, "prstGeom") }?.getAttribute("prst")
        val geometry = mapGeometry(prstGeom)
        val extNode = xfrm?.let { firstChild(it, "ext") }
        val shapeWemu = (extNode?.getAttribute("cx")?.toFloatOrNull() ?: (rect.width * slideW)).coerceAtLeast(1f)
        val shapeHemu = (extNode?.getAttribute("cy")?.toFloatOrNull() ?: (rect.height * slideH)).coerceAtLeast(1f)
        val customPaths = spPr?.let { firstChild(it, "custGeom") }
            ?.let { parseCustomGeometry(it, shapeWemu, shapeHemu) }
            .orEmpty()

        val lnNode = spPr?.let { firstChild(it, "ln") }
        val hasStartArrow = lnNode?.let { firstChild(it, "headEnd")?.getAttribute("type") }
            ?.let { it.isNotBlank() && it != "none" } ?: false
        val hasEndArrow = lnNode?.let { firstChild(it, "tailEnd")?.getAttribute("type") }
            ?.let { it.isNotBlank() && it != "none" } ?: false

        var fill = spPr?.let { parseFillStyle(it, rels, theme) } ?: FillStyle.None
        var stroke = spPr?.let { parseStrokeStyle(it, theme) }

        val style = firstChild(sp, "style")
        if (fill is FillStyle.None && spPr?.let { firstChild(it, "noFill") } == null && style != null) {
            val fillRef = firstChild(style, "fillRef")
            val idx = fillRef?.getAttribute("idx")?.toIntOrNull() ?: 0
            if (fillRef != null && idx > 0) {
                parseColorNode(fillRef, theme)?.let { fill = FillStyle.Solid(it) }
            }
        }
        if (stroke == null && style != null) {
            val lnRef = firstChild(style, "lnRef")
            val idx = lnRef?.getAttribute("idx")?.toIntOrNull() ?: 0
            if (lnRef != null && idx > 0) {
                parseColorNode(lnRef, theme)?.let { stroke = StrokeStyle(color = it, widthPt = 1f) }
            }
        }

        // Resolve inherited text level styles: Master txStyles -> Layout placeholder lstStyle -> Shape lstStyle
        val masterLevels = when (phType) {
            "title", "ctrTitle" -> txStyles.titleLevels
            "body", "subTitle", "obj" -> txStyles.bodyLevels
            else -> txStyles.otherLevels
        }
        val txBody = firstChild(sp, "txBody")
        val shapeLevels = txBody?.let { firstChild(it, "lstStyle") }?.let { parseLevelStyles(it, theme) } ?: emptyMap()

        val fallbackFontPt = when (phType) {
            "ctrTitle", "title" -> 32f
            "subTitle" -> 20f
            "ftr", "dt", "sldNum" -> 11f
            else -> 16f
        }
        val shapeFillColor = when (val f = fill) {
            is FillStyle.Solid -> f.color
            is FillStyle.Gradient -> f.startColor
            else -> null
        }
        val isDarkShapeFill = shapeFillColor != null &&
            (0.299 * ColorUtil.red(shapeFillColor) + 0.587 * ColorUtil.green(shapeFillColor) + 0.114 * ColorUtil.blue(shapeFillColor)) < 110.0

        val fallbackColor = style?.let { firstChild(it, "fontRef") }?.let { parseColorNode(it, theme) }
            ?: (if (isDarkShapeFill) ColorUtil.WHITE else null)
            ?: theme["tx1"]
            ?: ColorUtil.DARK_TEXT

        val richText = txBody?.let {
            parseRichText(
                txBody = it,
                slideW = slideW,
                theme = theme,
                masterLevels = masterLevels,
                layoutLevels = phInfo?.levels.orEmpty(),
                shapeLevels = shapeLevels,
                fallbackFontPt = fallbackFontPt,
                fallbackColor = fallbackColor,
                centerDefault = phType == "ctrTitle"
            )
        }

        if (fill is FillStyle.None && stroke == null &&
            (richText == null || richText.paragraphs.all { p -> p.runs.all { it.text.isBlank() } })
        ) {
            return null
        }

        return SlideElement.Shape(
            id = id,
            left = rect.left,
            top = rect.top,
            width = rect.width,
            height = rect.height,
            rotationDeg = rotation,
            flipH = flipH,
            flipV = flipV,
            geometry = geometry,
            fill = fill,
            stroke = stroke,
            text = richText,
            placeholderType = phType,
            customPaths = customPaths,
            hasStartArrow = hasStartArrow,
            hasEndArrow = hasEndArrow
        )
    }

    private fun parseCustomGeometry(
        custGeom: Element,
        fallbackW: Float,
        fallbackH: Float
    ): List<CustomSubPath> {
        val pathLst = firstChild(custGeom, "pathLst") ?: return emptyList()
        val result = mutableListOf<CustomSubPath>()
        for (pathEl in childElements(pathLst, "path")) {
            val pw = pathEl.getAttribute("w").toFloatOrNull()?.takeIf { it > 0f } ?: fallbackW
            val ph = pathEl.getAttribute("h").toFloatOrNull()?.takeIf { it > 0f } ?: fallbackH
            val fillAttr = pathEl.getAttribute("fill")
            val strokeAttr = pathEl.getAttribute("stroke")
            val fillAllowed = fillAttr != "none"
            val strokeAllowed = strokeAttr != "0" && strokeAttr != "false"

            val cmds = mutableListOf<CustomPathCmd>()
            for (cmdEl in childElements(pathEl)) {
                when (cmdEl.localName) {
                    "moveTo" -> {
                        val pt = firstChild(cmdEl, "pt") ?: continue
                        val x = (pt.getAttribute("x").toFloatOrNull() ?: 0f) / pw
                        val y = (pt.getAttribute("y").toFloatOrNull() ?: 0f) / ph
                        cmds.add(CustomPathCmd.MoveTo(x, y))
                    }
                    "lnTo" -> {
                        val pt = firstChild(cmdEl, "pt") ?: continue
                        val x = (pt.getAttribute("x").toFloatOrNull() ?: 0f) / pw
                        val y = (pt.getAttribute("y").toFloatOrNull() ?: 0f) / ph
                        cmds.add(CustomPathCmd.LineTo(x, y))
                    }
                    "cubicBezTo" -> {
                        val pts = childElements(cmdEl, "pt")
                        if (pts.size >= 3) {
                            cmds.add(
                                CustomPathCmd.CubicTo(
                                    x1 = (pts[0].getAttribute("x").toFloatOrNull() ?: 0f) / pw,
                                    y1 = (pts[0].getAttribute("y").toFloatOrNull() ?: 0f) / ph,
                                    x2 = (pts[1].getAttribute("x").toFloatOrNull() ?: 0f) / pw,
                                    y2 = (pts[1].getAttribute("y").toFloatOrNull() ?: 0f) / ph,
                                    x3 = (pts[2].getAttribute("x").toFloatOrNull() ?: 0f) / pw,
                                    y3 = (pts[2].getAttribute("y").toFloatOrNull() ?: 0f) / ph
                                )
                            )
                        }
                    }
                    "quadBezTo" -> {
                        val pts = childElements(cmdEl, "pt")
                        if (pts.size >= 2) {
                            cmds.add(
                                CustomPathCmd.QuadTo(
                                    x1 = (pts[0].getAttribute("x").toFloatOrNull() ?: 0f) / pw,
                                    y1 = (pts[0].getAttribute("y").toFloatOrNull() ?: 0f) / ph,
                                    x2 = (pts[1].getAttribute("x").toFloatOrNull() ?: 0f) / pw,
                                    y2 = (pts[1].getAttribute("y").toFloatOrNull() ?: 0f) / ph
                                )
                            )
                        }
                    }
                    "close" -> cmds.add(CustomPathCmd.Close)
                }
            }
            if (cmds.isNotEmpty()) {
                result.add(CustomSubPath(cmds, fillAllowed, strokeAllowed))
            }
        }
        return result
    }

    private fun parsePicture(
        pic: Element,
        slideW: Float,
        slideH: Float,
        transform: Transform2D,
        rels: Map<String, String>
    ): SlideElement.Image? {
        val cNvPr = firstDescendant(pic, "cNvPr")
        val id = cNvPr?.getAttribute("id")?.ifBlank { null } ?: "pic_${System.nanoTime()}"
        val blipFill = firstChild(pic, "blipFill") ?: return null
        val blip = firstDescendant(blipFill, "blip") ?: return null
        val rId = getEmbedId(blip) ?: return null
        val mediaPath = rels[rId] ?: return null

        val spPr = firstChild(pic, "spPr") ?: return null
        val xfrm = firstChild(spPr, "xfrm") ?: return null
        val rect = readRect(xfrm, slideW, slideH, transform) ?: return null
        val rotation = (xfrm.getAttribute("rot").toFloatOrNull() ?: 0f) / 60000f
        val flipH = xfrm.getAttribute("flipH") == "1"
        val flipV = xfrm.getAttribute("flipV") == "1"

        val srcRect = firstChild(blipFill, "srcRect")
        val cropL = (srcRect?.getAttribute("l")?.toFloatOrNull() ?: 0f) / 100000f
        val cropT = (srcRect?.getAttribute("t")?.toFloatOrNull() ?: 0f) / 100000f
        val cropR = (srcRect?.getAttribute("r")?.toFloatOrNull() ?: 0f) / 100000f
        val cropB = (srcRect?.getAttribute("b")?.toFloatOrNull() ?: 0f) / 100000f

        val prst = firstChild(spPr, "prstGeom")?.getAttribute("prst")
        val cornerRadius = if (prst == "roundRect") 0.08f else 0f

        return SlideElement.Image(
            id = id,
            left = rect.left,
            top = rect.top,
            width = rect.width,
            height = rect.height,
            rotationDeg = rotation,
            flipH = flipH,
            flipV = flipV,
            mediaPath = mediaPath,
            cornerRadiusRatio = cornerRadius,
            cropLeft = cropL.coerceIn(0f, 0.45f),
            cropTop = cropT.coerceIn(0f, 0.45f),
            cropRight = cropR.coerceIn(0f, 0.45f),
            cropBottom = cropB.coerceIn(0f, 0.45f)
        )
    }

    private fun parseConnector(
        cxn: Element,
        slideW: Float,
        slideH: Float,
        transform: Transform2D,
        theme: Map<String, Int>
    ): SlideElement.Connector? {
        val cNvPr = firstDescendant(cxn, "cNvPr")
        val id = cNvPr?.getAttribute("id")?.ifBlank { null } ?: "cxn_${System.nanoTime()}"
        val spPr = firstChild(cxn, "spPr") ?: return null
        val xfrm = firstChild(spPr, "xfrm") ?: return null
        val rect = readRect(xfrm, slideW, slideH, transform) ?: return null
        val rotation = (xfrm.getAttribute("rot").toFloatOrNull() ?: 0f) / 60000f
        val flipH = xfrm.getAttribute("flipH") == "1"
        val flipV = xfrm.getAttribute("flipV") == "1"

        val ln = firstChild(spPr, "ln")
        val stroke = parseStrokeStyle(spPr, theme)
            ?: StrokeStyle(color = theme["accent1"] ?: ColorUtil.DARK_GRAY, widthPt = 1.5f)
        val hasStartArrow = ln?.let { firstChild(it, "headEnd")?.getAttribute("type") }
            ?.let { it.isNotBlank() && it != "none" } ?: false
        val hasEndArrow = ln?.let { firstChild(it, "tailEnd")?.getAttribute("type") }
            ?.let { it.isNotBlank() && it != "none" } ?: false

        return SlideElement.Connector(
            id = id,
            left = rect.left,
            top = rect.top,
            width = rect.width,
            height = rect.height,
            rotationDeg = rotation,
            flipH = flipH,
            flipV = flipV,
            stroke = stroke,
            hasStartArrow = hasStartArrow,
            hasEndArrow = hasEndArrow
        )
    }

    private fun parseGraphicFrame(
        frame: Element,
        slideW: Float,
        slideH: Float,
        transform: Transform2D,
        theme: Map<String, Int>
    ): SlideElement.Table? {
        val tbl = firstDescendant(frame, "tbl") ?: return null
        val cNvPr = firstDescendant(frame, "cNvPr")
        val id = cNvPr?.getAttribute("id")?.ifBlank { null } ?: "tbl_${System.nanoTime()}"
        val xfrm = firstChild(frame, "xfrm") ?: return null
        val rect = readRect(xfrm, slideW, slideH, transform) ?: return null

        val tblGrid = firstChild(tbl, "tblGrid")
        val rawCols = tblGrid?.let { childElements(it, "gridCol") }
            ?.map { it.getAttribute("w").toFloatOrNull() ?: 1f }
            ?.takeIf { it.isNotEmpty() }
            ?: listOf(1f)
        val totalColW = rawCols.sum().coerceAtLeast(1f)
        val colWidths = rawCols.map { it / totalColW }

        val trList = childElements(tbl, "tr")
        val rawRowHeights = trList.map { (it.getAttribute("h").toFloatOrNull() ?: 1f).coerceAtLeast(1f) }
        val totalRowH = rawRowHeights.sum().coerceAtLeast(1f)

        val rows = trList.mapIndexed { rIdx, tr ->
            val cells = childElements(tr, "tc").map { tc ->
                val tcPr = firstChild(tc, "tcPr")
                val fill = tcPr?.let { parseFillStyle(it, emptyMap(), theme) }
                val fillColor = (fill as? FillStyle.Solid)?.color
                    ?: if (rIdx == 0) ColorUtil.withAlpha(theme["accent1"] ?: 0xFF4472C4.toInt(), 45) else null
                val txBody = firstChild(tc, "txBody")
                val text = txBody?.let {
                    parseRichText(it, slideW, theme, emptyMap(), emptyMap(), emptyMap(), 12f, ColorUtil.DARK_TEXT, false)
                } ?: RichText(emptyList())
                val colSpan = tc.getAttribute("gridSpan").toIntOrNull() ?: 1
                val rowSpan = tc.getAttribute("rowSpan").toIntOrNull() ?: 1
                TableCell(
                    text = text,
                    fillColor = fillColor,
                    colSpan = colSpan,
                    rowSpan = rowSpan
                )
            }
            TableRow(
                heightRatio = rawRowHeights[rIdx] / totalRowH,
                cells = cells
            )
        }

        return SlideElement.Table(
            id = id,
            left = rect.left,
            top = rect.top,
            width = rect.width,
            height = rect.height,
            rows = rows,
            colWidths = colWidths
        )
    }

    private fun parseRichText(
        txBody: Element,
        slideW: Float,
        theme: Map<String, Int>,
        masterLevels: Map<Int, LevelStyle>,
        layoutLevels: Map<Int, LevelStyle>,
        shapeLevels: Map<Int, LevelStyle>,
        fallbackFontPt: Float,
        fallbackColor: Int,
        centerDefault: Boolean
    ): RichText {
        val bodyPr = firstChild(txBody, "bodyPr")
        val vAlign = when (bodyPr?.getAttribute("anchor")) {
            "ctr" -> VerticalAlign.MIDDLE
            "b" -> VerticalAlign.BOTTOM
            else -> VerticalAlign.TOP
        }

        // Standard PowerPoint default margins: 91440 EMU (0.1in) L/R, 45720 EMU (0.05in) T/B
        val padL = (bodyPr?.getAttribute("lIns")?.toFloatOrNull() ?: 91440f) / slideW
        val padR = (bodyPr?.getAttribute("rIns")?.toFloatOrNull() ?: 91440f) / slideW
        val padT = (bodyPr?.getAttribute("tIns")?.toFloatOrNull() ?: 45720f) / slideW
        val padB = (bodyPr?.getAttribute("bIns")?.toFloatOrNull() ?: 45720f) / slideW

        val normAutofit = bodyPr?.let { firstChild(it, "normAutofit") }
        val spAutoFit = bodyPr?.let { firstChild(it, "spAutoFit") }
        val autoFitMode = when {
            spAutoFit != null -> TextAutoFitMode.SHAPE_FIT
            normAutofit != null -> TextAutoFitMode.NORM_FIT
            else -> TextAutoFitMode.NONE
        }
        val fontScale = (normAutofit?.getAttribute("fontScale")?.toFloatOrNull()?.div(100000f) ?: 1f)
            .coerceIn(0.45f, 1f)
        val wrapText = bodyPr?.getAttribute("wrap") != "none"

        val paragraphs = mutableListOf<TextParagraph>()
        var autoNumCounter = 1

        for (p in childElements(txBody, "p")) {
            val pPr = firstChild(p, "pPr")
            val level = pPr?.getAttribute("lvl")?.toIntOrNull() ?: 0

            val mLvl = masterLevels[level] ?: masterLevels[0]
            val lLvl = layoutLevels[level] ?: layoutLevels[0]
            val sLvl = shapeLevels[level] ?: shapeLevels[0]

            val inheritedAlign = sLvl?.alignment ?: lLvl?.alignment ?: mLvl?.alignment
            val algn = when (pPr?.getAttribute("algn")) {
                "ctr" -> TextAlign.CENTER
                "r" -> TextAlign.RIGHT
                "just" -> TextAlign.JUSTIFY
                "l" -> TextAlign.LEFT
                else -> inheritedAlign ?: if (centerDefault) TextAlign.CENTER else TextAlign.LEFT
            }

            val hasBuNone = pPr?.let { firstChild(it, "buNone") } != null
            val buFont = pPr?.let { firstChild(it, "buFont")?.getAttribute("typeface") }
            val buChar = mapBulletSymbol(pPr?.let { firstChild(it, "buChar")?.getAttribute("char") }, buFont)
            val buAutoNum = pPr?.let { firstChild(it, "buAutoNum") }
            val inheritedBullet = (sLvl?.bullet ?: lLvl?.bullet ?: mLvl?.bullet)?.takeIf { it.isNotEmpty() }
            val bullet = when {
                hasBuNone -> null
                !buChar.isNullOrEmpty() -> buChar
                buAutoNum != null -> "${autoNumCounter++}."
                else -> inheritedBullet
            }
            val bulletColor = pPr?.let { firstChild(it, "buClr") }?.let { parseColorNode(it, theme) }
                ?: sLvl?.bulletColor
                ?: lLvl?.bulletColor
                ?: mLvl?.bulletColor

            val spcBefPt = pPr?.let { firstChild(it, "spcBef") }?.let { firstChild(it, "spcPts")?.getAttribute("val")?.toFloatOrNull()?.div(100f) } ?: 0f
            val spcAftPt = pPr?.let { firstChild(it, "spcAft") }?.let { firstChild(it, "spcPts")?.getAttribute("val")?.toFloatOrNull()?.div(100f) } ?: 2f
            val lnSpcPct = pPr?.let { firstChild(it, "lnSpc") }?.let { firstChild(it, "spcPct")?.getAttribute("val")?.toFloatOrNull()?.div(100000f) } ?: 1.10f
            val leftMarginPt = (pPr?.getAttribute("marL")?.toFloatOrNull()?.div(EMU_PER_POINT) ?: 0f).coerceIn(0f, 360f)
            val defTabSzPt = (pPr?.getAttribute("defTabSz")?.toFloatOrNull()?.div(EMU_PER_POINT) ?: 72f).coerceIn(18f, 216f)
            val tabStopsPt = pPr?.let { firstChild(it, "tabLst") }
                ?.let { tabLst ->
                    childElements(tabLst, "tab").mapNotNull { tab ->
                        tab.getAttribute("pos").toFloatOrNull()?.div(EMU_PER_POINT)?.takeIf { it > 0f }
                    }.sorted()
                }.orEmpty()
            val endParaRPr = firstChild(p, "endParaRPr")
            val emptyFontSizePt = ((endParaRPr?.getAttribute("sz")?.toFloatOrNull()?.div(100f))
                ?: sLvl?.fontSizePt ?: lLvl?.fontSizePt ?: mLvl?.fontSizePt ?: fallbackFontPt) * fontScale

            val defRPr = pPr?.let { firstChild(it, "defRPr") }
            val pFontPt = (defRPr?.getAttribute("sz")?.toFloatOrNull()?.div(100f))
                ?: sLvl?.fontSizePt
                ?: lLvl?.fontSizePt
                ?: mLvl?.fontSizePt
                ?: fallbackFontPt
            val pColor = defRPr?.let { firstChild(it, "solidFill") }?.let { parseColorNode(it, theme) }
                ?: sLvl?.color
                ?: lLvl?.color
                ?: mLvl?.color
                ?: fallbackColor
            val pBold = defRPr?.getAttribute("b")?.takeIf { it.isNotBlank() }?.let { it == "1" || it == "true" }
                ?: sLvl?.bold
                ?: lLvl?.bold
                ?: mLvl?.bold
                ?: false

            val runs = mutableListOf<TextRun>()
            for (child in childElements(p)) {
                when (child.localName) {
                    "r", "fld" -> {
                        val rPr = firstChild(child, "rPr")
                        val tNode = firstChild(child, "t")
                        val text = tNode?.textContent ?: ""
                        if (text.isNotEmpty()) {
                            val sz = ((rPr?.getAttribute("sz")?.toFloatOrNull()?.div(100f)) ?: pFontPt) * fontScale
                            val boldAttr = rPr?.getAttribute("b")
                            val bold = if (!boldAttr.isNullOrBlank()) (boldAttr == "1" || boldAttr == "true") else pBold
                            val italic = rPr?.getAttribute("i") == "1" || rPr?.getAttribute("i") == "true"
                            val underline = rPr?.getAttribute("u")?.let { it.isNotBlank() && it != "none" } ?: false
                            val strike = rPr?.getAttribute("strike")?.let { it.isNotBlank() && it != "noStrike" } ?: false
                            val runColor = rPr?.let { firstChild(it, "solidFill") }?.let { parseColorNode(it, theme) }
                                ?: pColor
                            val fontFamily = rPr?.let { firstChild(it, "latin")?.getAttribute("typeface") }
                            val baselinePct = rPr?.getAttribute("baseline")?.toFloatOrNull()?.div(1000f) ?: 0f
                            runs.add(
                                TextRun(
                                    text = text,
                                    fontSizePt = sz.coerceIn(6f, 96f),
                                    color = runColor,
                                    bold = bold,
                                    italic = italic,
                                    underline = underline,
                                    strikethrough = strike,
                                    fontFamily = fontFamily,
                                    baselinePercent = baselinePct
                                )
                            )
                        }
                    }
                    "br" -> {
                        runs.add(TextRun(text = "\n", fontSizePt = pFontPt * fontScale, color = pColor))
                    }
                    "tab" -> {
                        runs.add(TextRun(text = "\t", fontSizePt = pFontPt * fontScale, color = pColor))
                    }
                }
            }

            paragraphs.add(
                TextParagraph(
                    runs = runs,
                    alignment = algn,
                    bullet = bullet,
                    bulletColor = bulletColor,
                    level = level,
                    spaceBeforePt = spcBefPt,
                    spaceAfterPt = spcAftPt,
                    lineSpacingMultiplier = lnSpcPct.coerceIn(0.9f, 2.0f),
                    leftMarginPt = leftMarginPt,
                    defaultTabSizePt = defTabSzPt,
                    tabStopsPt = tabStopsPt,
                    emptyFontSizePt = emptyFontSizePt.coerceIn(8f, 64f)
                )
            )
        }

        return RichText(
            paragraphs = paragraphs,
            verticalAlign = vAlign,
            paddingLeftRatio = padL.coerceIn(0f, 0.08f),
            paddingTopRatio = padT.coerceIn(0f, 0.08f),
            paddingRightRatio = padR.coerceIn(0f, 0.08f),
            paddingBottomRatio = padB.coerceIn(0f, 0.08f),
            fontScale = fontScale,
            wrapText = wrapText,
            autoFitMode = autoFitMode
        )
    }

    private fun parseAnimations(slideXml: Element): List<AnimationStep> {
        val timing = firstDescendant(slideXml, "timing") ?: return emptyList()
        val tnLst = firstDescendant(timing, "tnLst") ?: return emptyList()

        val allSeqs = allDescendants(tnLst, "seq")
        val mainSeq = allSeqs.firstOrNull { seq ->
            firstDescendant(seq, "cTn")?.getAttribute("nodeType") == "mainSeq"
        } ?: allSeqs.firstOrNull() ?: return emptyList()

        val mainCTn = firstChild(mainSeq, "cTn") ?: return emptyList()
        val mainChildTnLst = firstChild(mainCTn, "childTnLst") ?: return emptyList()

        val steps = mutableListOf<AnimationStep>()
        var stepIdx = 0

        for (clickGroupPar in childElements(mainChildTnLst, "par")) {
            val effectsInClick = mutableListOf<AnimationEffect>()
            collectAnimationEffects(clickGroupPar, effectsInClick)
            if (effectsInClick.isNotEmpty()) {
                val unique = effectsInClick.distinctBy { "${it.targetElementId}_${it.animClass}" }
                steps.add(AnimationStep(stepIndex = stepIdx++, effects = unique))
            }
        }

        return steps
    }

    private fun collectAnimationEffects(node: Element, out: MutableList<AnimationEffect>) {
        val cTnNodes = allDescendants(node, "cTn")
        for (cTn in cTnNodes) {
            val presetClass = cTn.getAttribute("presetClass")
            if (presetClass.isBlank()) continue

            val animClass = when (presetClass) {
                "entr" -> AnimationClass.ENTRANCE
                "exit" -> AnimationClass.EXIT
                "emph", "path" -> AnimationClass.EMPHASIS
                else -> continue
            }

            val presetId = cTn.getAttribute("presetID").toIntOrNull() ?: 1
            val presetSubtype = cTn.getAttribute("presetSubtype").toIntOrNull() ?: 0
            val durMs = cTn.getAttribute("dur").toIntOrNull()?.coerceIn(150, 2500) ?: 450

            val parentPar = cTn.parentNode as? Element ?: cTn
            val spTgts = allDescendants(parentPar, "spTgt")
            if (spTgts.isEmpty()) continue
            val (type, direction) = mapPresetAnimation(animClass, presetId, presetSubtype)
            for (spTgt in spTgts) {
                val spid = spTgt.getAttribute("spid")
                if (spid.isBlank()) continue
                out.add(
                    AnimationEffect(
                        targetElementId = spid,
                        animClass = animClass,
                        type = type,
                        direction = direction,
                        durationMs = durMs
                    )
                )
            }
        }
    }

    private fun mapPresetAnimation(
        animClass: AnimationClass,
        presetId: Int,
        subtype: Int
    ): Pair<AnimationType, AnimationDirection> {
        val dir = when (subtype) {
            4 -> AnimationDirection.BOTTOM
            8 -> AnimationDirection.LEFT
            2 -> AnimationDirection.RIGHT
            1 -> AnimationDirection.TOP
            else -> AnimationDirection.BOTTOM
        }
        val type = when (animClass) {
            AnimationClass.ENTRANCE -> when (presetId) {
                1 -> AnimationType.APPEAR
                2 -> AnimationType.FLY_IN
                10 -> AnimationType.FADE
                22 -> AnimationType.WIPE
                23, 53 -> AnimationType.ZOOM
                42 -> AnimationType.FLOAT_IN
                else -> AnimationType.FADE
            }
            AnimationClass.EXIT -> when (presetId) {
                1 -> AnimationType.APPEAR
                2 -> AnimationType.FLY_OUT
                10 -> AnimationType.FADE
                23, 53 -> AnimationType.ZOOM
                else -> AnimationType.FADE
            }
            AnimationClass.EMPHASIS -> when (presetId) {
                6 -> AnimationType.GROW
                8 -> AnimationType.SPIN
                26 -> AnimationType.PULSE
                else -> AnimationType.PULSE
            }
        }
        return type to dir
    }

    private fun parseTransition(slideXml: Element): SlideTransition {
        val trans = firstDescendant(slideXml, "transition") ?: return SlideTransition.None
        val spd = when (trans.getAttribute("spd")) {
            "fast" -> 250
            "slow" -> 600
            else -> 380
        }
        for (child in childElements(trans)) {
            return when (child.localName) {
                "fade" -> SlideTransition.Fade(spd)
                "push", "wipe", "cover", "pull" -> {
                    val dir = when (child.getAttribute("dir")) {
                        "r" -> AnimationDirection.RIGHT
                        "u" -> AnimationDirection.TOP
                        "d" -> AnimationDirection.BOTTOM
                        else -> AnimationDirection.LEFT
                    }
                    SlideTransition.Push(dir, spd)
                }
                "zoom" -> SlideTransition.Zoom(spd)
                else -> SlideTransition.Fade(spd)
            }
        }
        return SlideTransition.None
    }

    private fun parseFillStyle(
        parent: Element,
        rels: Map<String, String>,
        theme: Map<String, Int>
    ): FillStyle {
        if (firstChild(parent, "noFill") != null) return FillStyle.None

        firstChild(parent, "solidFill")?.let { solid ->
            parseColorNode(solid, theme)?.let { return FillStyle.Solid(it) }
        }
        firstChild(parent, "gradFill")?.let { grad ->
            val gsLst = firstChild(grad, "gsLst")
            val stops = gsLst?.let { childElements(it, "gs") }.orEmpty()
            if (stops.size >= 2) {
                val c1 = parseColorNode(stops.first(), theme) ?: ColorUtil.WHITE
                val c2 = parseColorNode(stops.last(), theme) ?: ColorUtil.WHITE
                val ang = (firstChild(grad, "lin")?.getAttribute("ang")?.toFloatOrNull() ?: 5400000f) / 60000f
                return FillStyle.Gradient(c1, c2, ang)
            }
        }
        firstChild(parent, "blipFill")?.let { blipFill ->
            val blip = firstDescendant(blipFill, "blip")
            val rId = blip?.let { getEmbedId(it) }
            val mediaPath = rId?.let { rels[it] }
            if (mediaPath != null) return FillStyle.Image(mediaPath)
        }
        return FillStyle.None
    }

    private fun parseStrokeStyle(spPr: Element, theme: Map<String, Int>): StrokeStyle? {
        val ln = firstChild(spPr, "ln") ?: return null
        if (firstChild(ln, "noFill") != null) return null
        val solid = firstChild(ln, "solidFill") ?: return null
        val color = parseColorNode(solid, theme) ?: return null
        val widthEmu = ln.getAttribute("w").toFloatOrNull() ?: EMU_PER_POINT
        val widthPt = (widthEmu / EMU_PER_POINT).coerceIn(0.5f, 16f)
        val dash = firstChild(ln, "prstDash")?.getAttribute("val")
        val dashed = dash != null && dash != "solid"
        return StrokeStyle(color = color, widthPt = widthPt, dashed = dashed)
    }

    private fun parseColorNode(container: Element, theme: Map<String, Int>): Int? {
        val colorEl = firstChild(container, "srgbClr")
            ?: firstChild(container, "schemeClr")
            ?: firstChild(container, "prstClr")
            ?: firstChild(container, "sysClr")
            ?: return null

        val base = when (colorEl.localName) {
            "srgbClr" -> ColorUtil.parseHexRgb(colorEl.getAttribute("val"))
            "schemeClr" -> theme[colorEl.getAttribute("val")] ?: ColorUtil.DARK_TEXT
            "sysClr" -> ColorUtil.parseHexRgb(
                colorEl.getAttribute("lastClr").ifBlank { colorEl.getAttribute("val") }
            )
            "prstClr" -> presetNamedColor(colorEl.getAttribute("val"))
            else -> return null
        }

        val lumMod = firstChild(colorEl, "lumMod")?.getAttribute("val")?.toIntOrNull()
        val lumOff = firstChild(colorEl, "lumOff")?.getAttribute("val")?.toIntOrNull()
        val tint = firstChild(colorEl, "tint")?.getAttribute("val")?.toIntOrNull()
        val shade = firstChild(colorEl, "shade")?.getAttribute("val")?.toIntOrNull()
        val alpha = firstChild(colorEl, "alpha")?.getAttribute("val")?.toIntOrNull()

        return if (lumMod != null || lumOff != null || tint != null || shade != null || alpha != null) {
            ColorUtil.applyOoxmlModifiers(base, lumMod, lumOff, tint, shade, alpha)
        } else {
            base
        }
    }

    private fun presetNamedColor(name: String): Int = when (name.lowercase()) {
        "white" -> ColorUtil.WHITE
        "black" -> ColorUtil.BLACK
        "red" -> 0xFFFF0000.toInt()
        "green" -> 0xFF008000.toInt()
        "blue" -> 0xFF0000FF.toInt()
        "yellow" -> 0xFFFFFF00.toInt()
        "gray", "grey" -> 0xFF808080.toInt()
        "orange" -> 0xFFFFA500.toInt()
        else -> ColorUtil.DARK_TEXT
    }

    private fun readRect(
        xfrm: Element,
        slideW: Float,
        slideH: Float,
        transform: Transform2D
    ): NormRect? {
        val off = firstChild(xfrm, "off") ?: return null
        val ext = firstChild(xfrm, "ext") ?: return null
        val x = (off.getAttribute("x").toFloatOrNull() ?: return null) / slideW
        val y = (off.getAttribute("y").toFloatOrNull() ?: return null) / slideH
        val w = (ext.getAttribute("cx").toFloatOrNull() ?: return null) / slideW
        val h = (ext.getAttribute("cy").toFloatOrNull() ?: return null) / slideH
        return NormRect(
            left = transform.mapX(x),
            top = transform.mapY(y),
            width = transform.mapW(w),
            height = transform.mapH(h)
        )
    }

    private fun applyClrMap(baseTheme: Map<String, Int>, clrMapEl: Element?): Map<String, Int> {
        if (clrMapEl == null) return baseTheme
        val mapped = baseTheme.toMutableMap()
        val keys = listOf("bg1", "tx1", "bg2", "tx2", "accent1", "accent2", "accent3", "accent4", "accent5", "accent6", "hlink", "folHlink")
        for (k in keys) {
            val target = clrMapEl.getAttribute(k)
            if (target.isNotBlank()) {
                baseTheme[target]?.let { mapped[k] = it }
            }
        }
        return mapped
    }

    private fun mapGeometry(prst: String?): ShapeGeometry = when (prst) {
        "roundRect", "round1Rect", "round2SameRect", "flowChartTerminator", "flowChartAlternateProcess" -> ShapeGeometry.ROUND_RECT
        "ellipse", "oval", "flowChartConnector" -> ShapeGeometry.ELLIPSE
        "triangle", "rtTriangle" -> ShapeGeometry.TRIANGLE
        "rightArrow", "notchedRightArrow", "chevron", "homePlate", "pentagon" -> ShapeGeometry.RIGHT_ARROW
        "leftArrow" -> ShapeGeometry.LEFT_ARROW
        "upArrow" -> ShapeGeometry.UP_ARROW
        "downArrow" -> ShapeGeometry.DOWN_ARROW
        "upDownArrow" -> ShapeGeometry.UP_DOWN_ARROW
        "leftRightArrow" -> ShapeGeometry.LEFT_RIGHT_ARROW
        "diamond", "flowChartDecision" -> ShapeGeometry.DIAMOND
        "star5", "star4", "star6" -> ShapeGeometry.STAR
        "line", "straightConnector1", "lineInv" -> ShapeGeometry.LINE
        else -> ShapeGeometry.RECT
    }

    private fun extractAllText(root: Element): String {
        val sb = StringBuilder()
        for (t in allDescendants(root, "t")) {
            val txt = t.textContent
            if (!txt.isNullOrBlank()) {
                if (sb.isNotEmpty()) sb.append(" ")
                sb.append(txt.trim())
            }
        }
        return sb.toString()
    }

    private fun getRelId(el: Element): String {
        return el.getAttributeNS("http://schemas.openxmlformats.org/officeDocument/2006/relationships", "id")
            .ifBlank { el.getAttribute("r:id") }
    }

    private fun getEmbedId(el: Element): String? {
        return el.getAttributeNS("http://schemas.openxmlformats.org/officeDocument/2006/relationships", "embed")
            .ifBlank { el.getAttribute("r:embed") }
            .ifBlank { null }
    }

    private fun childElements(parent: Element, localName: String? = null): List<Element> {
        val result = mutableListOf<Element>()
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node.nodeType == Node.ELEMENT_NODE) {
                val el = node as Element
                if (localName == null || el.localName == localName) {
                    result.add(el)
                }
            }
        }
        return result
    }

    private fun firstChild(parent: Element, localName: String): Element? {
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node.nodeType == Node.ELEMENT_NODE) {
                val el = node as Element
                if (el.localName == localName) return el
            }
        }
        return null
    }

    private fun firstDescendant(root: Element, localName: String): Element? {
        val list = root.getElementsByTagNameNS("*", localName)
        return if (list.length > 0) list.item(0) as? Element else null
    }

    private fun allDescendants(root: Element, localName: String): List<Element> {
        val list = root.getElementsByTagNameNS("*", localName)
        val result = ArrayList<Element>(list.length)
        for (i in 0 until list.length) {
            (list.item(i) as? Element)?.let { result.add(it) }
        }
        return result
    }
}
