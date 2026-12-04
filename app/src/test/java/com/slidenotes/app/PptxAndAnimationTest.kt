package com.slidenotes.app

import com.slidenotes.app.model.*
import com.slidenotes.app.parser.PptBinaryParser
import com.slidenotes.app.parser.PresentationLoader
import com.slidenotes.app.renderer.SlideAnimationEngine
import com.slidenotes.app.update.UpdateChecker
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PptxAndAnimationTest {

    @Test
    fun parsesPptxShapesTextAndAnimations() {
        val pptxBytes = buildSamplePptx()
        val pres = PresentationLoader.load(
            inputStream = ByteArrayInputStream(pptxBytes),
            fileName = "DersSunumu.pptx",
            sourceUri = "content://test/DersSunumu.pptx"
        )

        assertEquals(PresentationFormat.PPTX, pres.format)
        assertEquals("DersSunumu", pres.title)
        assertEquals(1, pres.slides.size)

        val slide = pres.slides[0]
        assertEquals("Merhaba SlideNotes", slide.title)
        assertEquals(2, slide.elements.size)
        assertEquals(1, slide.animationSteps.size)

        val effect = slide.animationSteps[0].effects[0]
        assertEquals("3", effect.targetElementId)
        assertEquals(AnimationClass.ENTRANCE, effect.animClass)
        assertEquals(AnimationType.FLY_IN, effect.type)
        assertEquals(AnimationDirection.BOTTOM, effect.direction)

        // Before step 0: element "3" should be hidden in animation mode
        val before = SlideAnimationEngine.evaluateElement(
            elementId = "3",
            steps = slide.animationSteps,
            animationModeEnabled = true,
            completedStepCount = 0,
            activeStepIndex = -1,
            activeStepProgress = 0f
        )
        assertFalse(before.visible)

        // During step 0 (50%): element "3" should be visible and moving up
        val mid = SlideAnimationEngine.evaluateElement(
            elementId = "3",
            steps = slide.animationSteps,
            animationModeEnabled = true,
            completedStepCount = 1,
            activeStepIndex = 0,
            activeStepProgress = 0.5f
        )
        assertTrue(mid.visible)
        assertTrue(mid.translateYRatio > 0f)

        // After step 0: element "3" should be fully visible at rest
        val after = SlideAnimationEngine.evaluateElement(
            elementId = "3",
            steps = slide.animationSteps,
            animationModeEnabled = true,
            completedStepCount = 1,
            activeStepIndex = -1,
            activeStepProgress = 1f
        )
        assertTrue(after.visible)
        assertEquals(1f, after.alpha, 0.001f)
        assertEquals(0f, after.translateYRatio, 0.001f)
    }

    @Test
    fun demoPresentationHasValidSlidesAndAnimations() {
        val demo = PresentationLoader.createDemoPresentation()
        assertEquals(2, demo.slides.size)
        assertTrue(demo.slides[0].animationSteps.isNotEmpty())
        assertTrue(demo.slides[1].animationSteps.size >= 3)
    }

    private fun buildSamplePptx(): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            fun add(path: String, xml: String) {
                zos.putNextEntry(ZipEntry(path))
                zos.write(xml.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }

            add(
                "ppt/presentation.xml",
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                                xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                  <p:sldIdLst>
                    <p:sldId id="256" r:id="rId1"/>
                  </p:sldIdLst>
                  <p:sldSz cx="9144000" cy="5143500"/>
                </p:presentation>
                """.trimIndent()
            )

            add(
                "ppt/_rels/presentation.xml.rels",
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide1.xml"/>
                </Relationships>
                """.trimIndent()
            )

            add(
                "ppt/slides/slide1.xml",
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                       xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
                  <p:cSld>
                    <p:spTree>
                      <p:sp>
                        <p:nvSpPr>
                          <p:cNvPr id="2" name="Title 1"/>
                          <p:nvPr><p:ph type="title"/></p:nvPr>
                        </p:nvSpPr>
                        <p:spPr>
                          <a:xfrm><a:off x="457200" y="300000"/><a:ext cx="8229600" cy="900000"/></a:xfrm>
                          <a:prstGeom prst="rect"/>
                        </p:spPr>
                        <p:txBody>
                          <a:bodyPr/>
                          <a:p><a:r><a:rPr sz="3200" b="1"/><a:t>Merhaba SlideNotes</a:t></a:r></a:p>
                        </p:txBody>
                      </p:sp>
                      <p:sp>
                        <p:nvSpPr>
                          <p:cNvPr id="3" name="Content 2"/>
                          <p:nvPr/>
                        </p:nvSpPr>
                        <p:spPr>
                          <a:xfrm><a:off x="457200" y="1500000"/><a:ext cx="8229600" cy="2400000"/></a:xfrm>
                          <a:prstGeom prst="roundRect"/>
                          <a:solidFill><a:srgbClr val="DBEAFE"/></a:solidFill>
                        </p:spPr>
                        <p:txBody>
                          <a:bodyPr/>
                          <a:p><a:r><a:rPr sz="2000"/><a:t>Animasyonlu kutu</a:t></a:r></a:p>
                        </p:txBody>
                      </p:sp>
                    </p:spTree>
                  </p:cSld>
                  <p:timing>
                    <p:tnLst>
                      <p:par>
                        <p:cTn id="1" dur="indefinite" nodeType="tmRoot">
                          <p:childTnLst>
                            <p:seq concurrent="1" nextAc="seek">
                              <p:cTn id="2" dur="indefinite" nodeType="mainSeq">
                                <p:childTnLst>
                                  <p:par>
                                    <p:cTn id="3" fill="hold">
                                      <p:childTnLst>
                                        <p:par>
                                          <p:cTn id="4" presetID="2" presetClass="entr" presetSubtype="4" dur="500" nodeType="clickEffect">
                                            <p:childTnLst>
                                              <p:animEffect transition="in" filter="fade">
                                                <p:cBhvr>
                                                  <p:tgtEl><p:spTgt spid="3"/></p:tgtEl>
                                                </p:cBhvr>
                                              </p:animEffect>
                                            </p:childTnLst>
                                          </p:cTn>
                                        </p:par>
                                      </p:childTnLst>
                                    </p:cTn>
                                  </p:par>
                                </p:childTnLst>
                              </p:cTn>
                            </p:seq>
                          </p:childTnLst>
                        </p:cTn>
                      </p:par>
                    </p:tnLst>
                  </p:timing>
                </p:sld>
                """.trimIndent()
            )
        }
        return baos.toByteArray()
    }

    @Test
    fun parsesMultiSlideBinaryPptWithSlideContainersAndPersistDirectory() {
        val pptBytes = buildSampleMultiSlidePpt(slideCount = 5)
        val pres = PptBinaryParser.parse(
            inputStream = ByteArrayInputStream(pptBytes),
            documentId = "ppt_test",
            title = "MultiSlide.ppt",
            sourceUri = "content://test/multi.ppt"
        )
        assertEquals(5, pres.slides.size)
        for (i in 0 until 5) {
            val slide = pres.slides[i]
            val texts = slide.elements.filterIsInstance<SlideElement.Shape>()
                .flatMap { it.text?.paragraphs.orEmpty() }
                .flatMap { it.runs }
                .joinToString(" ") { it.text }
            assertTrue("Slide $i should contain its SlideContainer text, got: $texts", texts.contains("Slayt ${i + 1} İçeriği"))
        }
    }

    @Test
    fun comparesSemanticVersionsCorrectly() {
        assertTrue(UpdateChecker.isNewerVersion("v1.0.1", "1.0.0"))
        assertTrue(UpdateChecker.isNewerVersion("1.2.0", "1.1.9"))
        assertTrue(UpdateChecker.isNewerVersion("2.0.0", "1.9.9"))
        assertFalse(UpdateChecker.isNewerVersion("1.0.0", "1.0.0"))
        assertFalse(UpdateChecker.isNewerVersion("v0.9.9", "1.0.0"))
    }

    @Test
    fun loadFromFilePreservesCustomTitleAndDeterministicId() {
        val pptxBytes = buildSamplePptx()
        val fromStream = PresentationLoader.load(
            inputStream = ByteArrayInputStream(pptxBytes),
            fileName = "DOC-20261204-WA0001.pptx",
            sourceUri = "content://com.whatsapp.provider.media/item/42"
        )
        val tempFile = java.io.File.createTempFile("slidenotes_import_", ".pptx")
        try {
            tempFile.writeBytes(pptxBytes)
            val fromLocal = PresentationLoader.loadFromFile(
                file = tempFile,
                displayTitle = "Kardiyoloji Ders 3",
                sourceUri = tempFile.toURI().toString()
            )
            assertEquals(fromStream.id, fromLocal.id)
            assertEquals("Kardiyoloji Ders 3", fromLocal.title)
            assertEquals(PresentationFormat.PPTX, fromLocal.format)
            assertEquals(fromStream.slides.size, fromLocal.slides.size)
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun recentDocumentBackwardCompatibleWithoutLocalFilePath() {
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val legacyJson = """{"documentId":"abc123","title":"Eski Sunum","uriString":"content://wa/1","format":"PPTX","slideCount":12,"lastOpenedEpochMs":1000}"""
        val decoded = json.decodeFromString<RecentDocument>(legacyJson)
        assertEquals("abc123", decoded.documentId)
        assertNull(decoded.localFilePath)

        val withLocal = decoded.copy(localFilePath = "/data/user/0/com.slidenotes.app/files/imported_docs/abc123.pptx")
        val roundTripped = json.decodeFromString<RecentDocument>(json.encodeToString(RecentDocument.serializer(), withLocal))
        assertEquals(withLocal.localFilePath, roundTripped.localFilePath)
    }

    private fun buildSampleMultiSlidePpt(slideCount: Int): ByteArray {
        fun record(verInst: Int, recType: Int, body: ByteArray): ByteArray {
            val out = ByteArray(8 + body.size)
            val bb = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
            bb.putShort(0, verInst.toShort())
            bb.putShort(2, recType.toShort())
            bb.putInt(4, body.size)
            System.arraycopy(body, 0, out, 8, body.size)
            return out
        }

        // Build SlideListWithText (instance 0) with slideCount SlidePersistAtoms (NO inline text — all text in SlideContainers!)
        val slwtBody = ByteArrayOutputStream()
        for (i in 0 until slideCount) {
            val spaBody = ByteArray(20)
            ByteBuffer.wrap(spaBody).order(ByteOrder.LITTLE_ENDIAN).apply {
                putInt(0, i + 2) // persistIdRef = 2..slideCount+1
                putInt(12, 256 + i) // slideId
            }
            slwtBody.write(record(0x0000, 1011, spaBody))
        }
        val slwtRec = record(0x000F, 4080, slwtBody.toByteArray())

        // DocumentAtom (1001): 16:9 widescreen 7680 x 4320 master units
        val docAtomBody = ByteArray(40)
        ByteBuffer.wrap(docAtomBody).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(0, 7680)
            putInt(4, 4320)
        }
        val docBody = ByteArrayOutputStream().apply {
            write(record(0x0001, 1001, docAtomBody))
            write(slwtRec)
        }.toByteArray()
        val docContainer = record(0x000F, 1000, docBody)

        // Assemble PowerPoint Document stream: DocumentContainer + N SlideContainers + PersistDirectoryAtom + UserEditAtom
        val pptOut = ByteArrayOutputStream()
        val docOffset = pptOut.size()
        pptOut.write(docContainer)

        val slideOffsets = mutableListOf<Int>()
        for (i in 0 until slideCount) {
            slideOffsets.add(pptOut.size())
            val utf16 = "Slayt ${i + 1} İçeriği".toByteArray(Charsets.UTF_16LE)
            val textAtom = record(0x0000, 4000, utf16)
            val clientTextbox = record(0x000F, 0xF00D, textAtom)
            val anchorBody = ByteArray(8)
            ByteBuffer.wrap(anchorBody).order(ByteOrder.LITTLE_ENDIAN).apply {
                putShort(0, 400)   // top
                putShort(2, 400)   // left
                putShort(4, 6800)  // right
                putShort(6, 2000)  // bottom
            }
            val clientAnchor = record(0x0000, 0xF010, anchorBody)
            val spContainer = record(0x000F, 0xF004, clientAnchor + clientTextbox)
            val spgrContainer = record(0x000F, 0xF003, spContainer)
            val dgContainer = record(0x000F, 0xF002, spgrContainer)
            val ppDrawing = record(0x000F, 1036, dgContainer)
            val slideContainer = record(0x000F, 1006, ppDrawing)
            pptOut.write(slideContainer)
        }

        // PersistDirectoryAtom (6002): persistIds 1..(slideCount+1)
        val persistOffset = pptOut.size()
        val totalPersists = 1 + slideCount
        val pdBody = ByteArray(4 + totalPersists * 4)
        ByteBuffer.wrap(pdBody).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(0, (totalPersists shl 20) or 1) // startId=1, count=totalPersists
            putInt(4, docOffset)
            slideOffsets.forEachIndexed { idx, off -> putInt(8 + idx * 4, off) }
        }
        pptOut.write(record(0x0000, 6002, pdBody))

        // UserEditAtom (4085)
        val userEditOffset = pptOut.size()
        val ueBody = ByteArray(28)
        ByteBuffer.wrap(ueBody).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(8, 0) // offsetLastEdit
            putInt(12, persistOffset)
            putInt(16, 1) // docPersistIdRef = 1
        }
        pptOut.write(record(0x0000, 4085, ueBody))

        val pptStream = pptOut.toByteArray()

        // Current User stream
        val cuBody = ByteArray(20)
        ByteBuffer.wrap(cuBody).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(0, 20)
            putInt(4, 0xE391C05F.toInt())
            putInt(8, userEditOffset)
        }
        val currentUserStream = record(0x0000, 4086, cuBody)

        return wrapInMinimalOle2(
            mapOf(
                "PowerPoint Document" to pptStream,
                "Current User" to currentUserStream
            )
        )
    }

    private fun wrapInMinimalOle2(streams: Map<String, ByteArray>): ByteArray {
        val sectorSize = 512
        fun pad(bytes: ByteArray): ByteArray {
            val sectors = ((bytes.size + sectorSize - 1) / sectorSize).coerceAtLeast(1)
            return bytes.copyOf(sectors * sectorSize)
        }

        // Layout:
        // Header (512 bytes)
        // Sector 0: FAT
        // Sector 1: Directory
        // Sector 2+: Streams (all stored in regular FAT sectors by setting miniStreamCutoff = 0)
        val fat = IntArray(sectorSize / 4) { -1 }
        fat[0] = -3 // FATSECT
        fat[1] = -2 // ENDOFCHAIN (Directory)

        val streamDataSectors = ByteArrayOutputStream()
        var nextSec = 2
        val dirEntries = mutableListOf<Triple<String, Int, Int>>() // name, startSec, size
        for ((name, bytes) in streams) {
            val startSec = nextSec
            val padded = pad(bytes)
            val count = padded.size / sectorSize
            for (i in 0 until count) {
                fat[nextSec + i] = if (i == count - 1) -2 else (nextSec + i + 1)
            }
            streamDataSectors.write(padded)
            dirEntries.add(Triple(name, startSec, bytes.size))
            nextSec += count
        }

        // Build Directory sector (4 entries * 128 bytes = 512 bytes)
        val dirSec = ByteArray(sectorSize)
        val dirBb = ByteBuffer.wrap(dirSec).order(ByteOrder.LITTLE_ENDIAN)
        fun writeDirEntry(slot: Int, name: String, objType: Int, startSec: Int, size: Int) {
            val base = slot * 128
            val nameBytes = (name + "\u0000").toByteArray(Charsets.UTF_16LE)
            System.arraycopy(nameBytes, 0, dirSec, base, nameBytes.size)
            dirBb.putShort(base + 64, nameBytes.size.toShort())
            dirSec[base + 66] = objType.toByte()
            dirBb.putInt(base + 116, startSec)
            dirBb.putInt(base + 120, size)
        }
        writeDirEntry(0, "Root Entry", 5, -2, 0)
        dirEntries.forEachIndexed { idx, (name, startSec, size) ->
            writeDirEntry(idx + 1, name, 2, startSec, size)
        }

        // Build Header (512 bytes)
        val header = ByteArray(sectorSize)
        val hBb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        val magic = byteArrayOf(
            0xD0.toByte(), 0xCF.toByte(), 0x11.toByte(), 0xE0.toByte(),
            0xA1.toByte(), 0xB1.toByte(), 0x1A.toByte(), 0xE1.toByte()
        )
        System.arraycopy(magic, 0, header, 0, 8)
        hBb.putShort(30, 9)  // sectorShift = 9 -> 512
        hBb.putShort(32, 6)  // miniSectorShift = 6 -> 64
        hBb.putInt(48, 1)    // firstDirSector = 1
        hBb.putInt(56, 0)    // miniStreamCutoff = 0 (always regular FAT)
        hBb.putInt(60, -2)   // firstMiniFatSector = ENDOFCHAIN
        hBb.putInt(68, -2)   // firstDifatSector = ENDOFCHAIN
        hBb.putInt(72, 0)    // numDifatSectors = 0
        for (i in 0 until 109) hBb.putInt(76 + i * 4, -1)
        hBb.putInt(76, 0)    // FAT sector 0

        val fatBytes = ByteArray(sectorSize)
        val fBb = ByteBuffer.wrap(fatBytes).order(ByteOrder.LITTLE_ENDIAN)
        for (i in fat.indices) fBb.putInt(i * 4, fat[i])

        return ByteArrayOutputStream().apply {
            write(header)
            write(fatBytes)
            write(dirSec)
            write(streamDataSectors.toByteArray())
        }.toByteArray()
    }
}
