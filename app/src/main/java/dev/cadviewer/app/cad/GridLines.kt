package dev.cadviewer.app.cad

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * A reference line derived from a grid label such as "X3" or "Y12".
 * [vertical] lines sit at x = [pos] and run from y = [from] to y = [to]; horizontal ones the other way round.
 * Coordinates are relative to the space origin.
 */
class GridLine(val name: String, val vertical: Boolean, val pos: Double, val from: Double, val to: Double) {
    /** Lines of the same plan share a group; a drawing with several plans has several groups. */
    var group = 0

    /** the label row this line came from; only used while grouping */
    internal var row = 0
}

/** Finds rows and columns of X/Y grid labels in a drawing and turns them into reference lines. */
object GridLines {
    private val LABEL = Regex("^([XY])\\s*[-_.]?\\s*(\\d{1,3})([A-Z']?)$")
    /** an intersection label naming both lines, e.g. "X17/Y22" */
    private val PAIR = Regex("^([XY])\\s*[-_.]?\\s*(\\d{1,3})([A-Z']?)\\s*[/,]\\s*([XY])\\s*[-_.]?\\s*(\\d{1,3})([A-Z']?)$")
    private const val MAX_LINES = 3000

    /** [other] is the second name of an intersection label ("Y22" for the X17 half of "X17/Y22"), else empty */
    private class Label(val family: Char, val name: String, val x: Double, val y: Double, val h: Double, val other: String = "")

    /** Labels of one family lying on a common line. [alongX] rows are horizontal and yield vertical grid lines. */
    private class Cluster(val family: Char, val alongX: Boolean, val items: List<Label>) {
        val lo = items.minOf { if (alongX) it.x else it.y }
        val hi = items.maxOf { if (alongX) it.x else it.y }
        /** the shared coordinate: y for a horizontal row, x for a vertical column */
        val level = items.map { if (alongX) it.y else it.x }.average()
        val length get() = hi - lo
    }

    fun find(sp: Space): List<GridLine> {
        val labels = ArrayList<Label>()
        val pairs = ArrayList<Label>()
        for (t in sp.texts) {
            if (t.lines.size != 1) continue
            val raw = t.lines[0].trim().uppercase()
            PAIR.matchEntire(raw)?.let { pm ->
                val v = pm.groupValues
                if (v[1] != v[4]) {
                    pairs.add(Label(v[1][0], v[1] + v[2] + v[3], t.x.toDouble(), t.y.toDouble(), t.h.toDouble(), v[4] + v[5] + v[6]))
                    pairs.add(Label(v[4][0], v[4] + v[5] + v[6], t.x.toDouble(), t.y.toDouble(), t.h.toDouble(), v[1] + v[2] + v[3]))
                }
            }
            val m = LABEL.matchEntire(raw) ?: continue
            labels.add(Label(m.groupValues[1][0], m.groupValues[1] + m.groupValues[2] + m.groupValues[3], t.x.toDouble(), t.y.toDouble(), t.h.toDouble()))
        }
        if (labels.size < 2 && pairs.size < 2) return emptyList()

        val clusters = ArrayList<Cluster>()
        for (family in charArrayOf('X', 'Y')) {
            val ls = labels.filter { it.family == family }
            val rows = group(ls, family, true)
            val cols = group(ls, family, false)
            // a label that fits both a row and a column goes with the larger of the two
            val bestSize = HashMap<Label, Int>()
            for (c in rows + cols) for (l in c.items) bestSize[l] = max(bestSize[l] ?: 0, c.items.size)
            for (c in rows + cols) {
                val kept = c.items.filter { bestSize[it] == c.items.size }
                if (kept.size >= 2) clusters.add(Cluster(family, c.alongX, kept))
            }
        }

        val out = ArrayList<GridLine>()
        for ((ci, c) in clusters.withIndex()) {
            val (a, b) = span(c, clusters)
            for (l in c.items) out.add(GridLine(l.name, c.alongX, if (c.alongX) l.x else l.y, a, b).also { it.row = ci })
        }
        var rowCount = clusters.size
        for (l in pairLines(pairs)) {
            l.row = rowCount++; out.add(l)
        }
        val links = ArrayList<Int>()
        val merged = merge(out, links).take(MAX_LINES).sortedWith(compareBy({ it.vertical }, { it.pos }))
        return assignGroups(merged, rowCount, links)
    }

