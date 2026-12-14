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

/**
 * One chalk line (먹줄) for marking anchors: a line parallel to the reference line [base], [offset] away from it
 * towards [toward]. On site a laser level is set on [base] and shifted by the offset; the anchors are then
 * marked along the beam. [vertical] tells which way the line runs on the drawing.
 */
class InkRow(val vertical: Boolean, val base: GridLine, val offset: Double, val toward: GridLine?) {
    /** x,y pairs of the anchors on this line, sorted along it */
    var pts = DoubleArray(0)
    val count: Int get() = pts.size / 2
    /** the line's own coordinate: x for a vertical line, y for a horizontal one */
    val pos: Double get() = base.pos + offset
}

/** Works out the chalk lines needed to mark a set of anchor positions from the X/Y reference lines. */
object InkPlan {
    private val ANCHOR = listOf("ANCHOR", "ANCHER", "앙카", "앵커")

    fun isAnchor(name: String): Boolean {
        val u = name.uppercase()
        // a vertical hanger (수직 행거) is drawn where its anchor goes; spacing in the name varies
        val tight = u.replace(" ", "").replace("_", "").replace("-", "")
        if (tight.contains("수직행거") || tight.contains("VERTICALHANGER")) return true
        // rods hang from anchors, so their positions are marked the same way
        return ANCHOR.any { u.contains(it) } || Rods.isRod(name)
    }

    /**
     * Groups the points ([pts], x,y pairs) into lines parallel to a reference line. A point can sit on a
     * horizontal and on a vertical line; it goes to whichever carries more points, so the anchors are
     * covered with as few laser set-ups as possible. Points with no reference line nearby are left out.
     */
    /**
     * The plan a point belongs to: the group of reference lines whose extent (plus a margin) contains it,
     * the smallest one if several do; -1 when the point lies outside every gridded plan, as symbols in
     * detail and section views do.
     */
    fun planOf(boxes: Array<FloatArray>, x: Double, y: Double): Int {
        var best = -1
        var bestArea = Double.MAX_VALUE
        for ((i, b) in boxes.withIndex()) {
            val w = (b[2] - b[0]).toDouble()
            val h = (b[3] - b[1]).toDouble()
            if (w <= 0 || h <= 0) continue
            val m = 0.15 * maxOf(w, h)
            if (x < b[0] - m || x > b[2] + m || y < b[1] - m || y > b[3] + m) continue
            if (w * h < bestArea) {
                bestArea = w * h; best = i
            }
        }
        return best
    }

    /** How many of the points lie outside every gridded plan and are therefore left out by [build]. */
    fun outside(pts: DoubleArray, lines: List<GridLine>): Int {
        val boxes = GridLines.boxes(lines)
        return (0 until pts.size / 2).count { planOf(boxes, pts[it * 2], pts[it * 2 + 1]) < 0 }
    }

    fun build(pts: DoubleArray, lines: List<GridLine>): List<InkRow> {
        val n = pts.size / 2
        if (n == 0 || lines.isEmpty()) return emptyList()
        val boxes = GridLines.boxes(lines)
        val byPlan = lines.groupBy { it.group }
        val index = java.util.IdentityHashMap<GridLine, Int>()
        for ((i, l) in lines.withIndex()) index[l] = i
        // offsets within about a thousandth of a grid bay count as the same line
        val gaps = lines.filter { it.vertical }.map { it.pos }.sorted().zipWithNext { a, b -> b - a }.filter { it > 0 }
        val tol = if (gaps.isEmpty()) 1.0 else (gaps.sorted()[gaps.size / 2] / 5000).coerceAtLeast(1e-9)
        val refs = arrayOfNulls<GridRef>(n * 2)      // [i*2] horizontal line, [i*2+1] vertical line
        val keys = arrayOfNulls<String>(n * 2)
        val sizes = HashMap<String, Int>()
        for (i in 0 until n) for (k in 0..1) {
            // measure only against the grid of the plan the point is in
            val own = byPlan[planOf(boxes, pts[i * 2], pts[i * 2 + 1])] ?: continue
            val g = GridLocator.nearest(own, k == 1, pts[i * 2], pts[i * 2 + 1]) ?: continue
            refs[i * 2 + k] = g
            val key = "$k/${index[g.line]}/${Math.round(g.offset / tol)}"
            keys[i * 2 + k] = key
            sizes[key] = (sizes[key] ?: 0) + 1
        }
        val rows = LinkedHashMap<String, InkRow>()
        val members = HashMap<String, ArrayList<Int>>()
        for (i in 0 until n) {
            val h = keys[i * 2]
            val v = keys[i * 2 + 1]
            val k = if (h == null && v == null) continue else if (v == null || (h != null && (sizes[h] ?: 0) >= (sizes[v] ?: 0))) 0 else 1
            val key = keys[i * 2 + k]!!
            val g = refs[i * 2 + k]!!
            rows.getOrPut(key) { InkRow(k == 1, g.line, g.offset, g.other) }
            members.getOrPut(key) { ArrayList() }.add(i)
        }
        for ((key, row) in rows) {
            val m = members[key]!!.sortedBy { if (row.vertical) pts[it * 2 + 1] else pts[it * 2] }
            row.pts = DoubleArray(m.size * 2) { j -> pts[m[j / 2] * 2 + j % 2] }
        }
        return rows.values.sortedWith(compareBy({ it.vertical }, { it.pos }))
    }

