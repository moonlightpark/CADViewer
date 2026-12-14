package dev.cadviewer.app.data

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.provider.OpenableColumns
import dev.cadviewer.app.cad.Units
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.abs

/** Recent files, favourites and viewer preferences. */
object Store {
    private lateinit var sp: SharedPreferences
    val recents = ArrayList<Pair<String, Long>>()
    val favorites = LinkedHashSet<String>()

    fun init(ctx: Context) {
        if (::sp.isInitialized) return
        sp = ctx.applicationContext.getSharedPreferences("cad", Context.MODE_PRIVATE)
        try {
            val a = JSONArray(sp.getString("recents", "[]"))
            for (i in 0 until a.length()) a.getJSONObject(i).let { recents.add(it.getString("p") to it.getLong("t")) }
            val f = JSONArray(sp.getString("favorites", "[]"))
            for (i in 0 until f.length()) favorites.add(f.getString(i))
        } catch (_: Exception) {
        }
    }

    private fun persist() {
        val a = JSONArray()
        for ((p, t) in recents) a.put(JSONObject().put("p", p).put("t", t))
        sp.edit().putString("recents", a.toString()).putString("favorites", JSONArray(favorites.toList()).toString()).apply()
    }

    fun addRecent(path: String) {
        recents.removeAll { it.first == path }
        recents.add(0, path to System.currentTimeMillis())
        while (recents.size > 60) recents.removeAt(recents.size - 1)
        persist()
    }

    /** Takes a file off the recent list only; the file on disk is untouched. */
    fun removeRecent(path: String) {
        recents.removeAll { it.first == path }
        persist()
    }

    fun toggleFavorite(path: String) {
        if (!favorites.remove(path)) favorites.add(path)
        persist()
    }

    fun forget(path: String) {
        recents.removeAll { it.first == path }
        favorites.remove(path)
        persist()
    }

    fun renamed(old: String, new: String) {
        for (i in recents.indices) if (recents[i].first == old) recents[i] = new to recents[i].second
        if (favorites.remove(old)) favorites.add(new)
        persist()
    }

    // ------------------------------------------------------------------ clearing usage traces

    fun clearRecents() {
        recents.clear(); persist()
    }

    fun clearFavorites() {
        favorites.clear(); persist()
    }

    fun annoDir(ctx: Context) = File(ctx.filesDir, "anno")
    fun snapshotDir(ctx: Context) = File(docsDir(ctx), "스냅샷")
    fun importedDirs(ctx: Context) = listOf(File(docsDir(ctx), "받은 파일"), File(docsDir(ctx), "압축 해제"))
    fun cacheFiles(ctx: Context): List<File> = ctx.cacheDir.listFiles { f -> f.name.startsWith("dwg_") }?.toList() ?: emptyList()

    fun dirSize(f: File): Long = if (f.isDirectory) (f.listFiles()?.sumOf { dirSize(it) } ?: 0L) else f.length()
    fun fileCount(f: File): Int = if (f.isDirectory) (f.listFiles()?.sumOf { fileCount(it) } ?: 0) else 1

    /** Deletes a folder's contents; recents and favourites that pointed into it are dropped too. */
    fun wipe(dir: File) {
        dir.listFiles()?.forEach { it.deleteRecursively() }
        recents.removeAll { !File(it.first).exists() }
        favorites.removeAll { !File(it).exists() }
        persist()
    }

    /** Restores every viewer preference to its default while keeping the file lists. */
    fun resetSettings() {
        val e = sp.edit()
        for (k in listOf("annoColor", "bgWhite", "fontMode", "mono", "lineweights", "drawUnit", "lenUnit", "lenPrec",
            "areaUnit", "areaPrec", "coordUnit", "coordPrec", "measureScale", "highlightOn", "highlightColor", "highlightWords", "gridOn")) e.remove(k)
        e.apply()
    }

    fun docsDir(ctx: Context): File = (ctx.getExternalFilesDir(null) ?: ctx.filesDir).apply { mkdirs() }

    /** Copies the bundled sample drawing into the documents folder on first launch. */
    fun ensureSample(ctx: Context) {
        if (sp.getBoolean("sampleInstalled", false)) return
        try {
            val f = File(docsDir(ctx), "샘플 도면.dxf")
            ctx.assets.open("sample.dxf").use { i -> f.outputStream().use { o -> i.copyTo(o) } }
            favorites.add(f.absolutePath)
            recents.add(0, f.absolutePath to System.currentTimeMillis())
            persist()
            sp.edit().putBoolean("sampleInstalled", true).apply()
        } catch (_: Exception) {
        }
    }

