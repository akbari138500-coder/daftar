package app.mahdi.daftar.engine

import android.content.Context
import android.content.res.AssetManager
import android.os.Build
import java.io.File
import java.io.FileNotFoundException

/**
 * The LibreOffice core expects part of its install tree as real files in the
 * app's data dir (its bootstrap rc files say so: UNO_TYPES=$APP_DATA_DIR/program/udkapi.rdb …,
 * FONTCONFIG_FILE=$APP_DATA_DIR/etc/fonts/fonts.conf, UserInstallation=$APP_DATA_DIR,
 * user fonts in $APP_DATA_DIR/user/fonts). The upstream LibreOffice Viewer copies
 * assets/unpack/ into dataDir in LibreOfficeMainActivity before touching LOK; without
 * that copy the core aborts natively during init (the 1.0.x startup crash).
 *
 * Re-extracted whenever the APK changes (versionCode + lastUpdateTime stamp).
 */
internal object AssetUnpacker {
    private const val ROOT = "unpack"
    private const val STAMP = ".daftar-unpack-stamp"

    /** Files the core cannot start without; checked after extraction. */
    val REQUIRED = listOf(
        "program/udkapi.rdb", "program/offapi.rdb", "program/oovbaapi.rdb",
        "program/sofficerc", "etc/fonts/fonts.conf")

    fun ensure(ctx: Context, dataDir: File, log: (String) -> Unit, progress: (Int, Int) -> Unit) {
        val stamp = File(dataDir, STAMP)
        val want = stampValue(ctx)
        val missing = REQUIRED.filterNot { File(dataDir, it).isFile }
        if (stamp.isFile && stamp.readText() == want && missing.isEmpty()) {
            log("unpack: up to date ($want)")
            return
        }
        log("unpack: extracting assets/$ROOT → $dataDir (stamp ${if (stamp.isFile) stamp.readText() else "none"} → $want, missing=$missing)")
        stamp.delete()
        val am = ctx.assets
        val files = ArrayList<String>()
        collect(am, ROOT, files)
        if (files.isEmpty()) throw EngineException("فایل‌های موتور در برنامه پیدا نشد (assets/unpack خالی است).")
        cleanPartFiles(dataDir)
        checkFreeSpace(dataDir)
        val buf = ByteArray(256 * 1024)
        files.forEachIndexed { i, asset ->
            val out = File(dataDir, asset.removePrefix("$ROOT/"))
            out.parentFile?.mkdirs()
            val tmp = File(out.parentFile, out.name + ".part")
            try {
                am.open(asset, AssetManager.ACCESS_STREAMING).use { input ->
                    tmp.outputStream().use { o ->
                        while (true) { val n = input.read(buf); if (n < 0) break; o.write(buf, 0, n) }
                    }
                }
                if (!tmp.renameTo(out)) {
                    out.delete()
                    if (!tmp.renameTo(out)) throw EngineException("نوشتن فایل‌های موتور ناموفق بود.")
                }
            } catch (t: Throwable) {
                tmp.delete()
                throw t
            }
            progress(i + 1, files.size)
        }
        patchFontsConf(ctx, dataDir, log)
        val stillMissing = REQUIRED.filterNot { File(dataDir, it).isFile }
        if (stillMissing.isNotEmpty()) throw EngineException("فایل‌های موتور ناقص است: $stillMissing")
        File(dataDir, "cache").mkdirs()          // sofficerc: HOME=$APP_DATA_DIR/cache
        stamp.writeText(want)
        log("unpack: ${files.size} files done")
    }

    private fun cleanPartFiles(dir: File) {
        runCatching {
            dir.walkTopDown().filter { it.isFile && it.name.endsWith(".part") }.forEach { it.delete() }
        }
    }

    private fun checkFreeSpace(dir: File) {
        val minBytes = 40L * 1024 * 1024
        val usable = runCatching { dir.mkdirs(); android.os.StatFs(dir.absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)
        if (usable < minBytes) throw EngineException("حافظه داخلی برای راه‌اندازی موتور کافی نیست (حداقل ۴۰ مگابایت لازم است).")
    }

    private fun collect(am: AssetManager, path: String, out: MutableList<String>) {
        val children = am.list(path).orEmpty()
        if (children.isEmpty()) {
            // Either a file or an empty dir; a file opens, an empty dir throws.
            try { am.open(path).close(); out += path } catch (_: FileNotFoundException) { } catch (_: java.io.IOException) { }
            return
        }
        children.forEach { collect(am, "$path/$it", out) }
    }

    private fun escapeXml(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    /** Upstream fonts.conf hardcodes /data/data/org.documentfoundation.libreoffice/fontconfig as
     *  the cache dir (another app's sandbox). Point it at ours and add our user fonts dir. */
    private fun patchFontsConf(ctx: Context, dataDir: File, log: (String) -> Unit) {
        val f = File(dataDir, "etc/fonts/fonts.conf")
        if (!f.isFile) return
        val cache = File(ctx.cacheDir, "fontconfig").apply { mkdirs() }
        val userFonts = File(dataDir, "user/fonts")
        val cacheXml = escapeXml(cache.absolutePath)
        val userFontsXml = escapeXml(userFonts.absolutePath)
        var s = f.readText()
        var cachePatched = false
        val cacheRegex = Regex("<cachedir>[^<]*</cachedir>")
        if (cacheRegex.containsMatchIn(s)) {
            s = s.replace(cacheRegex, "<cachedir>$cacheXml</cachedir>")
            cachePatched = true
        } else if (s.contains("</fontconfig>")) {
            s = s.replace("</fontconfig>", "\t<cachedir>$cacheXml</cachedir>\n</fontconfig>")
            cachePatched = true
        }
        var fontsAdded = s.contains(userFontsXml)
        if (!fontsAdded) {
            if (s.contains("<dir>/system/fonts</dir>")) {
                s = s.replace("<dir>/system/fonts</dir>", "<dir>/system/fonts</dir>\n\t<dir>$userFontsXml</dir>")
                fontsAdded = true
            } else if (s.contains("</fontconfig>")) {
                s = s.replace("</fontconfig>", "\t<dir>$userFontsXml</dir>\n</fontconfig>")
                fontsAdded = true
            }
        }
        f.writeText(s)
        log("unpack: fonts.conf updated (cachePatched=$cachePatched, userFontsAdded=$fontsAdded)")
    }

    private fun stampValue(ctx: Context): String {
        val pm = ctx.packageManager
        val pi = if (Build.VERSION.SDK_INT >= 33)
            pm.getPackageInfo(ctx.packageName, android.content.pm.PackageManager.PackageInfoFlags.of(0))
        else @Suppress("DEPRECATION") pm.getPackageInfo(ctx.packageName, 0)
        val code = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
        return "$code:${pi.lastUpdateTime}"
    }
}
