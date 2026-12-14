package dev.cadviewer.app

import dev.cadviewer.app.cad.Drawing
import dev.cadviewer.app.cad.DxfParser
import dev.cadviewer.app.cad.EXACT_LIMIT
import dev.cadviewer.app.cad.Snapper
import dev.cadviewer.app.cad.Space
import dev.cadviewer.app.cad.Units
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Random
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Snapping and distance measurement must return exact drawing coordinates, whatever their magnitude. */
class SnapMeasureTest {
    private val eps = 1e-6

    private fun sample(): Drawing = DxfParser.parse(File("src/main/assets/sample.dxf"))

    private class Hit(val x: Double, val y: Double, val kind: Int)

    /** Snap at absolute coordinates, returning absolute coordinates. */
    private fun snap(d: Drawing, x: Double, y: Double, tol: Double, sp: Space = d.model): Hit {
        val r = Snapper.snap(sp, d.layers, x - sp.ox, y - sp.oy, tol)
        return Hit(r.x + sp.ox, r.y + sp.oy, r.kind)
    }

    private fun dist(a: Hit, b: Hit) = hypot(b.x - a.x, b.y - a.y)

    private fun dxf(body: String, blocks: String = ""): Drawing {
        val text = "0\nSECTION\n2\nHEADER\n9\n\$ACADVER\n1\nAC1027\n0\nENDSEC\n" +
            "0\nSECTION\n2\nBLOCKS\n$blocks" + "0\nENDSEC\n0\nSECTION\n2\nENTITIES\n$body" + "0\nENDSEC\n0\nEOF\n"
        val f = File.createTempFile("snap", ".dxf")
        try {
            f.writeText(text)
            return DxfParser.parse(f)
        } finally {
            f.delete()
        }
    }

    private fun line(x1: Double, y1: Double, x2: Double, y2: Double) = "0\nLINE\n8\n0\n10\n$x1\n20\n$y1\n11\n$x2\n21\n$y2\n"

    // ------------------------------------------------------------------ sample drawing

    @Test
    fun gridDistancesAreExact() {
        val d = sample()
        val xs = doubleArrayOf(0.0, 6000.0, 12000.0, 18000.0, 24000.0)
        val ys = doubleArrayOf(0.0, 5000.0, 10000.0, 15000.0)
        // bottom ends of the vertical grid lines and left ends of the horizontal ones
        val bottom = xs.map { snap(d, it + 31, -2200.0 + 44, 120.0) }
        val left = ys.map { snap(d, -2200.0 - 27, it + 38, 120.0) }
        for ((i, h) in bottom.withIndex()) {
            assertEquals(Snapper.END, h.kind)
            assertEquals(xs[i], h.x, 1e-9); assertEquals(-2200.0, h.y, 1e-9)
        }
        for ((j, h) in left.withIndex()) {
            assertEquals(Snapper.END, h.kind)
            assertEquals(-2200.0, h.x, 1e-9); assertEquals(ys[j], h.y, 1e-9)
        }
        for (i in xs.indices) for (k in xs.indices) assertEquals(Math.abs(xs[i] - xs[k]), dist(bottom[i], bottom[k]), 1e-9)
        for (j in ys.indices) for (k in ys.indices) assertEquals(Math.abs(ys[j] - ys[k]), dist(left[j], left[k]), 1e-9)
        for (i in xs.indices) for (j in ys.indices)
            assertEquals(hypot(xs[i] + 2200, ys[j] + 2200), dist(bottom[i], left[j]), 1e-9)
    }

    @Test
    fun pickOffsetDoesNotChangeTheResult() {
        val d = sample()
        val rnd = Random(7)
        repeat(400) {
            val dx = (rnd.nextDouble() - 0.5) * 160
            val dy = (rnd.nextDouble() - 0.5) * 160
            val a = snap(d, 0.0 + dx, -2200.0 + dy, 120.0)
            val b = snap(d, 24000.0 - dx, -2200.0 + dy, 120.0)
            assertEquals("offset $dx,$dy", 24000.0, dist(a, b), 1e-9)
        }
    }

