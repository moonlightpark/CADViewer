package dev.cadviewer.app.cad

/** Colour sentinel: "foreground" (ACI 7) — white on a dark background, black on a light one. */
const val COLOR_FG = 0x00000007

class Layer(val name: String, val color: Int, val lw: Int, val initiallyVisible: Boolean, val highlight: Boolean = false) {
    @Volatile
    var visible: Boolean = initiallyVisible
}

/** Line segments sharing layer, colour and lineweight: x1,y1,x2,y2 quadruples relative to the space origin. */
class Batch(val layer: Int, val color: Int, val lw: Int, val hl: Boolean = false) {
    var pts = FloatArray(64)

    /**
     * Residuals left over after rounding each coordinate to Float (value = pts[i] + lo[i]).
     * Rendering only needs [pts]; snapping and measuring add [lo] back so results stay exact
     * even when coordinates are large. Null when the space is too big to afford it.
     */
    var lo: FloatArray? = FloatArray(64)
    var n = 0
    var minX = Float.MAX_VALUE
    var minY = Float.MAX_VALUE
    var maxX = -Float.MAX_VALUE
    var maxY = -Float.MAX_VALUE

    /** Exact coordinate at index [i] of [pts], relative to the space origin. */
    fun exact(i: Int): Double {
        val l = lo
        return if (l != null) pts[i].toDouble() + l[i] else pts[i].toDouble()
    }

    fun addExact(x1: Double, y1: Double, x2: Double, y2: Double) {
        val fx1 = x1.toFloat()
        val fy1 = y1.toFloat()
        val fx2 = x2.toFloat()
        val fy2 = y2.toFloat()
        val at = n
        add(fx1, fy1, fx2, fy2)
        var l = lo ?: return
        if (at + 4 > l.size) {
            l = l.copyOf(pts.size); lo = l
        }
        l[at] = (x1 - fx1).toFloat(); l[at + 1] = (y1 - fy1).toFloat()
        l[at + 2] = (x2 - fx2).toFloat(); l[at + 3] = (y2 - fy2).toFloat()
    }

    fun add(x1: Float, y1: Float, x2: Float, y2: Float) {
        if (n + 4 > pts.size) pts = pts.copyOf(pts.size * 2)
        pts[n] = x1; pts[n + 1] = y1; pts[n + 2] = x2; pts[n + 3] = y2
        n += 4
        if (x1 < minX) minX = x1
        if (x2 < minX) minX = x2
        if (x1 > maxX) maxX = x1
        if (x2 > maxX) maxX = x2
        if (y1 < minY) minY = y1
        if (y2 < minY) minY = y2
        if (y1 > maxY) maxY = y1
        if (y2 > maxY) maxY = y2
    }
}

/** Filled region (SOLID or HATCH); loops are x,y pairs, combined with even-odd fill. */
class Fill(val layer: Int, val color: Int, val loops: Array<FloatArray>, val alpha: Int, val hl: Boolean = false) {
    var minX = Float.MAX_VALUE
    var minY = Float.MAX_VALUE
    var maxX = -Float.MAX_VALUE
    var maxY = -Float.MAX_VALUE

    init {
        for (l in loops) {
            var i = 0
            while (i + 1 < l.size) {
                if (l[i] < minX) minX = l[i]
                if (l[i] > maxX) maxX = l[i]
                if (l[i + 1] < minY) minY = l[i + 1]
                if (l[i + 1] > maxY) maxY = l[i + 1]
                i += 2
            }
        }
    }
}

class TextItem(
    val layer: Int,
    val color: Int,
    val x: Float,
    val y: Float,
    val h: Float,
    /** degrees, counter-clockwise */
    val rot: Float,
    val lines: List<String>,
    /** 0 left, 1 centre, 2 right */
    val hAlign: Int,
    /** 0 baseline, 1 bottom, 2 middle, 3 top */
    val vAlign: Int,
    val widthFactor: Float,
    /** matched a highlight keyword (by its own content or the block it came from) */
    val hl: Boolean = false,
) {
    val maxLen: Int = lines.maxOfOrNull { it.length } ?: 0
    val text: String get() = lines.joinToString(" ")
}