    /**
     * Lines from intersection labels such as "X17/Y22". Every label is a point on two lines; the labels that
     * share a name and line up (X17/Y22, X17/Y23, …) trace that line. Copies of a plan further along the
     * same line are told apart by the jump in spacing.
     */
    private fun pairLines(pairs: List<Label>): List<GridLine> {
        val out = ArrayList<GridLine>()
        for ((name, pts) in pairs.groupBy { it.name }) {
            for (vertical in booleanArrayOf(true, false)) {
                // a vertical line: same x, spread along y
                val sorted = pts.sortedBy { if (vertical) it.x else it.y }
                var start = 0
                for (i in 1..sorted.size) {
                    val split = i == sorted.size || run {
                        val p = sorted[i - 1]
                        val q = sorted[i]
                        abs((if (vertical) q.x - p.x else q.y - p.y)) > 1.2 * max(p.h, q.h)
                    }
                    if (!split) continue
                    val band = sorted.subList(start, i).sortedBy { if (vertical) it.y else it.x }.distinctBy { Math.round((if (vertical) it.y else it.x) / max(it.h, 1e-9)) }
                    start = i
                    if (band.size < 2) continue
                    val gaps = (1 until band.size).map { k -> if (vertical) band[k].y - band[k - 1].y else band[k].x - band[k - 1].x }
                    val typical = gaps.sorted()[gaps.size / 2]
                    var s = 0
                    for (k in 1..band.size) {
                        val cut = k == band.size || gaps[k - 1] > max(typical * 4, band[k].h * 4)
                        if (!cut) continue
                        val part = band.subList(s, k)
                        s = k
                        if (part.size < 2) continue
                        // along a real line the crossing name changes; the same label twice is two copies of a plan
                        if (part.map { it.other }.distinct().size < 2) continue
                        val pos = part.map { if (vertical) it.x else it.y }.average()
                        val a = if (vertical) part.first().y else part.first().x
                        val b = if (vertical) part.last().y else part.last().x
                        // reach half a bay past the outermost labels
                        val ext = (b - a) / (part.size - 1) / 2
                        if (b - a > 4 * part.maxOf { it.h }) out.add(GridLine(name, vertical, pos, a - ext, b + ext))
                    }
                }
            }
        }
        return out
    }

    /**
     * Groups the lines plan by plan: lines from the same label row belong together, and so do a vertical
     * and a horizontal line that cross. Each group then gets a number from 0.
     */
    private fun assignGroups(lines: List<GridLine>, rowCount: Int, links: List<Int>): List<GridLine> {
        // nodes: one per label row, then one per line
        val parent = IntArray(rowCount + lines.size) { it }
        fun root(i: Int): Int {
            var r = i
            while (parent[r] != r) r = parent[r]
            var c = i
            while (parent[c] != r) {
                val nx = parent[c]; parent[c] = r; c = nx
            }
            return r
        }
        fun union(a: Int, b: Int) {
            val ra = root(a)
            val rb = root(b)
            if (ra != rb) parent[ra] = rb
        }
        for (k in 0 until links.size step 2) union(links[k], links[k + 1])
        for ((i, l) in lines.withIndex()) union(rowCount + i, l.row)
        val vs = lines.indices.filter { lines[it].vertical }
        val hs = lines.indices.filter { !lines[it].vertical }
        for (vi in vs) {
            val v = lines[vi]
            val mv = (v.to - v.from) * 0.05
            for (hi in hs) {
                val h = lines[hi]
                val mh = (h.to - h.from) * 0.05
                if (h.pos >= v.from - mv && h.pos <= v.to + mv && v.pos >= h.from - mh && v.pos <= h.to + mh) union(rowCount + vi, rowCount + hi)
            }
        }
        val ids = HashMap<Int, Int>()
        for (i in lines.indices) lines[i].group = ids.getOrPut(root(rowCount + i)) { ids.size }
        return lines
    }