    /** "Y2에서 Y3 쪽으로 600 띄운 가로선", or "Y2 선 위" when the anchors sit on the reference line itself. */
    fun title(row: InkRow, len: (Double) -> String): String {
        val dir = if (row.vertical) "세로선" else "가로선"
        if (abs(row.offset) < 1e-6) return "${row.base.name} 선 위 ($dir)"
        val side = row.toward?.let { "${it.name} 쪽으로 " } ?: "바깥쪽으로 "
        return "${row.base.name}에서 $side${len(abs(row.offset))} 띄운 $dir"
    }

    /** Reference lines crossing [row], nearest plan first, sorted along the row. */
    private fun crossing(row: InkRow, lines: List<GridLine>): List<GridLine> {
        val all = lines.filter { it.vertical != row.vertical && it.group == row.base.group }
        val covering = all.filter {
            val margin = (it.to - it.from) * 0.1
            row.pos >= it.from - margin && row.pos <= it.to + margin
        }
        return covering.ifEmpty { all }.sortedBy { it.pos }
    }

    /**
     * Anchor [i] of [row] against the crossing reference lines: the line just before it, the next line it is
     * measured towards (null at the edge of the grid) and the distance. A tape can stay hooked on one line
     * for a whole bay this way. Null when there are no crossing lines.
     */
    fun along(row: InkRow, cand: List<GridLine>, i: Int): Triple<GridLine, GridLine?, Double>? {
        if (cand.isEmpty()) return null
        val t = if (row.vertical) row.pts[i * 2 + 1] else row.pts[i * 2]
        val k = cand.indexOfLast { it.pos <= t + 1e-6 }
        if (k < 0) return Triple(cand[0], null, cand[0].pos - t)
        return Triple(cand[k], cand.drop(k + 1).firstOrNull { it.name != cand[k].name }, t - cand[k].pos)
    }

    /** Both distances of every anchor on [row], e.g. "X1 1500, Y2 2050": first along the line, then the line's own offset. */
    fun labels(row: InkRow, lines: List<GridLine>, len: (Double) -> String): List<String> {
        val cand = crossing(row, lines)
        val own = row.base.name + " " + len(abs(row.offset))
        return (0 until row.count).map { i ->
            val a = along(row, cand, i)
            val other = if (a == null) "" else a.first.name + " " + len(abs(a.third))
            // X before Y, whichever way the line runs
            listOf(other, own).filter { it.isNotEmpty() }.sortedBy { it[0] != 'X' }.joinToString(", ")
        }
    }

