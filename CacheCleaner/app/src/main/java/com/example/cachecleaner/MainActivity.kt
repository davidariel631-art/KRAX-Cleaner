package com.example.cachecleaner

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Process
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.text.format.Formatter
import android.view.View
import android.view.ViewGroup
import android.widget.*
import java.io.File
import rikka.shizuku.Shizuku

class MainActivity : Activity() {

    private data class Item(
        val label: String, val pkg: String, val cache: Long,
        val icon: Drawable, val system: Boolean
    )

    private val prefs by lazy { getSharedPreferences("cc", MODE_PRIVATE) }
    private var all = listOf<Item>()
    private var shown = listOf<Item>()

    private lateinit var info: TextView
    private lateinit var search: EditText
    private lateinit var systemCheck: CheckBox
    private lateinit var list: ListView

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private val adapter = object : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(p: Int) = shown[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, convertView: View?, parent: ViewGroup): View {
            val row = (convertView as? LinearLayout) ?: LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(8), dp(10), dp(8), dp(10))
                val icon = ImageView(context).apply { id = 1 }
                addView(icon, LinearLayout.LayoutParams(dp(44), dp(44)))
                val texts = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), 0, 0, 0)
                }
                texts.addView(TextView(context).apply { id = 2; textSize = 16f })
                texts.addView(TextView(context).apply { id = 3; textSize = 13f })
                addView(texts)
            }
            val it = shown[p]
            row.findViewById<ImageView>(1).setImageDrawable(it.icon)
            row.findViewById<TextView>(2).text = it.label
            row.findViewById<TextView>(3).text =
                "Caché: " + Formatter.formatFileSize(this@MainActivity, it.cache)
            return row
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(40), dp(16), dp(8))
        }
        info = TextView(this).apply { textSize = 18f }
        search = EditText(this).apply { hint = "Buscar app…"; setSingleLine() }
        systemCheck = CheckBox(this).apply { text = "Mostrar apps del sistema" }
        val btnGame = Button(this).apply { text = "🎮 Modo Free Fire (liberar RAM y abrir)" }
        val btnFf = Button(this).apply { text = "Borrar caché de Free Fire" }
        val btnDeep = Button(this).apply { text = "🧹 Limpieza profunda (basura y caché oculto)" }
        val btnAnim = Button(this).apply { text = "⚡ Acelerar animaciones (menos lag)" }
        val btnShizuku = Button(this).apply { text = "🔑 Conectar Shizuku (limpiar todo sin root)" }
        val autoSwitch = Switch(this).apply {
            text = "⏰ Limpieza automática (cada 12 h, sola)"
            isChecked = prefs.getBoolean("auto", false)
        }
        val btnBig = Button(this).apply { text = "📦 Archivos pesados (+50 MB)" }
        val btnUnused = Button(this).apply { text = "🗑️ Apps sin usar (30+ días)" }
        val btnOwn = Button(this).apply { text = "Limpiar caché de esta app" }
        val btnRoot = Button(this).apply { text = "Limpiar caché de TODAS las apps (Shizuku/root)" }
        val btnAdb = Button(this).apply { text = "Copiar comando ADB (sin root)" }
        list = ListView(this).apply { adapter = this@MainActivity.adapter }

        val btnBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        listOf(autoSwitch, btnGame, btnDeep, btnBig, btnUnused, btnShizuku, btnFf, btnAnim, btnOwn, btnRoot, btnAdb)
            .forEach { btnBox.addView(it) }
        root.addView(info)
        root.addView(ScrollView(this).apply { addView(btnBox) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(search)
        root.addView(systemCheck)
        root.addView(list, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)

        search.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) = applyFilter()
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        systemCheck.setOnCheckedChangeListener { _, _ -> applyFilter() }

        btnOwn.setOnClickListener {
            val freed = clearOwnCache()
            toast("Liberado: " + Formatter.formatFileSize(this, freed))
            loadApps()
        }
        btnRoot.setOnClickListener { cleanAllRoot() }
        btnGame.setOnClickListener { gameBoost() }
        btnDeep.setOnClickListener { deepClean() }
        btnBig.setOnClickListener { heavyFiles() }
        btnUnused.setOnClickListener { unusedApps() }
        autoSwitch.setOnCheckedChangeListener { _, on ->
            prefs.edit().putBoolean("auto", on).apply()
            setAutoClean(on)
        }
        btnShizuku.setOnClickListener { connectShizuku() }
        btnAnim.setOnClickListener {
            toast("Busca \"Escala de animación\" y ponla en 0.5x (o 0x). Tendrás que activar Opciones de desarrollador.")
            try { startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
            catch (e: Exception) { startActivity(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS)) }
        }
        btnFf.setOnClickListener { clearFreeFireCache() }
        btnAdb.setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("adb", "adb shell pm trim-caches 999G"))
            toast("Comando copiado. Pégalo en la terminal de tu PC con ADB.")
        }
        list.setOnItemClickListener { _, _, pos, _ ->
            // Abre Ajustes > Almacenamiento de esa app, donde se toca "Borrar caché"
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + shown[pos].pkg)))
        }
    }

    override fun onResume() {
        super.onResume()
        if (!hasUsageAccess()) {
            info.text = "Activa \"Acceso de uso\" para esta app y vuelve."
            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        } else loadApps()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun hasUsageAccess(): Boolean {
        val ops = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        return ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(), packageName) == AppOpsManager.MODE_ALLOWED
    }

    private fun loadApps() {
        info.text = "Calculando…"
        Thread {
            val ssm = getSystemService(Context.STORAGE_STATS_SERVICE) as StorageStatsManager
            val result = packageManager.getInstalledApplications(0).mapNotNull { app ->
                try {
                    val c = ssm.queryStatsForPackage(
                        StorageManager.UUID_DEFAULT, app.packageName, Process.myUserHandle()
                    ).cacheBytes
                    Item(
                        app.loadLabel(packageManager).toString(), app.packageName, c,
                        app.loadIcon(packageManager),
                        (app.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                    )
                } catch (e: Exception) { null }
            }.sortedByDescending { it.cache }
            runOnUiThread { all = result; applyFilter() }
        }.start()
    }

    private fun applyFilter() {
        val q = search.text.toString().trim().lowercase()
        shown = all.filter {
            (systemCheck.isChecked || !it.system) && it.label.lowercase().contains(q)
        }
        val total = shown.sumOf { it.cache }
        info.text = "Caché total: " + Formatter.formatFileSize(this, total) +
            "  (" + shown.size + " apps)" +
            "\nRAM libre: " + Formatter.formatFileSize(this, freeRam()) +
            " · Almacenamiento libre: " + Formatter.formatFileSize(this,
                StatFs(Environment.getDataDirectory().path).availableBytes) + lastAuto()
        adapter.notifyDataSetChanged()
    }

    /** Caché normal, code_cache y caché externo de ESTA app. */
    private fun clearOwnCache(): Long {
        val dirs = mutableListOf<File?>(cacheDir, codeCacheDir)
        dirs += externalCacheDirs
        var freed = 0L
        for (d in dirs.filterNotNull()) {
            freed += d.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
            d.listFiles()?.forEach { it.deleteRecursively() }
        }
        return freed
    }

    // ---------- Automático, archivos pesados y apps sin usar ----------
    private fun lastAuto(): String {
        val t = prefs.getLong("lastTime", 0L)
        if (t == 0L) return ""
        return "\nÚltima limpieza automática: " +
            android.text.format.DateFormat.format("dd/MM HH:mm", t) + " (" +
            Formatter.formatFileSize(this, prefs.getLong("lastBytes", 0L)) + ")"
    }

    private fun setAutoClean(on: Boolean) {
        val js = getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
        if (on) {
            js.schedule(JobInfo.Builder(1, ComponentName(this, AutoCleanJob::class.java))
                .setPeriodic(12L * 60 * 60 * 1000)
                .setPersisted(true)
                .build())
            if (!hasAllFiles()) {
                toast("Para borrar también la basura de archivos, concede \"Acceso a todos los archivos\".")
                requestAllFiles()
            }
            Thread { Cleaner.autoClean(applicationContext); runOnUiThread { applyFilter() } }.start()
            toast("Limpieza automática activada")
        } else {
            js.cancel(1)
            toast("Limpieza automática desactivada")
        }
    }

    private fun scanBig(dir: File, out: MutableList<File>, isRoot: Boolean) {
        for (f in dir.listFiles() ?: return) {
            if (isRoot && f.name.equals("Android", true)) continue
            if (f.isDirectory) scanBig(f, out, false)
            else if (f.length() >= 50L * 1024 * 1024) out.add(f)
        }
    }

    private fun heavyFiles() {
        if (!hasAllFiles()) {
            toast("Concede \"Acceso a todos los archivos\" y vuelve a pulsar.")
            requestAllFiles()
            return
        }
        toast("Buscando archivos pesados…")
        Thread {
            val big = mutableListOf<File>()
            scanBig(Environment.getExternalStorageDirectory(), big, true)
            val top = big.sortedByDescending { it.length() }.take(30)
            runOnUiThread {
                if (top.isEmpty()) { toast("No hay archivos de más de 50 MB"); return@runOnUiThread }
                val checked = BooleanArray(top.size)
                val names = top.map {
                    it.name + "\n" + Formatter.formatFileSize(this, it.length()) +
                        " · " + (it.parentFile?.name ?: "")
                }.toTypedArray()
                AlertDialog.Builder(this)
                    .setTitle("Archivos pesados: marca los que quieras borrar")
                    .setMultiChoiceItems(names, checked) { _, i, c -> checked[i] = c }
                    .setNegativeButton("Cancelar", null)
                    .setPositiveButton("Borrar seleccionados") { _, _ ->
                        var freed = 0L
                        top.forEachIndexed { i, f ->
                            if (checked[i]) { val l = f.length(); if (f.delete()) freed += l }
                        }
                        toast("Liberado: " + Formatter.formatFileSize(this, freed))
                        loadApps()
                    }
                    .show()
            }
        }.start()
    }

    private fun unusedApps() {
        if (!hasUsageAccess()) { toast("Falta el acceso de uso"); return }
        Thread {
            val usm = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val ssm = getSystemService(Context.STORAGE_STATS_SERVICE) as StorageStatsManager
            val now = System.currentTimeMillis()
            val day = 24L * 3600 * 1000
            val stats = usm.queryAndAggregateUsageStats(now - 90 * day, now)
            val list = packageManager.getInstalledApplications(0)
                .filter {
                    (it.flags and ApplicationInfo.FLAG_SYSTEM) == 0 &&
                        it.packageName != packageName && it.packageName !in ffPackages &&
                        (stats[it.packageName]?.lastTimeUsed ?: 0L) < now - 30 * day
                }
                .mapNotNull { app ->
                    try {
                        val st = ssm.queryStatsForPackage(StorageManager.UUID_DEFAULT,
                            app.packageName, Process.myUserHandle())
                        Triple(app.loadLabel(packageManager).toString(), app.packageName,
                            st.appBytes + st.dataBytes + st.cacheBytes)
                    } catch (e: Exception) { null }
                }
                .sortedByDescending { it.third }
            runOnUiThread {
                if (list.isEmpty()) { toast("No hay apps sin usar"); return@runOnUiThread }
                val names = list.map {
                    it.first + " — " + Formatter.formatFileSize(this, it.third)
                }.toTypedArray()
                AlertDialog.Builder(this)
                    .setTitle("Sin usar hace 30+ días: toca para desinstalar")
                    .setItems(names) { _, i ->
                        startActivity(Intent(Intent.ACTION_DELETE,
                            Uri.parse("package:" + list[i].second)))
                    }
                    .setNegativeButton("Cerrar", null)
                    .show()
            }
        }.start()
    }

    // ---------- Shizuku / root ----------
    private fun shizukuReady(): Boolean = try {
        Shizuku.pingBinder() &&
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (e: Throwable) { false }

    private fun connectShizuku() {
        try {
            if (!Shizuku.pingBinder()) {
                toast("Instala Shizuku, ábrelo e inícialo (Depuración inalámbrica) y vuelve aquí.")
                packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                    ?.let { startActivity(it) }
            } else if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                Shizuku.requestPermission(100)
            } else toast("Shizuku listo ✅")
        } catch (e: Throwable) { toast("Shizuku no disponible: " + e.message) }
    }

    /** Ejecuta un comando de shell con Shizuku; si no está, intenta con root (su). */
    private fun runPriv(cmd: String): Boolean {
        try {
            if (shizukuReady()) {
                val m = Shizuku::class.java.getDeclaredMethod("newProcess",
                    Array<String>::class.java, Array<String>::class.java, String::class.java)
                m.isAccessible = true
                val proc = m.invoke(null, arrayOf("sh", "-c", cmd), null, null) as java.lang.Process
                return proc.waitFor() == 0
            }
        } catch (e: Throwable) { /* se prueba con root */ }
        return try {
            Runtime.getRuntime().exec(arrayOf("su", "-c", cmd)).waitFor() == 0
        } catch (e: Exception) { false }
    }

    private val ffPackages = listOf("com.dts.freefireth", "com.dts.freefiremax")

    private fun freeRam(): Long {
        val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        return mi.availMem
    }

    private fun installedFreeFire(): String? = ffPackages.firstOrNull {
        try { packageManager.getPackageInfo(it, 0); true } catch (e: Exception) { false }
    }

    /** Cierra apps en segundo plano, limpia caché propio y abre Free Fire. */
    private fun gameBoost() {
        val ff = installedFreeFire()
        if (ff == null) { toast("Free Fire no está instalado"); return }
        Thread {
            val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val before = freeRam()
            packageManager.getInstalledApplications(0)
                .filter {
                    it.packageName != packageName && it.packageName !in ffPackages &&
                        (it.flags and ApplicationInfo.FLAG_SYSTEM) == 0
                }
                .forEach { am.killBackgroundProcesses(it.packageName) }
            clearOwnCache()
            Thread.sleep(1000)
            val after = freeRam()
            runOnUiThread {
                toast("RAM libre: " + Formatter.formatFileSize(this, before) + " → " +
                    Formatter.formatFileSize(this, after))
                packageManager.getLaunchIntentForPackage(ff)?.let { startActivity(it) }
            }
        }.start()
    }

    /** Con root borra el caché de Free Fire; sin root abre su pantalla de Almacenamiento. */
    private fun clearFreeFireCache() {
        val ff = installedFreeFire()
        if (ff == null) { toast("Free Fire no está instalado"); return }
        Thread {
            val cmd = "pm clear --cache-only " + ff + " || rm -rf /data/data/" + ff +
                "/cache/* /data/data/" + ff + "/code_cache/* /sdcard/Android/data/" + ff + "/cache/*"
            val ok = runPriv(cmd)
            runOnUiThread {
                if (ok) { toast("Caché de Free Fire borrado"); loadApps() }
                else {
                    toast("Sin Shizuku/root: toca \"Borrar caché\" en la pantalla que se abre")
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + ff)))
                }
            }
        }.start()
    }

    // ---------- Limpieza profunda ----------
    private val junkExt = setOf("tmp", "temp", "log", "chk", "dmp")
    private val junkDirs = setOf(".thumbnails", ".cache")
    private val keepDirs = setOf("android", "dcim", "download", "documents", "pictures",
        "music", "movies", "alarms", "notifications", "ringtones", "podcasts")

    private fun hasAllFiles(): Boolean =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED

    private fun requestAllFiles() {
        if (Build.VERSION.SDK_INT >= 30) {
            startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:" + packageName)))
        } else {
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
        }
    }

    private fun collectJunk(dir: File, out: MutableList<File>, isRoot: Boolean) {
        val children = dir.listFiles() ?: return
        for (f in children) {
            val name = f.name.lowercase()
            if (isRoot && name == "android") continue
            if (f.isDirectory) {
                if (name in junkDirs) out.add(f) else collectJunk(f, out, false)
            } else if (f.extension.lowercase() in junkExt || name.startsWith(".thumbdata")) {
                out.add(f)
            }
        }
    }

    private fun sizeOf(f: File): Long =
        if (f.isFile) f.length() else f.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    private fun removeEmptyDirs(dir: File, isRoot: Boolean): Int {
        var n = 0
        for (c in dir.listFiles() ?: return 0) {
            if (!c.isDirectory) continue
            if (isRoot && c.name.equals("Android", true)) continue
            n += removeEmptyDirs(c, false)
            if (c.name.lowercase() !in keepDirs && (c.listFiles()?.isEmpty() == true) && c.delete()) n++
        }
        return n
    }

    private fun deepClean() {
        if (!hasAllFiles()) {
            toast("Concede \"Acceso a todos los archivos\" y vuelve a pulsar el botón.")
            requestAllFiles()
            return
        }
        info.text = "Buscando basura…"
        Thread {
            val root = Environment.getExternalStorageDirectory()
            val junk = mutableListOf<File>()
            collectJunk(root, junk, true)
            val total = junk.sumOf { sizeOf(it) }
            runOnUiThread {
                AlertDialog.Builder(this)
                    .setTitle("Limpieza profunda")
                    .setMessage("Se encontraron " + junk.size + " elementos de basura (miniaturas, " +
                        "caché oculto, .tmp, .log) y carpetas vacías.\n\nEspacio: " +
                        Formatter.formatFileSize(this, total) + "\n\nNo se tocan fotos, videos, " +
                        "música ni documentos. ¿Borrar?")
                    .setNegativeButton("Cancelar") { _, _ -> applyFilter() }
                    .setPositiveButton("Borrar") { _, _ ->
                        Thread {
                            junk.forEach { it.deleteRecursively() }
                            val empty = removeEmptyDirs(root, true)
                            val own = clearOwnCache()
                            runPriv("pm trim-caches 999G")
                            runOnUiThread {
                                toast("Liberado: " + Formatter.formatFileSize(this, total + own) +
                                    " · Carpetas vacías borradas: " + empty)
                                loadApps()
                            }
                        }.start()
                    }
                    .show()
            }
        }.start()
    }

    /** Borra el caché de TODAS las apps; solo funciona en dispositivos con root. */
    private fun cleanAllRoot() {
        Thread {
            val ok = runPriv("pm trim-caches 999G")
            runOnUiThread {
                toast(if (ok) "Caché de todas las apps borrado"
                      else "Sin Shizuku ni root. Conecta Shizuku o usa el comando ADB.")
                loadApps()
            }
        }.start()
    }
}
