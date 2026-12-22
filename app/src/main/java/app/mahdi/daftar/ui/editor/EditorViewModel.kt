package app.mahdi.daftar.ui.editor

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File
import java.util.Collections

/** Keyboard/IME/formula operations, applied strictly in order. */
sealed interface InputOp {
    data class Text(val s: String) : InputOp
    data class Key(val code: Int, val mods: Int = 0) : InputOp
    data class Uno(val command: String, val args: JSONObject? = null) : InputOp
}

/** A rendered tile: [level] is the power-of-√2 zoom bucket it was drawn at. */
data class TileKey(val part: Int, val level: Int, val col: Int, val row: Int)

class CachedTile(val bitmap: Bitmap, val image: ImageBitmap, val srcX: Int, val srcY: Int)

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
    var pendingHyperlink by mutableStateOf<String?>(null)
    var isParaRtl by mutableStateOf(true); private set
    var displayTitle by mutableStateOf(""); private set
    private var unsaved by mutableStateOf(false)
    private val saveMutex = Mutex()

    sealed interface Phase {
        data object Loading : Phase
        data class Failed(val message: String) : Phase
        data class Ready(val session: DocSession, val doc: LocalDoc) : Phase
    }

    val session get() = (phase as? Phase.Ready)?.session
    private val localDoc get() = (phase as? Phase.Ready)?.doc
    val kind get() = session?.kind ?: DocKind.OTHER
    val states get() = session?.states
    val localExt get() = saveTarget?.second ?: localDoc?.ext.orEmpty()

    /** Two ExoPlayers are only worth creating for presentations: built on first use. */
    private val mediaLazy = lazy { MediaController(app) { err -> message = err } }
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
                val s = OfficeEngine.open(doc.file, doc.displayName)
                displayTitle = doc.displayName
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

    private fun collect(s: DocSession) {
        viewModelScope.launch {
            s.events.collect { e ->
                when (e) {
                    is DocEvent.Invalidate -> invalidate(e.rect, e.part)
                    is DocEvent.Cursor -> cursor = e.rect
                    is DocEvent.CursorVisible -> cursorVisible = e.visible
                    is DocEvent.Selection -> selection = e.rects
                    is DocEvent.CellCursor -> cellCursor = e.rect
                    is DocEvent.Formula -> formula = e.text
                    // Part switches made for thumbnails can be reported late: trust the core's current part.
                    is DocEvent.PartChanged -> {
                        val real = runCatching { s.part() }.getOrNull()
                        if (real != null && real != part) { part = real; refreshSize() }
                    }
                    DocEvent.SizeChanged -> { refreshSize(); refreshParts() }
                    DocEvent.SearchNotFound -> message = "چیزی پیدا نشد."
                    is DocEvent.Hyperlink -> if (e.url.isNotBlank()) pendingHyperlink = e.url
                    is DocEvent.Error -> if (e.message.isNotBlank()) message = e.message
                }
            }
        }
        viewModelScope.launch {
            s.states.collect { map ->
                map[".uno:ParaRightToLeft"]?.let { rtl ->
                    if (rtl.equals("true", ignoreCase = true)) isParaRtl = true
                    else if (map[".uno:ParaLeftToRight"]?.equals("true", ignoreCase = true) == true) isParaRtl = false
                }
                map[".uno:ModifiedStatus"]?.let { mod ->
                    if (mod.equals("true", ignoreCase = true)) unsaved = true
                    else if (session?.modified == false) unsaved = false
                }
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
        val pkg = if (Formats.isOoxmlPresentation(doc.ext)) doc.file else {
            // Let the first slide render before blocking the lok thread with .ppt/.odp -> .pptx export.
            delay(1500)
            withContext(Dispatchers.IO) {
                runCatching {
                    File(dir, "index.pptx").also {
                        dir.mkdirs()
                        s.saveAs(it, "pptx")
                    }
                }.getOrNull()
            }
        } ?: return
        slideMedia = withContext(Dispatchers.IO) { PresentationMedia.index(pkg, dir) }
        onSlideVisible(part, autoStart = false)
    }

    fun onSlideVisible(i: Int, autoStart: Boolean) {
        val items = slideMedia[i].orEmpty()
        if (items.isEmpty() && !mediaLazy.isInitialized()) return
        media.onSlideShown(items, autoStart)
    }

    fun onAppStopped() {
        if (mediaLazy.isInitialized()) media.pauseAll()
    }

    /** The screen is visible again: take back the core's single document-callback slot. */
    fun onShown() = viewModelScope.launch {
        val s = session ?: return@launch
        runCatching { s.activate() }
        clearTiles()
    }

    // ------------------------------------------------------------------ tiles
    private val maxKb = (Runtime.getRuntime().maxMemory() / 1024 / 5).toInt().coerceAtLeast(8 * 1024)
    private val tiles = object : LruCache<TileKey, CachedTile>(maxKb) {
        override fun sizeOf(key: TileKey, value: CachedTile) = (value.bitmap.byteCount / 1024).coerceAtLeast(1)
    }
    /** Tracks in-flight tile renders mapped to the clearGeneration they belong to (prevents stuck white tiles). */
    private val inFlight = java.util.concurrent.ConcurrentHashMap<TileKey, Int>()
    /** Tiles whose content changed: still drawn (no flicker) but re-rendered. key → invalidation generation. */
    private val stale = java.util.concurrent.ConcurrentHashMap<TileKey, Int>()
    private val generation = java.util.concurrent.atomic.AtomicInteger()
    private val clearGeneration = java.util.concurrent.atomic.AtomicInteger()
    private val renderScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var lastZoomLevel = Int.MIN_VALUE
    /** Zoom level the canvas currently draws; queued tiles of other levels are skipped. */
    @Volatile var visibleLevel = Int.MIN_VALUE

    /** Single-shot full-slide image for PRESENTATION/DRAWING (eliminates tile seams completely). */
    var fullSlide by mutableStateOf<Pair<Int, ImageBitmap>?>(null); private set
    private var fullSlideJob: Job? = null
    private var fullSlideKey: Triple<Int, Int, Int>? = null
    private var fullSlideDirty = true

    fun requestFullSlide(partIndex: Int, widthPx: Int, heightPx: Int) {
        val s = session ?: return
        val targetW = widthPx.coerceIn(64, 2048)
        val targetH = heightPx.coerceIn(64, 2048)
        val key = Triple(partIndex, targetW, targetH)
        if (!fullSlideDirty && fullSlideKey == key && fullSlide?.first == partIndex) return
        if (fullSlideJob?.isActive == true && fullSlideKey == key) return
        fullSlideKey = key
        fullSlideDirty = false
        fullSlideJob?.cancel()
        val startClear = clearGeneration.get()
        fullSlideJob = viewModelScope.launch {
            val bmp = runCatching { s.renderPart(index = partIndex, width = targetW, height = targetH) }.getOrNull()
            if (bmp != null && clearGeneration.get() == startClear && part == partIndex) {
                fullSlide = partIndex to bmp.asImageBitmap()
            } else if (bmp == null && clearGeneration.get() == startClear && part == partIndex) {
                // Allow retry on next draw/recompose rather than staying blank.
                fullSlideDirty = true
            }
        }
    }

    /** Returns the cached tile plus its left/top source pixel offset (accounting for edge bleed). */
    fun tileEntry(key: TileKey): CachedTile? = tiles.get(key)

    /** Requests a tile (or a fresh copy of a stale one); recomposes via [tilesVersion] when it lands. */
    fun requestTile(key: TileKey) {
        val s = session ?: return
        if (tiles.get(key) != null && !stale.containsKey(key)) return
        val startClear = clearGeneration.get()
        val existing = inFlight[key]
        if (existing != null && existing >= startClear) return
        inFlight[key] = startClear
        val startGen = generation.get()
        renderScope.launch {
            try {
                if (clearGeneration.get() != startClear || key.part != part ||
                    (visibleLevel != Int.MIN_VALUE && key.level != visibleLevel)) return@launch
                val tw = tileTwips(key.level)
                if (key.level != lastZoomLevel && kind == DocKind.SPREADSHEET) {
                    lastZoomLevel = key.level; s.setZoom(TILE_PX, tw.toInt())
                }
                // Overscan by TILE_BLEED_PX on interior edges so LibreOffice's mm100 rounding never leaves white seams.
                val bleedTw = (tw * TILE_BLEED_PX / TILE_PX).coerceAtLeast(1L)
                val baseX = key.col * tw
                val baseY = key.row * tw
                val bleedL = if (baseX >= bleedTw) bleedTw else 0L
                val bleedT = if (baseY >= bleedTw) bleedTw else 0L
                val srcX = if (bleedL > 0L) TILE_BLEED_PX else 0
                val srcY = if (bleedT > 0L) TILE_BLEED_PX else 0
                val pxW = TILE_PX + srcX + TILE_BLEED_PX
                val pxH = TILE_PX + srcY + TILE_BLEED_PX
                val rect = TwipRect(baseX - bleedL, baseY - bleedT, tw + bleedL + bleedTw, tw + bleedT + bleedTw)
                val bmp = s.renderTile(pxW, pxH, rect, partIndex = key.part) {
                    clearGeneration.get() == startClear && key.part == part &&
                        (visibleLevel == Int.MIN_VALUE || key.level == visibleLevel)
                } ?: return@launch
                if (clearGeneration.get() != startClear || key.part != part) return@launch
                tiles.put(key, CachedTile(bmp, bmp.asImageBitmap(), srcX, srcY))
                // Only clear the stale mark if nothing invalidated this tile after we started.
                stale[key]?.let { g -> if (g <= startGen) stale.remove(key, g) }
                withContext(Dispatchers.Main) { tilesVersion++ }
            } catch (e: CancellationException) { throw e
            } catch (_: Throwable) {
            } finally {
                inFlight.remove(key, startClear)
            }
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
        if (kind == DocKind.PRESENTATION || kind == DocKind.DRAWING) {
            fullSlideDirty = true
        }
        for (k in tiles.snapshot().keys) {
            if (k.part != part) continue
            if (r == null) { stale[k] = g; continue }
            val tw = tileTwips(k.level)
            if (TwipRect(k.col * tw, k.row * tw, tw, tw).intersects(r)) stale[k] = g
        }
        tilesVersion++
    }
    private fun clearTiles() {
        clearGeneration.incrementAndGet()
        generation.incrementAndGet()
        inFlight.clear()
        stale.clear()
        tiles.evictAll()
        fullSlideDirty = true
        tilesVersion++
    }

    // ------------------------------------------------------------------ thumbnails
    private val thumbMaxKb = minOf((Runtime.getRuntime().maxMemory() / 1024 / 16).toInt(), 24 * 1024).coerceAtLeast(2 * 1024)
    private val thumbs = object : LruCache<Int, Bitmap>(thumbMaxKb) {
        override fun sizeOf(key: Int, value: Bitmap) = (value.byteCount / 1024).coerceAtLeast(1)
    }
    private val dirtyThumbs = Collections.synchronizedSet(HashSet<Int>())
    var thumbsVersion by mutableIntStateOf(0); private set
    private var thumbJob: Job? = null
    private var pendingFullInvalidate = false

    fun cachedThumbnail(i: Int): Bitmap? = thumbs.get(i)

    fun cancelThumbnails() {
        thumbJob?.cancel()
        thumbJob = null
    }

    /** Renders missing/dirty thumbnails, at most one pass at a time. */
    fun requestThumbnails(indices: Collection<Int>, w: Int) {
        if (showingSlides || thumbJob?.isActive == true) return
        val todo = indices.filter { thumbs.get(it) == null || it in dirtyThumbs }
        if (todo.isEmpty()) return
        thumbJob = viewModelScope.launch {
            for (i in todo) {
                if (showingSlides) break
                dirtyThumbs.remove(i)
                val b = thumbnail(i, w) ?: continue
                thumbs.put(i, b); thumbsVersion++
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
        unsaved = true
        if (kind != DocKind.PRESENTATION) return
        editDebounce?.cancel()
        editDebounce = viewModelScope.launch { delay(1500); dirtyThumbs.add(part); thumbsVersion++ }
    }

    // ------------------------------------------------------------------ input
    private val input = Channel<InputOp>(Channel.UNLIMITED)
    fun send(op: InputOp) { input.trySend(op) }
    private suspend fun applyInput(op: InputOp) {
        val s = session ?: return
        when (op) {
            is InputOp.Text -> { markEdited(); s.typeText(op.s) }
            is InputOp.Key -> {
                if (op.code !in READ_ONLY_KEYS) markEdited()
                s.pressKey(op.code, op.mods)
            }
            is InputOp.Uno -> {
                if (op.command !in READ_ONLY_COMMANDS) markEdited()
                s.uno(op.command, op.args)
            }
        }
    }

    fun tap(x: Long, y: Long, count: Int = 1) = viewModelScope.launch { session?.tap(x, y, count) }
    fun moveHandle(start: Boolean, x: Long, y: Long) = viewModelScope.launch { session?.setSelectionHandle(start, x, y) }

    fun uno(cmd: String, args: JSONObject? = null) {
        if (!editing && cmd !in READ_ONLY_COMMANDS) editing = true
        send(InputOp.Uno(cmd, args))
    }

    fun selectPart(i: Int) = viewModelScope.launch {
        val s = session ?: return@launch
        cancelThumbnails()
        s.setPart(i); part = i
        fullSlide = null; fullSlideKey = null; fullSlideDirty = true
        refreshSize()
        cursor = null; selection = emptyList(); cellCursor = null
        if (kind == DocKind.PRESENTATION) onSlideVisible(i, autoStart = false)
    }

    suspend fun thumbnail(i: Int, w: Int): Bitmap? = runCatching { session?.renderThumbnail(i, w) }.getOrNull()

    /** Atomically switches to slide [i] and renders it in a single lok call (used by SlideShow). */
    suspend fun slideBitmap(i: Int, w: Int, h: Int): Bitmap? {
        val s = session ?: return null
        cancelThumbnails()
        val bmp = runCatching { s.renderPart(index = i, width = w, height = h) }.getOrNull()
        if (part != i) {
            part = i
            runCatching { s.size() }.getOrNull()?.let { (dw, dh) ->
                if (dw > 0 && dh > 0) { docW = dw; docH = dh }
            }
        }
        return bmp
    }

    fun commitFormula(text: String) {
        // Routed through the ordered input channel so formula edits never interleave with keystrokes.
        send(InputOp.Key(Keys.ESCAPE))
        send(InputOp.Uno(".uno:Delete"))
        if (text.isNotEmpty()) send(InputOp.Text(text))
        send(InputOp.Key(Keys.RETURN))
    }

    fun search(text: String, backwards: Boolean) = uno(".uno:ExecuteSearch", Uno.search(text, backwards))
    fun replaceAll(find: String, with: String) = uno(".uno:ExecuteSearch", Uno.replaceAll(find, with))
    fun insertImage(file: File) = uno(".uno:InsertGraphic", Uno.args("FileName" to OfficeEngine.fileUrl(file)))

    suspend fun copySelection(): String = runCatching { session?.selectedText().orEmpty() }.getOrDefault("")
    fun paste(text: String) = viewModelScope.launch {
        if (text.isEmpty()) return@launch
        markEdited()
        session?.paste(text)
    }

    // ------------------------------------------------------------------ saving
    val isModified get() = unsaved || session?.modified == true

    /** «ذخیره»: in place when we can, otherwise ask for a destination. */
    fun save() = viewModelScope.launch { saveNow() }

    /** Saves and reports whether the document is now safely stored (false: failed or needs a destination). */
    suspend fun saveNow(): Boolean = saveMutex.withLock {
        val s = session ?: return@withLock false
        val d = localDoc ?: return@withLock false
        busy = "در حال ذخیره…"
        try {
            val target = saveTarget
            when {
                target != null -> {
                    exportTo(s, target.first, target.second)
                    s.markSaved()
                    unsaved = false
                }
                d.source != null && d.writable -> {
                    if (!s.save()) throw DocException("ذخیره ناموفق بود.")
                    try {
                        repo.writeBack(d)
                        unsaved = false
                    } catch (e: DocException) {
                        // Crucial: local copy saved, but SAF write-back failed — keep dirty flag set!
                        s.markModified()
                        unsaved = true
                        throw e
                    }
                }
                else -> {
                    pendingSaveAs = defaultExt(d)
                    return@withLock false
                }
            }
            message = "ذخیره شد ✓"
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: DocException) {
            message = e.faMessage
            false
        } catch (e: Throwable) {
            message = "ذخیره ناموفق بود."
            false
        } finally {
            busy = null
        }
    }

    fun saveAs(target: Uri, ext: String, remember: Boolean = true) = viewModelScope.launch {
        saveMutex.withLock {
            val s = session ?: return@withLock
            busy = "در حال ذخیره…"
            try {
                exportTo(s, target, ext)
                if (remember && ext != "pdf") {
                    saveTarget = target to ext
                    s.markSaved()
                    unsaved = false
                    runCatching {
                        getApplication<Application>().contentResolver.takePersistableUriPermission(
                            target, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        )
                    }
                    val newName = repo.displayName(target)
                    displayTitle = newName
                    recents.touch(RecentDoc(target.toString(), newName, ext, System.currentTimeMillis()))
                }
                message = "ذخیره شد ✓"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                message = (e as? DocException)?.faMessage ?: "ذخیره ناموفق بود."
            } finally {
                busy = null
            }
        }
    }

    private suspend fun exportTo(s: DocSession, target: Uri, ext: String) {
        val dir = repo.exportDir()
        val tmp = File.createTempFile("out_", ".$ext", dir)
        try {
            s.saveAs(tmp, ext)
            if (!tmp.exists() || tmp.length() == 0L) throw DocException("ساخت فایل $ext ناموفق بود.")
            repo.copyTo(tmp, target)
        } finally {
            tmp.delete()
        }
    }

    /** Exports to cache for sharing (PDF or a copy in the original format). */
    suspend fun exportForShare(ext: String): File? {
        val s = session ?: return null
        val d = localDoc ?: return null
        val safeBase = displayTitle.substringBeforeLast('.').ifBlank { "document" }
            .replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_")
        busy = "در حال آماده‌سازی…"
        return try {
            val out = File(repo.exportDir(), "$safeBase.$ext").apply { delete() }
            if (ext == d.ext) {
                // Exporting a copy does NOT write back to the original SAF file: preserve dirty flag!
                val wasModified = isModified
                if (s.save()) {
                    d.file.copyTo(out, overwrite = true)
                    if (wasModified) {
                        s.markModified()
                        unsaved = true
                    }
                }
            } else {
                s.saveAs(out, ext)
            }
            out.takeIf { it.exists() && it.length() > 0 }
        } catch (_: Throwable) { null } finally { busy = null }
    }

    fun suggestedName(ext: String): String {
        val base = displayTitle.ifBlank { localDoc?.displayName ?: "سند" }.substringBeforeLast('.').ifBlank { "سند" }
        return "$base.$ext"
    }

    private fun defaultExt(d: LocalDoc) = when (kind) {
        DocKind.TEXT -> "docx"; DocKind.SPREADSHEET -> "xlsx"; DocKind.PRESENTATION -> "pptx"
        else -> d.ext.ifBlank { "pdf" }
    }

    val title get() = displayTitle.ifBlank { localDoc?.displayName ?: "" }

    override fun onCleared() {
        input.close()
        fullSlideJob?.cancel()
        thumbJob?.cancel()
        if (mediaLazy.isInitialized()) media.release()
        renderScope.cancel()
        val s = session
        // The session must be destroyed on the lok thread even though viewModelScope is gone.
        if (s != null) CoroutineScope(OfficeEngine.dispatcher + NonCancellable).launch { s.close() }
        tiles.evictAll()
        thumbs.evictAll()
    }

    companion object {
        const val TILE_PX = 256
        const val TILE_BLEED_PX = 2
        /** Zoom bucket → twips covered by one 256 px tile. level 0 ⇔ 1 px per 15 twips (96 dpi). */
        fun scaleOfLevel(level: Int): Double = (1.0 / 15.0) * Math.pow(2.0, level / 2.0)
        fun tileTwips(level: Int): Long = (TILE_PX / scaleOfLevel(level)).toLong().coerceAtLeast(1L)
        fun levelFor(scale: Double): Int =
            Math.round(2 * Math.log(scale.coerceAtLeast(1e-6) * 15.0) / Math.log(2.0)).toInt()
        val READ_ONLY_COMMANDS = setOf(".uno:ExecuteSearch", ".uno:Copy", ".uno:GoToCell")
        val READ_ONLY_KEYS = setOf(Keys.LEFT, Keys.RIGHT, Keys.UP, Keys.DOWN, Keys.HOME, Keys.END, Keys.PAGEUP, Keys.PAGEDOWN, Keys.ESCAPE)
    }
}
