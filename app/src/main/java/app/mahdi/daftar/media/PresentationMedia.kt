package app.mahdi.daftar.media

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URLDecoder
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

/** One sound/video attached to a slide. */
data class SlideMedia(
    val title: String,
    val file: File,
    val isVideo: Boolean,
    val autoplay: Boolean,      // starts by itself when the slide shows (not "on click")
    val loop: Boolean,          // "loop until stopped" / transition sound loop
    val fromTransition: Boolean // slide-transition sound
)

/**
 * Indexes the media inside an OOXML presentation (pptx/pptm/ppsx…).
 * Legacy .ppt/.pps/.odp are first exported by the core to .pptx (which carries
 * their embedded sounds over), then indexed here — so every format plays.
 *
 * Uses a namespace-aware DOM XML parser (instead of regexes) with bounded XML
 * reads and URL-decoded relationship targets.
 */
object PresentationMedia {
    private val MEDIA_TYPES = listOf("/audio", "/video", "/media")
    private val VIDEO_EXT = setOf("mp4", "m4v", "mov", "avi", "wmv", "mkv", "webm", "mpg", "mpeg", "3gp")
    private const val MAX_XML_BYTES = 8 * 1024 * 1024

    /** slide index (0-based, presentation order) → media on that slide. */
    fun index(pkg: File, outDir: File): Map<Int, List<SlideMedia>> = runCatching {
        if (!pkg.isFile || pkg.length() == 0L) return emptyMap()
        ZipFile(pkg).use { zip ->
            val presRels = parseRels(parseXml(zip, "ppt/_rels/presentation.xml.rels"))
            val presDoc = parseXml(zip, "ppt/presentation.xml") ?: return emptyMap()
            val slideIds = presDoc.elementsByLocalName("sldId")
                .mapNotNull { it.attrRelId("id") }
                .toList()
            outDir.mkdirs()
            val result = LinkedHashMap<Int, List<SlideMedia>>()
            slideIds.forEachIndexed { idx, rid ->
                val target = presRels[rid]?.target ?: return@forEachIndexed
                val slidePath = resolve("ppt", target)
                val slideDoc = parseXml(zip, slidePath) ?: return@forEachIndexed
                val relPath = slidePath.substringBeforeLast('/') + "/_rels/" + slidePath.substringAfterLast('/') + ".rels"
                val slideRels = parseRels(parseXml(zip, relPath))
                val items = mediaOfSlide(slideDoc, slideRels, slidePath.substringBeforeLast('/'), zip, outDir, idx)
                if (items.isNotEmpty()) result[idx] = items
            }
            result
        }
    }.getOrDefault(emptyMap())

    private data class Rel(val type: String, val target: String, val external: Boolean)

