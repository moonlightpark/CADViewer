package dev.cadviewer.app.cad

import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.nio.charset.Charset
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

class DxfException(message: String) : Exception(message)

/** ASCII DXF reader that flattens blocks into per-space display lists. */
class DxfParser private constructor() {

    private class Ent(val type: Int) {
        var layer = 0
        var color = 256
        var trueColor = -1
        var lw = -1
        var paper = false
        var layout: String? = null
        var d: DoubleArray = EMPTY
        var s: String? = null
        var i1 = 0
        var i2 = 0
        var sub: ArrayList<Ent>? = null
        var loops: ArrayList<DoubleArray>? = null
    }

    private class Block(val name: String, val bx: Double, val by: Double, val hl: Boolean) {
        /** name without the source-file prefix that bound external references carry; null for anonymous blocks */
        val display: String? = if (name.startsWith("*")) null else name.substringAfterLast("\$0\$").substringAfterLast('|').trim()

        val ents = ArrayList<Ent>()
    }

    /** x' = a·x + c·y + e, y' = b·x + d·y + f */
    private class Xf(val a: Double, val b: Double, val c: Double, val d: Double, val e: Double, val f: Double) {
        fun x(px: Double, py: Double) = a * px + c * py + e
        fun y(px: Double, py: Double) = b * px + d * py + f
        fun mul(o: Xf) = Xf(
            a * o.a + c * o.b, b * o.a + d * o.b,
            a * o.c + c * o.d, b * o.c + d * o.d,
            a * o.e + c * o.f + e, b * o.e + d * o.f + f,
        )
        val sx = hypot(a, b)
        val sy = hypot(c, d)
        val det = a * d - b * c
        val rotDeg = Math.toDegrees(atan2(b, a))
        val uniform = abs(sx - sy) <= 1e-6 * max(sx, sy) && abs(a * c + b * d) <= 1e-6 * sx * sy
    }

    private val drawing = Drawing()
    private val layerIndex = HashMap<String, Int>()
    private val blocks = HashMap<String, Block>()
    private val model = Space("Model")
    private var modelCount = 0
    private var cancel: () -> Boolean = { false }
    private var pairs = 0
    private var keywords: List<String> = emptyList()

    /**
     * Layer and block names from bound external references look like "source file$0$name" (or "file|name"
     * while still attached). Only the name itself is matched: otherwise every layer that came from a file
     * called "… cable tray plan" would count as tray content, including its backgrounds and title texts.
     */
    private fun matchesName(name: String) = matches(name.substringAfterLast("\$0\$").substringAfterLast('|'))

    /** True when [s] contains one of the highlight keywords, ignoring case. */
    private fun matches(s: String): Boolean {
        if (keywords.isEmpty() || s.isEmpty()) return false
        val u = s.uppercase()
        for (k in keywords) if (u.contains(k)) return true
        return false
    }
    private val paperEnts = ArrayList<Ent>()
    private val blockRecordByHandle = HashMap<String, String>()
    private val layoutByBlock = HashMap<String, Pair<String, Int>>()

    private lateinit var br: BufferedReader
    private var code = 0
    private var value = ""
    private var eof = false

    private var gc = IntArray(256)
    private var gv = arrayOfNulls<String>(256)
    private var gn = 0

    // ---------------------------------------------------------------- reading

    private fun next(): Boolean {
        val c = br.readLine()
        val v = if (c != null) br.readLine() else null
        if (c == null || v == null) {
            eof = true; code = 0; value = "EOF"
            return false
        }
        if ((++pairs and 0x3FFFF) == 0 && cancel()) throw DxfException("취소됨")
        code = c.trim().toIntOrNull() ?: -1
        var s = if (code == 1 || code == 3) v.trimEnd('\r', '\n') else v.trim()
        if (s.indexOf("\\U+") >= 0) s = TextCodec.unicodeEscapes(s)
        value = s
        return true
    }

    /** Buffers the groups that follow the current 0-pair; leaves the reader on the next 0-pair. */
    private fun readGroups() {
        gn = 0
        while (next() && code != 0) {
            if (gn == gc.size) {
                gc = gc.copyOf(gn * 2); gv = gv.copyOf(gn * 2)
            }
            gc[gn] = code; gv[gn] = value; gn++
        }
    }

    private fun gs(c: Int): String? {
        for (i in 0 until gn) if (gc[i] == c) return gv[i]
        return null
    }

    private fun gd(c: Int, def: Double = 0.0): Double {
        for (i in 0 until gn) if (gc[i] == c) return num(gv[i])
        return def
    }

    private fun gi(c: Int, def: Int = 0): Int {
        for (i in 0 until gn) if (gc[i] == c) return int(gv[i], def)
        return def
    }

    private fun has(c: Int): Boolean {
        for (i in 0 until gn) if (gc[i] == c) return true
        return false
    }

    private fun num(s: String?): Double {
        val v = s?.toDoubleOrNull() ?: return 0.0
        return if (v.isFinite()) v else 0.0
    }

    private fun int(s: String?, def: Int = 0): Int = s?.toIntOrNull() ?: s?.toDoubleOrNull()?.toInt() ?: def

    // ---------------------------------------------------------------- sections

    private fun parseAll() {
        if (!next()) throw DxfException("빈 파일입니다")
        var sawSection = false
        while (!eof) {
            if (code == 0 && value == "SECTION") {
                sawSection = true
                next()
                val name = value
                next()
                when (name) {
                    "HEADER" -> parseHeader()
                    "TABLES" -> parseTables()
                    "BLOCKS" -> parseBlocks()
                    "ENTITIES" -> parseEntities()
                    "OBJECTS" -> parseObjects()
                    else -> skipSection()
                }
            } else if (code == 0 && value == "EOF") {
                break
            } else {
                next()
            }
        }
        if (!sawSection) throw DxfException("DXF 형식이 아닙니다")
    }

