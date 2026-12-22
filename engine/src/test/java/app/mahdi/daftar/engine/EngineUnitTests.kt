package app.mahdi.daftar.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineUnitTests {
    @Test
    fun twipRectParse() {
        assertEquals(TwipRect(10, 20, 300, 400), TwipRect.parse("10, 20, 300, 400"))
        assertEquals(TwipRect(10, 20, 300, 400), TwipRect.parse("10, 20, 300, 400, 2, 0"))
        assertNull(TwipRect.parse("EMPTY"))
        assertNull(TwipRect.parse("EMPTY, 0"))
        assertNull(TwipRect.parse(""))
        assertNull(TwipRect.parse(null))
        assertNull(TwipRect.parse("10, 20, 30"))
    }

    @Test
    fun twipRectParseListAndIntersects() {
        val list = TwipRect.parseList("0, 0, 100, 50; 200, 300, 400, 50; EMPTY")
        assertEquals(2, list.size)
        assertTrue(list[0].intersects(TwipRect(50, 25, 10, 10)))
        assertFalse(list[0].intersects(list[1]))
    }

    @Test
    fun formatsExtOf() {
        assertEquals("docx", Formats.extOf("report.DOCX"))
        assertEquals("pptx", Formats.extOf("folder/گزارش نهایی.pptx"))
        assertEquals("", Formats.extOf("noextension"))
        assertEquals("", Formats.extOf(".hidden"))
        assertEquals("", Formats.extOf("trailingdot."))
    }

    @Test
    fun formatsMimeAndOoxml() {
        assertEquals("application/pdf", Formats.mimeOf("pdf"))
        assertEquals("application/vnd.ms-excel.sheet.binary.macroEnabled.12", Formats.mimeOf("xlsb"))
        assertTrue(Formats.isOoxmlPresentation("PPTX"))
        assertTrue(Formats.isOoxmlPresentation("ppsm"))
        assertFalse(Formats.isOoxmlPresentation("ppt"))
        assertFalse(Formats.isOoxmlPresentation("odp"))
    }

    @Test
    fun unoBuilders() {
        val s = Uno.search("سلام", backwards = true)
        assertEquals("سلام", s.getJSONObject("SearchItem.SearchString").getString("value"))
        assertEquals(true, s.getJSONObject("SearchItem.Backward").getBoolean("value"))
        assertNotNull(Uno.fontSize(14f).getJSONObject("FontHeight.Height"))
        assertEquals(0x112233, Uno.color(0xFF112233.toInt()).getJSONObject("Color").getInt("value"))
    }
}
