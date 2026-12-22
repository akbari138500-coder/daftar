package app.mahdi.daftar.data

import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

enum class BlankKind(val fileName: String, val mime: String, val body: String) {
    TEXT("سند تازه.odt", "application/vnd.oasis.opendocument.text",
        "<office:text><text:p/></office:text>"),
    SHEET("کاربرگ تازه.ods", "application/vnd.oasis.opendocument.spreadsheet",
        "<office:spreadsheet><table:table table:name=\"برگه۱\"><table:table-row><table:table-cell/></table:table-row></table:table></office:spreadsheet>"),
    SLIDES("ارائه تازه.odp", "application/vnd.oasis.opendocument.presentation",
        "<office:presentation><draw:page draw:name=\"page1\"/></office:presentation>")
}

/** Minimal valid ODF packages, generated on device (no binary templates to ship).
 *  The user picks the final format (docx/xlsx/pptx…) on first «ذخیره به‌عنوان». */
object BlankTemplates {
    private const val NS = "xmlns:office=\"urn:oasis:names:tc:opendocument:xmlns:office:1.0\" " +
        "xmlns:text=\"urn:oasis:names:tc:opendocument:xmlns:text:1.0\" " +
        "xmlns:table=\"urn:oasis:names:tc:opendocument:xmlns:table:1.0\" " +
        "xmlns:draw=\"urn:oasis:names:tc:opendocument:xmlns:drawing:1.0\" " +
        "xmlns:style=\"urn:oasis:names:tc:opendocument:xmlns:style:1.0\" " +
        "xmlns:fo=\"urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0\" " +
        "office:version=\"1.3\""

    private fun stylesXml(kind: BlankKind): String {
        val defaultFamily = when (kind) {
            BlankKind.TEXT -> "paragraph"
            BlankKind.SHEET -> "table"
            BlankKind.SLIDES -> "graphic"
        }
        return """<?xml version="1.0" encoding="UTF-8"?>
<office:document-styles $NS>
 <office:styles>
  <style:default-style style:family="$defaultFamily">
   <style:paragraph-properties style:writing-mode="rl-tb" fo:text-align="start"/>
   <style:text-properties style:font-name-complex="Vazirmatn" style:font-name="Vazirmatn"/>
  </style:default-style>
  <style:style style:name="Standard" style:family="paragraph" style:class="text">
   <style:paragraph-properties style:writing-mode="rl-tb" fo:text-align="start"/>
   <style:text-properties style:font-name-complex="Vazirmatn" style:font-name="Vazirmatn"/>
  </style:style>
 </office:styles>
</office:document-styles>"""
    }

    fun write(kind: BlankKind, f: File) {
        ZipOutputStream(f.outputStream()).use { z ->
            // "mimetype" must be first and STORED (ODF spec).
            val mt = kind.mime.toByteArray()
            z.putNextEntry(ZipEntry("mimetype").apply {
                method = ZipEntry.STORED; size = mt.size.toLong(); compressedSize = size
                crc = CRC32().apply { update(mt) }.value
            }); z.write(mt); z.closeEntry()
            z.putNextEntry(ZipEntry("META-INF/manifest.xml"))
            z.write(("""<?xml version="1.0" encoding="UTF-8"?>
<manifest:manifest xmlns:manifest="urn:oasis:names:tc:opendocument:xmlns:manifest:1.0" manifest:version="1.3">
 <manifest:file-entry manifest:full-path="/" manifest:media-type="${kind.mime}"/>
 <manifest:file-entry manifest:full-path="styles.xml" manifest:media-type="text/xml"/>
 <manifest:file-entry manifest:full-path="content.xml" manifest:media-type="text/xml"/>
</manifest:manifest>""").toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("styles.xml"))
            z.write(stylesXml(kind).toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("content.xml"))
            z.write("""<?xml version="1.0" encoding="UTF-8"?><office:document-content $NS><office:body>${kind.body}</office:body></office:document-content>""".toByteArray())
            z.closeEntry()
        }
    }
}
