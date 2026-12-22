package app.mahdi.daftar

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.FileProvider
import app.mahdi.daftar.engine.OfficeEngine
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Safety net: keeps the last Java crash, the reasons earlier processes died
 * (native crashes inside the core included, API 30+), the engine startup log and
 * this app's own logcat, and lets the user share all of it as one text file.
 */
object CrashReporter {
    private const val JAVA_CRASH = "last-crash.txt"
    private const val EXITS = "exit-reasons.txt"
    private const val SEEN = "exit-reasons.seen"

    fun install(ctx: Context) {
        val app = ctx.applicationContext
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                File(app.filesDir, JAVA_CRASH).writeText(
                    "${stamp(System.currentTimeMillis())} thread=${t.name}\n${e.stackTraceToString()}")
            }
            prev?.uncaughtException(t, e)
        }
        runCatching { recordExitReasons(app) }
    }

    /** Appends crash/ANR exits of earlier processes that we have not recorded yet. */
    private fun recordExitReasons(ctx: Context) {
        if (Build.VERSION.SDK_INT < 30) return
        val am = ctx.getSystemService(ActivityManager::class.java) ?: return
        val seenFile = File(ctx.filesDir, SEEN)
        val seen = seenFile.takeIf { it.isFile }?.readText()?.toLongOrNull() ?: 0L
        val list = am.getHistoricalProcessExitReasons(ctx.packageName, 0, 10)
            .filter { it.timestamp > seen }
            .filter { it.reason == ApplicationExitInfo.REASON_CRASH_NATIVE ||
                it.reason == ApplicationExitInfo.REASON_CRASH ||
                it.reason == ApplicationExitInfo.REASON_ANR }
        if (list.isEmpty()) return
        val sb = StringBuilder()
        list.sortedBy { it.timestamp }.forEach { e ->
            sb.append("=== ${stamp(e.timestamp)} reason=${reasonName(e.reason)} status=${e.status} pss=${e.pss}kB ")
                .append("desc=${e.description}\n")
            if (e.reason == ApplicationExitInfo.REASON_ANR) runCatching {
                e.traceInputStream?.bufferedReader()?.use { r -> sb.append(r.readText().take(16_000)).append('\n') }
            }
        }
        val exitsFile = File(ctx.filesDir, EXITS)
        exitsFile.appendText(sb.toString())
        if (exitsFile.length() > 120_000L) {
            runCatching { exitsFile.writeText(exitsFile.readText().takeLast(100_000)) }
        }
        seenFile.writeText(list.maxOf { it.timestamp }.toString())
    }

    /** True when the app's previous process died by crashing (unknown before Android 11 → assume yes). */
    fun lastExitWasCrash(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < 30) return true
        val am = ctx.getSystemService(ActivityManager::class.java) ?: return true
        return runCatching {
            when (am.getHistoricalProcessExitReasons(ctx.packageName, 0, 1).firstOrNull()?.reason) {
                ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_CRASH,
                ApplicationExitInfo.REASON_ANR, ApplicationExitInfo.REASON_SIGNALED -> true
                null -> true
                else -> false
            }
        }.getOrDefault(true)
    }

    /** Builds the report (blocking IO: call off the main thread). */
    fun buildReport(ctx: Context): File {
        val dir = File(ctx.cacheDir, "export").apply { mkdirs() }
        val out = File(dir, "daftar-report.txt")
        val pi = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0) }.getOrNull()
        val versionCode = if (pi == null) "" else if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode.toString()
            else @Suppress("DEPRECATION") pi.versionCode.toString()
        val sb = StringBuilder()
        sb.append("Daftar ${pi?.versionName} ($versionCode)\n")
        sb.append("Device: ${Build.MANUFACTURER} ${Build.MODEL} | Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) | ABIs ${Build.SUPPORTED_ABIS.joinToString()}\n")
        sb.append("Engine: ${OfficeEngine.state.value}\n")
        sb.append("Generated: ${stamp(System.currentTimeMillis())}\n\n")
        fun section(title: String, f: File) {
            sb.append("----- $title -----\n")
            sb.append(if (f.isFile) f.readText().takeLast(60_000) else "(none)").append("\n\n")
        }
        runCatching { recordExitReasons(ctx) }
        section("Engine startup log", File(ctx.filesDir, OfficeEngine.LOG_FILE))
        section("Previous engine log", File(ctx.filesDir, OfficeEngine.PREV_LOG_FILE))
        section("Process exit reasons", File(ctx.filesDir, EXITS))
        section("Last Java crash", File(ctx.filesDir, JAVA_CRASH))
        sb.append("----- logcat (this app only) -----\n").append(logcat()).append('\n')
        out.writeText(sb.toString())
        return out
    }

    fun shareIntent(ctx: Context, report: File): Intent {
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", report)
        return Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Daftar report")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, "ارسال گزارش خطا")
    }

    /** Apps may read their own log lines (also from earlier processes of the same app). */
    private fun logcat(): String = runCatching {
        val p = ProcessBuilder("logcat", "-d", "-v", "threadtime", "-t", "4000").redirectErrorStream(true).start()
        val buf = ArrayDeque<String>()
        var totalChars = 0
        val maxChars = 400_000
        p.inputStream.bufferedReader().useLines { lines ->
            for (line in lines) {
                buf.addLast(line)
                totalChars += line.length + 1
                while (totalChars > maxChars && buf.isNotEmpty()) {
                    totalChars -= buf.removeFirst().length + 1
                }
            }
        }
        if (!p.waitFor(5, TimeUnit.SECONDS)) p.destroyForcibly()
        buf.joinToString("\n")
    }.getOrElse { "(logcat unavailable: $it)" }

    private fun stamp(t: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(t))

    private fun reasonName(r: Int) = when (r) {
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE"
        ApplicationExitInfo.REASON_CRASH -> "CRASH_JAVA"
        ApplicationExitInfo.REASON_ANR -> "ANR"
        else -> r.toString()
    }
}