    private fun atEnd() = eof || (code == 0 && value == "ENDSEC")

    private fun skipSection() {
        while (!atEnd()) next()
    }

    private fun parseHeader() {
        var name = ""
        while (!atEnd()) {
            if (code == 9) name = value
            else if (name == "\$INSUNITS" && code == 70) drawing.insUnits = int(value)
            else if (name == "\$ACADVER" && code == 1) drawing.version = value
            next()
        }
    }

    private fun parseTables() {
        while (!atEnd()) {
            if (code == 0 && value == "LAYER") {
                readGroups()
                val name = gs(2) ?: continue
                val c = gi(62, 7)
                val flags = gi(70)
                val color = if (has(420)) 0xFF000000.toInt() or (gi(420) and 0xFFFFFF) else Aci.argb(abs(c))
                defineLayer(name, color, gi(370, -3), c >= 0 && (flags and 1) == 0)
            } else if (code == 0 && value == "BLOCK_RECORD") {
                readGroups()
                val h = gs(5)
                val n = gs(2)
                if (h != null && n != null) blockRecordByHandle[h.uppercase()] = n.uppercase()
            } else {
                next()
            }
        }
    }

    private fun defineLayer(name: String, color: Int, lw: Int, visible: Boolean) {
        val layer = Layer(name, color, lw, visible, matchesName(name))
        val idx = layerIndex[name]
        if (idx != null) drawing.layers[idx] = layer
        else {
            layerIndex[name] = drawing.layers.size
            drawing.layers.add(layer)
        }
    }

    private fun layerIdx(name: String?): Int {
        val n = name ?: "0"
        layerIndex[n]?.let { return it }
        drawing.layers.add(Layer(n, COLOR_FG, -3, true, matchesName(n)))
        layerIndex[n] = drawing.layers.size - 1
        return drawing.layers.size - 1
    }

    private fun parseBlocks() {
        var cur: Block? = null
        while (!atEnd()) {
            if (code != 0) {
                next(); continue
            }
            when (value) {
                "BLOCK" -> {
                    readGroups()
                    val name = gs(2) ?: ""
                    cur = Block(name, gd(10), gd(20), !name.startsWith("*") && matchesName(name))
                    if (cur.hl) drawing.hlBlocks++
                    blocks[name.uppercase()] = cur
                }
                "ENDBLK" -> {
                    readGroups(); cur = null
                }
                else -> {
                    val e = readEntity()
                    if (e != null) cur?.ents?.add(e)
                }
            }
        }
    }

    private fun parseEntities() {
        while (!atEnd()) {
            if (code != 0) {
                next(); continue
            }
            val e = readEntity() ?: continue
            if (e.paper) paperEnts.add(e)
            else {
                // flattened straight away: holding a million top-level entities until the end costs more
                // memory than the display list they turn into
                emit(e, IDENTITY, model, -1, UNSET, 0, 0)
                modelCount++
            }
        }
    }

    private fun parseObjects() {
        while (!atEnd()) {
            if (code == 0 && value == "LAYOUT") {
                readGroups()
                var inLayout = false
                var name: String? = null
                var order = 0
                var handle: String? = null
                for (i in 0 until gn) {
                    if (gc[i] == 100) inLayout = gv[i] == "AcDbLayout"
                    else if (inLayout) when (gc[i]) {
                        1 -> if (name == null) name = gv[i]
                        71 -> order = int(gv[i])
                        330 -> if (handle == null) handle = gv[i]
                    }
                }
                val block = handle?.let { blockRecordByHandle[it.uppercase()] }
                if (name != null && block != null) layoutByBlock[block] = name to order
            } else {
                next()
            }
        }
    }

    // ---------------------------------------------------------------- entities

    private fun common(type: Int): Ent {
        val e = Ent(type)
        for (i in 0 until gn) {
            when (gc[i]) {
                8 -> e.layer = layerIdx(gv[i])
                62 -> e.color = int(gv[i], 256)
                420 -> e.trueColor = int(gv[i]) and 0xFFFFFF
                370 -> e.lw = int(gv[i], -1)
                67 -> e.paper = int(gv[i]) == 1
                410 -> e.layout = gv[i]
                60 -> if (int(gv[i]) == 1) e.i2 = INVISIBLE
            }
        }
        return e
    }

