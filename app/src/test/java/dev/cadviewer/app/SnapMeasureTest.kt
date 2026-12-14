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

    // ------------------------------------------------------------------ grid reference lines

    private fun label(sp: Space, text: String, x: Double, y: Double, h: Double = 300.0) {
        sp.texts.add(dev.cadviewer.app.cad.TextItem(0, 0, x.toFloat(), y.toFloat(), h.toFloat(), 0f, listOf(text), 1, 2, 1f))
    }

    @Test
    fun gridLinesFromLabelsOnBothSides() {
        val sp = Space("m")
        for (i in 1..5) {
            label(sp, "X$i", (i - 1) * 6000.0, -1000.0); label(sp, "X$i", (i - 1) * 6000.0, 16000.0)
        }
        for (j in 1..4) label(sp, "Y$j", -1000.0, (j - 1) * 5000.0)
        label(sp, "X-RAY ROOM", 3000.0, 8000.0); label(sp, "6000", 3000.0, -500.0)   // not grid labels
        val g = dev.cadviewer.app.cad.GridLines.find(sp)
        val v = g.filter { it.vertical }
        val h = g.filter { !it.vertical }
        assertEquals(listOf("X1", "X2", "X3", "X4", "X5"), v.map { it.name })
        assertEquals(listOf(0.0, 6000.0, 12000.0, 18000.0, 24000.0), v.map { it.pos })
        for (l in v) {
            assertEquals(-1000.0, l.from, 1e-6); assertEquals(16000.0, l.to, 1e-6)
        }
        assertEquals(listOf("Y1", "Y2", "Y3", "Y4"), h.map { it.name })
        // Y labels sit on one side only: their lines reach across the X rows
        for (l in h) {
            assertEquals(-1000.0, l.from, 1e-6); assertEquals(24000.0, l.to, 1e-6)
        }
    }

    @Test
    fun separatePlansKeepSeparateGridLines() {
        val sp = Space("m")
        // two plans drawn side by side, each with its own X1..X3 on the same level
        for (i in 1..3) {
            label(sp, "X$i", (i - 1) * 5000.0, 0.0); label(sp, "X$i", 200000 + (i - 1) * 5000.0, 0.0)
        }
        val g = dev.cadviewer.app.cad.GridLines.find(sp)
        assertEquals(6, g.size)
        assertTrue(g.all { it.vertical && it.to - it.from <= 10000.0 + 1e-6 })
        assertEquals(2, g.count { it.name == "X1" })
        // each plan is its own group, with its own extent
        assertEquals(2, g.map { it.group }.distinct().size)
        val boxes = dev.cadviewer.app.cad.GridLines.boxes(g)
        assertEquals(2, boxes.size)
        assertTrue(boxes.all { it[2] - it[0] == 10000f })
        assertEquals(1, g.filter { it.pos < 100000 }.map { it.group }.distinct().size)
    }

    @Test
    fun xAndYLinesOfOnePlanShareAGroup() {
        val sp = Space("m")
        for (i in 1..5) {
            label(sp, "X$i", (i - 1) * 6000.0, -1000.0); label(sp, "X$i", (i - 1) * 6000.0, 16000.0)
        }
        for (j in 1..4) label(sp, "Y$j", -1000.0, (j - 1) * 5000.0)
        // a second plan far to the right
        for (i in 1..4) label(sp, "X$i", 500000 + (i - 1) * 6000.0, 0.0)
        for (j in 1..3) label(sp, "Y$j", 499000.0, 2000 + (j - 1) * 5000.0)
        val g = dev.cadviewer.app.cad.GridLines.find(sp)
        val near = g.filter { (if (it.vertical) it.pos else it.from) < 100000 }
        val far = g.filter { (if (it.vertical) it.pos else it.from) > 100000 }
        assertEquals(9, near.size); assertEquals(7, far.size)
        assertEquals(1, near.map { it.group }.distinct().size)
        assertEquals(1, far.map { it.group }.distinct().size)
        assertTrue(near[0].group != far[0].group)
        assertEquals(2, sp.apply { gridLines = g }.gridBoxes.size)
    }

    @Test
    fun loneLabelsAndOtherTextGiveNoGridLines() {
        val sp = Space("m")
        label(sp, "X1", 0.0, 0.0); label(sp, "Y1", 5000.0, 9000.0); label(sp, "XL-200", 100.0, 0.0); label(sp, "Y", 0.0, 300.0)
        assertTrue(dev.cadviewer.app.cad.GridLines.find(sp).isEmpty())
    }

    // ------------------------------------------------------------------ field-work tools

    @Test
    fun positionRelativeToGridLines() {
        val sp = Space("m")
        for (i in 1..5) {
            label(sp, "X$i", (i - 1) * 6000.0, -1000.0); label(sp, "X$i", (i - 1) * 6000.0, 16000.0)
        }
        for (j in 1..4) label(sp, "Y$j", -1000.0, (j - 1) * 5000.0)
        val g = dev.cadviewer.app.cad.GridLines.find(sp)
        // a point 1250 right of X2 and 800 above Y3
        val v = dev.cadviewer.app.cad.GridLocator.nearest(g, true, 7250.0, 10800.0)!!
        val h = dev.cadviewer.app.cad.GridLocator.nearest(g, false, 7250.0, 10800.0)!!
        assertEquals("X2", v.line.name); assertEquals(1250.0, v.offset, 1e-9)
        assertEquals("X3", v.other!!.name); assertEquals(-4750.0, v.otherOffset, 1e-9)
        assertEquals("Y3", h.line.name); assertEquals(800.0, h.offset, 1e-9)
        assertEquals("Y4", h.other!!.name); assertEquals(-4200.0, h.otherOffset, 1e-9)
        // left of the first line: nothing on the far side
        val edge = dev.cadviewer.app.cad.GridLocator.nearest(g, true, -300.0, 5000.0)!!
        assertEquals("X1", edge.line.name); assertEquals(-300.0, edge.offset, 1e-9); assertNull(edge.other)
        assertNull(dev.cadviewer.app.cad.GridLocator.nearest(emptyList(), true, 0.0, 0.0))
    }

    @Test
    fun gridPositionPrefersThePlanThePointIsIn() {
        val sp = Space("m")
        for (i in 1..3) {
            label(sp, "X$i", (i - 1) * 5000.0, 0.0); label(sp, "X$i", (i - 1) * 5000.0, 20000.0)
            label(sp, "X$i", 3000 + (i - 1) * 5000.0, 100000.0); label(sp, "X$i", 3000 + (i - 1) * 5000.0, 120000.0)
        }
        val g = dev.cadviewer.app.cad.GridLines.find(sp)
        // x = 3100 is right on the upper plan's X1, but the point lies inside the lower plan
        val v = dev.cadviewer.app.cad.GridLocator.nearest(g, true, 3100.0, 10000.0)!!
        assertEquals("X2", v.line.name); assertEquals(-1900.0, v.offset, 1e-9)
    }

    @Test
    fun trayLabelsAreParsedAndGrouped() {
        val t = dev.cadviewer.app.cad.TrayLabels
        t.parse("LV-4 TRAY 1000W FL.4500")!!.let { assertEquals("LV-4 TRAY", it.name); assertEquals(1000, it.width); assertEquals(4500, it.level); assertEquals("", it.note) }
        t.parse("LV-10 TRAY 1000W FL.5200(PH-2)")!!.let { assertEquals(5200, it.level); assertEquals("(PH-2)", it.note) }
        t.parse("CONT. TRAY 300W FL.3600")!!.let { assertEquals("CONT. TRAY", it.name); assertEquals(300, it.width) }
        t.parse("LV-11 1000W FL.+11650(PH-2)")!!.let { assertEquals("LV-11", it.name); assertEquals(11650, it.level) }
        t.parse("MV-EMCY DUCT 300W FL.9300")!!.let { assertEquals("MV-EMCY DUCT", it.name) }
        t.parse("grdg tray 600w fl.6,300")!!.let { assertEquals(600, it.width); assertEquals(6300, it.level) }
        for (s in listOf("6/10kV FCV 1Cx400sq", "발판 FL.3,800", "(LV-10) 200x1100, BOO.FL+5,150", "1,100", "앙카작업", "LV-4 TRAY")) assertNull(s, t.parse(s))

        val sp = Space("m")
        label(sp, "LV-10 TRAY 1000W FL.5200", 0.0, 0.0); label(sp, "LV-4 TRAY 1000W FL.4500", 10.0, 0.0)
        label(sp, "LV-4 TRAY 1000W FL.4500", 20.0, 0.0); label(sp, "LV-4 TRAY 600W FL.4500", 30.0, 0.0); label(sp, "일반 문자", 40.0, 0.0)
        val found = t.find(sp.texts)
        assertEquals(listOf("LV-4 TRAY 600W FL.4500", "LV-4 TRAY 1000W FL.4500", "LV-10 TRAY 1000W FL.5200"), found.map { it.title })
        assertEquals(listOf(1, 2, 1), found.map { it.items.size })
    }

    @Test
    fun equalSpacingMarksFollowThePath() {
        val p = dev.cadviewer.app.cad.Pitch
        // 4000 along X, then 2500 up: total 6500
        val path = doubleArrayOf(0.0, 0.0, 4000.0, 0.0, 4000.0, 2500.0)
        assertEquals(6500.0, p.length(path), 1e-9)
        val m = p.marks(path, 1500.0)
        assertEquals(5, m.size / 2)                       // at 0, 1500, 3000, 4500, 6000
        assertEquals(listOf(0.0, 0.0, 1500.0, 0.0, 3000.0, 0.0, 4000.0, 500.0, 4000.0, 2000.0), m.toList())
        // a spacing that divides the length exactly ends on the last point
        val exact = p.marks(doubleArrayOf(0.0, 0.0, 6000.0, 0.0), 1500.0)
        assertEquals(5, exact.size / 2); assertEquals(6000.0, exact[8], 1e-9)
        assertEquals(0, p.marks(path, 0.0).size)
        assertEquals(1, p.marks(path, 10000.0).size / 2)
    }

    @Test
    fun blockUsesAreCountedByDisplayName() {
        val block = "0\nBLOCK\n8\n0\n2\nXREF-A\$0\$ANCHOR6\n70\n0\n10\n0\n20\n0\n" + line(0.0, 0.0, 10.0, 0.0) + "0\nENDBLK\n8\n0\n" +
            "0\nBLOCK\n8\n0\n2\nHANGER SET\n70\n0\n10\n0\n20\n0\n" +
            "0\nINSERT\n8\n0\n2\nXREF-A\$0\$ANCHOR6\n10\n0\n20\n0\n0\nINSERT\n8\n0\n2\nXREF-A\$0\$ANCHOR6\n10\n50\n20\n0\n" + "0\nENDBLK\n8\n0\n"
        val d = dxf((0 until 3).joinToString("") { "0\nINSERT\n8\n0\n2\nHANGER SET\n10\n${it * 1000}\n20\n0\n" } +
            "0\nINSERT\n8\n0\n2\nXREF-A\$0\$ANCHOR6\n10\n9000\n20\n0\n", block)
        val st = d.model.blockStats
        assertEquals(3, st["HANGER SET"]!!.count)
        assertEquals(7, st["ANCHOR6"]!!.count)            // two per hanger set, plus one on its own
        assertEquals(3, st["HANGER SET"]!!.positions.size / 2)
    }

    @Test
    fun trayFittingNamesAreRecognised() {
        val f = dev.cadviewer.app.cad.Fittings
        for (n in listOf("300wx100h_90d_ve_out", "1000w_900w_X100h_ht", "900Wx100H_30D_VE", "HI_300Wx100H_HT", "600w_300w_x100h_red_left")) assertTrue(n, f.isFitting(n))
        for (n in listOf("TRAY HANGER", "ANCHOR6", "Grid - 01 Head", "100H45", "CHAIR")) assertFalse(n, f.isFitting(n))
        assertEquals("수직 엘보", f.kind("300wx100h_90d_ve_out"))
        assertEquals("수평 티", f.kind("1000w_900w_X100h_ht"))
        assertEquals("수평 엘보", f.kind("600wx100h_90d_he"))
        assertEquals("레듀서", f.kind("600w_300w_x100h_red_left"))
        assertEquals("엘보", f.kind("300wx100h_90d_r450"))
        assertNull(f.kind("300wx100h"))
    }

    @Test
    fun cutPlanUsesWholeBarsThenPacksOffcuts() {
        val c = dev.cadviewer.app.cad.CutPlan
        // 7,400 and 4,100 from 3,000 stock: 2 + 1 whole bars, pieces 1,400 and 1,100 share one bar
        val r = c.plan(listOf(7400.0, 4100.0), 3000.0)
        assertEquals(3, r.fullBars)
        assertEquals(1, r.cutBars.size)
        assertEquals(listOf(1400.0, 1100.0), r.cutBars[0].pieces)
        assertEquals(500.0, r.cutBars[0].rest, 1e-9)
        assertEquals(4, r.bars); assertEquals(11500.0, r.total, 1e-9); assertEquals(500.0, r.waste, 1e-9)
        // exact multiples need no cutting
        val exact = c.plan(listOf(6000.0, 3000.0), 3000.0)
        assertEquals(3, exact.fullBars); assertTrue(exact.cutBars.isEmpty())
        // pieces that cannot share a bar each take their own
        val two = c.plan(listOf(2000.0, 1800.0, 900.0), 3000.0)
        assertEquals(0, two.fullBars); assertEquals(2, two.cutBars.size)
        assertEquals(listOf(2000.0, 900.0), two.cutBars[0].pieces); assertEquals(listOf(1800.0), two.cutBars[1].pieces)
        assertEquals(0, c.plan(emptyList(), 3000.0).bars)
        assertEquals(0, c.plan(listOf(500.0), 0.0).bars)
    }

    @Test
    fun adviceExplainsCommonDrawingContent() {
        val a = dev.cadviewer.app.cad.Advisor
        a.text("LV-4 TRAY 1000W FL.4500")!!.let { assertTrue(it, it.contains("저압") && it.contains("1,000") && it.contains("4,500")) }
        a.text("MV-EMCY DUCT 300W FL.9300")!!.let { assertTrue(it, it.contains("고압") && it.contains("덕트")) }
        assertTrue(a.text("X12")!!.contains("기준선"))
        a.text("6/10kV FCV 1Cx400sq")!!.let { assertTrue(it, it.contains("6/10") && it.contains("400") && it.contains("1심")) }
        assertTrue(a.text("보 앙카작업")!!.contains("앙카"))
        assertTrue(a.text("3단")!!.contains("3개 층"))
        assertTrue(a.text("6500")!!.contains("치수"))
        assertNull(a.text("이 동 석"))
        assertTrue(a.layer("Y1_PH-1 PLAN 2층 케이블 트레이\$0\$[전기]TRAY_LV11").let { it.contains("[전기]TRAY_LV11") && it.contains("저압") && it.contains("트레이") })
        assertTrue(a.layer("Y1_PH2 2F PLAN|Y1_PIPE_PH1").contains("배관"))
        assertTrue(a.layer("XYZ-123").contains("알 수 없습니다"))
        assertEquals("통신(TEL)", a.system("TEL HI-TEC"))
        assertNull(a.system("HI-TEC"))
        assertEquals("은", a.josa("서포트선", "은", "는")); assertEquals("는", a.josa("LV-4 TRAY", "은", "는"))
        assertEquals("는", a.josa("X2", "은", "는")); assertEquals("은", a.josa("X3", "은", "는"))
        assertEquals("를", a.josa("케이블 트레이", "을", "를")); assertEquals("을", a.josa("벽", "을", "를"))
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

    @Test
    fun materialsFallIntoCategories() {
        val m = dev.cadviewer.app.cad.Materials
        assertEquals("엘보", m.category("300wx100h_90d_ve_out"))
        assertEquals("엘보", m.category("300wx100h_90d_r450"))
        assertEquals(m.ODD, m.category("1000w_900w_X100h_ht"))
        assertEquals("티", m.category("300wx100h_ht"))
        assertEquals("티", m.category("1000wx100h_vt-"))
        assertEquals("크로스", m.category("1000w_600w_x100h_hcross"))
        assertEquals("크로스", m.category("1000wx100h_hcross"))
        assertEquals("엘보", m.category("1000wx100h_vie"))
        assertEquals("엘보", m.category("1000wx100h_voe"))
        assertEquals(m.ODD, m.category("1000w_300w_x100h_red_left"))
        val f = dev.cadviewer.app.cad.Fittings
        assertEquals(listOf(1000, 300), f.widths("1000w_300w_x100h_red_left"))
        assertTrue(f.isOdd("1000w_900w_X100h_ht")); assertTrue(!f.isOdd("300wx100h_ht")); assertTrue(f.isCross("1000wx100h_hcross"))
        assertEquals("이형 수평 티", f.label("1000w_900w_X100h_ht")); assertEquals("레듀서", f.label("1000w_300w_x100h_red_left"))
        assertEquals("수평 엘보", f.label("300wx100h_90d_he"))
        assertEquals("트레이", m.category("1000wx100h"))
        assertEquals("트레이", m.category("트레이 W600"))
        assertEquals("행거·서포트", m.category("TRAY HANGER"))
        assertEquals("앙카·볼트", m.category("ANCHOR6"))
        assertEquals("찬넬", m.category("C찬넬 41x41"))
        assertEquals("조인트", m.category("JOINT PLATE"))
        assertEquals("기타", m.category("A_C12345"))
        assertTrue(m.ORDER.containsAll(listOf("트레이", "찬넬", "엘보", "조인트")))
    }

    @Test
    fun inkPlanGroupsAnchorsIntoLinesFromTheGrid() {
        val plan = dev.cadviewer.app.cad.InkPlan
        fun gl(name: String, vertical: Boolean, pos: Double) = dev.cadviewer.app.cad.GridLine(name, vertical, pos, 0.0, 30000.0)
        val g = listOf(gl("X1", true, 0.0), gl("X2", true, 8000.0), gl("X3", true, 16000.0), gl("Y1", false, 0.0), gl("Y2", false, 6000.0))
        val fmt = { v: Double -> Math.round(v).toString() }
        // four anchors on a line 600 above Y2, and two more straight below the last one
        val pts = doubleArrayOf(500.0, 6600.0, 2000.0, 6600.0, 3500.0, 6600.0, 8500.0, 6600.0, 8500.0, 4000.0, 8500.0, 2500.0)
        val rows = plan.build(pts, g)
        assertEquals(2, rows.size)
        val h = rows.first { !it.vertical }
        val v = rows.first { it.vertical }
        assertEquals(4, h.count); assertEquals(2, v.count)
        assertEquals("Y2에서 바깥쪽으로 600 띄운 가로선", plan.title(h, fmt))
        assertEquals(listOf("X1에서 X2 쪽으로: 500, 2000, 3500", "X2에서 X3 쪽으로: 500"), plan.marks(h, g, fmt))
        assertEquals("X2에서 X3 쪽으로 500 띄운 세로선", plan.title(v, fmt))
        assertEquals(listOf("X1 500, Y2 600", "X1 2000, Y2 600", "X1 3500, Y2 600", "X2 500, Y2 600"), plan.labels(h, g, fmt))
        assertEquals(listOf("X2 500, Y1 2500", "X2 500, Y1 4000"), plan.labels(v, g, fmt))
        assertTrue(!plan.isAnchor("BALANCE")); assertTrue(!plan.isAnchor("ENTRANCE"))
        assertTrue(plan.isAnchor("수직 행거")); assertTrue(plan.isAnchor("수직행거_A")); assertTrue(!plan.isAnchor("00.CABLE TRAY HANGER"))
        assertEquals(listOf("Y1에서 Y2 쪽으로: 2500, 4000"), plan.marks(v, g, fmt))
        // anchors on a reference line itself
        val on = plan.build(doubleArrayOf(1000.0, 6000.0, 8000.0, 6000.0), g)
        assertEquals(1, on.size)
        assertEquals("Y2 선 위 (가로선)", plan.title(on[0], fmt))
        assertEquals(listOf("X1에서 X2 쪽으로: 1000", "X2 선 위"), plan.marks(on[0], g, fmt))
        assertTrue(plan.isAnchor("ANCHOR6")); assertTrue(plan.isAnchor("M12 앙카")); assertTrue(!plan.isAnchor("TRAY HANGER"))
        assertTrue(plan.build(pts, emptyList()).isEmpty())
        // a symbol far outside the gridded plan (a detail view) is left out, not measured from a distant grid
        val far = doubleArrayOf(500.0, 6600.0, 2000.0, 6600.0, 500000.0, 6600.0, 3000.0, 900000.0)
        assertEquals(2, plan.outside(far, g))
        assertEquals(2, plan.build(far, g).sumOf { it.count })
    }

    @Test
    fun adviceTextBreaksIntoLines() {
        val a = dev.cadviewer.app.cad.Advisor
        assertEquals("첫 문장입니다.\n둘째 문장입니다.\n\n레이어 설명입니다.", a.wrap("첫 문장입니다. 둘째 문장입니다.\n레이어 설명입니다."))
        // numbers and labels with dots stay together
        assertEquals("높이는 FL.4500 이고 폭은 1.5 m 입니다.", a.wrap("높이는 FL.4500 이고 폭은 1.5 m 입니다."))
        assertEquals("이미\n\n나뉜 글", a.wrap("이미\n\n나뉜 글"))
        assertTrue(a.isChannelWork("수직 찬넬 41x41")); assertTrue(a.isChannelWork("그네 작업")); assertTrue(a.isChannelWork("C-CHANNEL"))
        assertTrue(!a.isChannelWork("LV-4 TRAY 1000W FL.4500")); assertTrue(!a.isChannelWork(null))
        assertEquals(8, a.CHANNEL_FITTINGS.size)
        assertTrue(a.channelChart().contains("17  8HOLE 양방향  106×49×6T"))
    }

    @Test
    fun threadedRodIsItsOwnMaterial() {
        val r = dev.cadviewer.app.cad.Rods
        val m = dev.cadviewer.app.cad.Materials
        assertTrue(r.isRod("전산볼트 M10")); assertTrue(r.isRod("THREADED ROD 3/8")); assertTrue(r.isRod("M10 ROD")); assertTrue(!r.isRod("ELECTRODE")); assertTrue(!r.isRod("ANCHOR BOLT"))
        assertEquals(m.ROD, m.category("전산볼트 M10")); assertEquals("앙카·볼트", m.category("HEX BOLT"))
        assertTrue(m.ORDER.contains(m.ROD))
        assertTrue(dev.cadviewer.app.cad.InkPlan.isAnchor("전산볼트 M10"))
        // 700 long from 3000 stock: 4 per bar, 30 rods need 8 bars, 3000 left over
        val p = r.plan(700.0, 30, 3000.0)!!
        assertEquals(4, p.perBar); assertEquals(8, p.bars); assertEquals(3000.0, p.rest, 1e-9)
        assertEquals(3, r.plan(1000.0, 7, 3000.0)!!.bars)
        assertTrue(r.plan(3500.0, 2, 3000.0) == null)
        assertTrue(dev.cadviewer.app.cad.Advisor.text("전산볼트 M10")!!.contains("전산볼트"))
    }

    @Test
    fun intersectionLabelsGiveBothLines() {
        val sp = Space("m")
        // a 4 x 3 grid labelled only at the crossings, plus a second copy of the plan far to the right
        for (ox in doubleArrayOf(0.0, 400000.0)) for (i in 1..4) for (j in 1..3) label(sp, "X$i/Y$j", ox + (i - 1) * 6000.0, (j - 1) * 5000.0)
        val g = dev.cadviewer.app.cad.GridLines.find(sp)
        assertEquals(14, g.size)                       // (4 + 3) lines in each plan
        val x2 = g.filter { it.name == "X2" }.sortedBy { it.pos }
        assertEquals(2, x2.size); assertTrue(x2.all { it.vertical })
        assertEquals(6000.0, x2[0].pos, 1.0); assertEquals(406000.0, x2[1].pos, 1.0)
        assertEquals(-2500.0, x2[0].from, 1.0); assertEquals(12500.0, x2[0].to, 1.0)
        val y3 = g.filter { it.name == "Y3" }
        assertTrue(y3.all { !it.vertical && Math.abs(it.pos - 10000.0) < 1.0 })
        assertEquals(2, g.map { it.group }.distinct().size)
        // the same name written three times down a column is one line labelled again, not three lines
        val rep = Space("m")
        for (i in 1..4) for (y in doubleArrayOf(-9000.0, 1000.0, 9000.0)) label(rep, "Y$i", (i - 1) * 6000.0, y)
        val rg = dev.cadviewer.app.cad.GridLines.find(rep)
        assertEquals(4, rg.size); assertTrue(rg.all { it.vertical })
        // the same with text so tall that neighbouring columns fall within the level tolerance
        val tall = Space("m")
        for (i in 1..8) for (y in doubleArrayOf(-90000.0, 1000.0, 65000.0)) label(tall, "Y$i", (i - 1) * 6500.0, y, 6000.0)
        val tg = dev.cadviewer.app.cad.GridLines.find(tall)
        assertTrue(tg.isNotEmpty()); assertTrue(tg.all { it.vertical })
        // an anchor is measured in its own plan
        val rows = dev.cadviewer.app.cad.InkPlan.build(doubleArrayOf(407500.0, 5600.0, 409000.0, 5600.0), g)
        assertEquals(1, rows.size)
        assertEquals("Y2에서 Y3 쪽으로 600 띄운 가로선", dev.cadviewer.app.cad.InkPlan.title(rows[0]) { Math.round(it).toString() })
        assertEquals(listOf("X2에서 X3 쪽으로: 1500, 3000"), dev.cadviewer.app.cad.InkPlan.marks(rows[0], g) { Math.round(it).toString() })
    }
}
