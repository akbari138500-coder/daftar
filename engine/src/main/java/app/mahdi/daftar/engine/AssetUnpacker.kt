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
        val buf = ByteArray(256 * 1024)
        files.forEachIndexed { i, asset ->
            val out = File(dataDir, asset.removePrefix("$ROOT/"))
            out.parentFile?.mkdirs()
            val tmp = File(out.parentFile, out.name + ".part")
            am.open(asset, AssetManager.ACCESS_STREAMING).use { input ->
                tmp.outputStream().use { o ->
                    while (true) { val n = input.read(buf); if (n < 0) break; o.write(buf, 0, n) }
                }
            }
            if (!tmp.renameTo(out)) { out.delete(); if (!tmp.renameTo(out)) throw EngineException("نوشتن فایل‌های موتور ناموفق بود.") }
            progress(i + 1, files.size)
        }
        patchFontsConf(ctx, dataDir, log)
        val stillMissing = REQUIRED.filterNot { File(dataDir, it).isFile }
        if (stillMissing.isNotEmpty()) throw EngineException("فایل‌های موتور ناقص است: $stillMissing")
        File(dataDir, "cache").mkdirs()          // sofficerc: HOME=$APP_DATA_DIR/cache
        stamp.writeText(want)
        log("unpack: ${files.size} files done")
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

    /** Upstream fonts.conf hardcodes /data/data/org.documentfoundation.libreoffice/fontconfig as
     *  the cache dir (another app's sandbox). Point it at ours and add our user fonts dir. */
    private fun patchFontsConf(ctx: Context, dataDir: File, log: (String) -> Unit) {
        val f = File(dataDir, "etc/fonts/fonts.conf")
        if (!f.isFile) return
        val cache = File(ctx.cacheDir, "fontconfig").apply { mkdirs() }
        val userFonts = File(dataDir, "user/fonts")
        var s = f.readText()
        s = s.replace(Regex("<cachedir>[^<]*</cachedir>"), "<cachedir>${cache.absolutePath}</cachedir>")
        if (!s.contains(userFonts.absolutePath))
            s = s.replace("<dir>/system/fonts</dir>", "<dir>/system/fonts</dir>\n\t<dir>${userFonts.absolutePath}</dir>")
        f.writeText(s)
        log("unpack: fonts.conf patched (cache=$cache)")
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