    /** Parses the entity at the current 0-pair. Leaves the reader on the next unconsumed 0-pair. */
    private fun readEntity(): Ent? {
        val type = value
        readGroups()
        drawing.entityCount++
        val flip = gd(230, 1.0) < 0
        when (type) {
            "LINE" -> return common(T_LINE).apply { d = doubleArrayOf(gd(10), gd(20), gd(11), gd(21)) }
            "CIRCLE" -> return common(T_CIRCLE).apply {
                val x = gd(10)
                d = doubleArrayOf(if (flip) -x else x, gd(20), gd(40))
            }
            "ARC" -> return common(T_ARC).apply {
                val x = gd(10)
                val a0 = gd(50)
                val a1 = gd(51)
                d = if (flip) doubleArrayOf(-x, gd(20), gd(40), 180 - a1, 180 - a0)
                else doubleArrayOf(x, gd(20), gd(40), a0, a1)
            }
            "ELLIPSE" -> return common(T_ELLIPSE).apply {
                d = doubleArrayOf(gd(10), gd(20), gd(11), gd(21), gd(40, 1.0), gd(41, 0.0), gd(42, 2 * PI))
                i1 = if (flip) 1 else 0
            }
            "LWPOLYLINE" -> {
                val e = common(T_POLY)
                var n = 0
                for (i in 0 until gn) if (gc[i] == 10) n++
                val p = DoubleArray(n * 3)
                var k = -1
                for (i in 0 until gn) {
                    when (gc[i]) {
                        10 -> {
                            k++; p[k * 3] = num(gv[i]).let { if (flip) -it else it }
                        }
                        20 -> if (k >= 0) p[k * 3 + 1] = num(gv[i])
                        42 -> if (k >= 0) p[k * 3 + 2] = num(gv[i]).let { if (flip) -it else it }
                    }
                }
                e.d = p
                e.i1 = gi(70) and 1
                return e
            }
            "POLYLINE" -> {
                val e = common(T_POLY)
                val flags = gi(70)
                val pts = ArrayList<Double>()
                while (!eof && code == 0 && value == "VERTEX") {
                    readGroups()
                    val vf = gi(70)
                    if ((vf and 16) != 0) continue
                    if ((flags and 64) != 0) continue
                    val x = gd(10)
                    val b = gd(42)
                    pts.add(if (flip) -x else x); pts.add(gd(20)); pts.add(if (flip) -b else b)
                }
                if (!eof && code == 0 && value == "SEQEND") readGroups()
                e.d = pts.toDoubleArray()
                e.i1 = flags and 1
                return if (pts.isEmpty()) null else e
            }
            "SPLINE" -> {
                val e = common(T_POLY)
                val flags = gi(70)
                val degree = gi(71, 3)
                val knots = ArrayList<Double>()
                val ctrl = ArrayList<Double>()
                val fit = ArrayList<Double>()
                for (i in 0 until gn) {
                    when (gc[i]) {
                        40 -> knots.add(num(gv[i]))
                        10 -> ctrl.add(num(gv[i]))
                        20 -> ctrl.add(num(gv[i]))
                        11 -> fit.add(num(gv[i]))
                        21 -> fit.add(num(gv[i]))
                    }
                }
                val xy = Geom.spline(degree, knots.toDoubleArray(), ctrl.toDoubleArray(), fit.toDoubleArray())
                e.d = DoubleArray(xy.size / 2 * 3).also { for (i in 0 until xy.size / 2) { it[i * 3] = xy[i * 2]; it[i * 3 + 1] = xy[i * 2 + 1] } }
                e.i1 = if (ctrl.isEmpty() && (flags and 1) != 0) 1 else 0
                return e
            }
            "LEADER" -> {
                val e = common(T_POLY)
                val p = ArrayList<Double>()
                var k = -1
                for (i in 0 until gn) {
                    if (gc[i] == 10) {
                        p.add(num(gv[i])); p.add(0.0); p.add(0.0); k++
                    } else if (gc[i] == 20 && k >= 0) p[k * 3 + 1] = num(gv[i])
                }
                e.d = p.toDoubleArray()
                return e
            }
            "3DFACE" -> return common(T_POLY).apply {
                d = doubleArrayOf(gd(10), gd(20), 0.0, gd(11), gd(21), 0.0, gd(12), gd(22), 0.0, gd(13), gd(23), 0.0)
                i1 = 1
            }
            "SOLID", "TRACE" -> return common(T_FILL).apply {
                val s = if (flip) -1.0 else 1.0
                val loop = if (has(13)) doubleArrayOf(s * gd(10), gd(20), s * gd(11), gd(21), s * gd(13), gd(23), s * gd(12), gd(22))
                else doubleArrayOf(s * gd(10), gd(20), s * gd(11), gd(21), s * gd(12), gd(22))
                loops = arrayListOf(loop)
                i1 = 1
            }
            "HATCH" -> return common(T_FILL).apply {
                loops = readHatchLoops(flip)
                i1 = gi(70)
            }
            "TEXT", "ATTRIB", "ATTDEF" -> {
                val e = common(T_TEXT)
                if (type != "TEXT") {
                    val f = gi(70)
                    if ((f and 1) != 0) return null
                    if (type == "ATTDEF" && (f and 2) == 0) return null
                }
                val raw = gs(1) ?: return null
                if (raw.isBlank()) return null
                val h = gi(72)
                val v = if (type == "TEXT") gi(73) else gi(74)
                val useAlign = (h != 0 || v != 0) && has(11) && h != 3 && h != 5
                var x = if (useAlign) gd(11) else gd(10)
                val y = if (useAlign) gd(21) else gd(20)
                var rot = gd(50)
                if (flip) {
                    x = -x; rot = 180 - rot
                }
                e.d = doubleArrayOf(x, y, gd(40, 1.0), rot, gd(41, 1.0))
                e.s = TextCodec.plain(raw)
                e.i1 = if (!useAlign) 0 else (if (h == 4) 1 else h.coerceIn(0, 2)) * 4 + (if (h == 4) 2 else v.coerceIn(0, 3))
                return e
            }
            "MTEXT" -> {
                val e = common(T_MTEXT)
                val sb = StringBuilder()
                for (i in 0 until gn) {
                    if (gc[i] == 101) break
                    if (gc[i] == 3 || gc[i] == 1) sb.append(gv[i])
                }
                if (sb.isBlank()) return null
                val rot = if (has(11)) Math.toDegrees(atan2(gd(21), gd(11))) else gd(50)
                e.d = doubleArrayOf(gd(10), gd(20), gd(40, 1.0), rot, 1.0)
                e.s = sb.toString()
                e.i1 = gi(71, 1)
                return e
            }
            "INSERT", "ACAD_TABLE" -> {
                val e = common(T_INSERT)
                e.s = gs(2)?.uppercase() ?: return null
                var x = gd(10)
                var sx = gd(41, 1.0)
                var rot = gd(50)
                if (flip) {
                    x = -x; sx = -sx; rot = -rot
                }
                e.d = doubleArrayOf(
                    x, gd(20), sx, gd(42, 1.0), rot,
                    gi(70, 1).coerceAtLeast(1).toDouble(), gi(71, 1).coerceAtLeast(1).toDouble(), gd(44), gd(45),
                )
                val follows = type == "INSERT" && gi(66) == 1
                if (follows) {
                    val sub = ArrayList<Ent>()
                    while (!eof && code == 0 && value == "ATTRIB") readEntity()?.let { sub.add(it) }
                    if (!eof && code == 0 && value == "SEQEND") readGroups()
                    if (sub.isNotEmpty()) e.sub = sub
                }
                return e
            }
            "DIMENSION", "ARC_DIMENSION", "LARGE_RADIAL_DIMENSION" -> {
                val e = common(T_DIM)
                e.s = gs(2)?.uppercase() ?: return null
                return e
            }
            "VIEWPORT" -> return common(T_VIEWPORT).apply {
                d = doubleArrayOf(gd(10), gd(20), gd(40), gd(41), gd(12) + gd(17), gd(22) + gd(27), gd(45))
                i1 = gi(69)
                if (gi(68, 1) == 0) i2 = INVISIBLE
            }
            else -> return null
        }
    }