    /** Where to mark along the line, one text row per bay: "X1에서 X2 쪽으로: 500, 2000, 3500". */
    fun marks(row: InkRow, lines: List<GridLine>, len: (Double) -> String): List<String> {
        val cand = crossing(row, lines)
        val out = LinkedHashMap<String, ArrayList<String>>()
        for (i in 0 until row.count) {
            val a = along(row, cand, i)
            val head = when {
                a == null -> "기준선 없음"
                abs(a.third) <= 1e-6 -> "${a.first.name} 선 위"
                a.second != null -> "${a.first.name}에서 ${a.second!!.name} 쪽으로"
                else -> "${a.first.name}에서 바깥쪽으로"
            }
            val list = out.getOrPut(head) { ArrayList() }
            if (a != null && abs(a.third) > 1e-6) list.add(len(abs(a.third)))
        }
        return out.map { (head, list) -> if (list.isEmpty()) head else head + ": " + list.joinToString(", ") }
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

    private val WIDTH = Regex("(?i)(\\d{2,4})\\s*w")

    /** Tray widths named in a fitting, in order: "1000w_600w_x100h_red_left" gives 1000 and 600. */
    fun widths(name: String): List<Int> = WIDTH.findAll(name).mapNotNull { it.groupValues[1].toIntOrNull() }.toList()

    /** A cross (four-way) fitting. */
    fun isCross(name: String) = isFitting(name) && kind(name) == "크로스"

    /** An odd-size (이형) fitting: it joins trays of different widths, as reducers and unequal tees do. */
    fun isOdd(name: String) = isFitting(name) && (kind(name) == "레듀서" || widths(name).distinct().size >= 2)

    /** [kind] with "이형" in front for a fitting that joins different widths. */
    fun label(name: String): String? {
        val k = kind(name) ?: return if (isOdd(name)) "이형" else null
        return if (k != "레듀서" && isOdd(name)) "이형 $k" else k
    }

    /** What kind of fitting the name describes, from the usual suffixes; null when none is recognised. */
    fun kind(name: String): String? {
        val u = name.uppercase()
        fun tag(t: String) = Regex("_(?:$t)(?![A-Z0-9])").containsMatchIn(u)
        return when {
            tag("VE|VIE|VOE") -> "수직 엘보"
            tag("HE") -> "수평 엘보"
            tag("HT") -> "수평 티"
            tag("VT") -> "수직 티"
            tag("HCROSS|CROSS|HX") -> "크로스"
            u.contains("_RED") -> "레듀서"
            tag("\\d+D") -> "엘보"
            else -> null
        }
    }
}

/** Threaded rod (전산볼트): the rods trays and channels hang from, cut to length from stock bars. */
object Rods {
    private val ROD = Regex("(^|[^A-Z])ROD([^A-Z]|$)")

    fun isRod(name: String): Boolean {
        val u = name.uppercase()
        return u.contains("전산") || u.contains("THREAD") || ROD.containsMatchIn(u)
    }

    /** [bars] stock bars give [count] rods of [length], [perBar] from each; [rest] is left over in total. */
    class Plan(val perBar: Int, val bars: Int, val rest: Double)

    /** Null when a rod is longer than the stock bar or the numbers make no sense. The saw cut width is ignored. */
    fun plan(length: Double, count: Int, stock: Double): Plan? {
        if (length <= 0 || stock <= 0 || count <= 0 || length > stock + 1e-9) return null
        val per = Math.floor(stock / length + 1e-9).toInt()
        val bars = (count + per - 1) / per
        return Plan(per, bars, bars * stock - count * length)
    }
}

/** Sorts material and symbol names into the categories an installer orders by. */
object Materials {
    const val OTHER = "기타"
    const val ROD = "전산볼트"
    const val ODD = "이형(레듀서 포함)"
    val ORDER = listOf("트레이", "엘보", "티", "크로스", ODD, "조인트", "찬넬", ROD, "앙카·볼트", "행거·서포트", "레이스웨이", OTHER)

    private fun has(u: String, vararg words: String) = words.any { u.contains(it) }

    fun category(name: String): String {
        val u = name.uppercase()
        if (Fittings.isFitting(name)) {
            // crosses and odd-size parts get their own headings, whatever else they are
            if (Fittings.isCross(name)) return "크로스"
            if (Fittings.isOdd(name)) return ODD
            return when (Fittings.kind(name)) {
                "수직 엘보", "수평 엘보", "엘보" -> "엘보"
                "수평 티", "수직 티" -> "티"
                else -> if (has(u, "JOINT", "COUPL", "SPLICE")) "조인트" else "트레이"
            }
        }
        // supports first: "TRAY HANGER" is a hanger, not a tray
        // threaded rod before bolts: "전산볼트" also contains "볼트"
        if (Rods.isRod(name)) return ROD
        return when {
            has(u, "ANCHOR", "ANCHER", "앙카", "앵커", "BOLT", "볼트") -> "앙카·볼트"
            has(u, "HANGER", "행거", "SUPPORT", "서포트", "달대", "BRACKET", "브라켓", "가설변대") -> "행거·서포트"
            has(u, "JOINT", "조인트", "COUPL", "커플", "SPLICE", "이음") -> "조인트"
            has(u, "ELBOW", "엘보") -> "엘보"
            has(u, "CROSS", "크로스") -> "크로스"
            has(u, "REDUCER", "레듀서", "리듀서", "이형") -> ODD
            has(u, "CHANNEL", "찬넬", "채널") -> "찬넬"
            has(u, "RACEWAY", "레이스웨이") -> "레이스웨이"
            has(u, "TRAY", "트레이") -> "트레이"
            else -> OTHER
        }
    }
}

/** How often a block (symbol) is used in a space, with the insertion points of its first uses. */
class BlockStat(val name: String, val highlighted: Boolean) {
    var count = 0
    /** x,y pairs relative to the space origin; capped so huge drawings stay cheap */
    val positions = ArrayList<Float>()
}
