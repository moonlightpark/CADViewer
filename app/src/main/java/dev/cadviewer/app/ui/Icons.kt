package dev.cadviewer.app.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import androidx.core.graphics.PathParser

/** Stroke icons authored on a 24x24 grid. A leading "F:" marks a filled sub-path. */
object Icons {
    private const val CIRCLE = "M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18z"
    private const val LAYERS = "M12 3l9 5-9 5-9-5z|M3 12l9 5 9-5|M3 16l9 5 9-5"
    private const val LAYERS_S = "M10 3l7 4-7 4-7-4z|M3 11l7 4 4-2.3|M3 15l7 4 3-1.7"
    private const val EYE = "M2 12s4-7 10-7 10 7 10 7-4 7-10 7S2 12 2 12z|M12 9a3 3 0 1 0 0 6a3 3 0 1 0 0-6z"
    val data = mapOf(
        "back" to "M15 5l-7 7 7 7",
        "search" to "M10.5 4a6.5 6.5 0 1 0 0 13a6.5 6.5 0 1 0 0-13z|M15.5 15.5L20 20",
        "searchText" to "M10.5 4a6.5 6.5 0 1 0 0 13a6.5 6.5 0 1 0 0-13z|M15.5 15.5L20 20|M8 8.5h5|M10.5 8.5v4.5",
        "menu" to "M4 6h16|M4 12h16|M4 18h16",
        "extents" to "M4 9V4h5|M15 4h5v5|M20 15v5h-5|M9 20H4v-5|M4 4l6 6|M20 4l-6 6|M20 20l-6-6|M4 20l6-6",
        "lineweight" to "M4 7h16|F:M4 13h16v5H4z",
        "pages" to "M8 4h11v14H8z|M5 7v14h11|M11 8h5|M11 11h5|M11 14h5",
        "draw" to "M4 20h4L19 9l-4-4L4 16z|M13 7l4 4",
        "measure" to "M3 8v8|M21 8v8|M3 12h18|M6 9.5L3.5 12 6 14.5|M18 9.5l2.5 2.5-2.5 2.5",
        "camera" to "M4 8h3l2-3h6l2 3h3v11H4z|M12 10a3.5 3.5 0 1 0 0 7a3.5 3.5 0 1 0 0-7z",
        "layers" to LAYERS,
        "layout" to "M4 4h16v5H4z|M4 11h6v9H4z|M12 11h8v9h-8z",
        "tools" to "M20 7l-3 3-3-3 3-3a5 5 0 0 0-6 6L4 17l3 3 7-7a5 5 0 0 0 6-6z",
        "settings" to "M12 3l8 4.5v9L12 21l-8-4.5v-9z|M12 9a3 3 0 1 0 0 6a3 3 0 1 0 0-6z",
        "line" to "M5 19L19 5",
        "cloud" to "M7 18a4 4 0 0 1-1-7.8A5 5 0 0 1 15.5 8 4.5 4.5 0 0 1 18 18z",
        "leader" to "M4 20L12 8h8|M4 20l1.2-5|M4 20l5-1.2",
        "rect" to "M4 6h16v12H4z",
        "ellipse" to "M12 6a8 6 0 1 0 0 12a8 6 0 1 0 0-12z",
        "sketch" to "M4 18c3-8 5 4 8-4s4-6 8-6",
        "text" to "M5 6h14|M12 6v13",
        "seq" to "$CIRCLE|M10.5 9.5l1.5-1v7",
        "dist" to "M3 7v10|M21 7v10|M3 12h18",
        "chain" to "M4 18l5-9 6 5 5-9|M4 18h.01|M9 9h.01|M15 14h.01|M20 5h.01",
        "area" to "M4 6h16v12H4z|M4 12l6-6|M4 18L16 6|M10 18l10-10|M16 18l4-4",
        "angle" to "M4 19h16|M4 19L16 5|M13 19a9 9 0 0 0-2.5-6.2",
        "arclen" to "M4 19A15 15 0 0 1 19 4|M2.5 19h3|M19 2.5v3",
        "radius" to "$CIRCLE|M12 12l6-6|M12 12h.01",
        "coord" to "M5 4v15h15|M5 19l9-9|M14 10h.01",
        "scale" to "M3 14h18v5H3z|M7 14v2.5|M11 14v2.5|M15 14v2.5|M19 14v2.5|M6 5v5|M10 6h.01|M10 9.5h.01|M14 10V5l4 5V5",
        "eye" to EYE,
        "eyeOff" to "$EYE|M4 4l16 16",
        "hideSel" to "$LAYERS_S|M16 15l5 5|M21 15l-5 5",
        "keepSel" to "$LAYERS_S|M15 18l2.5 2.5L22 15",
        "reset" to "M5 12a7 7 0 1 1 2 5|M5 19v-5h5",
        "extractText" to "M4 5h10|M9 5v10|M13 13l7 7|M13 13v6|M13 13h6",
        "star" to "F:M12 3l2.8 5.8 6.2.9-4.5 4.4 1 6.3L12 17.5 6.5 20.4l1-6.3L3 9.7l6.2-.9z",
        "starOutline" to "M12 3l2.8 5.8 6.2.9-4.5 4.4 1 6.3L12 17.5 6.5 20.4l1-6.3L3 9.7l6.2-.9z",
        "file" to "M6 3h8l5 5v13H6z|M14 3v5h5",
        "folder" to "M3 6h7l2 2h9v11H3z",
        "more" to "$CIRCLE|M8 12h.01|M12 12h.01|M16 12h.01",
        "person" to "M12 4a4 4 0 1 0 0 8a4 4 0 1 0 0-8z|M4 21c0-4 4-6 8-6s8 2 8 6",
        "up" to "M18 19H8V6|M4 10l4-4 4 4",
        "close" to "M6 6l12 12|M18 6L6 18",
        "undo" to "M9 7L4 12l5 5|M4 12h10a5 5 0 0 1 0 10h-2",
        "check" to "M5 12l5 5L20 7",
        "trash" to "M5 7h14|M9 7V4h6v3|M7 7l1 13h8l1-13",
        "share" to "M12 15V4|M8 8l4-4 4 4|M5 12v8h14v-8",
        "info" to "$CIRCLE|M12 11v6|M12 7.5h.01",
        "help" to "$CIRCLE|M9.5 9.5a2.5 2.5 0 1 1 3.5 2.3c-.7.4-1 1-1 1.7|M12 17h.01",
        "plus" to "M12 5v14|M5 12h14",
        "prev" to "M14 6l-6 6 6 6",
        "next" to "M10 6l6 6-6 6",
        "contrast" to "$CIRCLE|F:M12 3a9 9 0 0 1 0 18z",
        "broom" to "M19 4l-7 7|M9 10l5 5-3 5H5l-1-5z|M8 15l1 5",
        "collapse" to "M9 4v5H4|M15 4v5h5|M20 15h-5v5|M9 20v-5H4|M9 9L4 4|M15 9l5-5|M15 15l5 5|M9 15l-5 5",
        "rotate" to "M5 10a7.5 7.5 0 0 1 13-3.5|M18.5 3v3.8h-3.8|M19 14a7.5 7.5 0 0 1-13 3.5|M5.5 21v-3.8h3.8|M9.5 9.5h5v5h-5z",
        "marker" to "M14 4l6 6-9 9H7l-2 2H3l3-3v-4z|M11 7l6 6|F:M13 20h8v2h-8z",
        "gridlines" to "M8 3v18|M16 3v18|M3 8h18|M3 16h18",
        "donepath" to "M3 17l5-8 5 4 4-7|M14 18l2.5 2.5L21 16",
        "mark" to "$CIRCLE|M8 12l3 3 5-6",
        "gridpos" to "M6 3v18|M3 17h18|M6 9h8|M14 9v8|M14 9h.01",
        "pitch" to "M3 12h18|M3 8v8|M9 9.5v5|M15 9.5v5|M21 8v8",
        "oddcross" to "M12 3v18|M3 12h18|M8.5 8.5h7v7h-7z",
        "inkline" to "M4 17L20 7|M4 13.5v7|M20 3.5v7|M9 20h6",
        "count" to "M4 6h.01|M8 6h12|M4 12h.01|M8 12h12|M4 18h.01|M8 18h12",
        "traylist" to "M3 8h18|M3 16h18|M7 8v8|M12 8v8|M17 8v8",
        "status" to "M5 4h14v16H5z|M8 9l2 2 3-3|M8 15h8",
        "zoomIn" to "M10.5 4a6.5 6.5 0 1 0 0 13a6.5 6.5 0 1 0 0-13z|M15.5 15.5L20 20|M7.5 10.5h6|M10.5 7.5v6",
        "zoomOut" to "M10.5 4a6.5 6.5 0 1 0 0 13a6.5 6.5 0 1 0 0-13z|M15.5 15.5L20 20|M7.5 10.5h6",
        "advice" to "M9 18h6|M10 21h4|M12 3a6 6 0 0 0-4 10.5c.8.8 1 1.5 1 2.5h6c0-1 .2-1.7 1-2.5A6 6 0 0 0 12 3z",
        "materials" to "M3 8l9-5 9 5v8l-9 5-9-5z|M3 8l9 5 9-5|M12 13v8",
        "storage" to "M4 5h16v6H4z|M4 13h16v6H4z|M7 8h.01|M7 16h.01",
    )