    private fun readHatchLoops(flip: Boolean): ArrayList<DoubleArray> {
        val out = ArrayList<DoubleArray>()
        var i = 0
        while (i < gn && gc[i] != 91) i++
        if (i >= gn) return out
        val nLoops = int(gv[i])
        i++
        val sgn = if (flip) -1.0 else 1.0
        fun peek(c: Int) = i < gn && gc[i] == c
        fun take(c: Int, def: Double = 0.0): Double = if (peek(c)) num(gv[i++]) else def
        for (l in 0 until nLoops) {
            while (i < gn && gc[i] != 92) i++
            if (i >= gn) break
            val flag = int(gv[i]); i++
            val pts = ArrayList<Double>()
            if ((flag and 2) != 0) {
                var n = 0
                var closed = 1
                while (i < gn && (gc[i] == 72 || gc[i] == 73 || gc[i] == 93)) {
                    if (gc[i] == 93) n = int(gv[i]) else if (gc[i] == 73) closed = int(gv[i])
                    i++
                }
                val v = DoubleArray(n * 3)
                for (k in 0 until n) {
                    v[k * 3] = sgn * take(10); v[k * 3 + 1] = take(20); v[k * 3 + 2] = sgn * take(42)
                }
                Geom.polyline(v, closed != 0) { x, y -> pts.add(x); pts.add(y) }
            } else {
                val nEdges = take(93).toInt()
                for (k in 0 until nEdges) {
                    if (!peek(72)) break
                    when (take(72).toInt()) {
                        1 -> {
                            pts.add(sgn * take(10)); pts.add(take(20)); pts.add(sgn * take(11)); pts.add(take(21))
                        }
                        2 -> {
                            val cx = take(10)
                            val cy = take(20)
                            val r = take(40)
                            val a0 = take(50)
                            var a1 = take(51)
                            val ccw = take(73, 1.0) != 0.0
                            while (a1 <= a0) a1 += 360.0
                            val n = max(2, ceil((a1 - a0) / 360.0 * 48).toInt())
                            for (s in 0..n) {
                                var a = Math.toRadians(a0 + (a1 - a0) * s / n)
                                if (!ccw) a = -a
                                pts.add(sgn * (cx + r * cos(a))); pts.add(cy + r * sin(a))
                            }
                        }
                        3 -> {
                            val cx = take(10)
                            val cy = take(20)
                            val mx = take(11)
                            val my = take(21)
                            val ratio = take(40)
                            val a0 = take(50)
                            var a1 = take(51)
                            val ccw = take(73, 1.0) != 0.0
                            while (a1 <= a0) a1 += 360.0
                            val n = max(2, ceil((a1 - a0) / 360.0 * 48).toInt())
                            for (s in 0..n) {
                                var a = Math.toRadians(a0 + (a1 - a0) * s / n)
                                if (!ccw) a = -a
                                val c = cos(a)
                                val sn = sin(a)
                                pts.add(sgn * (cx + mx * c - my * ratio * sn)); pts.add(cy + my * c + mx * ratio * sn)
                            }
                        }
                        4 -> {
                            val degree = take(94, 3.0).toInt()
                            take(73); take(74)
                            val nk = take(95).toInt()
                            val nc = take(96).toInt()
                            val knots = DoubleArray(nk) { take(40) }
                            val ctrl = DoubleArray(nc * 2)
                            for (c in 0 until nc) {
                                ctrl[c * 2] = take(10); ctrl[c * 2 + 1] = take(20); take(42)
                            }
                            val nf = take(97).toInt()
                            val fit = DoubleArray(nf * 2)
                            for (c in 0 until nf) {
                                fit[c * 2] = take(11); fit[c * 2 + 1] = take(21)
                            }
                            take(12); take(22); take(13); take(23)
                            val xy = Geom.spline(degree, knots, ctrl, fit)
                            var q = 0
                            while (q + 1 < xy.size) {
                                pts.add(sgn * xy[q]); pts.add(xy[q + 1]); q += 2
                            }
                        }
                        else -> {}
                    }
                }
            }
            if (peek(97)) {
                i++
                while (peek(330)) i++
            }
            if (pts.size >= 6) out.add(pts.toDoubleArray())
        }
        return out
    }

    // ---------------------------------------------------------------- flattening