    /** Bounding box of each group as minX, minY, maxX, maxY, indexed by group number. */
    fun boxes(lines: List<GridLine>): Array<FloatArray> {
        val n = (lines.maxOfOrNull { it.group } ?: -1) + 1
        val out = Array(n) { floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE) }
        for (l in lines) {
            val b = out[l.group]
            val x0 = (if (l.vertical) l.pos else l.from).toFloat()
            val x1 = (if (l.vertical) l.pos else l.to).toFloat()
            val y0 = (if (l.vertical) l.from else l.pos).toFloat()
            val y1 = (if (l.vertical) l.to else l.pos).toFloat()
            if (x0 < b[0]) b[0] = x0
            if (y0 < b[1]) b[1] = y0
            if (x1 > b[2]) b[2] = x1
            if (y1 > b[3]) b[3] = y1
        }
        return out
    }

    /** Splits labels into lines of at least two: same level within the text height, no oversized gaps along the line. */
    private fun group(ls: List<Label>, family: Char, alongX: Boolean): List<Cluster> {
        val out = ArrayList<Cluster>()
        val byLevel = ls.sortedBy { if (alongX) it.y else it.x }
        var start = 0
        for (i in 1..byLevel.size) {
            val split = i == byLevel.size || run {
                val p = byLevel[i - 1]
                val q = byLevel[i]
                abs((if (alongX) q.y else q.x) - (if (alongX) p.y else p.x)) > 1.2 * max(p.h, q.h)
            }
            if (!split) continue
            val band = byLevel.subList(start, i).sortedBy { if (alongX) it.x else it.y }
            start = i
            if (band.size < 2) continue
            // cut the band where the spacing jumps: separate plans drawn side by side share a level
            val gaps = (1 until band.size).map { k -> (if (alongX) band[k].x - band[k - 1].x else band[k].y - band[k - 1].y) }
            val typical = gaps.sorted()[gaps.size / 2]
            var s = 0
            for (k in 1..band.size) {
                val cut = k == band.size || gaps[k - 1] > max(typical * 6, band[k].h * 4)
                if (!cut) continue
                val part = band.subList(s, k)
                s = k
                if (part.size < 2) continue
                val h = part.maxOf { it.h }
                val extent = if (alongX) part.last().x - part.first().x else part.last().y - part.first().y
                // a row of labels names different lines; one name repeated down a column is the same line labelled again
                // labels of one row sit at different places along it; several at the same place means tall text
                // has chained a block of rows together across the line direction
                val stacked = (1 until part.size).any { k -> (if (alongX) part[k].x - part[k - 1].x else part[k].y - part[k - 1].y) < 0.5 * h }
                if (extent > 4 * h && !stacked && part.map { it.name }.distinct().size >= 2) out.add(Cluster(family, alongX, ArrayList(part)))
            }
        }
        return out
    }

    /** How far the lines of a label row reach, perpendicular to the row. */
    private fun span(c: Cluster, all: List<Cluster>): Pair<Double, Double> {
        val len = max(c.length, 1e-9)
        // 1. the same labels repeated on the opposite side of the plan
        var best: Cluster? = null
        for (o in all) {
            if (o === c || o.family != c.family || o.alongX != c.alongX) continue
            val overlap = min(c.hi, o.hi) - max(c.lo, o.lo)
            if (overlap < 0.6 * min(c.length, o.length)) continue
            val tol = c.items.maxOf { it.h } * 1.5
            val common = c.items.count { l -> o.items.any { it.name == l.name && abs((if (c.alongX) it.x - l.x else it.y - l.y)) <= tol } }
            if (common * 2 < min(c.items.size, o.items.size)) continue
            if (abs(o.level - c.level) > 3 * len) continue
            if (best == null || abs(o.level - c.level) < abs(best.level - c.level)) best = o
        }
        best?.let { return min(c.level, it.level) to max(c.level, it.level) }
        // 2. the nearest crossing row of labels (usually the other family) marks the plan's depth
        var near: Cluster? = null
        var nearD = Double.MAX_VALUE
        for (o in all) {
            if (o.alongX == c.alongX) continue
            if (o.level < c.lo - len || o.level > c.hi + len) continue
            val d = if (c.level < o.lo) o.lo - c.level else if (c.level > o.hi) c.level - o.hi else 0.0
            if (d < nearD && d < 2 * len) {
                nearD = d; near = o
            }
        }
        near?.let { return min(c.level, it.lo) to max(c.level, it.hi) }
        // 3. nothing else to go by: reach half the row length either way
        return c.level - len / 2 to c.level + len / 2
    }

    /** The same grid line found from both ends of a plan collapses into one. */
    private fun merge(lines: List<GridLine>, links: MutableList<Int>): List<GridLine> {
        val out = ArrayList<GridLine>()
        for (l in lines.sortedWith(compareBy({ it.vertical }, { it.name }, { it.pos }, { it.from }))) {
            val last = out.lastOrNull()
            val tol = max(abs(l.to - l.from) * 1e-3, 1e-6)
            if (last != null && last.vertical == l.vertical && last.name == l.name && abs(last.pos - l.pos) <= tol &&
                l.from <= last.to + tol && l.to >= last.from - tol
            ) {
                links.add(last.row); links.add(l.row)
                out[out.size - 1] = GridLine(l.name, l.vertical, last.pos, min(last.from, l.from), max(last.to, l.to)).also { it.row = last.row }
            } else out.add(l)
        }
        return out
    }
}
