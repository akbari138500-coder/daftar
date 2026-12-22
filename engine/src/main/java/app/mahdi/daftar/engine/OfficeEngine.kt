package app.mahdi.daftar.engine

import android.app.Activity
import android.content.Context
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.libreoffice.kit.Document
import org.libreoffice.kit.LibreOfficeKit
import org.libreoffice.kit.Office
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class EngineException(val faMessage: String, cause: Throwable? = null) : Exception(faMessage, cause)

/** A document asked for a password; the UI completes [answer] (null = cancel). */
class PasswordRequest(val fileName: String, val toModify: Boolean) {
    val answer = CompletableDeferred<String?>()
}

/** What the UI shows about the core. */
sealed interface EngineState {
    data object Idle : EngineState
    /** [progress] 0..1 while unpacking on first launch / after an update, null when indeterminate. */
    data class Starting(val step: String, val progress: Float? = null) : EngineState
    data object Ready : EngineState
    data class Failed(val message: String, val detail: String? = null) : EngineState
}

/**
 * The one gateway to the office core.
 *
 * LibreOfficeKit is not thread-safe: every call is confined to ONE dedicated
 * thread ([dispatcher]). Callbacks arrive on core threads and are only parsed
 * and forwarded to flows there — never call back into LOK from them, except the
 * password answer, which LOK expects synchronously inside its own callback.
 */
object OfficeEngine {
    private const val TAG = "OfficeEngine"
    private const val MARKER = "engine-init-pending"
    const val LOG_FILE = "engine-log.txt"
    const val PREV_LOG_FILE = "engine-log.prev.txt"

    private val thread = Executors.newSingleThreadExecutor { r ->
        Thread(null, r, "lok", 64L * 1024 * 1024).apply { isDaemon = true } // core needs a deep stack
    }
    val dispatcher = thread.asCoroutineDispatcher()

    @Volatile private var office: Office? = null
    private val startLock = Mutex()
    private val _state = MutableStateFlow<EngineState>(EngineState.Idle)
    val state: StateFlow<EngineState> = _state
    private val _password = MutableStateFlow<PasswordRequest?>(null)
    val passwordRequests: StateFlow<PasswordRequest?> = _password
    @Volatile private var pendingDisplayName: String? = null

    /** The document whose callbacks the JNI layer currently delivers (it has a single slot). */
    @Volatile private var callbackOwner: DocSession? = null

    val isStarted get() = office != null

    /** True when a previous process died inside native init (marker left behind). */
    fun previousInitCrashed(ctx: Context): Boolean = File(ctx.filesDir, MARKER).exists()
    fun clearInitMarker(ctx: Context) { File(ctx.filesDir, MARKER).delete() }

    // ------------------------------------------------------------------ startup log
    private var logFile: File? = null
    private val ts = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    @Synchronized private fun log(msg: String) {
        Log.i(TAG, msg)
        runCatching { logFile?.appendText("${ts.format(Date())} [${Thread.currentThread().name}] $msg\n") }
    }

    /**
     * Boots the core once per process. Safe to call repeatedly / concurrently.
     * First launch after install or update unpacks ~20 MB of engine files (a few seconds).
     */
    suspend fun start(activity: Activity) {
        if (office != null) { _state.value = EngineState.Ready; return }
        startLock.withLock {
            if (office != null) { _state.value = EngineState.Ready; return }
            val app = activity.applicationContext
            val currentLog = File(app.filesDir, LOG_FILE)
            // Keep the previous session's log so pressing "retry" after a crash doesn't wipe the report.
            if (currentLog.isFile && currentLog.length() > 0L) {
                runCatching { currentLog.copyTo(File(app.filesDir, PREV_LOG_FILE), overwrite = true) }
            }
            logFile = currentLog.apply { runCatching { writeText("") } }
            val marker = File(app.filesDir, MARKER)
            try {
                _state.value = EngineState.Starting("آماده‌سازی موتور اسناد…")
                log("start: device=${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} sdk=${android.os.Build.VERSION.SDK_INT} abi=${android.os.Build.SUPPORTED_ABIS.joinToString()}")
                val dataDir = File(app.applicationInfo.dataDir)
                log("start: dataDir=$dataDir nativeLibDir=${app.applicationInfo.nativeLibraryDir} apk=${app.packageResourcePath}")
                withContext(Dispatchers.IO) {
                    AssetUnpacker.ensure(app, dataDir, ::log) { done, total ->
                        if (done == 1 || done % 8 == 0 || done == total)
                            _state.value = EngineState.Starting("باز کردن فایل‌های موتور…", done.toFloat() / total)
                    }
                }
                _state.value = EngineState.Starting("راه‌اندازی موتور اسناد…")
                // Crash-loop guard: if native init kills the process, the marker stays
                // and the next launch shows an error + retry instead of crashing again.
                marker.writeText(System.currentTimeMillis().toString())
                val o = withContext(dispatcher) { bootOnLokThread(activity) }
                office = o
                marker.delete()
                log("start: ready")
                _state.value = EngineState.Ready
            } catch (t: Throwable) {
                marker.delete()
                Log.e(TAG, "core start failed", t)
                log("start: FAILED ${t.javaClass.name}: ${t.message}\n${t.stackTraceToString()}")
                val msg = (t as? EngineException)?.faMessage ?: "موتور اسناد روی این گوشی راه‌اندازی نشد."
                _state.value = EngineState.Failed(msg, t.toString())
                throw (t as? EngineException) ?: EngineException(msg, t)
            }
        }
    }