    private fun build(): Drawing {
        if (drawing.layers.isEmpty()) layerIdx("0")
        val identity = IDENTITY
        drawing.spaces.add(model)
        if (modelCount == 0) blocks["*MODEL_SPACE"]?.ents?.let { for (e in it) emit(e, identity, model, -1, UNSET, 0, 0) }
        model.finish()
        model.gridLines = GridLines.find(model)
        drawing.hlLayers = drawing.layers.count { it.highlight }
        for (b in blocks.values) if (b.hl) drawing.hlBlockNames.add(b.name + " (" + b.ents.size + ")")

        // paper spaces: block name -> entities
        val papers = LinkedHashMap<String, ArrayList<Ent>>()
        for ((key, b) in blocks) if (key.startsWith("*PAPER_SPACE")) papers[key] = ArrayList(b.ents)
        for (key in layoutByBlock.keys) if (key.startsWith("*PAPER_SPACE") && key !in papers) papers[key] = ArrayList()
        if (paperEnts.isNotEmpty()) {
            val byLayoutName = HashMap<String, String>()
            for ((k, v) in layoutByBlock) byLayoutName[v.first] = k
            val fromBlocks = papers.filterValues { it.isNotEmpty() }.keys.toSet()
            for (e in paperEnts) {
                val key = e.layout?.let { byLayoutName[it] } ?: "*PAPER_SPACE"
                if (key in fromBlocks) continue
                papers.getOrPut(key) { ArrayList() }.add(e)
            }
        }
        val ordered = papers.entries.sortedWith(compareBy({ layoutByBlock[it.key]?.second ?: Int.MAX_VALUE }, { it.key.length }, { it.key }))
        var n = 0
        for ((key, ents) in ordered) {
            n++
            val sp = Space(layoutByBlock[key]?.first ?: "Layout$n")
            for (e in ents) emit(e, identity, sp, -1, UNSET, 0, 0)
            sp.finish()
            sp.gridLines = GridLines.find(sp)
            drawing.spaces.add(sp)
        }
        return drawing
    }

