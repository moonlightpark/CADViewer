package dev.cadviewer.app.cad

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** A point picked on the drawing, in space-relative coordinates. */
class SnapPoint(val x: Double, val y: Double, val kind: Int)

/** Object snapping over a space's display list. Pure geometry: no Android types. */
object Snapper {
    const val NONE = 0
    const val END = 1
    const val INTERSECTION = 2
    const val MID = 3
    const val CENTER = 4
    const val QUADRANT = 5
    const val NEAREST = 6

    private const val MAX_CANDIDATES = 96

    /**
     * Finds the best snap for the pick point ([px], [py]) within [tol] (world units).
     * End points, intersections, mid points, arc centres and quadrant points compete on distance,
     * with that order breaking near-ties. If none is in range, the closest point on a nearby
     * segment or arc is used; otherwise the pick point itself is returned with kind [NONE].
     */
    fun snap(sp: Space, layers: List<Layer>, px: Double, py: Double, tol: Double): SnapPoint {
        var bestD = Double.MAX_VALUE
        var bx = px
        var by = py
        var kind = NONE
        // near-ties go to the higher-priority kind: a candidate must beat the current best by this margin
        val margin = tol * 0.15
        fun offer(x: Double, y: Double, k: Int) {
            val d = hypot(x - px, y - py)
            if (d > tol) return
            val better = when {
                kind == NONE -> true
                k == kind -> d < bestD
                k < kind -> d < bestD + margin
                else -> d < bestD - margin
            }
            if (better) {
                bestD = d; bx = x; by = y; kind = k
            }
        }

        val cand = DoubleArray(MAX_CANDIDATES * 4)
        var nc = 0
        var nearD = Double.MAX_VALUE
        var nearX = px
        var nearY = py

        for (b in sp.batches) {
            if (!layers[b.layer].visible) continue
            if (b.maxX < px - tol || b.minX > px + tol || b.maxY < py - tol || b.minY > py + tol) continue
            val p = b.pts
            var i = 0
            val n = b.n
            val lx = (px - tol).toFloat()
            val hx = (px + tol).toFloat()
            val ly = (py - tol).toFloat()
            val hy = (py + tol).toFloat()
            while (i < n) {
                val fx1 = p[i]
                val fy1 = p[i + 1]
                val fx2 = p[i + 2]
                val fy2 = p[i + 3]
                if ((fx1 < lx && fx2 < lx) || (fx1 > hx && fx2 > hx) || (fy1 < ly && fy2 < ly) || (fy1 > hy && fy2 > hy)) {
                    i += 4; continue
                }
                val x1 = b.exact(i)
                val y1 = b.exact(i + 1)
                val x2 = b.exact(i + 2)
                val y2 = b.exact(i + 3)
                val dx = x2 - x1
                val dy = y2 - y1
                val l2 = dx * dx + dy * dy
                val t = if (l2 == 0.0) 0.0 else (((px - x1) * dx + (py - y1) * dy) / l2).coerceIn(0.0, 1.0)
                val qx = x1 + t * dx
                val qy = y1 + t * dy
                val d = hypot(px - qx, py - qy)
                if (d <= tol) {
                    offer(x1, y1, END); offer(x2, y2, END)
                    if (l2 > 0.0) offer((x1 + x2) / 2, (y1 + y2) / 2, MID)
                    if (d < nearD) {
                        nearD = d; nearX = qx; nearY = qy
                    }
                    if (nc < MAX_CANDIDATES && l2 > 0.0) {
                        cand[nc * 4] = x1; cand[nc * 4 + 1] = y1; cand[nc * 4 + 2] = x2; cand[nc * 4 + 3] = y2
                        nc++
                    }
                }
                i += 4
            }
        }

        for (a in sp.arcs) {
            if (!layers[a.layer].visible) continue
            if (abs(a.cx - px) > a.r + tol || abs(a.cy - py) > a.r + tol) continue
            val full = abs(a.sweep) >= 2 * PI - 1e-9
            offer(a.cx, a.cy, CENTER)
            if (full) {
                for (q in 0..3) offer(a.cx + a.r * cos(q * PI / 2), a.cy + a.r * sin(q * PI / 2), QUADRANT)
            } else {
                offer(a.cx + a.r * cos(a.a0), a.cy + a.r * sin(a.a0), END)
                offer(a.cx + a.r * cos(a.a0 + a.sweep), a.cy + a.r * sin(a.a0 + a.sweep), END)
                offer(a.cx + a.r * cos(a.a0 + a.sweep / 2), a.cy + a.r * sin(a.a0 + a.sweep / 2), MID)
            }
            val d = arcDistance(a, px, py)
            if (d < nearD) {
                val ang = atan2(py - a.cy, px - a.cx)
                nearD = d; nearX = a.cx + a.r * cos(ang); nearY = a.cy + a.r * sin(ang)
            }
        }

        // intersections between the segments that pass near the pick point
        for (i in 0 until nc) {
            val x1 = cand[i * 4]
            val y1 = cand[i * 4 + 1]
            val x2 = cand[i * 4 + 2]
            val y2 = cand[i * 4 + 3]
            for (j in i + 1 until nc) {
                val x3 = cand[j * 4]
                val y3 = cand[j * 4 + 1]
                val x4 = cand[j * 4 + 2]
                val y4 = cand[j * 4 + 3]
                val den = (x2 - x1) * (y4 - y3) - (y2 - y1) * (x4 - x3)
                val scale = hypot(x2 - x1, y2 - y1) * hypot(x4 - x3, y4 - y3)
                if (abs(den) <= 1e-9 * scale) continue
                val t = ((x3 - x1) * (y4 - y3) - (y3 - y1) * (x4 - x3)) / den
                val u = ((x3 - x1) * (y2 - y1) - (y3 - y1) * (x2 - x1)) / den
                if (t < -1e-9 || t > 1 + 1e-9 || u < -1e-9 || u > 1 + 1e-9) continue
                // end-to-end joins are already END candidates
                if ((t < 1e-9 || t > 1 - 1e-9) && (u < 1e-9 || u > 1 - 1e-9)) continue
                offer(x1 + t * (x2 - x1), y1 + t * (y2 - y1), INTERSECTION)
            }
        }

        if (kind != NONE) return SnapPoint(bx, by, kind)
        if (nearD <= tol * 0.6) return SnapPoint(nearX, nearY, NEAREST)
        return SnapPoint(px, py, NONE)
    }