    /** Copies a shared/picked document into the app's "받은 파일" folder and returns the local copy. */
    fun importUri(ctx: Context, uri: Uri): File? {
        if (uri.scheme == "file") return uri.path?.let { File(it) }?.takeIf { it.canRead() }
        var name: String? = null
        try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) name = c.getString(0)
            }
        } catch (_: Exception) {
        }
        val safe = (name ?: uri.lastPathSegment ?: "drawing").substringAfterLast('/').replace(Regex("[\\\\:*?\"<>|]"), "_")
        val dir = File(docsDir(ctx), "받은 파일").apply { mkdirs() }
        val out = File(dir, safe)
        return try {
            ctx.contentResolver.openInputStream(uri)?.use { i -> out.outputStream().use { o -> i.copyTo(o) } } ?: return null
            out
        } catch (_: Exception) {
            null
        }
    }

    fun annoFile(ctx: Context, path: String): File {
        val md = MessageDigest.getInstance("SHA-1").digest(path.toByteArray())
        val dir = File(ctx.filesDir, "anno").apply { mkdirs() }
        return File(dir, md.joinToString("") { "%02x".format(it) } + ".json")
    }

    private fun int(key: String, def: Int) = sp.getInt(key, def)
    private fun put(key: String, v: Int) = sp.edit().putInt(key, v).apply()

    var annoColor: Int
        get() = int("annoColor", ANNO_COLORS[2]); set(v) = put("annoColor", v)
    /** 0 black, 1 white, 2 grey (stored under the original "bgWhite" key, so 0/1 keep their meaning) */
    var bgMode: Int
        get() = int("bgWhite", 0).coerceIn(0, 2); set(v) = put("bgWhite", v)
    /** 0 Noto Sans KR (default), 1 the device's system font */
    var fontMode: Int
        get() = int("fontMode", 0); set(v) = put("fontMode", v)
    var mono: Boolean
        get() = int("mono", 0) == 1; set(v) = put("mono", if (v) 1 else 0)
    var lineweights: Boolean
        get() = int("lineweights", 0) == 1; set(v) = put("lineweights", if (v) 1 else 0)
    /** 0 mm, 1 m, 2 in */
    var drawUnit: Int
        get() = int("drawUnit", 0); set(v) = put("drawUnit", v)
    /** 0 none, 1 mm, 2 m */
    var lenUnit: Int
        get() = int("lenUnit", 0); set(v) = put("lenUnit", v)
    /** -1 auto, otherwise decimals */
    var lenPrec: Int
        get() = int("lenPrec", -1); set(v) = put("lenPrec", v)
    var areaUnit: Int
        get() = int("areaUnit", 0); set(v) = put("areaUnit", v)
    var areaPrec: Int
        get() = int("areaPrec", -1); set(v) = put("areaPrec", v)
    var coordUnit: Int
        get() = int("coordUnit", 0); set(v) = put("coordUnit", v)
    var coordPrec: Int
        get() = int("coordPrec", 3); set(v) = put("coordPrec", v)
    /** fluorescent highlighting of tray-installation content: on by default */
    var highlightOn: Boolean
        get() = int("highlightOn", 1) == 1; set(v) = put("highlightOn", if (v) 1 else 0)
    var highlightColor: Int
        get() = int("highlightColor", NEON_COLORS[0]); set(v) = put("highlightColor", v)
    /** comma-separated words; a layer name, block name or text containing one is highlighted */
    var highlightWords: String
        get() = sp.getString("highlightWords", DEFAULT_HIGHLIGHT_WORDS) ?: DEFAULT_HIGHLIGHT_WORDS
        set(v) = sp.edit().putString("highlightWords", v).apply()
    val highlightList: List<String> get() = highlightWords.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }

    /** reference lines through X/Y grid labels: on by default */
    var gridOn: Boolean
        get() = int("gridOn", 1) == 1; set(v) = put("gridOn", if (v) 1 else 0)

    /** last spacing entered for the equal-spacing tool, in displayed length units */
    var pitch: Float
        get() = sp.getFloat("pitch", 1500f); set(v) = sp.edit().putFloat("pitch", v).apply()

    /** last material entered for a material path, and its stock length in displayed length units */
    /** Threaded rod sizing for one drawing, as length, count and stock length; null when not set. */
    fun rodSpec(key: String): DoubleArray? {
        val p = (sp.getString("rod_$key", null) ?: return null).split('|').mapNotNull { it.toDoubleOrNull() }
        return if (p.size == 3) p.toDoubleArray() else null
    }

    fun setRodSpec(key: String, length: Double, count: Int, stock: Double) = sp.edit().putString("rod_$key", "$length|$count|$stock").apply()

    var matName: String
        get() = sp.getString("matName", "트레이 W600") ?: "트레이 W600"; set(v) = sp.edit().putString("matName", v).apply()
    var matStock: Float
        get() = sp.getFloat("matStock", 3000f); set(v) = sp.edit().putFloat("matStock", v).apply()
    var adviceOn: Boolean
        get() = int("adviceOn", 0) == 1; set(v) = put("adviceOn", if (v) 1 else 0)

    /** drawing is 1:N — measured lengths are multiplied by N */
    var measureScale: Float
        get() = sp.getFloat("measureScale", 1f); set(v) = sp.edit().putFloat("measureScale", v).apply()

    /** neon yellow, green, pink, orange */
    val NEON_COLORS = intArrayOf(0xFFE6FF00.toInt(), 0xFF39FF14.toInt(), 0xFFFF2CD6.toInt(), 0xFFFF7A00.toInt())
    const val DEFAULT_HIGHLIGHT_WORDS =
        "TRAY, 트레이, 앙카, 앵커, ANCHOR, 볼트, BOLT, SUPPORT, 서포트, HANGER, 행거, 찬넬, CHANNEL, 브라켓, BRACKET, 레이스웨이, RACEWAY, 가설변대, 달대, 전산, ROD"

    val ANNO_COLORS = intArrayOf(
        0xFFC8170D.toInt(), 0xFF7AC943.toInt(), 0xFFF2590C.toInt(), 0xFFFFFFFF.toInt(),
        0xFF4F81C7.toInt(), 0xFFC7107E.toInt(), 0xFFF2A12B.toInt(), 0xFF0D45D1.toInt(),
    )
}

