package app.mahdi.daftar.ui.editor

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.mahdi.daftar.DaftarApp
import app.mahdi.daftar.data.BlankKind
import app.mahdi.daftar.data.DocException
import app.mahdi.daftar.data.LocalDoc
import app.mahdi.daftar.data.RecentDoc
import app.mahdi.daftar.engine.*
import app.mahdi.daftar.media.MediaController
import app.mahdi.daftar.media.PresentationMedia
import app.mahdi.daftar.media.SlideMedia
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import org.json.JSONObject
import java.io.File
import java.util.Collections

/** Keyboard/IME operations, applied strictly in order. */
sealed interface InputOp {
    data class Text(val s: String) : InputOp
    data class Key(val code: Int, val mods: Int = 0) : InputOp
}

/** A rendered tile: [level] is the power-of-√2 zoom bucket it was drawn at. */
data class TileKey(val part: Int, val level: Int, val col: Int, val row: Int)

class EditorViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = (app as DaftarApp).documents
    private val recents = (app as DaftarApp).recents

    // ------------------------------------------------------------------ UI state
    var phase by mutableStateOf<Phase>(Phase.Loading); private set
    var editing by mutableStateOf(false)
    var parts by mutableStateOf<List<String>>(emptyList()); private set
    var part by mutableIntStateOf(0); private set
    var docW by mutableStateOf(1L); private set
    var docH by mutableStateOf(1L); private set
    var cursor by mutableStateOf<TwipRect?>(null); private set
    var cursorVisible by mutableStateOf(false); private set
    var selection by mutableStateOf<List<TwipRect>>(emptyList()); private set
    var cellCursor by mutableStateOf<TwipRect?>(null); private set
    var formula by mutableStateOf(""); private set
    var tilesVersion by mutableIntStateOf(0); private set
    var message by mutableStateOf<String?>(null)
    var busy by mutableStateOf<String?>(null); private set
    var slideMedia by mutableStateOf<Map<Int, List<SlideMedia>>>(emptyMap()); private set
    var showingSlides by mutableStateOf(false)
    /** Set when a save needs a destination; the screen launches CreateDocument. */
    var pendingSaveAs by mutableStateOf<String?>(null)

    sealed interface Phase {
        data object Loading : Phase
        data class Failed(val message: String) : Phase
        data class Ready(val session: DocSession, val doc: LocalDoc) : Phase
    }

    val session get() = (phase as? Phase.Ready)?.session
    private val localDoc get() = (phase as? Phase.Ready)?.doc
    val kind get() = session?.kind ?: DocKind.OTHER
    val states get() = session?.states

    /** Two ExoPlayers are only worth creating for presentations: built on first use. */
    private val mediaLazy = lazy { MediaController(app) }
    val media by mediaLazy

    /** Where «ذخیره» writes after a «ذخیره به‌عنوان» (blank or read-only sources). */
    private var saveTarget: Pair<Uri, String>? = null

    // ------------------------------------------------------------------ opening
    private var opened = false
    fun open(uri: Uri?, blank: BlankKind?) {
        if (opened) return; opened = true
        viewModelScope.launch {
            try {
                val doc = if (blank != null) repo.createBlank(blank) else repo.import(uri!!)
                val s = OfficeEngine.open(doc.file)
                phase = Phase.Ready(s, doc)
                editing = blank != null
                collect(s)
                refreshParts()
                if (doc.source != null) recents.touch(RecentDoc(doc.source.toString(), doc.displayName, doc.ext, System.currentTimeMillis()))
                if (s.kind == DocKind.PRESENTATION) indexMedia(s, doc)
            } catch (e: DocException) { phase = Phase.Failed(e.faMessage)
            } catch (e: EngineException) { phase = Phase.Failed(e.faMessage)
            } catch (e: CancellationException) { throw e
            } catch (e: Throwable) { phase = Phase.Failed("باز کردن سند ناموفق بود.") }
        }
        viewModelScope.launch { for (op in input) applyInput(op) }
    }

    private fun collect(s: DocSession) = viewModelScope.launch {
        s.events.collect { e ->
            when (e) {
                is DocEvent.Invalidate -> invalidate(e.rect, e.part)
                is DocEvent.Cursor -> cursor = e.rect
                is DocEvent.CursorVisible -> cursorVisible = e.visible
                is DocEvent.Selection -> selection = e.rects
                is DocEvent.CellCursor -> cellCursor = e.rect
                is DocEvent.Formula -> formula = e.text
                // Part switches made for thumbnails can be reported late: trust the core's current part.
                is DocEvent.PartChanged -> { val real = runCatching { s.part() }.getOrNull()
                    if (real != null && real != part) { part = real; refreshSize() } }
                DocEvent.SizeChanged -> { refreshSize(); refreshParts() }
                DocEvent.SearchNotFound -> message = "چیزی پیدا نشد."
                is DocEvent.Hyperlink -> message = "پیوند: ${e.url}"
                is DocEvent.Error -> if (e.message.isNotBlank()) message = e.message
            }
        }
    }

    private suspend fun refreshParts() {
        val s = session ?: return
        parts = s.partNames(); part = s.part(); refreshSize()
    }
    private suspend fun refreshSize() {
        val s = session ?: return
        val (w, h) = s.size(); docW = w.coerceAtLeast(1); docH = h.coerceAtLeast(1)
        clearTiles()
    }

    private suspend fun indexMedia(s: DocSession, doc: LocalDoc) {
        val dir = File(getApplication<Application>().cacheDir, "media/${doc.file.parentFile?.name}")
        val pkg = if (Formats.isOoxmlPresentation(doc.ext)) doc.file else withContext(Dispatchers.IO) {
            // .ppt/.pps/.odp: let the core export a pptx copy, which carries the sounds.
            File(dir, "index.pptx").also { dir.mkdirs(); s.saveAs(it, "pptx") }
        }
        slideMedia = withContext(Dispatchers.IO) { PresentationMedia.index(pkg, dir) }
        onSlideVisible(part, autoStart = false)
    }

    fun onSlideVisible(i: Int, autoStart: Boolean) {
        val items = slideMedia[i].orEmpty()
        if (items.isEmpty() && !mediaLazy.isInitialized()) return
        media.onSlideShown(items, autoStart)
    }

    /** The screen is visible again: take back the core's single document-callback slot. */
    fun onShown() = viewModelScope.launch {
        val s = session ?: return@launch
        runCatching { s.activate() }
        clearTiles()
    }

    // ------------------------------------------------------------------ tiles
    private val maxKb = (Runtime.getRuntime().maxMemory() / 1024 / 5).toInt()
    private val tiles = object : LruCache<TileKey, Bitmap>(maxKb) {
        override fun sizeOf(key: TileKey, value: Bitmap) = value.byteCount / 1024
    }
    private val inFlight = Collections.synchronizedSet(HashSet<TileKey>())
    /** Tiles whose content changed: still drawn (no flicker) but re-rendered. key → invalidation generation. */
    private val stale = java.util.concurrent.ConcurrentHashMap<TileKey, Int>()
    private val generation = java.util.concurrent.atomic.AtomicInteger()
    private val renderScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var lastZoomLevel = Int.MIN_VALUE
    /** Zoom level the canvas currently draws; queued tiles of other levels are skipped. */
    @Volatile var visibleLevel = Int.MIN_VALUE

    fun tile(key: TileKey): Bitmap? = tiles.get(key)

    /** Requests a tile (or a fresh copy of a stale one); recomposes via [tilesVersion] when it lands. */
    fun requestTile(key: TileKey) {
        val s = session ?: return
        if (tiles.get(key) != null && !stale.containsKey(key)) return
        if (!inFlight.add(key)) return
        val startGen = generation.get()
        renderScope.launch {
            try {
                if (key.part != part || (visibleLevel != Int.MIN_VALUE && key.level != visibleLevel)) return@launch
                val tw = tileTwips(key.level)
                if (key.level != lastZoomLevel && kind == DocKind.SPREADSHEET) {
                    lastZoomLevel = key.level; s.setZoom(TILE_PX, tw.toInt())
                }
                val bmp = s.renderTile(TILE_PX, TwipRect(key.col * tw, key.row * tw, tw, tw))
                tiles.put(key, bmp)
                // Only clear the stale mark if nothing invalidated this tile after we started.
                stale[key]?.let { g -> if (g <= startGen) stale.remove(key, g) }
                withContext(Dispatchers.Main) { tilesVersion++ }
            } catch (e: CancellationException) { throw e
            } catch (_: Throwable) {
            } finally { inFlight.remove(key) }
        }
    }

    private fun invalidate(r: TwipRect?, p: Int?) {
        val g = generation.incrementAndGet()
        if (p != null && p != part) {
            // Another part (e.g. a thumbnail switch): drop its tiles, keep the visible ones.
            tiles.snapshot().keys.filter { it.part == p }.forEach { tiles.remove(it) }
            return
        }
        // A thumbnail pass switches parts back and forth; coalesce its whole-view invalidations into one.
        if (r == null && thumbJob?.isActive == true) { pendingFullInvalidate = true; return }
        for (k in tiles.snapshot().keys) {
            if (k.part != part) continue
            if (r == null) { stale[k] = g; continue }
            val tw = tileTwips(k.level)
            if (TwipRect(k.col * tw, k.row * tw, tw, tw).intersects(r)) stale[k] = g
        }
        tilesVersion++
    }
    private fun clearTiles() { generation.incrementAndGet(); stale.clear(); tiles.evictAll(); tilesVersion++ }

    // ------------------------------------------------------------------ thumbnails
    private val thumbs = java.util.concurrent.ConcurrentHashMap<Int, Bitmap>()
    private val dirtyThumbs = Collections.synchronizedSet(HashSet<Int>())
    var thumbsVersion by mutableIntStateOf(0); private set
    private var thumbJob: Job? = null
    private var pendingFullInvalidate = false

    fun cachedThumbnail(i: Int): Bitmap? = thumbs[i]

    /** Renders missing/dirty thumbnails, at most one pass at a time. */
    fun requestThumbnails(indices: Collection<Int>, w: Int) {
        if (thumbJob?.isActive == true) return
        val todo = indices.filter { thumbs[it] == null || it in dirtyThumbs }
        if (todo.isEmpty()) return
        thumbJob = viewModelScope.launch {
            for (i in todo) {
                dirtyThumbs.remove(i)
                val b = thumbnail(i, w) ?: continue
                thumbs[i] = b; thumbsVersion++
            }
        }.also { job ->
            job.invokeOnCompletion {
                viewModelScope.launch { if (pendingFullInvalidate) { pendingFullInvalidate = false; invalidate(null, null) } }
            }
        }
    }

    /** After an edit, refresh the current slide's thumbnail once things settle (not on every invalidation:
     *  rendering a thumbnail switches parts, which itself invalidates). */
    private var editDebounce: Job? = null
    private fun markEdited() {
        if (kind != DocKind.PRESENTATION) return
        editDebounce?.cancel()
        editDebounce = viewModelScope.launch { delay(1500); dirtyThumbs.add(part); thumbsVersion++ }
    }

    // ------------------------------------------------------------------ input
    private val input = Channel<InputOp>(Channel.UNLIMITED)
    fun send(op: InputOp) { input.trySend(op) }
    private suspend fun applyInput(op: InputOp) {
        val s = session ?: return
        markEdited()
        when (op) {
            is InputOp.Text -> s.typeText(op.s)
            is InputOp.Key -> s.pressKey(op.code, op.mods)
        }
    }

    fun tap(x: Long, y: Long, count: Int = 1) = viewModelScope.launch { session?.tap(x, y, count) }
    fun moveHandle(start: Boolean, x: Long, y: Long) = viewModelScope.launch { session?.setSelectionHandle(start, x, y) }

    fun uno(cmd: String, args: JSONObject? = null) = viewModelScope.launch {
        if (!editing && cmd !in READ_ONLY_COMMANDS) editing = true
        if (cmd !in READ_ONLY_COMMANDS) markEdited()
        session?.uno(cmd, args)
    }

    fun selectPart(i: Int) = viewModelScope.launch {
        val s = session ?: return@launch
        s.setPart(i); part = i; refreshSize()
        cursor = null; selection = emptyList(); cellCursor = null
        if (kind == DocKind.PRESENTATION) onSlideVisible(i, autoStart = false)
    }

    suspend fun thumbnail(i: Int, w: Int): Bitmap? = runCatching { session?.renderThumbnail(i, w) }.getOrNull()
    suspend fun slideBitmap(i: Int, w: Int, h: Int): Bitmap? = runCatching {
        val s = session ?: return null
        if (s.part() != i) { s.setPart(i); part = i; refreshSize() }
        s.renderPart(w, h)
    }.getOrNull()

    fun commitFormula(text: String) = viewModelScope.launch {
        val s = session ?: return@launch
        s.pressKey(Keys.ESCAPE)                 // leave any half-typed cell edit
        s.uno(".uno:Delete")                     // clear the cell, then type the new content
        s.typeText(text); s.pressKey(Keys.RETURN)
    }

    fun search(text: String, backwards: Boolean) = uno(".uno:ExecuteSearch", Uno.search(text, backwards))
    fun replaceAll(find: String, with: String) = uno(".uno:ExecuteSearch", Uno.replaceAll(find, with))
    fun insertImage(file: File) = uno(".uno:InsertGraphic", Uno.args("FileName" to OfficeEngine.fileUrl(file)))

    suspend fun copySelection(): String = session?.selectedText().orEmpty()
    fun paste(text: String) = viewModelScope.launch { session?.paste(text) }

    // ------------------------------------------------------------------ saving
    val isModified get() = session?.modified == true

    /** «ذخیره»: in place when we can, otherwise ask for a destination. */
    fun save() = viewModelScope.launch { saveNow() }

    /** Saves and reports whether the document is now safely stored (false: failed or needs a destination). */
    suspend fun saveNow(): Boolean {
        val s = session ?: return false; val d = localDoc ?: return false
        busy = "در حال ذخیره…"
        try {
            val target = saveTarget
            when {
                target != null -> exportTo(s, target.first, target.second)
                d.source != null && d.writable -> {
                    if (!s.save()) throw DocException("ذخیره ناموفق بود.")
                    repo.writeBack(d)
                }
                else -> { pendingSaveAs = defaultExt(d); return false }
            }
            message = "ذخیره شد ✓"
            return true
        } catch (e: CancellationException) { throw e
        } catch (e: DocException) { message = e.faMessage
        } catch (e: Throwable) { message = "ذخیره ناموفق بود." }
        finally { busy = null }
        return false
    }

    fun saveAs(target: Uri, ext: String, remember: Boolean = true) = viewModelScope.launch {
        val s = session ?: return@launch
        busy = "در حال ذخیره…"
        try {
            exportTo(s, target, ext)
            if (remember && ext != "pdf") saveTarget = target to ext
            message = "ذخیره شد ✓"
        } catch (e: CancellationException) { throw e
        } catch (e: Throwable) { message = (e as? DocException)?.faMessage ?: "ذخیره ناموفق بود." }
        finally { busy = null }
    }

    private suspend fun exportTo(s: DocSession, target: Uri, ext: String) {
        val tmp = File(repo.exportDir(), "out.$ext").apply { delete() }
        s.saveAs(tmp, ext)
        if (!tmp.exists() || tmp.length() == 0L) throw DocException("ساخت فایل $ext ناموفق بود.")
        repo.copyTo(tmp, target)
    }

    /** Exports to cache for sharing (PDF or a copy in the original format). */
    suspend fun exportForShare(ext: String): File? {
        val s = session ?: return null; val d = localDoc ?: return null
        busy = "در حال آماده‌سازی…"
        return try {
            val out = File(repo.exportDir(), d.displayName.substringBeforeLast('.') + "." + ext).apply { delete() }
            if (ext == d.ext && s.save()) d.file.copyTo(out, overwrite = true) else s.saveAs(out, ext)
            out.takeIf { it.exists() && it.length() > 0 }
        } catch (_: Throwable) { null } finally { busy = null }
    }

    fun suggestedName(ext: String) = (localDoc?.displayName?.substringBeforeLast('.') ?: "سند") + "." + ext
    private fun defaultExt(d: LocalDoc) = when (kind) {
        DocKind.TEXT -> "docx"; DocKind.SPREADSHEET -> "xlsx"; DocKind.PRESENTATION -> "pptx"
        else -> d.ext.ifBlank { "pdf" }
    }
    val title get() = localDoc?.displayName ?: ""

    override fun onCleared() {
        if (mediaLazy.isInitialized()) media.release()
        renderScope.cancel()
        val s = session
        // The session must be destroyed on the lok thread even though viewModelScope is gone.
        if (s != null) CoroutineScope(OfficeEngine.dispatcher + NonCancellable).launch { s.close() }
        tiles.evictAll(); thumbs.clear()
    }

    companion object {
        const val TILE_PX = 256
        /** Zoom bucket → twips covered by one 256 px tile. level 0 ⇔ 1 px per 15 twips (96 dpi). */
        fun scaleOfLevel(level: Int): Double = (1.0 / 15.0) * Math.pow(2.0, level / 2.0)
        fun tileTwips(level: Int): Long = (TILE_PX / scaleOfLevel(level)).toLong()
        fun levelFor(scale: Double): Int = Math.round(2 * Math.log(scale * 15.0) / Math.log(2.0)).toInt()
        val READ_ONLY_COMMANDS = setOf(".uno:ExecuteSearch", ".uno:Copy", ".uno:GoToCell")
    }
}