    private fun emit(e: Ent, xf: Xf, sp: Space, ctxLayer: Int, ctxColor: Int, ctxLw: Int, depth: Int, hl: Boolean = false) {
        if (e.i2 == INVISIBLE) return
        val lay = if (ctxLayer >= 0 && e.layer == 0) ctxLayer else e.layer
        val layer = drawing.layers[lay]
        val color = when {
            e.trueColor >= 0 -> 0xFF000000.toInt() or e.trueColor
            e.color == 256 -> layer.color
            e.color == 0 -> if (ctxColor != UNSET) ctxColor else COLOR_FG
            else -> Aci.argb(e.color)
        }
        val lw = when (e.lw) {
            -1 -> max(layer.lw, 0)
            -2 -> ctxLw
            else -> max(e.lw, 0)
        }
        val d = e.d
        when (e.type) {
            T_LINE -> sp.seg(sp.batch(lay, color, lw, hl), xf.x(d[0], d[1]), xf.y(d[0], d[1]), xf.x(d[2], d[3]), xf.y(d[2], d[3]))
            T_CIRCLE -> arc(sp, xf, lay, color, lw, d[0], d[1], d[2], 0.0, 2 * PI, hl)
            T_ARC -> {
                val a0 = Math.toRadians(d[3])
                var a1 = Math.toRadians(d[4])
                while (a1 <= a0) a1 += 2 * PI
                while (a1 - a0 > 2 * PI) a1 -= 2 * PI
                arc(sp, xf, lay, color, lw, d[0], d[1], d[2], a0, a1 - a0, hl)
            }
            T_ELLIPSE -> {
                val b = sp.batch(lay, color, lw, hl)
                val t0 = d[5]
                var t1 = d[6]
                while (t1 <= t0) t1 += 2 * PI
                val n = max(8, ceil((t1 - t0) / (2 * PI) * 96).toInt())
                var px = 0.0
                var py = 0.0
                for (s in 0..n) {
                    var t = t0 + (t1 - t0) * s / n
                    if (e.i1 == 1) t = -t
                    val c = cos(t)
                    val sn = sin(t)
                    val lx = d[0] + d[2] * c - d[3] * d[4] * sn
                    val ly = d[1] + d[3] * c + d[2] * d[4] * sn
                    val wx = xf.x(lx, ly)
                    val wy = xf.y(lx, ly)
                    if (s > 0) sp.seg(b, px, py, wx, wy)
                    px = wx; py = wy
                }
            }
            T_POLY -> {
                val n = d.size / 3
                if (n < 2) return
                val b = sp.batch(lay, color, lw, hl)
                val last = if (e.i1 == 1) n else n - 1
                for (i in 0 until last) {
                    val j = (i + 1) % n
                    val x1 = d[i * 3]
                    val y1 = d[i * 3 + 1]
                    val x2 = d[j * 3]
                    val y2 = d[j * 3 + 1]
                    val bulge = d[i * 3 + 2]
                    if (bulge == 0.0 || abs(bulge) < 1e-9) {
                        sp.seg(b, xf.x(x1, y1), xf.y(x1, y1), xf.x(x2, y2), xf.y(x2, y2))
                    } else {
                        val dx = x2 - x1
                        val dy = y2 - y1
                        val k = (1 - bulge * bulge) / (4 * bulge)
                        val cx = (x1 + x2) / 2 - dy * k
                        val cy = (y1 + y2) / 2 + dx * k
                        val r = hypot(x1 - cx, y1 - cy)
                        arc(sp, xf, lay, color, lw, cx, cy, r, atan2(y1 - cy, x1 - cx), 4 * atan(bulge), hl)
                    }
                }
            }
            T_FILL -> {
                val loops = e.loops ?: return
                if (loops.isEmpty()) return
                val solid = (e.i1 and 1) != 0
                val arr = Array(loops.size) { li ->
                    val src = loops[li]
                    FloatArray(src.size).also {
                        var q = 0
                        while (q + 1 < src.size) {
                            val wx = xf.x(src[q], src[q + 1])
                            val wy = xf.y(src[q], src[q + 1])
                            sp.origin(wx, wy)
                            it[q] = sp.rx(wx); it[q + 1] = sp.ry(wy)
                            q += 2
                        }
                    }
                }
                val f = Fill(lay, color, arr, if (solid) 255 else 56, hl)
                if (f.minX <= f.maxX && f.minX.isFinite() && f.maxX.isFinite() && f.minY.isFinite() && f.maxY.isFinite()) {
                    sp.fills.add(f)
                    sp.grow(f.minX, f.minY); sp.grow(f.maxX, f.maxY)
                }
            }
            T_TEXT, T_MTEXT -> {
                val wx = xf.x(d[0], d[1])
                val wy = xf.y(d[0], d[1])
                val h = d[2] * xf.sy
                if (!(wx.isFinite() && wy.isFinite()) || h <= 0 || !h.isFinite()) return
                sp.origin(wx, wy)
                val lines: List<String>
                val hAlign: Int
                val vAlign: Int
                if (e.type == T_TEXT) {
                    lines = listOf(e.s ?: return)
                    hAlign = e.i1 / 4; vAlign = e.i1 % 4
                } else {
                    lines = TextCodec.mtext(e.s ?: return)
                    if (lines.isEmpty()) return
                    val a = e.i1.coerceIn(1, 9) - 1
                    hAlign = a % 3
                    vAlign = when (a / 3) { 0 -> 3; 1 -> 2; else -> 1 }
                }
                val wf = (d[4] * (if (xf.sy > 0) xf.sx / xf.sy else 1.0)).toFloat()
                val textHl = hl || lines.any { matches(it) }
                if (textHl) drawing.hlTexts++
                val t = TextItem(lay, color, sp.rx(wx), sp.ry(wy), h.toFloat(), (d[3] + xf.rotDeg).toFloat(), lines, hAlign, vAlign, if (wf > 0f && wf.isFinite()) wf else 1f, textHl)
                sp.texts.add(t)
                sp.grow(t.x, t.y)
            }
            T_INSERT -> {
                val blk = blocks[e.s] ?: return
                if (depth > 24) return
                val rot = Math.toRadians(d[4])
                val c = cos(rot)
                val s = sin(rot)
                val a = c * d[2]
                val b = s * d[2]
                val cc = -s * d[3]
                val dd = c * d[3]
                val cols = d[5].toInt()
                val rows = d[6].toInt()
                blk.display?.let { name ->
                    val st = sp.blockStats.getOrPut(name) { BlockStat(name, blk.hl) }
                    st.count += cols.coerceIn(1, 2000) * rows.coerceIn(1, 2000)
                    if (st.positions.size < 4000) {
                        val wx = xf.x(d[0], d[1])
                        val wy = xf.y(d[0], d[1])
                        if (wx.isFinite() && wy.isFinite()) {
                            sp.origin(wx, wy)
                            st.positions.add(sp.rx(wx)); st.positions.add(sp.ry(wy))
                        }
                    }
                }
                if (blk.ents.isNotEmpty()) {
                    for (row in 0 until min(rows, 2000)) for (col in 0 until min(cols, 2000)) {
                        val ox = col * d[7]
                        val oy = row * d[8]
                        val local = Xf(
                            a, b, cc, dd,
                            d[0] + c * ox - s * oy - (a * blk.bx + cc * blk.by),
                            d[1] + s * ox + c * oy - (b * blk.bx + dd * blk.by),
                        )
                        val m = xf.mul(local)
                        for (child in blk.ents) emit(child, m, sp, lay, color, lw, depth + 1, hl || blk.hl)
                    }
                }
                e.sub?.let { for (child in it) emit(child, xf, sp, lay, color, lw, depth + 1, hl) }
            }
            T_DIM -> {
                val blk = blocks[e.s] ?: return
                if (depth > 24) return
                for (child in blk.ents) emit(child, xf, sp, lay, color, lw, depth + 1, hl)
            }
            T_VIEWPORT -> {
                if (e.i1 == 1 || depth > 0 || d[2] <= 0 || d[3] <= 0 || d[6] <= 0) return
                if (sp === model) return
                val b = sp.batch(lay, color, lw, hl)
                val x0 = d[0] - d[2] / 2
                val x1 = d[0] + d[2] / 2
                val y0 = d[1] - d[3] / 2
                val y1 = d[1] + d[3] / 2
                sp.seg(b, x0, y0, x1, y0); sp.seg(b, x1, y0, x1, y1); sp.seg(b, x1, y1, x0, y1); sp.seg(b, x0, y1, x0, y0)
                sp.viewports.add(ViewportRef(sp.rx(d[0]), sp.ry(d[1]), d[2].toFloat(), d[3].toFloat(), d[4], d[5], d[3] / d[6]))
            }
        }
    }

