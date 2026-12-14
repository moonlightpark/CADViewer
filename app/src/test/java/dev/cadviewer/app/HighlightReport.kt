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
            }
        }
    }
}
