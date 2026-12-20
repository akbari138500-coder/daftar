package app.mahdi.daftar.engine

import android.app.Activity
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.libreoffice.kit.Document
import org.libreoffice.kit.LibreOfficeKit
import org.libreoffice.kit.Office
import java.io.File
import java.util.concurrent.Executors

class EngineException(val faMessage: String, cause: Throwable? = null) : Exception(faMessage, cause)

/** A document asked for a password; the UI completes [answer] (null = cancel). */
class PasswordRequest(val fileName: String, val toModify: Boolean) {
    val answer = CompletableDeferred<String?>()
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

    private val thread = Executors.newSingleThreadExecutor { r ->
        Thread(null, r, "lok", 64L * 1024 * 1024).apply { isDaemon = true } // core needs a deep stack
    }
    val dispatcher = thread.asCoroutineDispatcher()

    private var office: Office? = null
    private val _password = MutableStateFlow<PasswordRequest?>(null)
    val passwordRequests: StateFlow<PasswordRequest?> = _password

    val isStarted get() = office != null

    /** Boots the core once per process (≈1–2 s on first launch while it unpacks). */
    suspend fun start(activity: Activity) = withContext(dispatcher) {
        if (office != null) return@withContext
        try {
            LibreOfficeKit.putenv("SAL_LOG=-WARN")          // keep logcat quiet in release
            LibreOfficeKit.init(activity)
            val o = Office(LibreOfficeKit.getLibreOfficeKitHandle())
            o.setOptionalFeatures(
                Document.LOK_FEATURE_DOCUMENT_PASSWORD or
                Document.LOK_FEATURE_DOCUMENT_PASSWORD_TO_MODIFY or
                Document.LOK_FEATURE_PART_IN_INVALIDATION_CALLBACK or
                Document.LOK_FEATURE_NO_TILED_ANNOTATIONS)
            o.setMessageCallback { type, payload -> onOfficeMessage(o, type, payload) }
            office = o
        } catch (t: Throwable) {
            Log.e(TAG, "core start failed", t)
            throw EngineException("موتور اسناد روی این گوشی راه‌اندازی نشد.", t)
        }
    }

    private fun onOfficeMessage(o: Office, type: Int, payload: String?) {
        if (type != Document.CALLBACK_DOCUMENT_PASSWORD &&
            type != Document.CALLBACK_DOCUMENT_PASSWORD_TO_MODIFY) return
        val url = payload ?: return
        val req = PasswordRequest(url.substringAfterLast('/'),
            toModify = type == Document.CALLBACK_DOCUMENT_PASSWORD_TO_MODIFY)
        _password.value = req
        // We are inside documentLoad() on the lok thread; LOK waits for this answer.
        val pwd = runBlocking { withTimeoutOrNull(5 * 60_000L) { req.answer.await() } }
        _password.value = null
        o.setDocumentPassword(url, pwd)   // null aborts the load cleanly
    }

    /** Loads a local file (already copied out of SAF) and prepares it for rendering. */
    suspend fun open(file: File): DocSession = withContext(dispatcher) {
        val o = office ?: throw EngineException("موتور اسناد هنوز آماده نیست.")
        val url = file.toURI().toString()
        val doc = try { o.documentLoad(url) } catch (t: Throwable) { null }
            ?: throw EngineException(mapLoadError(o.error))
        doc.initializeForRendering()
        DocSession(doc, file, DocKind.of(doc.documentType))
    }

    private fun mapLoadError(err: String?): String = when {
        err.isNullOrBlank() -> "این فایل باز نشد؛ ممکن است خراب باشد یا قالبش پشتیبانی نشود."
        err.contains("password", true) || err.contains("abort", true) -> "باز کردن لغو شد (رمز وارد نشد)."
        else -> "این فایل باز نشد: ${err.take(160)}"
    }
}