    /** Distance from a point to an arc's curve; MAX_VALUE when the point lies outside its angular span. */
    fun arcDistance(a: ArcInfo, px: Double, py: Double): Double {
        val d = hypot(px - a.cx, py - a.cy)
        if (abs(a.sweep) < 2 * PI - 1e-9) {
            var rel = atan2(py - a.cy, px - a.cx) - a.a0
            if (a.sweep > 0) {
                while (rel < 0) rel += 2 * PI
                while (rel >= 2 * PI) rel -= 2 * PI
                if (rel > a.sweep) return Double.MAX_VALUE
            } else {
                while (rel > 0) rel -= 2 * PI
                while (rel <= -2 * PI) rel += 2 * PI
                if (rel < a.sweep) return Double.MAX_VALUE
            }
        }
        return abs(d - a.r)
    }
}

/** Unit conversion and number formatting for measurements. Pure: no Android types. */
object Units {
    private val toMm = doubleArrayOf(1.0, 1000.0, 25.4)

    /** [prec] < 0 means "auto": up to three decimals with trailing zeros removed. */
    fun num(v: Double, prec: Int): String {
        if (prec >= 0) return String.format(java.util.Locale.US, "%.${prec}f", v)
        val s = String.format(java.util.Locale.US, "%.3f", v)
        val t = if (s.contains('.')) s.trimEnd('0').trimEnd('.') else s
        return if (t == "-0") "0" else t
    }

    /**
     * Converts a value in drawing units. [drawUnit]: 0 mm, 1 m, 2 in. [unit]: 0 none, 1 mm, 2 m.
     * [power] is 1 for lengths and 2 for areas.
     */
    fun convert(v: Double, drawUnit: Int, unit: Int, power: Int): Pair<Double, String> {
        if (unit == 0) return v to ""
        var mm = v
        repeat(power) { mm *= toMm[drawUnit.coerceIn(0, 2)] }
        return if (unit == 1) mm to (if (power == 2) "mm²" else "mm")
        else (if (power == 2) mm / 1e6 else mm / 1e3) to (if (power == 2) "m²" else "m")
    }

    fun length(v: Double, scale: Double, drawUnit: Int, unit: Int, prec: Int): String {
        val (x, u) = convert(v * scale, drawUnit, unit, 1)
        return num(x, prec) + u
    }

    fun area(v: Double, scale: Double, drawUnit: Int, unit: Int, prec: Int): String {
        val (x, u) = convert(v * scale * scale, drawUnit, unit, 2)
        return num(x, prec) + u
    }
}
