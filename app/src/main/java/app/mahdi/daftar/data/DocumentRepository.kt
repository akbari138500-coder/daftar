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
        val dir = File(workRoot, sha(uri.toString())).apply { mkdirs() }
        val out = File(dir, sanitize(name))
        val tmp = File(dir, out.name + ".import.tmp")
        try {
            (ctx.contentResolver.openInputStream(uri) ?: throw IOException("no stream")).use { i ->
                tmp.outputStream().use { o -> i.copyTo(o, 256 * 1024) }
            }
            if (tmp.length() == 0L) {
                tmp.delete()
                throw DocException("فایل خالی است.")
            }
            if (!tmp.renameTo(out)) {
                out.delete()
                if (!tmp.renameTo(out)) throw IOException("rename failed")
            }
            // Remove older renamed copies in the same per-URI folder.
            dir.listFiles()?.forEach { f -> if (f != out && f != tmp) f.delete() }
        } catch (e: DocException) {
            throw e
        } catch (e: SecurityException) {
            tmp.delete()
            throw DocException("اجازه دسترسی به این فایل دیگر وجود ندارد؛ دوباره از «باز کردن» انتخابش کن.")
        } catch (e: IOException) {
            tmp.delete()
            throw DocException(if (e.message?.contains("ENOSPC") == true || e.message?.contains("No space") == true)
                "حافظه گوشی پر است." else "خواندن فایل ناموفق بود.")
        }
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

    /** Writes the saved local file back to its SAF location (truncate + rewrite + sync). */
    suspend fun writeBack(doc: LocalDoc, target: Uri = doc.source!!) = withContext(Dispatchers.IO) {
        if (!doc.file.isFile || doc.file.length() == 0L) {
            throw DocException("فایل ذخیره شده خالی است؛ از نوشتن روی فایل اصلی جلوگیری شد.")
        }
        try {
            val pfd = ctx.contentResolver.openFileDescriptor(target, "wt")
            if (pfd != null) {
                pfd.use { fd ->
                    java.io.FileOutputStream(fd.fileDescriptor).use { o ->
                        doc.file.inputStream().use { it.copyTo(o, 256 * 1024) }
                        o.flush()
                        runCatching { fd.fileDescriptor.sync() }
                    }
                }
            } else {
                (ctx.contentResolver.openOutputStream(target, "wt") ?: throw IOException("no stream")).use { o ->
                    doc.file.inputStream().use { it.copyTo(o, 256 * 1024) }
                    o.flush()
                }
            }
        } catch (e: DocException) {
            throw e
        } catch (e: Exception) {
            throw DocException("نوشتن روی فایل اصلی ممکن نشد؛ «ذخیره به‌عنوان» را امتحان کن.")
        }
    }

    suspend fun copyTo(file: File, target: Uri) = withContext(Dispatchers.IO) {
        if (!file.isFile || file.length() == 0L) throw DocException("فایل خروجی خالی است.")
        try {
            (ctx.contentResolver.openOutputStream(target, "wt") ?: throw IOException("no stream")).use { o ->
                file.inputStream().use { it.copyTo(o, 256 * 1024) }
                o.flush()
            }
        } catch (e: DocException) {
            throw e
        } catch (e: Exception) {
            throw DocException("ذخیره در مسیر انتخاب‌شده ناموفق بود.")
        }
    }

    fun exportDir() = File(ctx.cacheDir, "export").apply { mkdirs() }

    fun displayName(uri: Uri): String = runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() } else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "سند"

    fun deleteLocalCopy(uri: String) {
        runCatching { File(workRoot, sha(uri)).deleteRecursively() }
    }

    /** Prunes old temporary exports, copied picker images, abandoned blank docs, and stale media caches. */
    suspend fun cleanupStaleFiles(maxAgeMs: Long = 24L * 60 * 60 * 1000) = withContext(Dispatchers.IO) {
        val cutoff = System.currentTimeMillis() - maxAgeMs
        runCatching {
            File(ctx.cacheDir, "export").listFiles()?.forEach { if (it.lastModified() < cutoff) it.deleteRecursively() }
            File(ctx.cacheDir, "media").listFiles()?.forEach { if (it.lastModified() < cutoff) it.deleteRecursively() }
            ctx.cacheDir.listFiles()?.forEach {
                if (it.isFile && it.name.startsWith("img_") && it.lastModified() < cutoff) it.delete()
            }
            workRoot.listFiles()?.forEach {
                if (it.isDirectory && it.name.startsWith("new_") && it.lastModified() < cutoff) it.deleteRecursively()
            }
        }
    }

    private fun canWrite(uri: Uri) = runCatching {
        ctx.contentResolver.openFileDescriptor(uri, "rw")?.use { true } ?: false
    }.getOrDefault(false)

    private fun sanitize(n: String) = n.trim().replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_").take(120).ifBlank { "doc" }
    private fun sha(s: String) = MessageDigest.getInstance("SHA-1").digest(s.toByteArray())
        .joinToString("") { "%02x".format(it) }.take(16)
}

class DocException(val faMessage: String) : Exception(faMessage)