    @Test
    fun snapKinds() {
        val d = sample()
        // grid lines cross at a column centre; nothing ends there
        snap(d, 6010.0, 5008.0, 40.0).let {
            assertEquals(Snapper.INTERSECTION, it.kind); assertEquals(6000.0, it.x, 1e-9); assertEquals(5000.0, it.y, 1e-9)
        }
        // title underline: 10400 long, centred on x = 12000
        snap(d, 12012.0, -4090.0, 60.0).let {
            assertEquals(Snapper.MID, it.kind); assertEquals(12000.0, it.x, 1e-9); assertEquals(-4100.0, it.y, 1e-9)
        }
        snap(d, 9000.0, -4110.0, 60.0).let {
            assertEquals(Snapper.NEAREST, it.kind); assertEquals(9000.0, it.x, 1e-9); assertEquals(-4100.0, it.y, 1e-9)
        }
        // round table in the executive office
        snap(d, 16612.0, 11493.0, 80.0).let {
            assertEquals(Snapper.CENTER, it.kind); assertEquals(16600.0, it.x, 1e-9); assertEquals(11500.0, it.y, 1e-9)
        }
        // sink circle, right-hand quadrant point
        snap(d, 19224.0, 628.0, 30.0).let {
            assertEquals(Snapper.QUADRANT, it.kind); assertEquals(19220.0, it.x, 1e-9); assertEquals(625.0, it.y, 1e-9)
        }
        // empty space: the pick point comes back untouched
        snap(d, 40000.0, 40000.0, 200.0).let {
            assertEquals(Snapper.NONE, it.kind); assertEquals(40000.0, it.x, 0.0); assertEquals(40000.0, it.y, 0.0)
        }
    }

    @Test
    fun endPointBeatsNearbyMidPointAndIntersection() {
        // two lines meeting at a corner, plus a short line whose mid point is close to that corner
        val d = dxf(line(0.0, 0.0, 1000.0, 0.0) + line(1000.0, 0.0, 1000.0, 800.0) + line(990.0, -6.0, 1010.0, -6.0))
        val h = snap(d, 1001.0, -3.5, 30.0)
        assertEquals(Snapper.END, h.kind)
        assertEquals(1000.0, h.x, 1e-12); assertEquals(0.0, h.y, 1e-12)
    }

    @Test
    fun closestOfSeveralEndPointsWins() {
        // three end points a few units apart: the result must not depend on the order they are stored in
        val body = line(0.0, 0.0, 500.0, 0.0) + line(4.0, 3.0, 500.0, 300.0) + line(-5.0, 2.0, -500.0, 300.0)
        for (d in listOf(dxf(body), dxf(body.split("0\nLINE").filter { it.isNotBlank() }.reversed().joinToString("") { "0\nLINE$it" }))) {
            snap(d, 0.4, -0.3, 30.0).let { assertEquals(0.0, it.x, 1e-12); assertEquals(0.0, it.y, 1e-12) }
            snap(d, 3.8, 3.2, 30.0).let { assertEquals(4.0, it.x, 1e-12); assertEquals(3.0, it.y, 1e-12) }
            snap(d, -4.7, 2.2, 30.0).let { assertEquals(-5.0, it.x, 1e-12); assertEquals(2.0, it.y, 1e-12) }
        }
    }

    @Test
    fun hiddenLayersAreIgnored() {
        val d = sample()
        val axis = d.layers.first { it.name == "AXIS" }
        axis.visible = false
        val h = snap(d, 6010.0, 5008.0, 40.0)
        assertFalse("intersection of hidden grid lines must not snap", h.kind == Snapper.INTERSECTION && h.x == 6000.0 && h.y == 5000.0)
        axis.visible = true
        assertEquals(Snapper.INTERSECTION, snap(d, 6010.0, 5008.0, 40.0).kind)
    }

    @Test
    fun mirroredBlockGeometryIsExact() {
        val d = sample()
        // door block inserted at (2500, 4940) with Y scale -1: the 900 leaf points down to y = 4040
        val tip = snap(d, 2507.0, 4046.0, 40.0)
        assertEquals(Snapper.END, tip.kind)
        assertEquals(2500.0, tip.x, 1e-9); assertEquals(4040.0, tip.y, 1e-9)
        val hinge = snap(d, 2494.0, 4935.0, 20.0)
        assertEquals(900.0, dist(tip, hinge), 1e-9)
    }

    // ------------------------------------------------------------------ large coordinates