/** Circular arc kept for the arc-length and radius tools. Angles in radians, sweep is signed. */
class ArcInfo(val layer: Int, val color: Int, val lw: Int, val cx: Double, val cy: Double, val r: Double, val a0: Double, val sweep: Double, val hl: Boolean = false)

/** Paper-space viewport showing model space. Paper coords are relative to the paper space origin. */
class ViewportRef(
    val pcx: Float, val pcy: Float, val pw: Float, val ph: Float,
    /** absolute model coordinates of the view centre */
    val mcx: Double, val mcy: Double,
    val scale: Double,
)

class Space(val name: String) {
    var ox = 0.0
    var oy = 0.0
    private var hasOrigin = false

    val batches = ArrayList<Batch>()
    private val batchMap = HashMap<Long, Batch>()
    private var lastKey = Long.MIN_VALUE
    private var lastBatch: Batch? = null

    val fills = ArrayList<Fill>()
    val texts = ArrayList<TextItem>()
    val arcs = ArrayList<ArcInfo>()
    val viewports = ArrayList<ViewportRef>()

    /** reference lines derived from X/Y grid labels, ordered by position within each direction */
    var gridLines: List<GridLine> = emptyList()
        set(v) {
            field = v; gridBoxes = GridLines.boxes(v)
        }

    /** extent of each plan's grid (see [GridLine.group]): minX, minY, maxX, maxY */
    var gridBoxes: Array<FloatArray> = emptyArray()
        private set

    /** use counts of named blocks (symbols such as hangers, anchors, brackets), keyed by display name */
    val blockStats = HashMap<String, BlockStat>()

    var minX = Float.MAX_VALUE
    var minY = Float.MAX_VALUE
    var maxX = -Float.MAX_VALUE
    var maxY = -Float.MAX_VALUE
    var segmentCount = 0L

    val isEmpty: Boolean get() = minX > maxX

    fun origin(x: Double, y: Double) {
        if (!hasOrigin && x.isFinite() && y.isFinite()) {
            ox = x; oy = y; hasOrigin = true
        }
    }

    fun rx(x: Double): Float = (x - ox).toFloat()
    fun ry(y: Double): Float = (y - oy).toFloat()

    fun batch(layer: Int, color: Int, lw: Int, hl: Boolean = false): Batch {
        val key = (layer.toLong() shl 40) or ((color.toLong() and 0xFFFFFFFFL) shl 8) or (lw.coerceIn(0, 255).toLong()) or (if (hl) 1L shl 62 else 0L)
        if (key == lastKey && lastBatch!!.n < BATCH_FLOATS) return lastBatch!!
        var b = batchMap[key]
        // A full batch is closed and a fresh one started. Capping the size keeps array growth cheap:
        // a single multi-million-segment array would need a copy as large as itself every time it grew.
        if (b == null || b.n >= BATCH_FLOATS) {
            b = Batch(layer, color, lw, hl)
            if (!exact) b.lo = null
            batchMap[key] = b
            batches.add(b)
        }
        lastKey = key; lastBatch = b
        return b
    }

    fun seg(b: Batch, x1: Double, y1: Double, x2: Double, y2: Double) {
        if (!(x1.isFinite() && y1.isFinite() && x2.isFinite() && y2.isFinite())) return
        origin(x1, y1)
        val t = if (b.n >= BATCH_FLOATS) batch(b.layer, b.color, b.lw, b.hl) else b
        t.addExact(x1 - ox, y1 - oy, x2 - ox, y2 - oy)
        segmentCount++
        if (exact && segmentCount > EXACT_LIMIT) {
            // too many segments to keep residuals in memory: fall back to Float precision
            exact = false
            for (bt in batches) bt.lo = null
        }
        grow(rx(x1), ry(y1)); grow(rx(x2), ry(y2))
    }