    fun get(name: String, color: Int, stroke: Float = 1.7f): Drawable = IconDrawable(data[name] ?: data.getValue("file"), color, stroke)
}

class IconDrawable(spec: String, private var color: Int, private val stroke: Float) : Drawable() {
    private val strokes = ArrayList<Path>()
    private val fills = ArrayList<Path>()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }

    init {
        for (part in spec.split('|')) {
            try {
                if (part.startsWith("F:")) fills.add(PathParser.createPathFromPathData(part.substring(2)))
                else strokes.add(PathParser.createPathFromPathData(part))
            } catch (_: Exception) {
            }
        }
    }

    fun setColor(c: Int) {
        color = c; invalidateSelf()
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val s = minOf(b.width(), b.height()) / 24f
        canvas.save()
        canvas.translate(b.left + (b.width() - 24 * s) / 2, b.top + (b.height() - 24 * s) / 2)
        canvas.scale(s, s)
        paint.color = color
        paint.style = Paint.Style.FILL
        for (p in fills) canvas.drawPath(p, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stroke
        for (p in strokes) canvas.drawPath(p, paint)
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
    }

    override fun setColorFilter(cf: ColorFilter?) {
        paint.colorFilter = cf
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    override fun getIntrinsicWidth(): Int = -1
    override fun getIntrinsicHeight(): Int = -1
}