    private fun bootOnLokThread(activity: Activity): Office {
        log("boot: loading native libraries")
        LibreOfficeKit.initializeLibrary()         // triggers NativeLibLoader (UnsatisfiedLinkError is catchable)
        // Same environment the upstream LibreOffice Viewer sets before init (warnings only: INFO is very chatty).
        LibreOfficeKit.putenv("SAL_LOG=+WARN")
        LibreOfficeKit.putenv("SAL_LOK_OPTIONS=compact_fonts")
        log("boot: LibreOfficeKit.init")
        LibreOfficeKit.init(activity)
        if (!LibreOfficeKit.isInitialized())
            throw EngineException("موتور اسناد راه‌اندازی نشد (initializeNative شکست خورد).")
        log("boot: getLibreOfficeKitHandle")
        val handle = LibreOfficeKit.getLibreOfficeKitHandle()
            ?: throw EngineException("موتور اسناد روی این گوشی راه‌اندازی نشد.")
        val o = Office(handle)
        o.setMessageCallback { type, payload -> onOfficeMessage(o, type, payload) }
        o.setOptionalFeatures(
            Document.LOK_FEATURE_DOCUMENT_PASSWORD or
            Document.LOK_FEATURE_DOCUMENT_PASSWORD_TO_MODIFY or
            Document.LOK_FEATURE_PART_IN_INVALIDATION_CALLBACK or
            Document.LOK_FEATURE_NO_TILED_ANNOTATIONS)
        return o
    }

    private fun onOfficeMessage(o: Office, type: Int, payload: String?) {
        if (type != Document.CALLBACK_DOCUMENT_PASSWORD &&
            type != Document.CALLBACK_DOCUMENT_PASSWORD_TO_MODIFY) return
        val url = payload ?: return
        val name = pendingDisplayName ?: Uri2.decodeName(url.substringAfterLast('/'))
        val req = PasswordRequest(name, toModify = type == Document.CALLBACK_DOCUMENT_PASSWORD_TO_MODIFY)
        _password.value = req
        // We are inside documentLoad() on the lok thread; LOK waits for this answer.
        // Keep the timeout reasonably bounded so an abandoned prompt doesn't wedge the engine.
        val pwd = runBlocking { withTimeoutOrNull(2 * 60_000L) { req.answer.await() } }
        _password.value = null
        runCatching { o.setDocumentPassword(url, pwd) }   // null aborts the load cleanly
    }

    /** Loads a local file (already copied out of SAF) and prepares it for rendering. */
    suspend fun open(file: File, displayName: String? = null): DocSession = withContext(dispatcher) {
        val o = office ?: throw EngineException("موتور اسناد هنوز آماده نیست.")
        if (!file.isFile) throw EngineException("فایل پیدا نشد.")
        val url = fileUrl(file)
        val ext = Formats.extOf(file.name).ifBlank { "unknown" }
        log("open: ext=.$ext size=${file.length()} bytes")
        pendingDisplayName = displayName
        val doc = try {
            try { o.documentLoad(url) } catch (t: Throwable) { log("open: threw ${t.javaClass.simpleName}"); null }
        } finally {
            pendingDisplayName = null
        } ?: throw EngineException(mapLoadError(runCatching { o.error }.getOrNull()))
        try {
            doc.initializeForRendering()
            val kind = DocKind.of(doc.documentType)
            if (kind == DocKind.PRESENTATION || kind == DocKind.DRAWING) {
                runCatching { doc.setPartMode(Document.PART_MODE_SLIDE) }
                runCatching { doc.setPart(0) }
            }
            val w = runCatching { doc.documentWidth }.getOrDefault(0L)
            val h = runCatching { doc.documentHeight }.getOrDefault(0L)
            val p = runCatching { doc.parts }.getOrDefault(0)
            log("open: kind=$kind parts=$p size=${w}x${h}")
            DocSession(doc, file, kind).also { callbackOwner = it }
        } catch (t: Throwable) {
            runCatching { doc.setMessageCallback(null); doc.destroy() }
            throw t
        }
    }

    internal fun logRender(msg: String) = log("render: $msg")

    private var pendingOwner: Pair<DocSession, () -> Unit>? = null

    /**
     * Called on the lok thread when [s] becomes the visible document again. If the document that
     * holds the slot is still open (its screen is being torn down), re-binding waits until it is
     * destroyed, so LOK's "current view" is [s]'s own view when the callback is registered again.
     */
    internal fun claimCallbacks(s: DocSession, rebind: () -> Unit) {
        val owner = callbackOwner
        if (owner === s) return
        if (owner != null && !owner.isClosed) { pendingOwner = s to rebind; return }
        rebind(); callbackOwner = s
    }

    /** Called on the lok thread after [s]'s document was destroyed. */
    internal fun released(s: DocSession) {
        if (pendingOwner?.first === s) pendingOwner = null
        if (callbackOwner !== s) return
        callbackOwner = null
        val p = pendingOwner ?: return
        pendingOwner = null
        if (!p.first.isClosed) { runCatching { p.second() }; callbackOwner = p.first }
    }

    /** RFC 3986 file URL with non-ASCII (Persian) names percent-encoded as UTF-8, like upstream does. */
    fun fileUrl(f: File): String = f.absoluteFile.toURI().toASCIIString()

    private fun mapLoadError(err: String?): String = when {
        err.isNullOrBlank() -> "این فایل باز نشد؛ ممکن است خراب باشد یا قالبش پشتیبانی نشود."
        err.contains("password", true) || err.contains("abort", true) -> "باز کردن لغو شد (رمز وارد نشد)."
        else -> "این فایل باز نشد: ${err.take(160)}"
    }
}

internal object Uri2 {
    fun decodeName(s: String): String = runCatching { java.net.URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)
}
