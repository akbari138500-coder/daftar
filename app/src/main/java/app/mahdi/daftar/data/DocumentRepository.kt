package app.mahdi.daftar.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** A document copied out of SAF into private storage, where the core can mmap/seek it. */
data class LocalDoc(val source: Uri?, val file: File, val displayName: String, val writable: Boolean) {
    val ext get() = file.extension.lowercase()
}

class DocumentRepository(private val ctx: Context) {
    private val workRoot = File(ctx.filesDir, "docs")

    /** Copies [uri] to a stable per-uri folder (keeps the real name: the core picks filters by extension). */
    suspend fun import(uri: Uri): LocalDoc = withContext(Dispatchers.IO) {
        val name = displayName(uri)
        val dir = File(workRoot, sha(uri.toString())).apply { deleteRecursively(); mkdirs() }
        val out = File(dir, sanitize(name))
        try {
            (ctx.contentResolver.openInputStream(uri) ?: throw IOException("no stream")).use { i ->
                out.outputStream().use { o -> i.copyTo(o, 256 * 1024) }
            }
        } catch (e: SecurityException) {
            throw DocException("اجازه دسترسی به این فایل دیگر وجود ندارد؛ دوباره از «باز کردن» انتخابش کن.")
        } catch (e: IOException) {
            throw DocException(if (e.message?.contains("ENOSPC") == true || e.message?.contains("No space") == true)
                "حافظه گوشی پر است." else "خواندن فایل ناموفق بود.")
        }
        if (out.length() == 0L) throw DocException("فایل خالی است.")
        val writable = runCatching {
            ctx.contentResolver.takePersistableUriPermission(uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION); true
        }.getOrElse {
            runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            canWrite(uri)
        }
        LocalDoc(uri, out, name, writable)
    }

    /** A new blank document lives only locally until the user picks where to save it. */
    suspend fun createBlank(kind: BlankKind): LocalDoc = withContext(Dispatchers.IO) {
        val dir = File(workRoot, "new_${System.currentTimeMillis()}").apply { mkdirs() }
        val f = File(dir, kind.fileName)
        BlankTemplates.write(kind, f)
        LocalDoc(null, f, kind.fileName, writable = false)
    }

    /** Writes the saved local file back to its SAF location (truncate + rewrite). */
    suspend fun writeBack(doc: LocalDoc, target: Uri = doc.source!!) = withContext(Dispatchers.IO) {
        try {
            (ctx.contentResolver.openOutputStream(target, "wt") ?: throw IOException("no stream")).use { o ->
                doc.file.inputStream().use { it.copyTo(o, 256 * 1024) }
            }
        } catch (e: Exception) {
            throw DocException("نوشتن روی فایل اصلی ممکن نشد؛ «ذخیره به‌عنوان» را امتحان کن.")
        }
    }

    suspend fun copyTo(file: File, target: Uri) = withContext(Dispatchers.IO) {
        (ctx.contentResolver.openOutputStream(target, "wt") ?: throw DocException("ذخیره ناموفق بود.")).use { o ->
            file.inputStream().use { it.copyTo(o) }
        }
    }

    fun exportDir() = File(ctx.cacheDir, "export").apply { mkdirs() }

    fun displayName(uri: Uri): String = runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "سند"

    private fun canWrite(uri: Uri) = runCatching {
        ctx.contentResolver.openFileDescriptor(uri, "rw")?.close(); true
    }.getOrDefault(false)

    private fun sanitize(n: String) = n.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_").take(120).ifBlank { "doc" }
    private fun sha(s: String) = MessageDigest.getInstance("SHA-1").digest(s.toByteArray())
        .joinToString("") { "%02x".format(it) }.take(16)
}

class DocException(val faMessage: String) : Exception(faMessage)