object Fmt {
    fun length(v: Double): String = Units.length(v, Store.measureScale.toDouble(), Store.drawUnit, Store.lenUnit, Store.lenPrec)

    fun area(v: Double): String = Units.area(v, Store.measureScale.toDouble(), Store.drawUnit, Store.areaUnit, Store.areaPrec)

    fun coord(x: Double, y: Double): String {
        val (cx, u) = Units.convert(x, Store.drawUnit, Store.coordUnit, 1)
        val (cy, _) = Units.convert(y, Store.drawUnit, Store.coordUnit, 1)
        return "X=" + Units.num(cx, Store.coordPrec) + u + "  Y=" + Units.num(cy, Store.coordPrec) + u
    }

    fun angle(deg: Double): String = Units.num(abs(deg), 2) + "°"

    fun size(bytes: Long): String = when {
        bytes < 1024 -> "${bytes}B"
        bytes < 1024 * 1024 -> "${(bytes + 512) / 1024}K"
        else -> String.format(Locale.US, "%.1fM", bytes / 1048576.0)
    }
}

class Anno(
    val type: String,
    var pts: DoubleArray,
    var text: String,
    var color: Int,
    val space: String,
    var nums: DoubleArray = DoubleArray(0),
) {
    fun toJson(): JSONObject = JSONObject().put("type", type).put("text", text).put("color", color).put("space", space)
        .put("pts", JSONArray().also { a -> pts.forEach { a.put(it) } })
        .put("nums", JSONArray().also { a -> nums.forEach { a.put(it) } })

    companion object {
        fun load(f: File): ArrayList<Anno> {
            val out = ArrayList<Anno>()
            if (!f.exists()) return out
            try {
                val a = JSONArray(f.readText())
                for (i in 0 until a.length()) {
                    val o = a.getJSONObject(i)
                    val p = o.getJSONArray("pts")
                    val n = o.getJSONArray("nums")
                    out.add(Anno(o.getString("type"), DoubleArray(p.length()) { p.getDouble(it) }, o.optString("text"), o.getInt("color"),
                        o.getString("space"), DoubleArray(n.length()) { n.getDouble(it) }))
                }
            } catch (_: Exception) {
            }
            return out
        }

        fun save(f: File, list: List<Anno>) {
            try {
                if (list.isEmpty()) f.delete() else f.writeText(JSONArray(list.map { it.toJson() }).toString())
            } catch (_: Exception) {
            }
        }
    }
}
