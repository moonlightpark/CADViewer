package dev.cadviewer.app.data

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.provider.OpenableColumns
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
    var bgWhite: Boolean
        get() = int("bgWhite", 0) == 1; set(v) = put("bgWhite", if (v) 1 else 0)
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
    /** drawing is 1:N — measured lengths are multiplied by N */
    var measureScale: Float
        get() = sp.getFloat("measureScale", 1f); set(v) = sp.edit().putFloat("measureScale", v).apply()

    val ANNO_COLORS = intArrayOf(
        0xFFC8170D.toInt(), 0xFF7AC943.toInt(), 0xFFF2590C.toInt(), 0xFFFFFFFF.toInt(),
        0xFF4F81C7.toInt(), 0xFFC7107E.toInt(), 0xFFF2A12B.toInt(), 0xFF0D45D1.toInt(),
    )
}

object Fmt {
    private val toMm = doubleArrayOf(1.0, 1000.0, 25.4)

    private fun num(v: Double, prec: Int): String {
        if (prec >= 0) return String.format(Locale.US, "%.${prec}f", v)
        val s = String.format(Locale.US, "%.3f", v)
        return if (s.contains('.')) s.trimEnd('0').trimEnd('.') else s
    }

    private fun conv(v: Double, unit: Int, power: Int): Pair<Double, String> {
        if (unit == 0) return v to ""
        var mm = v
        repeat(power) { mm *= toMm[Store.drawUnit] }
        return if (unit == 1) mm to (if (power == 2) "mm²" else "mm")
        else (if (power == 2) mm / 1e6 else mm / 1e3) to (if (power == 2) "m²" else "m")
    }

    fun length(v: Double): String {
        val (x, u) = conv(v * Store.measureScale, Store.lenUnit, 1)
        return num(x, Store.lenPrec) + u
    }

    fun area(v: Double): String {
        val k = Store.measureScale.toDouble()
        val (x, u) = conv(v * k * k, Store.areaUnit, 2)
        return num(x, Store.areaPrec) + u
    }

    fun coord(x: Double, y: Double): String {
        val (cx, u) = conv(x, Store.coordUnit, 1)
        val (cy, _) = conv(y, Store.coordUnit, 1)
        return "X=" + num(cx, Store.coordPrec) + u + "  Y=" + num(cy, Store.coordPrec) + u
    }

    fun angle(deg: Double): String = num(abs(deg), 2) + "°"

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
