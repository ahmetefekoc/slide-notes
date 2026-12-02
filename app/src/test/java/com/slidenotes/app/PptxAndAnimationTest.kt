package com.slidenotes.app

import com.slidenotes.app.model.*
import com.slidenotes.app.parser.PresentationLoader
import com.slidenotes.app.renderer.SlideAnimationEngine
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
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
}