    @Test
    fun largeCoordinatesKeepFullPrecision() {
        val ox = 12_345_678.9
        val oy = 98_765_432.1
        val d = dxf(
            line(ox, oy, ox + 6000, oy) + line(ox + 6000, oy, ox + 6000, oy + 4500.125) +
                line(ox + 6000, oy + 4500.125, ox + 0.001, oy + 0.002),
        )
        assertTrue(d.model.exact)
        val a = snap(d, ox + 3, oy - 2, 10.0)
        val b = snap(d, ox + 6002, oy + 3, 10.0)
        val c = snap(d, ox + 5998, oy + 4502.0, 10.0)
        assertEquals(ox, a.x, eps); assertEquals(oy, a.y, eps)
        assertEquals(6000.0, dist(a, b), eps)
        assertEquals(4500.125, dist(b, c), eps)
        assertEquals(hypot(6000.0, 4500.125), dist(a, c), eps)
        // two end points one micron-scale apart stay distinguishable
        val near = snap(d, ox + 0.001, oy + 0.002, 0.0005)
        assertEquals(ox + 0.001, near.x, 1e-7); assertEquals(oy + 0.002, near.y, 1e-7)
    }

    @Test
    fun floatStorageAloneWouldNotBeEnough() {
        // documents why residuals exist: at 1e8 a Float steps in units of 8, so decimals are lost
        val v = 98_765_432.1
        assertTrue(Math.abs(v.toFloat().toDouble() - v) > 0.05)
        assertTrue(Math.abs(98_765_437.0f.toDouble() - 98_765_437.0) >= 3.0)
    }

    @Test
    fun transformedInsertAtLargeCoordinates() {
        val ix = 5_000_000.25
        val iy = -7_000_000.75
        val block = "0\nBLOCK\n8\n0\n2\nB1\n70\n0\n10\n0\n20\n0\n" + line(0.0, 0.0, 1000.0, 0.0) + "0\nENDBLK\n8\n0\n"
        val d = dxf("0\nINSERT\n8\n0\n2\nB1\n10\n$ix\n20\n$iy\n41\n2.5\n42\n2.5\n50\n30\n", block)
        val ex = ix + 2500 * cos(Math.toRadians(30.0))
        val ey = iy + 2500 * sin(Math.toRadians(30.0))
        val a = snap(d, ix + 1, iy + 1, 5.0)
        val b = snap(d, ex - 1, ey + 1, 5.0)
        assertEquals(ix, a.x, eps); assertEquals(iy, a.y, eps)
        assertEquals(ex, b.x, eps); assertEquals(ey, b.y, eps)
        assertEquals(2500.0, dist(a, b), eps)
        val mid = snap(d, (ix + ex) / 2, (iy + ey) / 2 + 0.5, 3.0)
        assertEquals(Snapper.MID, mid.kind)
        assertEquals(1250.0, dist(a, mid), eps)
    }

    @Test
    fun arcsAtLargeCoordinates() {
        val cx = 3_000_000.5
        val cy = 4_000_000.5
        val d = dxf(
            "0\nCIRCLE\n8\n0\n10\n$cx\n20\n$cy\n40\n750.25\n" +
                "0\nARC\n8\n0\n10\n${cx + 5000}\n20\n$cy\n40\n1000\n50\n0\n51\n90\n",
        )
        val centre = snap(d, cx + 2, cy - 3, 20.0)
        assertEquals(Snapper.CENTER, centre.kind)
        assertEquals(cx, centre.x, eps); assertEquals(cy, centre.y, eps)
        val q = snap(d, cx + 752, cy + 4, 20.0)
        assertEquals(Snapper.QUADRANT, q.kind)
        assertEquals(750.25, dist(centre, q), eps)
        val a0 = snap(d, cx + 6001, cy + 2, 10.0)
        val a1 = snap(d, cx + 5001, cy + 999, 10.0)
        assertEquals(Snapper.END, a0.kind); assertEquals(Snapper.END, a1.kind)
        assertEquals(hypot(1000.0, 1000.0), dist(a0, a1), eps)
        assertEquals(1, d.model.arcs.count { it.r == 750.25 })
    }

