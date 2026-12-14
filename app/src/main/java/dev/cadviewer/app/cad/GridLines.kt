package dev.cadviewer.app.cad

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * A reference line derived from a grid label such as "X3" or "Y12".
 * [vertical] lines sit at x = [pos] and run from y = [from] to y = [to]; horizontal ones the other way round.
 * Coordinates are relative to the space origin.
 */
class GridLine(val name: String, val vertical: Boolean, val pos: Double, val from: Double, val to: Double)

/** Finds rows and columns of X/Y grid labels in a drawing and turns them into reference lines. */
object GridLines {
    private val LABEL = Regex("^([XY])\\s*[-_.]?\\s*(\\d{1,3})([A-Z']?)$")
    private const val MAX_LINES = 3000

    private class Label(val family: Char, val name: String, val x: Double, val y: Double, val h: Double)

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
        for (t in sp.texts) {
            if (t.lines.size != 1) continue
            val m = LABEL.matchEntire(t.lines[0].trim().uppercase()) ?: continue
            labels.add(Label(m.groupValues[1][0], m.groupValues[1] + m.groupValues[2] + m.groupValues[3], t.x.toDouble(), t.y.toDouble(), t.h.toDouble()))
        }
        if (labels.size < 2) return emptyList()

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
        for (c in clusters) {
            val (a, b) = span(c, clusters)
            for (l in c.items) out.add(GridLine(l.name, c.alongX, if (c.alongX) l.x else l.y, a, b))
        }
        return merge(out).take(MAX_LINES).sortedWith(compareBy({ it.vertical }, { it.pos }))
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
                if (extent > 4 * h) out.add(Cluster(family, alongX, ArrayList(part)))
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
    private fun merge(lines: List<GridLine>): List<GridLine> {
        val out = ArrayList<GridLine>()
        for (l in lines.sortedWith(compareBy({ it.vertical }, { it.name }, { it.pos }, { it.from }))) {
            val last = out.lastOrNull()
            val tol = max(abs(l.to - l.from) * 1e-3, 1e-6)
            if (last != null && last.vertical == l.vertical && last.name == l.name && abs(last.pos - l.pos) <= tol &&
                l.from <= last.to + tol && l.to >= last.from - tol
            ) {
                out[out.size - 1] = GridLine(l.name, l.vertical, last.pos, min(last.from, l.from), max(last.to, l.to))
            } else out.add(l)
        }
        return out
    }
}
