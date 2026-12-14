package dev.cadviewer.app

import dev.cadviewer.app.cad.DxfParser
import org.junit.Test
import java.io.File

/** Prints what the highlight keywords catch in the drawings named by -Dcad.hl=a.dxf,b.dxf (no assertions). */
class HighlightReport {
    private val words = ("TRAY, 트레이, 앙카, 앵커, ANCHOR, 볼트, BOLT, SUPPORT, 서포트, HANGER, 행거, 찬넬, CHANNEL, 브라켓, BRACKET, " +
        "레이스웨이, RACEWAY, 가설변대, 달대").split(",").map { it.trim() }

    @Test
    fun report() {
        val paths = System.getProperty("cad.hl") ?: return
        for (p in paths.split(',')) {
            val d = DxfParser.parse(File(p), words)
            println("== ${File(p).name}: layers ${d.hlLayers}/${d.layers.size}, blocks ${d.hlBlocks}, texts ${d.hlTexts}")
            println("  highlighted blocks: " + d.hlBlockNames.joinToString(" | "))
            println("  highlighted layers: " + d.layers.filter { it.highlight }.joinToString(" | ") { it.name })
            println("  other layers (first 60): " + d.layers.filter { !it.highlight }.take(60).joinToString(" | ") { it.name })
            for (sp in d.spaces) {
                val g = sp.gridLines
                println("  space '${sp.name}' grid lines: ${g.size} (vertical ${g.count { it.vertical }}, horizontal ${g.count { !it.vertical }}) " +
                    g.take(40).joinToString(" ") { "${it.name}${if (it.vertical) "|" else "-"}" })
                val hlSegs = sp.batches.filter { it.hl || d.layers[it.layer].highlight }.sumOf { it.n / 4 }
                val byBlock = sp.batches.filter { it.hl && !d.layers[it.layer].highlight }.sumOf { it.n / 4 }
                val texts = sp.texts.filter { it.hl }
                println("  space '${sp.name}': highlighted segments $hlSegs of ${sp.segmentCount} (via block names only: $byBlock), " +
                    "arcs ${sp.arcs.count { it.hl || d.layers[it.layer].highlight }} of ${sp.arcs.size}, texts ${texts.size} of ${sp.texts.size}")
                val freq = texts.groupingBy { it.text.trim().take(40) }.eachCount().entries.sortedByDescending { it.value }.take(25)
                println("    highlighted texts: " + freq.joinToString(" | ") { "${it.key} x${it.value}" })
                val candidates = sp.texts.filter { !it.hl }.groupingBy { it.text.trim().take(30) }.eachCount().entries.sortedByDescending { it.value }.take(40)
                println("    most common other texts: " + candidates.joinToString(" | ") { "${it.key} x${it.value}" })
                // -Dcad.near=x0,y0,x1,y1 lists the texts and symbols inside a box (space-relative coordinates)
                System.getProperty("cad.near")?.split(',')?.map { it.toDouble() }?.let { q ->
                    val inside = sp.texts.filter { it.x >= q[0] && it.x <= q[2] && it.y >= q[1] && it.y <= q[3] }
                    println("    near texts ${inside.size}: " + inside.groupingBy { it.text.trim().take(24) }.eachCount().entries.sortedByDescending { it.value }.take(120).joinToString(" | ") { "${it.key} x${it.value}" })
                    val syms = sp.blockStats.values.mapNotNull { b ->
                        val c = (0 until b.positions.size / 2).count { b.positions[it * 2] >= q[0] && b.positions[it * 2] <= q[2] && b.positions[it * 2 + 1] >= q[1] && b.positions[it * 2 + 1] <= q[3] }
                        if (c > 0) "${b.name} x$c" else null
                    }
                    println("    near symbols: " + syms.joinToString(" | "))
                }
                // pair check: lines of the plan the -Dcad.near box lies in, with name, direction, position and reach
                System.getProperty("cad.near")?.split(',')?.map { it.toDouble() }?.let { q ->
                    val inBox = g.filter { l ->
                        val x0 = if (l.vertical) l.pos else l.from; val x1 = if (l.vertical) l.pos else l.to
                        val y0 = if (l.vertical) l.from else l.pos; val y1 = if (l.vertical) l.to else l.pos
                        x1 >= q[0] && x0 <= q[2] && y1 >= q[1] && y0 <= q[3]
                    }
                    println("    near lines ${inBox.size}: " + inBox.sortedWith(compareBy({ it.group }, { it.vertical }, { it.pos })).joinToString(" ") { "#${it.group}:${it.name}${if (it.vertical) "|" else "-"}@${it.pos.toLong()}[${it.from.toLong()}..${it.to.toLong()}]" })
                    val lab = sp.texts.filter { it.x >= q[0] && it.x <= q[2] && it.y >= q[1] && it.y <= q[3] && Regex("^[XY]\\d+(/[XY]\\d+)?$").matches(it.text.trim().uppercase()) }
                    println("    near grid labels ${lab.size}: " + lab.sortedWith(compareBy({ it.text }, { it.x }, { it.y })).take(140).joinToString(" ") { "${it.text.trim()}(${it.x.toLong()},${it.y.toLong()} h${it.h.toInt()})" })
                }
                // chalk-line plan: anchor symbols, the plans' grid extents and the lines found
                val plan = dev.cadviewer.app.cad.InkPlan
                val anchors = sp.blockStats.values.filter { plan.isAnchor(it.name) }
                println("    anchor symbols: " + anchors.joinToString(" | ") { "${it.name} x${it.count} (${it.positions.size / 2} positions)" })
                println("    grid boxes ${sp.gridBoxes.size}: " + sp.gridBoxes.withIndex().joinToString(" | ") { (i, b) -> "#$i x ${b[0].toLong()}..${b[2].toLong()} y ${b[1].toLong()}..${b[3].toLong()} (${g.count { it.group == i }} lines)" })
                for (b in anchors) {
                    val pts = DoubleArray(b.positions.size) { b.positions[it].toDouble() }
                    println("    ${b.name} positions: " + (0 until pts.size / 2).take(60).joinToString(" ") { "(${pts[it * 2].toLong()},${pts[it * 2 + 1].toLong()})" })
                    val rows = plan.build(pts, g)
                    println("    ${b.name}: outside every plan ${plan.outside(pts, g)}; plan of each: " + (0 until pts.size / 2).joinToString(",") { plan.planOf(sp.gridBoxes, pts[it * 2], pts[it * 2 + 1]).toString() })
                    println("    ${b.name}: ${rows.size} lines for ${rows.sumOf { it.count }} of ${pts.size / 2} positions")
                    for (r in rows) println("      " + plan.title(r) { Math.round(it).toString() } + "  x${r.count}  " + plan.marks(r, g) { Math.round(it).toString() }.joinToString(" / "))
                }
            }
        }
    }
}