    private fun arc(sp: Space, xf: Xf, lay: Int, color: Int, lw: Int, cx: Double, cy: Double, r: Double, a0: Double, sweep: Double, hl: Boolean = false) {
        if (r <= 0 || !r.isFinite() || sweep == 0.0) return
        val wcx = xf.x(cx, cy)
        val wcy = xf.y(cx, cy)
        if (xf.uniform) {
            val sx0 = xf.x(cx + r * cos(a0), cy + r * sin(a0))
            val sy0 = xf.y(cx + r * cos(a0), cy + r * sin(a0))
            if (!(wcx.isFinite() && wcy.isFinite() && sx0.isFinite() && sy0.isFinite())) return
            sp.origin(wcx, wcy)
            val wr = r * xf.sx
            val ax = wcx - sp.ox
            val ay = wcy - sp.oy
            val w0 = atan2(sy0 - wcy, sx0 - wcx)
            val ws = if (xf.det < 0) -sweep else sweep
            sp.arcs.add(ArcInfo(lay, color, lw, ax, ay, wr, w0, ws, hl))
            fun g(x: Double, y: Double) = sp.grow(x.toFloat(), y.toFloat())
            if (abs(sweep) >= 2 * PI - 1e-9) {
                g(ax - wr, ay - wr); g(ax + wr, ay + wr)
            } else {
                // bound by end points plus the axis extremes the sweep passes through
                g(ax + wr * cos(w0), ay + wr * sin(w0))
                g(ax + wr * cos(w0 + ws), ay + wr * sin(w0 + ws))
                val lo = min(w0, w0 + ws)
                val hi = max(w0, w0 + ws)
                var q = ceil(lo / (PI / 2)).toInt()
                while (q * (PI / 2) <= hi) {
                    g(ax + wr * cos(q * PI / 2), ay + wr * sin(q * PI / 2)); q++
                }
            }
            return
        }
        val b = sp.batch(lay, color, lw, hl)
        val n = max(4, ceil(abs(sweep) / (2 * PI) * 72).toInt())
        var px = 0.0
        var py = 0.0
        for (s in 0..n) {
            val a = a0 + sweep * s / n
            val lx = cx + r * cos(a)
            val ly = cy + r * sin(a)
            val wx = xf.x(lx, ly)
            val wy = xf.y(lx, ly)
            if (s > 0) sp.seg(b, px, py, wx, wy)
            px = wx; py = wy
        }
    }

    companion object {
        private val EMPTY = DoubleArray(0)
        private val IDENTITY = Xf(1.0, 0.0, 0.0, 1.0, 0.0, 0.0)
        private const val UNSET = 1
        private const val INVISIBLE = -99
        private const val T_LINE = 1
        private const val T_POLY = 2
        private const val T_CIRCLE = 3
        private const val T_ARC = 4
        private const val T_ELLIPSE = 5
        private const val T_FILL = 6
        private const val T_TEXT = 7
        private const val T_MTEXT = 8
        private const val T_INSERT = 9
        private const val T_DIM = 10
        private const val T_VIEWPORT = 11

        /** [cancel] is polled while reading; returning true aborts the parse with a [DxfException]. */
        fun parse(file: File, highlight: List<String> = emptyList(), cancel: () -> Boolean = { false }): Drawing {
            val cs = detectCharset(file)
            val p = DxfParser()
            p.cancel = cancel
            p.keywords = highlight.map { it.trim().uppercase() }.filter { it.isNotEmpty() }
            file.inputStream().use { ins ->
                p.br = BufferedReader(InputStreamReader(ins, cs), 1 shl 16)
                p.parseAll()
            }
            return p.build()
        }

        private fun detectCharset(file: File): Charset {
            val head = ByteArray(min(file.length(), 1L shl 20).toInt())
            file.inputStream().use { ins ->
                var off = 0
                while (off < head.size) {
                    val r = ins.read(head, off, head.size - off)
                    if (r <= 0) break
                    off += r
                }
            }
            val text = String(head, Charsets.ISO_8859_1)
            if (text.startsWith("AutoCAD Binary DXF")) throw DxfException("바이너리 DXF는 지원하지 않습니다")
            fun headerVar(name: String, valueCode: String): String? {
                val i = text.indexOf(name)
                if (i < 0) return null
                val lines = text.substring(i, min(text.length, i + 200)).split('\n').map { it.trim() }
                for (k in 1 until lines.size - 1) if (lines[k] == valueCode) return lines[k + 1]
                return null
            }
            val ver = headerVar("\$ACADVER", "1") ?: ""
            val cp = headerVar("\$DWGCODEPAGE", "3")?.uppercase() ?: ""
            if (ver >= "AC1021") return Charsets.UTF_8
            if (looksUtf8(head)) return Charsets.UTF_8
            val names = when {
                cp.endsWith("949") || cp.contains("KOREA") || cp.contains("JOHAB") -> listOf("x-windows-949", "MS949", "EUC-KR")
                cp.endsWith("936") || cp.contains("GB2312") -> listOf("GBK", "GB2312")
                cp.endsWith("932") -> listOf("windows-31j", "Shift_JIS")
                cp.endsWith("950") || cp.contains("BIG5") -> listOf("Big5")
                cp.startsWith("ANSI_125") -> listOf("windows-" + cp.removePrefix("ANSI_"))
                cp.endsWith("874") -> listOf("x-windows-874", "TIS-620")
                else -> listOf("windows-1252")
            }
            for (n in names) try {
                return Charset.forName(n)
            } catch (_: Exception) {
            }
            return Charsets.ISO_8859_1
        }

        /** True when the sample holds multi-byte sequences and all of them are well-formed UTF-8. */
        private fun looksUtf8(b: ByteArray): Boolean {
            var i = 0
            var multi = 0
            val n = b.size
            while (i < n) {
                val c = b[i].toInt() and 0xFF
                val len = when {
                    c < 0x80 -> 0
                    c in 0xC2..0xDF -> 1
                    c in 0xE0..0xEF -> 2
                    c in 0xF0..0xF4 -> 3
                    else -> return false
                }
                if (len > 0) {
                    if (i + len >= n) break
                    for (k in 1..len) if ((b[i + k].toInt() and 0xC0) != 0x80) return false
                    multi++
                }
                i += len + 1
            }
            return multi > 0
        }
    }
}

