package app.mahdi.daftar.media

import java.io.File
import java.util.zip.ZipFile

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
 * Why not ask the core? Tiled rendering (LOK) draws a media shape as a still
 * picture and never plays it; playback has to happen in the app, with
 * Media3/ExoPlayer, which also decodes far more codecs than the core on Android.
 */
object PresentationMedia {
    private val MEDIA_TYPES = listOf("/audio", "/video", "/media")
    private val VIDEO_EXT = setOf("mp4", "m4v", "mov", "avi", "wmv", "mkv", "webm", "mpg", "mpeg", "3gp")

    /** slide index (0-based, presentation order) → media on that slide. */
    fun index(pkg: File, outDir: File): Map<Int, List<SlideMedia>> = runCatching {
        ZipFile(pkg).use { zip ->
            fun text(name: String) = zip.getEntry(name)?.let { e -> zip.getInputStream(e).bufferedReader().readText() }
            val presRels = rels(text("ppt/_rels/presentation.xml.rels"))
            val pres = text("ppt/presentation.xml") ?: return emptyMap()
            val slideIds = Regex("<p:sldId\\b[^>]*?r:id=\"([^\"]+)\"").findAll(pres).map { it.groupValues[1] }.toList()
            outDir.mkdirs()
            val result = LinkedHashMap<Int, List<SlideMedia>>()
            slideIds.forEachIndexed { idx, rid ->
                val target = presRels[rid]?.target ?: return@forEachIndexed
                val slidePath = resolve("ppt", target)
                val slideXml = text(slidePath) ?: return@forEachIndexed
                val relPath = slidePath.substringBeforeLast('/') + "/_rels/" + slidePath.substringAfterLast('/') + ".rels"
                val slideRels = rels(text(relPath))
                val items = mediaOfSlide(slideXml, slideRels, slidePath.substringBeforeLast('/'), zip, outDir, idx)
                if (items.isNotEmpty()) result[idx] = items
            }
            result
        }
    }.getOrDefault(emptyMap())

    private data class Rel(val type: String, val target: String, val external: Boolean)

    private fun rels(xml: String?): Map<String, Rel> {
        if (xml == null) return emptyMap()
        return Regex("<Relationship\\b([^>]*)/?>").findAll(xml).mapNotNull { m ->
            val a = m.groupValues[1]
            fun attr(n: String) = Regex("\\b$n=\"([^\"]*)\"").find(a)?.groupValues?.get(1)
            val id = attr("Id") ?: return@mapNotNull null
            id to Rel(attr("Type") ?: "", attr("Target") ?: "", attr("TargetMode") == "External")
        }.toMap()
    }

    private fun resolve(base: String, target: String): String {
        if (target.startsWith("/")) return target.removePrefix("/")
        val parts = base.split('/').toMutableList()
        target.split('/').forEach { seg -> when (seg) { ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex); ".", "" -> {}; else -> parts += seg } }
        return parts.joinToString("/")
    }

    private fun mediaOfSlide(xml: String, rels: Map<String, Rel>, dir: String, zip: ZipFile,
                             outDir: File, slideIdx: Int): List<SlideMedia> {
        val out = mutableListOf<SlideMedia>()
        val seen = HashSet<String>()

        // shape id → rIds of the media it references (a:audioFile/a:videoFile r:link, p14:media r:embed)
        val shapeMedia = Regex("<p:pic\\b.*?</p:pic>", RegexOption.DOT_MATCHES_ALL).findAll(xml).mapNotNull { m ->
            val pic = m.value
            val id = Regex("<p:cNvPr\\b[^>]*?\\bid=\"(\\d+)\"").find(pic)?.groupValues?.get(1) ?: return@mapNotNull null
            val name = Regex("<p:cNvPr\\b[^>]*?\\bname=\"([^\"]*)\"").find(pic)?.groupValues?.get(1).orEmpty()
            val rIds = Regex("<(?:a:audioFile|a:videoFile|a:wavAudioFile|p14:media)\\b[^>]*?r:(?:link|embed)=\"([^\"]+)\"")
                .findAll(pic).map { it.groupValues[1] }.toList()
            if (rIds.isEmpty()) null else Triple(id, name, rIds)
        }.toList()

        val timing = Regex("<p:timing\\b.*?</p:timing>", RegexOption.DOT_MATCHES_ALL).find(xml)?.value.orEmpty()

        for ((spid, name, rIds) in shapeMedia) {
            val rel = rIds.mapNotNull { rels[it] }.firstOrNull { r -> !r.external && MEDIA_TYPES.any { r.type.endsWith(it) } }
                ?: continue
            val entry = resolve(dir, rel.target)
            if (!seen.add(entry)) continue
            val file = extract(zip, entry, outDir, slideIdx) ?: continue
            out += SlideMedia(
                title = name.ifBlank { entry.substringAfterLast('/') },
                file = file,
                isVideo = file.extension.lowercase() in VIDEO_EXT || rel.type.endsWith("/video"),
                autoplay = isAutoplay(timing, spid),
                loop = isLooping(timing, spid),
                fromTransition = false)
        }

        // Transition sound: <p:transition>…<p:sndAc><p:stSnd loop="1"><p:snd r:embed="rIdN" name="…"/>
        Regex("<p:stSnd\\b([^>]*)>\\s*<p:snd\\b[^>]*?r:embed=\"([^\"]+)\"(?:[^>]*?name=\"([^\"]*)\")?")
            .find(xml)?.let { m ->
                val rel = rels[m.groupValues[2]] ?: return@let
                val entry = resolve(dir, rel.target)
                if (rel.external || !seen.add(entry)) return@let
                val file = extract(zip, entry, outDir, slideIdx) ?: return@let
                out += SlideMedia(m.groupValues[3].ifBlank { "صدای گذار" }, file, false,
                    autoplay = true, loop = m.groupValues[1].contains("loop=\"1\""), fromTransition = true)
            }
        return out
    }

    /** A media shape auto-starts when its playFrom command is not inside a click-triggered node. */
    private fun isAutoplay(timing: String, spid: String): Boolean {
        Regex("cmd=\"playFrom").findAll(timing).forEach { m ->
            val after = timing.substring(m.range.last, minOf(timing.length, m.range.last + 400))
            val target = Regex("<p:spTgt\\b[^>]*?spid=\"(\\d+)\"").find(after)?.groupValues?.get(1)
            if (target != spid) return@forEach
            val before = timing.substring(0, m.range.first)
            val nodeType = Regex("nodeType=\"(\\w+)\"").findAll(before).lastOrNull()?.groupValues?.get(1)
            if (nodeType != "clickEffect") return true
        }
        return false
    }

    private fun isLooping(timing: String, spid: String): Boolean =
        Regex("<p:(?:audio|video)\\b.*?</p:(?:audio|video)>", RegexOption.DOT_MATCHES_ALL).findAll(timing).any {
            it.value.contains("spid=\"$spid\"") && it.value.contains("repeatCount=\"indefinite\"")
        }

    private fun extract(zip: ZipFile, entry: String, outDir: File, slide: Int): File? {
        val e = zip.getEntry(entry) ?: return null
        val f = File(outDir, "s${slide}_" + entry.substringAfterLast('/'))
        if (!f.exists() || f.length() != e.size) zip.getInputStream(e).use { i -> f.outputStream().use { i.copyTo(it) } }
        return f
    }
}
