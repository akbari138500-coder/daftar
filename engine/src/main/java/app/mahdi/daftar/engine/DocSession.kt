package app.mahdi.daftar.engine

import android.graphics.Bitmap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.libreoffice.kit.Document
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.ArrayDeque

/** Events the editor UI reacts to (already parsed; coordinates in twips). */
sealed interface DocEvent {
    data class Invalidate(val rect: TwipRect?, val part: Int?) : DocEvent   // null rect = everything
    data class Cursor(val rect: TwipRect?) : DocEvent
    data class CursorVisible(val visible: Boolean) : DocEvent
    data class Selection(val rects: List<TwipRect>) : DocEvent
    data class CellCursor(val rect: TwipRect?) : DocEvent
    data class Formula(val text: String) : DocEvent
    data class Hyperlink(val url: String) : DocEvent
    data class PartChanged(val part: Int) : DocEvent
    data object SizeChanged : DocEvent
    data object SearchNotFound : DocEvent
    data class Error(val message: String) : DocEvent
}

/**
 * One open document. All LOK calls hop onto [OfficeEngine.dispatcher].
 * The UI talks to this, never to org.libreoffice.kit directly.
 */
class DocSession internal constructor(
    private val doc: Document,
    val file: File,
    val kind: DocKind
) {
    private val _events = MutableSharedFlow<DocEvent>(extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val events: SharedFlow<DocEvent> = _events

    /** ".uno:Bold" → "true", ".uno:FontHeight" → "12" … drives toolbar toggles. */
    private val _states = MutableStateFlow<Map<String, String>>(emptyMap())
    val states: StateFlow<Map<String, String>> = _states

    private val pendingLock = Any()
    private val pendingResults = HashMap<String, ArrayDeque<CompletableDeferred<Boolean>>>()
    @Volatile var modified = false; private set
    @Volatile private var closed = false
    internal val isClosed get() = closed
    /** True while a thumbnail temporarily switches parts: those switches are not the user's. */
    @Volatile private var thumbnailing = false

    init {
        doc.setMessageCallback { type, payload -> onMessage(type, payload ?: "") }
    }

    private fun onMessage(type: Int, p: String) {
        if (closed) return
        val ev: DocEvent? = when (type) {
            Document.CALLBACK_INVALIDATE_TILES -> {
                val parts = p.split(',').map { it.trim() }
                DocEvent.Invalidate(TwipRect.parse(p), parts.getOrNull(4)?.toIntOrNull())
            }
            Document.CALLBACK_INVALIDATE_VISIBLE_CURSOR -> DocEvent.Cursor(TwipRect.parse(p))
            Document.CALLBACK_CURSOR_VISIBLE -> DocEvent.CursorVisible(p.trim() == "true")
            Document.CALLBACK_TEXT_SELECTION -> DocEvent.Selection(TwipRect.parseList(p))
            Document.CALLBACK_CELL_CURSOR -> DocEvent.CellCursor(TwipRect.parse(p))
            Document.CALLBACK_CELL_FORMULA -> DocEvent.Formula(p)
            Document.CALLBACK_HYPERLINK_CLICKED -> DocEvent.Hyperlink(p)
            Document.CALLBACK_SET_PART ->
                if (thumbnailing) null else p.trim().toIntOrNull()?.let { DocEvent.PartChanged(it) }
            Document.CALLBACK_DOCUMENT_SIZE_CHANGED -> DocEvent.SizeChanged
            Document.CALLBACK_SEARCH_NOT_FOUND -> DocEvent.SearchNotFound
            Document.CALLBACK_STATE_CHANGED -> { onState(p); null }
            Document.CALLBACK_UNO_COMMAND_RESULT -> { onCommandResult(p); null }
            Document.CALLBACK_ERROR -> DocEvent.Error(
                runCatching { JSONObject(p).optString("message") }.getOrNull().orEmpty())
            else -> null
        }
        if (ev != null) _events.tryEmit(ev)
    }

    private fun onState(p: String) {
        // Two shapes exist: ".uno:Bold=true" and a JSON object {"commandName":…,"state":…}
        val (k, v) = if (p.startsWith("{")) runCatching {
            val j = JSONObject(p); j.optString("commandName") to j.optString("state")
        }.getOrElse { return } else {
            val i = p.indexOf('='); if (i <= 0) return
            p.substring(0, i) to p.substring(i + 1)
        }
        if (k == ".uno:ModifiedStatus") modified = v.equals("true", ignoreCase = true)
        _states.update { it + (k to v) }
    }

    private fun onCommandResult(p: String) = runCatching {
        val j = JSONObject(p)
        val cmd = j.optString("commandName")
        val ok = j.optBoolean("success")
        val d = synchronized(pendingLock) {
            val q = pendingResults[cmd]
            val first = q?.pollFirst()
            if (q != null && q.isEmpty()) pendingResults.remove(cmd)
            first
        }
        d?.complete(ok)
    }

    private suspend fun <T> lok(block: Document.() -> T): T =
        withContext(OfficeEngine.dispatcher) {
            check(!closed) { "document closed" }
            doc.block()
        }

    private fun Long.toSafeInt(): Int = coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()

    // ---------------------------------------------------------------- geometry
    suspend fun size(): Pair<Long, Long> = lok { documentWidth to documentHeight }
    suspend fun parts(): Int = lok { parts }
    suspend fun part(): Int = lok { part }
    suspend fun partNames(): List<String> = lok {
        (0 until parts).map { getPartName(it)?.takeUnless { n -> n.isBlank() } ?: "${it + 1}" }
    }
    suspend fun setPart(i: Int) = lok { if (part != i) { setPart(i); resetSelection() } }

    // ---------------------------------------------------------------- rendering
    private var tileBuffer: ByteBuffer? = null
    private var partBuffer: ByteBuffer? = null
    private var thumbBuffer: ByteBuffer? = null

    private fun ensureBuffer(current: ByteBuffer?, needed: Int): ByteBuffer =
        current?.takeIf { it.capacity() >= needed }
            ?: ByteBuffer.allocateDirect(needed).order(ByteOrder.nativeOrder())

    /** Renders [twip] into a [px]×[px] bitmap. Reuses one direct buffer. Returns null if [shouldRender] turns false on the lok thread. */
    suspend fun renderTile(px: Int, twip: TwipRect, into: Bitmap? = null, shouldRender: () -> Boolean = { true }): Bitmap? = lok {
        if (!shouldRender()) return@lok null
        val needed = px * px * 4
        val buf = ensureBuffer(tileBuffer, needed).also { tileBuffer = it }
        buf.clear()
        buf.limit(needed)
        paintTile(buf, px, px, twip.x.toSafeInt(), twip.y.toSafeInt(), twip.w.coerceAtLeast(1).toSafeInt(), twip.h.coerceAtLeast(1).toSafeInt())
        buf.rewind()
        val bmp = into?.takeIf { it.width == px && it.height == px && it.isMutable }
            ?: Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        bmp.copyPixelsFromBuffer(buf)
        bmp
    }

    /** Whole current part (a slide) scaled to [w]×[h] — slideshow & thumbnails. */
    suspend fun renderPart(width: Int, height: Int): Bitmap = lok {
        val w = width.coerceIn(1, 8192); val h = height.coerceIn(1, 8192)
        val needed = w * h * 4
        val buf = ensureBuffer(partBuffer, needed).also { partBuffer = it }
        buf.clear()
        buf.limit(needed)
        paintTile(buf, w, h, 0, 0, documentWidth.coerceAtLeast(1).toSafeInt(), documentHeight.coerceAtLeast(1).toSafeInt())
        buf.rewind()
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(buf) }
    }

    /** Thumbnail of part [index] (slide / sheet) without leaving the current part visibly. */
    suspend fun renderThumbnail(index: Int, width: Int): Bitmap = lok {
        val widthPx = width.coerceIn(1, 2048)
        val cur = part
        thumbnailing = true
        val (buf, hp) = try {
            if (cur != index) setPart(index)
            val w = documentWidth.coerceAtLeast(1); val h = documentHeight.coerceAtLeast(1)
            val height = (widthPx * h / w).toInt().coerceIn(1, widthPx * 3)
            val needed = widthPx * height * 4
            val b = ensureBuffer(thumbBuffer, needed).also { thumbBuffer = it }
            b.clear()
            b.limit(needed)
            paintTile(b, widthPx, height, 0, 0, w.toSafeInt(), h.toSafeInt())
            b to height
        } finally {
            if (part != cur) setPart(cur)
            thumbnailing = false
        }
        buf.rewind()
        Bitmap.createBitmap(widthPx, hp, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(buf) }
    }

    /** Tells the core the current pixel/twip ratio (Calc & selection handles depend on it). */
    suspend fun setZoom(tilePx: Int, tileTwips: Int) = lok { setClientZoom(tilePx, tilePx, tileTwips, tileTwips) }

    // ---------------------------------------------------------------- input
    suspend fun tap(x: Long, y: Long, count: Int = 1) = lok {
        val ix = x.toSafeInt(); val iy = y.toSafeInt()
        postMouseEvent(Document.MOUSE_EVENT_BUTTON_DOWN, ix, iy, count, Document.MOUSE_BUTTON_LEFT, 0)
        postMouseEvent(Document.MOUSE_EVENT_BUTTON_UP, ix, iy, count, Document.MOUSE_BUTTON_LEFT, 0)
    }
    suspend fun drag(type: Int, x: Long, y: Long) = lok {
        postMouseEvent(type, x.toSafeInt(), y.toSafeInt(), 1, Document.MOUSE_BUTTON_LEFT, 0)
    }
    suspend fun setSelectionHandle(start: Boolean, x: Long, y: Long) = lok {
        setTextSelection(if (start) Document.SET_TEXT_SELECTION_START else Document.SET_TEXT_SELECTION_END,
            x.toSafeInt(), y.toSafeInt())
    }

    /** Types text, one code point at a time (handles Persian, emoji surrogate pairs). */
    suspend fun typeText(text: String) = lok {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (cp == '\n'.code) key(this, 0, Keys.RETURN) else key(this, cp, 0)
            i += Character.charCount(cp)
        }
    }
    suspend fun pressKey(awtKey: Int, modifiers: Int = 0) = lok { key(this, 0, awtKey or modifiers) }
    private fun key(d: Document, char: Int, code: Int) {
        d.postKeyEvent(Document.KEY_EVENT_PRESS, char, code)
        d.postKeyEvent(Document.KEY_EVENT_RELEASE, char, code)
    }

    // ---------------------------------------------------------------- commands
    suspend fun uno(command: String, args: JSONObject? = null) =
        lok { postUnoCommand(command, args?.toString(), false) }

    /** Runs a command and waits for its result callback (save, etc.). */
    suspend fun unoAwait(command: String, args: JSONObject? = null, timeoutMs: Long = 120_000): Boolean {
        val d = CompletableDeferred<Boolean>()
        synchronized(pendingLock) {
            pendingResults.getOrPut(command) { ArrayDeque() }.addLast(d)
        }
        try {
            lok { postUnoCommand(command, args?.toString(), true) }
            return withTimeoutOrNull(timeoutMs) { d.await() } ?: false
        } finally {
            synchronized(pendingLock) {
                val q = pendingResults[command]
                q?.remove(d)
                if (q != null && q.isEmpty()) pendingResults.remove(command)
            }
        }
    }

    suspend fun selectedText(): String = lok { getTextSelection("text/plain;charset=utf-8") ?: "" }
    suspend fun paste(text: String) = lok { paste("text/plain;charset=utf-8", text) }
    suspend fun commandValues(cmd: String): String = lok { getCommandValues(cmd) ?: "" }

    /** Explicit sync helpers for saveAs (TakeOwnership=false) and failed SAF write-backs. */
    fun markModified() { modified = true }
    fun markSaved() { modified = false }

    /** Saves in place, keeping the import filter (so .ppt stays .ppt, .pptm keeps its macros). */
    suspend fun save(): Boolean {
        val ok = unoAwait(".uno:Save", JSONObject().put("DontSaveIfUnmodified",
            JSONObject().put("type", "boolean").put("value", false)))
        if (ok) modified = false
        return ok
    }

    /** Export a copy in another format ("pdf", "docx", …). */
    suspend fun saveAs(target: File, format: String) = lok {
        saveAs(OfficeEngine.fileUrl(target), format, if (format == "pdf") "" else "TakeOwnership=false")
    }

    /**
     * Makes this document the receiver of core callbacks again. The JNI layer has a
     * single callback slot for documents, so a document opened later steals it.
     */
    suspend fun activate() = lok {
        OfficeEngine.claimCallbacks(this@DocSession) { rebindMessageCallback() }
    }

    suspend fun close() {
        if (closed) return
        withContext(OfficeEngine.dispatcher) {
            if (closed) return@withContext
            closed = true
            synchronized(pendingLock) {
                pendingResults.values.flatten().forEach { it.complete(false) }
                pendingResults.clear()
            }
            runCatching { doc.setMessageCallback(null); doc.destroy() }
            OfficeEngine.released(this@DocSession)
            tileBuffer = null
            partBuffer = null
            thumbBuffer = null
        }
    }
}

/** com.sun.star.awt.Key constants + modifiers used with postKeyEvent. */
object Keys {
    const val DOWN = 1024; const val UP = 1025; const val LEFT = 1026; const val RIGHT = 1027
    const val HOME = 1028; const val END = 1029; const val PAGEUP = 1030; const val PAGEDOWN = 1031
    const val RETURN = 1280; const val ESCAPE = 1281; const val TAB = 1282; const val BACKSPACE = 1283
    const val DELETE = 1286
    const val SHIFT = Document.KEYBOARD_MODIFIER_SHIFT; const val CTRL = Document.KEYBOARD_MODIFIER_MOD1
}