object Geom {
    /** Walks a bulged polyline (x,y,bulge triples), emitting tessellated vertices. */
    fun polyline(v: DoubleArray, closed: Boolean, out: (Double, Double) -> Unit) {
        val n = v.size / 3
        if (n == 0) return
        out(v[0], v[1])
        val last = if (closed) n else n - 1
        for (i in 0 until last) {
            val j = (i + 1) % n
            val x1 = v[i * 3]
            val y1 = v[i * 3 + 1]
            val x2 = v[j * 3]
            val y2 = v[j * 3 + 1]
            val b = v[i * 3 + 2]
            if (abs(b) > 1e-9) {
                val k = (1 - b * b) / (4 * b)
                val cx = (x1 + x2) / 2 - (y2 - y1) * k
                val cy = (y1 + y2) / 2 + (x2 - x1) * k
                val r = hypot(x1 - cx, y1 - cy)
                val a0 = atan2(y1 - cy, x1 - cx)
                val sweep = 4 * atan(b)
                val steps = max(2, ceil(abs(sweep) / (2 * PI) * 48).toInt())
                for (s in 1 until steps) {
                    val a = a0 + sweep * s / steps
                    out(cx + r * cos(a), cy + r * sin(a))
                }
            }
            if (j != 0) out(x2, y2)
        }
    }

    /** Samples a B-spline (weights ignored). Falls back to fit points, then to the control polygon. */
    fun spline(degree: Int, knots: DoubleArray, ctrl: DoubleArray, fit: DoubleArray): DoubleArray {
        val n = ctrl.size / 2
        val p = degree
        if (n < 2 || p < 1 || n <= p || knots.size != n + p + 1) {
            return if (fit.size >= 4 && n < 2) fit else if (n >= 2) ctrl else fit
        }
        val u0 = knots[p]
        val u1 = knots[n]
        if (!(u1 > u0)) return ctrl
        val samples = min(max(n * 8, 16), 2000)
        val out = DoubleArray((samples + 1) * 2)
        val dx = DoubleArray(p + 1)
        val dy = DoubleArray(p + 1)
        var k = p
        for (s in 0..samples) {
            val u = if (s == samples) u1 else u0 + (u1 - u0) * s / samples
            while (k < n - 1 && u >= knots[k + 1]) k++
            for (j in 0..p) {
                dx[j] = ctrl[(j + k - p) * 2]; dy[j] = ctrl[(j + k - p) * 2 + 1]
            }
            for (r in 1..p) {
                for (j in p downTo r) {
                    val lo = knots[j + k - p]
                    val den = knots[j + 1 + k - r] - lo
                    val al = if (den == 0.0) 0.0 else (u - lo) / den
                    dx[j] = (1 - al) * dx[j - 1] + al * dx[j]
                    dy[j] = (1 - al) * dy[j - 1] + al * dy[j]
                }
            }
            out[s * 2] = dx[p]; out[s * 2 + 1] = dy[p]
        }
        return out
    }
}

object TextCodec {
    fun unicodeEscapes(s: String): String {
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            if (s.startsWith("\\U+", i) && i + 7 <= s.length) {
                val cp = s.substring(i + 3, i + 7).toIntOrNull(16)
                if (cp != null) {
                    sb.append(cp.toChar()); i += 7; continue
                }
            }
            sb.append(s[i]); i++
        }
        return sb.toString()
    }

    /** TEXT/ATTRIB content: resolves %% control codes. */
    fun plain(s: String): String {
        if (s.indexOf("%%") < 0) return s
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            if (s.startsWith("%%", i) && i + 2 < s.length) {
                val c = s[i + 2]
                when (c.lowercaseChar()) {
                    'd' -> { sb.append('°'); i += 3; continue }
                    'p' -> { sb.append('±'); i += 3; continue }
                    'c' -> { sb.append('⌀'); i += 3; continue }
                    'u', 'o', 'k' -> { i += 3; continue }
                    '%' -> { sb.append('%'); i += 3; continue }
                }
                if (c.isDigit() && i + 5 <= s.length) {
                    val num = s.substring(i + 2, i + 5).toIntOrNull()
                    if (num != null) {
                        sb.append(if (num in 127..160) 'Φ' else num.toChar()); i += 5; continue
                    }
                }
            }
            sb.append(s[i]); i++
        }
        return sb.toString()
    }

    /** MTEXT content: strips inline formatting and splits into lines. */
    fun mtext(raw: String): List<String> {
        val s = plain(raw)
        val lines = ArrayList<String>()
        val sb = StringBuilder()
        var i = 0
        fun newline() {
            lines.add(sb.toString()); sb.setLength(0)
        }
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                val n = s[i + 1]
                when (n) {
                    'P', 'X' -> { newline(); i += 2 }
                    '~' -> { sb.append(' '); i += 2 }
                    '\\', '{', '}' -> { sb.append(n); i += 2 }
                    'L', 'l', 'O', 'o', 'K', 'k', 'N' -> i += 2
                    'S' -> {
                        val end = s.indexOf(';', i + 2).let { if (it < 0) s.length else it }
                        sb.append(s.substring(i + 2, end).replace("^", "/").replace("#", "/"))
                        i = min(end + 1, s.length)
                    }
                    'f', 'F', 'H', 'h', 'C', 'c', 'T', 'Q', 'W', 'A', 'p' -> {
                        val end = s.indexOf(';', i + 2)
                        i = if (end < 0) i + 2 else end + 1
                    }
                    else -> { sb.append(n); i += 2 }
                }
            } else if (c == '{' || c == '}') {
                i++
            } else if (c == '^' && i + 1 < s.length && (s[i + 1] == 'I' || s[i + 1] == 'J' || s[i + 1] == 'M')) {
                if (s[i + 1] == 'J') newline() else if (s[i + 1] == 'I') sb.append(' ')
                i += 2
            } else if (c == '\n') {
                newline(); i++
            } else {
                sb.append(c); i++
            }
        }
        newline()
        while (lines.isNotEmpty() && lines.last().isBlank()) lines.removeAt(lines.size - 1)
        return lines
    }
}
