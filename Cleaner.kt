package com.example.cachecleaner

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import rikka.shizuku.Shizuku
import java.io.File

/** Lógica de limpieza sin interfaz, usada por la limpieza automática. */
object Cleaner {
    private val junkExt = setOf("tmp", "temp", "log", "chk", "dmp")
    private val junkDirs = setOf(".thumbnails", ".cache")
    private val keepDirs = setOf("android", "dcim", "download", "documents", "pictures",
        "music", "movies", "alarms", "notifications", "ringtones", "podcasts")

    fun hasAllFiles(ctx: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else ctx.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED

    fun runPriv(cmd: String): Boolean {
        try {
            if (Shizuku.pingBinder() &&
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                val m = Shizuku::class.java.getDeclaredMethod("newProcess",
                    Array<String>::class.java, Array<String>::class.java, String::class.java)
                m.isAccessible = true
                val proc = m.invoke(null, arrayOf("sh", "-c", cmd), null, null) as Process
                return proc.waitFor() == 0
            }
        } catch (e: Throwable) { }
        return try {
            Runtime.getRuntime().exec(arrayOf("su", "-c", cmd)).waitFor() == 0
        } catch (e: Exception) { false }
    }

    private fun sizeOf(f: File): Long =
        if (f.isFile) f.length() else f.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    private fun collectJunk(dir: File, out: MutableList<File>, isRoot: Boolean) {
        for (f in dir.listFiles() ?: return) {
            val name = f.name.lowercase()
            if (isRoot && name == "android") continue
            if (f.isDirectory) {
                if (name in junkDirs) out.add(f) else collectJunk(f, out, false)
            } else if (f.extension.lowercase() in junkExt || name.startsWith(".thumbdata")) {
                out.add(f)
            }
        }
    }

    private fun removeEmptyDirs(dir: File, isRoot: Boolean) {
        for (c in dir.listFiles() ?: return) {
            if (!c.isDirectory) continue
            if (isRoot && c.name.equals("Android", true)) continue
            removeEmptyDirs(c, false)
            if (c.name.lowercase() !in keepDirs && c.listFiles()?.isEmpty() == true) c.delete()
        }
    }

    fun autoClean(ctx: Context): Long {
        var freed = 0L
        val dirs = mutableListOf<File?>(ctx.cacheDir, ctx.codeCacheDir)
        dirs += ctx.externalCacheDirs
        for (d in dirs.filterNotNull()) {
            freed += sizeOf(d)
            d.listFiles()?.forEach { it.deleteRecursively() }
        }
        if (hasAllFiles(ctx)) {
            val root = Environment.getExternalStorageDirectory()
            val junk = mutableListOf<File>()
            collectJunk(root, junk, true)
            freed += junk.sumOf { sizeOf(it) }
            junk.forEach { it.deleteRecursively() }
            removeEmptyDirs(root, true)
        }
        runPriv("pm trim-caches 999G")
        ctx.getSharedPreferences("cc", Context.MODE_PRIVATE).edit()
            .putLong("lastTime", System.currentTimeMillis())
            .putLong("lastBytes", freed).apply()
        return freed
    }
}
