package app.mahdi.daftar

import app.mahdi.daftar.data.BlankKind
import app.mahdi.daftar.data.BlankTemplates
import app.mahdi.daftar.media.PresentationMedia
import app.mahdi.daftar.ui.editor.composingDiff
import app.mahdi.daftar.ui.enDigits
import app.mahdi.daftar.ui.fa
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class AppUnitTests {
    @Test
    fun digitConversion() {
        assertEquals("۱۲۳۴۵۶۷۸۹۰", fa("1234567890"))
        assertEquals("12345", enDigits("۱۲۳۴۵"))
        assertEquals("67890", enDigits("٦٧٨٩٠"))
        assertEquals("abc 12", enDigits("abc ۱۲"))
    }

    @Test
    fun composingDiffHandlesPersianAndEmoji() {
        assertEquals(0 to "سلام", composingDiff("", "سلام"))
        assertEquals(1 to "م", composingDiff("سلان", "سلام"))
        assertEquals(2 to "د", composingDiff("سلام", "سلد"))
        // Emoji surrogate pair must never be split.
        assertEquals(1 to "😎", composingDiff("a😀", "a😎"))
    }

    @Test
    fun blankTemplatesWriteValidOdfWithRtlStyles() {
        val dir = Files.createTempDirectory("daftar_blank_test").toFile()
        try {
            BlankKind.entries.forEach { kind ->
                val f = File(dir, kind.fileName)
                BlankTemplates.write(kind, f)
                ZipFile(f).use { zip ->
                    val entries = zip.entries().toList()
                    assertEquals("mimetype", entries.first().name)
                    assertEquals(ZipEntry.STORED, entries.first().method)
                    val styles = zip.getInputStream(zip.getEntry("styles.xml")).bufferedReader().readText()
                    assertTrue(styles.contains("rl-tb"))
                    assertTrue(styles.contains("Vazirmatn"))
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun presentationMediaParsesUrlEncodedTimingAndTransition() {
        val dir = Files.createTempDirectory("daftar_media_test").toFile()
        try {
            val pptx = File(dir, "deck.pptx")
            ZipOutputStream(pptx.outputStream()).use { z ->
                fun put(name: String, content: String) {
                    z.putNextEntry(ZipEntry(name))
                    z.write(content.toByteArray())
                    z.closeEntry()
                }
                put("ppt/presentation.xml", """
                    <p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                                    xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                      <p:sldIdLst><p:sldId id="256" r:id="rId1"/></p:sldIdLst>
                    </p:presentation>
                """.trimIndent())
                put("ppt/_rels/presentation.xml.rels", """
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                      <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide1.xml"/>
                    </Relationships>
                """.trimIndent())
                put("ppt/slides/_rels/slide1.xml.rels", """
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                      <Relationship Id="rIdA" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/audio" Target="../media/My%20Sound.mp3"/>
                      <Relationship Id="rIdB" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/audio" Target="../media/click.wav"/>
                      <Relationship Id="rIdT" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/audio" Target="../media/chime.wav"/>
                    </Relationships>
                """.trimIndent())
                put("ppt/slides/slide1.xml", """
                    <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                           xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
                           xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                      <p:cSld><p:spTree>
                        <p:pic>
                          <p:nvPicPr>
                            <p:cNvPr id="10" name="Auto Audio"/>
                            <p:nvPr><a:audioFile r:link="rIdA"/></p:nvPr>
                          </p:nvPicPr>
                        </p:pic>
                        <p:pic>
                          <p:nvPicPr>
                            <p:cNvPr id="20" name="Click Audio"/>
                            <p:nvPr><a:audioFile r:link="rIdB"/></p:nvPr>
                          </p:nvPicPr>
                        </p:pic>
                      </p:spTree></p:cSld>
                      <p:transition><p:sndAc><p:stSnd loop="1"><p:snd name="Transition" r:embed="rIdT"/></p:stSnd></p:sndAc></p:transition>
                      <p:timing>
                        <p:tnLst>
                          <p:par><p:cTn nodeType="clickEffect">
                            <p:cmd cmd="playFrom(0.0)"><p:tgtEl><p:spTgt spid="20"/></p:tgtEl></p:cmd>
                          </p:cTn></p:par>
                          <p:par><p:cTn nodeType="withEffect">
                            <p:cmd cmd="playFrom(0.0)"><p:tgtEl><p:spTgt spid="10"/></p:tgtEl></p:cmd>
                          </p:cTn></p:par>
                          <p:audio><p:cMediaNode><p:cTn repeatCount="indefinite"/><p:tgtEl><p:spTgt spid="10"/></p:tgtEl></p:cMediaNode></p:audio>
                        </p:tnLst>
                      </p:timing>
                    </p:sld>
                """.trimIndent())
                put("ppt/media/My Sound.mp3", "ID3-fake")
                put("ppt/media/click.wav", "RIFF-click")
                put("ppt/media/chime.wav", "RIFF-chime")
            }
            val outDir = File(dir, "out")
            val map = PresentationMedia.index(pptx, outDir)
            val items = map[0].orEmpty()
            assertEquals(3, items.size)

            val auto = items.first { it.title == "Auto Audio" }
            assertTrue(auto.autoplay)
            assertTrue(auto.loop)
            assertFalse(auto.fromTransition)

            val click = items.first { it.title == "Click Audio" }
            assertFalse(click.autoplay)
            assertFalse(click.loop)

            val tr = items.first { it.fromTransition }
            assertEquals("Transition", tr.title)
            assertTrue(tr.autoplay)
            assertTrue(tr.loop)
        } finally {
            dir.deleteRecursively()
        }
    }
}
