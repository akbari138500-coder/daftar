package app.mahdi.daftar.engine

import org.libreoffice.kit.Document

enum class DocKind { TEXT, SPREADSHEET, PRESENTATION, DRAWING, OTHER;
    companion object {
        fun of(lokType: Int) = when (lokType) {
            Document.DOCTYPE_TEXT -> TEXT
            Document.DOCTYPE_SPREADSHEET -> SPREADSHEET
            Document.DOCTYPE_PRESENTATION -> PRESENTATION
            Document.DOCTYPE_DRAWING -> DRAWING
            else -> OTHER
        }
    }
}

/** Every format the core opens. Editing a legacy/binary file is saved back in the
 *  same format through the filter it was imported with (".uno:Save"). */
object Formats {
    val openMimes = arrayOf(
        // Word
        "application/msword", "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "application/vnd.ms-word.document.macroEnabled.12",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.template",
        "application/rtf", "text/rtf", "text/plain",
        // Excel
        "application/vnd.ms-excel", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "application/vnd.ms-excel.sheet.macroEnabled.12", "application/vnd.ms-excel.sheet.binary.macroEnabled.12",
        "text/csv", "text/comma-separated-values",
        // PowerPoint
        "application/vnd.ms-powerpoint", "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "application/vnd.ms-powerpoint.presentation.macroEnabled.12",
        "application/vnd.openxmlformats-officedocument.presentationml.slideshow",
        "application/vnd.ms-powerpoint.slideshow.macroEnabled.12",
        // ODF
        "application/vnd.oasis.opendocument.text", "application/vnd.oasis.opendocument.spreadsheet",
        "application/vnd.oasis.opendocument.presentation", "application/vnd.oasis.opendocument.graphics",
        // anything else the picker labels generically (many file managers report octet-stream)
        "application/octet-stream", "application/zip"
    )

    /** Extensions the core can re-export with saveAs(). Used by «ذخیره به‌عنوان». */
    val exportTargets = mapOf(
        DocKind.TEXT to listOf("docx", "doc", "odt", "rtf", "pdf", "txt", "epub"),
        DocKind.SPREADSHEET to listOf("xlsx", "xls", "ods", "csv", "pdf"),
        DocKind.PRESENTATION to listOf("pptx", "ppt", "odp", "pdf"),
        DocKind.DRAWING to listOf("odg", "pdf"),
        DocKind.OTHER to listOf("pdf")
    )

    fun mimeOf(ext: String): String = when (ext.lowercase()) {
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "dotx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.template"
        "docm" -> "application/vnd.ms-word.document.macroEnabled.12"
        "doc" -> "application/msword"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "xlsm" -> "application/vnd.ms-excel.sheet.macroEnabled.12"
        "xlsb" -> "application/vnd.ms-excel.sheet.binary.macroEnabled.12"
        "xls" -> "application/vnd.ms-excel"
        "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        "pptm" -> "application/vnd.ms-powerpoint.presentation.macroEnabled.12"
        "ppsx" -> "application/vnd.openxmlformats-officedocument.presentationml.slideshow"
        "ppsm" -> "application/vnd.ms-powerpoint.slideshow.macroEnabled.12"
        "potx" -> "application/vnd.openxmlformats-officedocument.presentationml.template"
        "potm" -> "application/vnd.ms-powerpoint.template.macroEnabled.12"
        "ppt", "pps" -> "application/vnd.ms-powerpoint"
        "odt" -> "application/vnd.oasis.opendocument.text"
        "ods" -> "application/vnd.oasis.opendocument.spreadsheet"
        "odp" -> "application/vnd.oasis.opendocument.presentation"
        "odg" -> "application/vnd.oasis.opendocument.graphics"
        "rtf" -> "application/rtf"; "csv" -> "text/csv"; "txt" -> "text/plain"
        "pdf" -> "application/pdf"; "epub" -> "application/epub+zip"
        else -> "application/octet-stream"
    }

    /** Returns the lowercase extension without dot, or empty string if the name has no dot. */
    fun extOf(fileName: String): String {
        val base = fileName.substringAfterLast('/').substringAfterLast('\\')
        val dot = base.lastIndexOf('.')
        return if (dot > 0 && dot < base.lastIndex) base.substring(dot + 1).lowercase() else ""
    }

    /** OOXML presentation packages whose media we can index directly. */
    fun isOoxmlPresentation(ext: String) = ext.lowercase() in setOf("pptx", "pptm", "ppsx", "ppsm", "potx", "potm")
}