    @Test
    fun randomSegmentsSnapToTheirExactEndPoints() {
        val rnd = Random(20261214)
        val segs = ArrayList<DoubleArray>()
        val sb = StringBuilder()
        repeat(600) {
            val x = 2_000_000 + Math.round(rnd.nextDouble() * 4_000_000_000.0) / 1000.0
            val y = -9_000_000 + Math.round(rnd.nextDouble() * 4_000_000_000.0) / 1000.0
            val len = 50 + rnd.nextDouble() * 20000
            val ang = rnd.nextDouble() * Math.PI * 2
            val x2 = Math.round((x + len * cos(ang)) * 1000) / 1000.0
            val y2 = Math.round((y + len * sin(ang)) * 1000) / 1000.0
            segs.add(doubleArrayOf(x, y, x2, y2))
            sb.append(line(x, y, x2, y2))
        }
        val d = dxf(sb.toString())
        var checked = 0
        for (s in segs) {
            val a = snap(d, s[0] + 0.3, s[1] - 0.2, 2.0)
            val b = snap(d, s[2] - 0.2, s[3] + 0.3, 2.0)
            if (a.kind != Snapper.END || b.kind != Snapper.END) continue   // another segment happened to cross right there
            assertEquals(s[0], a.x, eps); assertEquals(s[1], a.y, eps)
            assertEquals(s[2], b.x, eps); assertEquals(s[3], b.y, eps)
            assertEquals(hypot(s[2] - s[0], s[3] - s[1]), dist(a, b), eps)
            checked++
        }
        assertTrue("only $checked of ${segs.size} segments were checked", checked > 550)
    }

    @Test
    fun hugeSpacesFallBackToFloatPrecision() {
        val sp = Space("big")
        val b = sp.batch(0, 0, 0)
        for (i in 0..EXACT_LIMIT) sp.seg(b, i.toDouble(), 0.0, i + 1.0, 1.0)
        sp.finish()
        assertFalse(sp.exact)
        assertNull(sp.batches[0].lo)
        assertEquals(EXACT_LIMIT + 1, sp.segmentCount)
    }

    // ------------------------------------------------------------------ formatting

    @Test
    fun numberFormatting() {
        assertEquals("6000", Units.num(6000.0, -1))
        assertEquals("6000", Units.num(5999.9996, -1))
        assertEquals("5999.999", Units.num(5999.9991, -1))
        assertEquals("0", Units.num(0.0004, -1))
        assertEquals("0", Units.num(-0.0001, -1))
        assertEquals("12.5", Units.num(12.5, -1))
        assertEquals("12.35", Units.num(12.3456, 2))
        assertEquals("12", Units.num(12.3456, 0))
        assertEquals("6000.000", Units.num(6000.0, 3))
        assertEquals("1234567.891", Units.num(1234567.8912, -1))
    }

    @Test
    fun lengthUnitsAndScale() {
        assertEquals("6000", Units.length(6000.0, 1.0, 0, 0, -1))
        assertEquals("600000", Units.length(6000.0, 100.0, 0, 0, -1))
        assertEquals("6000mm", Units.length(6000.0, 1.0, 0, 1, -1))
        assertEquals("6m", Units.length(6000.0, 1.0, 0, 2, -1))
        assertEquals("6.00m", Units.length(6000.0, 1.0, 0, 2, 2))
        assertEquals("6000mm", Units.length(6.0, 1.0, 1, 1, -1))       // drawing in metres
        assertEquals("254mm", Units.length(10.0, 1.0, 2, 1, -1))       // drawing in inches
        assertEquals("0.254m", Units.length(10.0, 1.0, 2, 2, -1))
        assertEquals("600m", Units.length(6000.0, 100.0, 0, 2, -1))    // 1:100 sheet drawn in mm
    }

    @Test
    fun areaUnitsAndScale() {
        assertEquals("24750000", Units.area(5500.0 * 4500.0, 1.0, 0, 0, -1))
        assertEquals("24.75m²", Units.area(5500.0 * 4500.0, 1.0, 0, 2, -1))
        assertEquals("24750000mm²", Units.area(5500.0 * 4500.0, 1.0, 0, 1, -1))
        assertEquals("247500m²", Units.area(5500.0 * 4500.0, 100.0, 0, 2, -1))
        assertEquals("6.452m²", Units.area(100.0 * 100.0, 1.0, 2, 2, -1))   // 100 in × 100 in
    }
}
