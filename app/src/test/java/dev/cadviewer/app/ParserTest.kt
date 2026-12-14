package dev.cadviewer.app

import dev.cadviewer.app.cad.DxfParser
import org.junit.Test
import java.io.File

class ParserTest {
    @Test
    fun parseFiles() {
        val paths = System.getProperty("cad.files") ?: return
        for (p in paths.split(',')) {
            val t0 = System.currentTimeMillis()
            val d = DxfParser.parse(File(p))
            println("== $p  ver=${d.version} ents=${d.entityCount} layers=${d.layers.size} units=${d.insUnits} ms=${System.currentTimeMillis() - t0}")
            for (s in d.spaces) {
                println("  space '${s.name}' segs=${s.segmentCount} batches=${s.batches.size} arcs=${s.arcs.size} texts=${s.texts.size} fills=${s.fills.size} vps=${s.viewports.size} origin=(${s.ox}, ${s.oy}) bbox=[${s.minX}, ${s.minY} .. ${s.maxX}, ${s.maxY}]")
                println("    texts: " + s.texts.take(8).joinToString(" | ") { it.text })
            }
            println("  layers: " + d.layers.take(12).joinToString { "${it.name}#${Integer.toHexString(it.color)}${if (it.visible) "" else "(off)"}" })
        }
    }
}