    private fun parseXml(zip: ZipFile, name: String): Document? {
        val entry = zip.getEntry(name) ?: return null
        val bytes = readBounded(zip, entry, MAX_XML_BYTES) ?: return null
        return runCatching {
            val f = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
                runCatching { isXIncludeAware = false }
                runCatching { isExpandEntityReferences = false }
            }
            f.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
        }.getOrNull()
    }

    private fun readBounded(zip: ZipFile, entry: ZipEntry, maxBytes: Int): ByteArray? {
        if (entry.size > maxBytes) return null
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        zip.getInputStream(entry).use { input ->
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                if (out.size() + n > maxBytes) return null
                out.write(buf, 0, n)
            }
        }
        return out.toByteArray()
    }

    private fun parseRels(doc: Document?): Map<String, Rel> {
        if (doc == null) return emptyMap()
        val out = LinkedHashMap<String, Rel>()
        for (el in doc.elementsByLocalName("Relationship")) {
            val id = el.getAttribute("Id").takeIf { it.isNotEmpty() } ?: continue
            val type = el.getAttribute("Type")
            val target = decodeTarget(el.getAttribute("Target"))
            val external = el.getAttribute("TargetMode").equals("External", ignoreCase = true)
            out[id] = Rel(type, target, external)
        }
        return out
    }

    private fun decodeTarget(raw: String): String =
        runCatching { URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8") }.getOrDefault(raw)

    private fun resolve(base: String, target: String): String {
        val norm = target.replace('\\', '/')
        if (norm.startsWith("/")) return norm.removePrefix("/")
        val parts = base.split('/').filter { it.isNotEmpty() }.toMutableList()
        norm.split('/').forEach { seg ->
            when (seg) {
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
                ".", "" -> Unit
                else -> parts += seg
            }
        }
        return parts.joinToString("/")
    }

    private fun mediaOfSlide(
        doc: Document,
        rels: Map<String, Rel>,
        dir: String,
        zip: ZipFile,
        outDir: File,
        slideIdx: Int
    ): List<SlideMedia> {
        val out = mutableListOf<SlideMedia>()
        val seenEntries = HashSet<String>()
        val timing = doc.elementsByLocalName("timing").firstOrNull()
        val autoplaySpids = timing?.let { findAutoplaySpids(it) }.orEmpty()
        val loopingSpids = timing?.let { findLoopingSpids(it) }.orEmpty()

        // Inspect pictures, shapes, and graphic frames (including inside grpSp).
        val shapeTags = setOf("pic", "sp", "graphicFrame")
        val allShapes = doc.allElements().filter { it.localName in shapeTags }
        for (shape in allShapes) {
            // Skip container shapes that only contain nested shapes.
            val nvPr = shape.directChildByLocalName("nvPicPr")
                ?: shape.directChildByLocalName("nvSpPr")
                ?: shape.directChildByLocalName("nvGraphicFramePr")
                ?: continue
            val cNvPr = nvPr.directChildByLocalName("cNvPr") ?: continue
            val spid = cNvPr.getAttribute("id").takeIf { it.isNotEmpty() } ?: continue
            val name = cNvPr.getAttribute("name")
            val rIds = nvPr.allElements()
                .filter { it.localName in setOf("audioFile", "videoFile", "wavAudioFile", "media") }
                .mapNotNull { it.attrRelId("embed") ?: it.attrRelId("link") }
                .toList()
            val rel = rIds.mapNotNull { rels[it] }
                .firstOrNull { r -> !r.external && MEDIA_TYPES.any { r.type.endsWith(it) } }
                ?: continue
            val entry = resolve(dir, rel.target)
            if (!seenEntries.add(entry)) continue
            val file = extract(zip, entry, outDir, slideIdx, out.size) ?: continue
            out += SlideMedia(
                title = name.ifBlank { entry.substringAfterLast('/') },
                file = file,
                isVideo = file.extension.lowercase() in VIDEO_EXT || rel.type.endsWith("/video"),
                autoplay = spid in autoplaySpids,
                loop = spid in loopingSpids,
                fromTransition = false
            )
        }

        // Transition sound: <p:transition>…<p:sndAc><p:stSnd loop="1"><p:snd r:embed="rIdN" name="…"/>
        for (stSnd in doc.elementsByLocalName("stSnd")) {
            val snd = stSnd.elementsByLocalName("snd").firstOrNull() ?: continue
            val rid = snd.attrRelId("embed") ?: continue
            val rel = rels[rid] ?: continue
            val entry = resolve(dir, rel.target)
            if (rel.external || !seenEntries.add(entry)) continue
            val file = extract(zip, entry, outDir, slideIdx, out.size) ?: continue
            val title = snd.getAttribute("name").ifBlank { "صدای گذار" }
            val loopAttr = stSnd.getAttribute("loop")
            out += SlideMedia(
                title = title,
                file = file,
                isVideo = false,
                autoplay = true,
                loop = loopAttr == "1" || loopAttr.equals("true", ignoreCase = true),
                fromTransition = true
            )
        }
        return out
    }

    /** Walks <p:timing> maintaining the effective nodeType ancestor stack. */
    private fun findAutoplaySpids(timing: Element): Set<String> {
        val result = HashSet<String>()
        fun walk(node: Element, inClickEffect: Boolean) {
            val nodeType = node.getAttribute("nodeType")
            val click = when (nodeType) {
                "clickEffect" -> true
                "withEffect", "afterEffect", "tmRoot", "mainSeq", "interactiveSeq" -> false
                else -> inClickEffect
            }
            if (node.localName == "cmd") {
                val cmd = node.getAttribute("cmd")
                if (cmd.startsWith("playFrom") && !click) {
                    node.elementsByLocalName("spTgt").forEach { tgt ->
                        tgt.getAttribute("spid").takeIf { it.isNotEmpty() }?.let { result += it }
                    }
                }
            }
            for (child in node.directChildElements()) {
                walk(child, click)
            }
        }
        walk(timing, inClickEffect = false)
        return result
    }

    private fun findLoopingSpids(timing: Element): Set<String> {
        val result = HashSet<String>()
        for (el in timing.allElements()) {
            if (el.localName != "audio" && el.localName != "video") continue
            val hasIndefinite = el.elementsByLocalName("cTn")
                .any { it.getAttribute("repeatCount") == "indefinite" }
            if (!hasIndefinite) continue
            el.elementsByLocalName("spTgt").forEach { tgt ->
                tgt.getAttribute("spid").takeIf { it.isNotEmpty() }?.let { result += it }
            }
        }
        return result
    }

    private fun extract(zip: ZipFile, entry: String, outDir: File, slide: Int, ordinal: Int): File? {
        val e = zip.getEntry(entry) ?: return null
        val safeName = entry.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_")
            .ifBlank { "media" }
        val f = File(outDir, "s${slide}_${ordinal}_$safeName")
        if (!f.exists() || f.length() != e.size) {
            zip.getInputStream(e).use { i -> f.outputStream().use { i.copyTo(it, 64 * 1024) } }
        }
        return f
    }

    private fun Document.elementsByLocalName(name: String): List<Element> =
        documentElement?.elementsByLocalName(name).orEmpty()

    private fun Document.allElements(): List<Element> =
        documentElement?.let { listOf(it) + it.allElements() }.orEmpty()

    private fun Element.elementsByLocalName(name: String): List<Element> =
        allElements().filter { it.localName == name }

    private fun Element.allElements(): List<Element> {
        val out = ArrayList<Element>()
        val nl = getElementsByTagNameNS("*", "*")
        for (i in 0 until nl.length) {
            val n = nl.item(i)
            if (n is Element) out += n
        }
        return out
    }

    private fun Element.directChildElements(): List<Element> {
        val out = ArrayList<Element>()
        val nl = childNodes
        for (i in 0 until nl.length) {
            val n = nl.item(i)
            if (n.nodeType == Node.ELEMENT_NODE && n is Element) out += n
        }
        return out
    }

    private fun Element.directChildByLocalName(name: String): Element? =
        directChildElements().firstOrNull { it.localName == name }

    /** Reads an OOXML relationships attribute (r:id, r:embed, r:link) regardless of prefix name. */
    private fun Element.attrRelId(localName: String): String? {
        val attrs = attributes
        for (i in 0 until attrs.length) {
            val a = attrs.item(i)
            val ns = a.namespaceURI
            val local = a.localName ?: a.nodeName.substringAfter(':')
            val isRelNs = ns != null && ns.endsWith("/officeDocument/relationships")
            if (local == localName && (isRelNs || a.nodeName == "r:$localName")) {
                if (!a.nodeValue.isNullOrEmpty()) return a.nodeValue
            }
        }
        return null
    }
}
