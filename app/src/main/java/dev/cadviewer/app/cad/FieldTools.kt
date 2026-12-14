package dev.cadviewer.app.cad

import kotlin.math.abs
import kotlin.math.hypot

/** Where a point sits relative to a grid line: [offset] is point minus line, [other] the next line on the far side. */
class GridRef(val line: GridLine, val offset: Double, val other: GridLine?, val otherOffset: Double)

/** Locates a point against the X/Y reference lines, for setting out positions on site. */
object GridLocator {
    /**
     * Nearest reference line of one direction to the point ([px], [py]), plus the next one on the other side.
     * Lines whose length covers the point are preferred, so a neighbouring plan's grid is not picked up.
     */
    fun nearest(lines: List<GridLine>, vertical: Boolean, px: Double, py: Double): GridRef? {
        val across = if (vertical) px else py
        val along = if (vertical) py else px
        val all = lines.filter { it.vertical == vertical }
        if (all.isEmpty()) return null
        val covering = all.filter {
            val margin = (it.to - it.from) * 0.1
            along >= it.from - margin && along <= it.to + margin
        }
        val cand = covering.ifEmpty { all }
        val best = cand.minByOrNull { abs(across - it.pos) } ?: return null
        val offset = across - best.pos
        // the neighbour beyond the point, i.e. on the side the point lies towards
        val other = cand.filter { it !== best && it.name != best.name && (it.pos - best.pos) * offset > 0 }
            .minByOrNull { abs(across - it.pos) }
        return GridRef(best, offset, other, if (other != null) across - other.pos else 0.0)
    }
}

/** One kind of tray or duct run as labelled on the drawing, e.g. "LV-4 TRAY 1000W FL.4500". */
class TrayLabel(val name: String, val width: Int, val level: Int, val note: String) {
    val items = ArrayList<TextItem>()
    val title: String get() = "$name ${width}W FL.$level" + (if (note.isEmpty()) "" else " $note")
}

/** Reads tray and duct run labels: system name, width (W) and installation level (FL). */
object TrayLabels {
    private val RE = Regex("^(.+?)\\s+(\\d{2,4})\\s*W\\s+FL\\.?\\s*\\+?\\s*([\\d,]+)\\s*(\\(.*\\))?\\s*$", RegexOption.IGNORE_CASE)

    fun parse(text: String): TrayLabel? {
        val m = RE.matchEntire(text.trim()) ?: return null
        val level = m.groupValues[3].replace(",", "").toIntOrNull() ?: return null
        val width = m.groupValues[2].toIntOrNull() ?: return null
        return TrayLabel(m.groupValues[1].trim().replace(Regex("\\s+"), " "), width, level, m.groupValues[4].trim())
    }

    /** Groups identical labels and orders them by system name, then level, then width. */
    fun find(texts: List<TextItem>): List<TrayLabel> {
        val map = LinkedHashMap<String, TrayLabel>()
        for (t in texts) {
            if (t.lines.size != 1) continue
            val l = parse(t.lines[0]) ?: continue
            map.getOrPut(l.title.uppercase()) { l }.items.add(t)
        }
        return map.values.sortedWith(compareBy({ naturalKey(it.name) }, { it.level }, { it.width }, { it.note }))
    }

    /** "LV-10" sorts after "LV-4": digit runs are padded before comparing. */
    private fun naturalKey(s: String) = Regex("\\d+").replace(s.uppercase()) { it.value.padStart(6, '0') }
}

/** Equal-spacing marks along a path, for hanger and support positions. */
object Pitch {
    fun length(pts: DoubleArray): Double {
        var sum = 0.0
        var i = 2
        while (i + 1 < pts.size) {
            sum += hypot(pts[i] - pts[i - 2], pts[i + 1] - pts[i - 1]); i += 2
        }
        return sum
    }

    /** Points at 0, spacing, 2·spacing, … along the path (x,y pairs). At most [limit] marks. */
    fun marks(pts: DoubleArray, spacing: Double, limit: Int = 5000): DoubleArray {
        if (pts.size < 4 || !(spacing > 0)) return DoubleArray(0)
        val out = ArrayList<Double>()
        out.add(pts[0]); out.add(pts[1])
        var next = spacing
        var walked = 0.0
        var i = 2
        while (i + 1 < pts.size && out.size / 2 < limit) {
            val x0 = pts[i - 2]
            val y0 = pts[i - 1]
            val seg = hypot(pts[i] - x0, pts[i + 1] - y0)
            while (seg > 0 && next <= walked + seg + 1e-9 * spacing && out.size / 2 < limit) {
                val t = ((next - walked) / seg).coerceIn(0.0, 1.0)
                out.add(x0 + (pts[i] - x0) * t); out.add(y0 + (pts[i + 1] - y0) * t)
                next += spacing
            }
            walked += seg
            i += 2
        }
        return out.toDoubleArray()
    }
}

/** Recognises tray fitting symbols by the way they are named in tray drawings, e.g. "600wx100h_90d_ve_out". */
object Fittings {
    private val SIZE = Regex("(?i)\\d{2,4}\\s*w.*x\\s*\\d{2,4}\\s*h")

    /** True when a block name carries a width and height in the "…W x …H" form used for tray parts. */
    fun isFitting(name: String) = SIZE.containsMatchIn(name)

    /** What kind of fitting the name describes, from the usual suffixes; null when none is recognised. */
    fun kind(name: String): String? {
        val u = name.uppercase()
        return when {
            Regex("_VE(_|$)").containsMatchIn(u) || u.contains("_VE_") -> "수직 엘보"
            Regex("_HE(_|$)").containsMatchIn(u) -> "수평 엘보"
            Regex("_HT(_|$)").containsMatchIn(u) -> "수평 티"
            Regex("_VT(_|$)").containsMatchIn(u) -> "수직 티"
            u.contains("_RED") -> "레듀서"
            Regex("_\\d+D(_|$)").containsMatchIn(u) -> "엘보"
            else -> null
        }
    }
}

/** How often a block (symbol) is used in a space, with the insertion points of its first uses. */
class BlockStat(val name: String, val highlighted: Boolean) {
    var count = 0
    /** x,y pairs relative to the space origin; capped so huge drawings stay cheap */
    val positions = ArrayList<Float>()
}