    /** False when residuals were dropped and snapped coordinates are only Float-accurate. */
    var exact = true
        private set

    fun grow(x: Float, y: Float) {
        if (x < minX) minX = x
        if (x > maxX) maxX = x
        if (y < minY) minY = y
        if (y > maxY) maxY = y
    }

    fun finish() {
        batchMap.clear(); lastBatch = null; lastKey = Long.MIN_VALUE
        for (b in batches) {
            if (b.pts.size > b.n) b.pts = b.pts.copyOf(b.n)
            b.lo?.let { if (it.size != b.n) b.lo = it.copyOf(b.n) }
        }
        batches.sortBy { it.layer }
        arcs.sortWith(compareBy({ it.layer }, { it.color }, { it.lw }))
        segmentCount += arcs.size * 16L
    }
}

/** Segment coordinates per batch (four floats per segment) before a new batch is started. */
const val BATCH_FLOATS = 1 shl 20

/** Above this many segments a space stops storing exact residuals (about 16 bytes per segment). */
const val EXACT_LIMIT = 3_000_000L

class Drawing {
    val layers = ArrayList<Layer>()
    val spaces = ArrayList<Space>()
    /** DXF $INSUNITS: 1 in, 2 ft, 4 mm, 5 cm, 6 m; 0 unspecified */
    var insUnits = 0
    var version = ""
    var entityCount = 0
    /** how many layers, block definitions and texts matched a highlight keyword */
    var hlLayers = 0
    var hlBlocks = 0
    var hlTexts = 0
    /** names of the block definitions that matched, for the drawing-info screen and diagnostics */
    val hlBlockNames = ArrayList<String>()
    val model: Space get() = spaces[0]
}

object Aci {
    private val table = IntArray(256)

    init {
        val base = intArrayOf(0x000000, 0xFF0000, 0xFFFF00, 0x00FF00, 0x00FFFF, 0x0000FF, 0xFF00FF, 0xFFFFFF, 0x808080, 0xC0C0C0)
        for (i in 0..9) table[i] = base[i]
        val vals = doubleArrayOf(1.0, 0.8, 0.6, 0.5, 0.3)
        for (i in 10..249) {
            val hue = ((i - 10) / 10) * 15.0
            val j = i % 10
            val v = vals[j / 2]
            val s = if (j % 2 == 0) 1.0 else 0.5
            table[i] = hsv(hue, s, v)
        }
        val grays = intArrayOf(0x33, 0x50, 0x69, 0x82, 0xBE, 0xFF)
        for (i in 250..255) {
            val g = grays[i - 250]
            table[i] = (g shl 16) or (g shl 8) or g
        }
    }

    private fun hsv(h: Double, s: Double, v: Double): Int {
        val c = v * s
        val hp = h / 60.0
        val x = c * (1 - Math.abs(hp % 2 - 1))
        val (r, g, b) = when (hp.toInt()) {
            0 -> Triple(c, x, 0.0)
            1 -> Triple(x, c, 0.0)
            2 -> Triple(0.0, c, x)
            3 -> Triple(0.0, x, c)
            4 -> Triple(x, 0.0, c)
            else -> Triple(c, 0.0, x)
        }
        val m = v - c
        fun ch(d: Double) = ((d + m) * 255.0 + 0.5).toInt().coerceIn(0, 255)
        return (ch(r) shl 16) or (ch(g) shl 8) or ch(b)
    }

    /** ARGB for an AutoCAD colour index; index 7 (and anything out of range) is the adaptive foreground. */
    fun argb(index: Int): Int {
        if (index == 7 || index <= 0 || index > 255) return COLOR_FG
        return 0xFF000000.toInt() or table[index]
    }
}
