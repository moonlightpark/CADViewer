package dev.cadviewer.app.view

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import dev.cadviewer.app.cad.ArcInfo
import dev.cadviewer.app.cad.COLOR_FG
import dev.cadviewer.app.cad.Drawing
import dev.cadviewer.app.cad.GridLocator
import dev.cadviewer.app.cad.Pitch
import dev.cadviewer.app.cad.Snapper
import dev.cadviewer.app.cad.Space
import dev.cadviewer.app.cad.TextItem
import dev.cadviewer.app.data.Anno
import dev.cadviewer.app.data.Fmt
import dev.cadviewer.app.data.Store
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Pan/zoom drawing canvas with snapping, measurement and markup tools. */
class CadView(context: Context) : View(context) {

    interface Listener {
        fun onToolChanged()
        fun onAskText(title: String, callback: (String) -> Unit)
        fun onMessage(msg: String)
        fun onSelection(anno: Anno?)
        fun onLayersChanged()
        fun onAnnosChanged()
        fun onAskMark(callback: (Int, String) -> Unit)
        fun onNavChanged()
        /** A tap while the reading guide is on: the text, symbol or layer under the finger (any may be absent). */
        fun onAdviceTap(text: String?, block: dev.cadviewer.app.cad.BlockStat?, layer: Int)
    }

    var listener: Listener? = null
    var drawing: Drawing? = null
        private set
    var spaceIndex = 0
        private set
    val space: Space? get() = drawing?.spaces?.getOrNull(spaceIndex)

    /** View centre in space-relative world units, and pixels per world unit. */
    private var cx = 0.0
    private var cy = 0.0
    private var scale = 1.0

    /** True while the view still shows the fit-to-screen framing; a resize then fits again. */
    private var fitted = false

    /** Height at the top of the view covered by an overlaid tool bar; fitting keeps the drawing below it. */
    var topInset = 0

    val annos = ArrayList<Anno>()

    /** Dims everything that is not highlighted, so tray content stands out from the background drawing. */
    @Volatile
    var focusHighlight = false
        set(v) {
            field = v; redraw()
        }

    /** While on, tapping the drawing explains what is under the finger instead of selecting annotations only. */
    var adviceMode = false

    /** "name|stock length" recorded with the next material path. */
    var materialSpec = ""

    /** Zooms about the middle of the visible canvas; used by the on-screen +/- buttons. */
    fun zoomBy(factor: Double) {
        if (space == null || width == 0) return
        zoomAt(width / 2f, (height + topInset) / 2f, factor)
        redrawView()
    }

    /** Spacing, in drawing units, used by the equal-spacing tool for the next path. */
    var pitchSpacing = 1500.0

    /** Places being stepped through (tray labels, block uses): x,y pairs relative to the space origin. */
    var navPts: FloatArray? = null
        private set
    var navIndex = 0
        private set
    var navTitle = ""
        private set
    var tool: String? = null
        private set
    private val pending = ArrayList<Double>()
    private val sketch = ArrayList<Double>()
    var selected: Anno? = null
        private set
    private var highlight: TextItem? = null
    private var snapX = Float.NaN
    private var snapY = Float.NaN
    private var snapKind = Snapper.NONE

    private val density = resources.displayMetrics.density
    private val mmPx = resources.displayMetrics.xdpi / 25.4f
    private var bgWhite = false
    private var mono = false
    private var lineweights = false
    private var fg = Color.WHITE
    private var bg = Color.BLACK
    private var typeface: Typeface = Typeface.SANS_SERIF
    private var hlOn = true
    private var gridOn = true
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val gridText = Paint(Paint.ANTI_ALIAS_FLAG)
    private var hlColor = 0xFFE6FF00.toInt()

    private val ui = Renderer()
    private val bgRenderer = Renderer()
    private val worker = Executors.newSingleThreadExecutor()
    private var cache: Bitmap? = null
    private var cacheCx = 0.0
    private var cacheCy = 0.0
    private var cacheScale = 1.0
    private var cacheGen = -1
    private var gen = 0
    private var rendering = false
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    private val annoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val annoFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 13.5f * density; typeface = Typeface.DEFAULT_BOLD }
    private val labelBg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tmpPath = Path()
    private val tmpRect = RectF()

    init {
        applySettings()
    }

    // ------------------------------------------------------------------ public API

    fun applySettings() {
        val mode = Store.bgMode
        bgWhite = mode == 1; mono = Store.mono; lineweights = Store.lineweights
        bg = BACKGROUNDS[mode]
        fg = if (bgWhite) Color.BLACK else Color.WHITE
        typeface = Fonts.current()
        hlOn = Store.highlightOn; hlColor = Store.highlightColor
        gridOn = Store.gridOn
        gridPaint.strokeWidth = 1.3f * density
        gridPaint.pathEffect = android.graphics.DashPathEffect(floatArrayOf(11 * density, 6 * density), 0f)
        gridText.textSize = 12f * density; gridText.typeface = Typeface.create(typeface, Typeface.BOLD)
        labelPaint.typeface = Typeface.create(typeface, Typeface.BOLD)
        redraw()
    }

    fun setDrawing(d: Drawing) {
        drawing = d
        spaceIndex = 0
        post { zoomExtents() }
    }

    fun setSpace(index: Int) {
        spaceIndex = index
        cancelTool()
        highlight = null
        zoomExtents()
    }

    fun redraw() {
        gen++
        invalidate()
    }

    fun zoomExtents() {
        val sp = space ?: return
        if (width == 0 || height == 0) return
        if (sp.isEmpty) {
            cx = 0.0; cy = 0.0; scale = 1.0
        } else {
            val w = max((sp.maxX - sp.minX).toDouble(), 1e-9)
            val h = max((sp.maxY - sp.minY).toDouble(), 1e-9)
            val inset = topInset.coerceIn(0, height / 2)
            scale = min(width / w, (height - inset) / h) * 0.92
            cx = (sp.minX + sp.maxX) / 2.0
            cy = (sp.minY + sp.maxY) / 2.0 + inset / (2 * scale)
        }
        fitted = true
        redraw()
    }

    fun zoomToText(t: TextItem) {
        highlight = t
        fitted = false
        scale = (22 * density / max(t.h, 1e-6f)).toDouble().coerceAtMost(scale * 1e4)
        cx = t.x.toDouble(); cy = t.y.toDouble()
        redraw()
    }

    fun snapshot(): Bitmap {
        val b = Bitmap.createBitmap(max(width, 1), max(height, 1), Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(bg)
        space?.let { ui.draw(c, it, cx, cy, scale, width / 2f, height / 2f, 0f, 0f, width.toFloat(), height.toFloat(), 0) }
        drawOverlays(c)
        return b
    }

    fun startTool(name: String) {
        tool = name
        pending.clear(); sketch.clear()
        select(null)
        listener?.onToolChanged()
        invalidate()
    }

    fun cancelTool() {
        if (tool == null && pending.isEmpty()) return
        tool = null
        pending.clear(); sketch.clear()
        snapX = Float.NaN
        listener?.onToolChanged()
        invalidate()
    }

    fun undoPoint() {
        if (pending.size >= 2) {
            pending.removeAt(pending.size - 1); pending.removeAt(pending.size - 1)
        } else if (annos.isNotEmpty() && tool != null) {
            val sp = space?.name
            val idx = annos.indexOfLast { it.space == sp }
            if (idx >= 0) {
                annos.removeAt(idx); listener?.onAnnosChanged()
            }
        }
        invalidate()
    }

    /** Completes a multi-point tool (continuous distance, area). */
    fun finishTool() {
        val t = tool ?: return
        val n = pending.size / 2
        val enough = if (t == "area") n >= 3 else n >= 2
        if (!needsFinish) return
        if (!enough) listener?.onMessage("점을 더 지정하세요")
        else when (t) {
            "pitch" -> addAnno(Anno(t, pending.toDoubleArray(), "", Store.annoColor, space!!.name, doubleArrayOf(pitchSpacing)))
            "donepath" -> addAnno(Anno(t, pending.toDoubleArray(), "", MARK_COLORS[0], space!!.name))
            "matpath" -> addAnno(Anno(t, pending.toDoubleArray(), materialSpec, MATERIAL_COLOR, space!!.name))
            else -> addAnno(Anno(t, pending.toDoubleArray(), "", Store.annoColor, space!!.name))
        }
        pending.clear()
        invalidate()
    }

    val needsFinish: Boolean get() = tool == "chain" || tool == "area" || tool == "pitch" || tool == "donepath" || tool == "matpath"

    // ------------------------------------------------------------------ stepping through places

    /** Starts stepping through [pts]; [frame] is the world size that should fill about half the screen width. */
    fun startNav(title: String, pts: FloatArray, frame: Double) {
        if (pts.size < 2) return
        cancelTool(); select(null)
        navPts = pts; navTitle = title; navIndex = 0
        if (frame > 0 && width > 0) scale = max(scale, width * 0.5 / frame)
        goToNav()
    }

    fun navStep(delta: Int) {
        val n = (navPts ?: return).size / 2
        navIndex = ((navIndex + delta) % n + n) % n
        goToNav()
    }

    fun stopNav() {
        if (navPts == null) return
        navPts = null
        listener?.onNavChanged()
        invalidate()
    }

    private fun goToNav() {
        val p = navPts ?: return
        cx = p[navIndex * 2].toDouble(); cy = p[navIndex * 2 + 1].toDouble()
        // keep the spot clear of the bars at the top
        cy += topInset / (2 * scale)
        fitted = false
        listener?.onNavChanged()
        redraw()
    }

    /** Centres the view on an absolute drawing point without changing the zoom unless it is very far out. */
    private var doubleTapTime = 0L

    /** Moves the view to the middle of the drawing without changing the zoom. */
    fun centerDrawing() {
        val sp = space ?: return
        if (sp.isEmpty) return
        val inset = topInset.coerceIn(0, height / 2)
        cx = (sp.minX + sp.maxX) / 2.0
        cy = (sp.minY + sp.maxY) / 2.0 + inset / (2 * scale)
        fitted = false
        redraw()
        listener?.onMessage("도면 중앙으로 이동했습니다")
    }

    fun zoomToPoint(x: Double, y: Double) {
        val sp = space ?: return
        cx = x - sp.ox; cy = y - sp.oy
        val fit = if (sp.isEmpty) scale else min(width / max((sp.maxX - sp.minX).toDouble(), 1e-9), height / max((sp.maxY - sp.minY).toDouble(), 1e-9))
        scale = max(scale, fit * 4)
        fitted = false
        redraw()
    }

    fun deleteSelected() {
        val a = selected ?: return
        annos.remove(a)
        select(null)
        listener?.onAnnosChanged()
        invalidate()
    }

    fun clearAnnos() {
        val sp = space?.name
        annos.removeAll { it.space == sp }
        select(null)
        listener?.onAnnosChanged()
        invalidate()
    }

    /** Removes every annotation of this drawing, on all layouts. */
    fun clearAllAnnos() {
        annos.clear()
        select(null)
        listener?.onAnnosChanged()
        invalidate()
    }

    fun select(a: Anno?) {
        if (selected === a) return
        selected = a
        listener?.onSelection(a)
        invalidate()
    }

    fun toolHint(): String = when (tool) {
        "line" -> "선: 시작점과 끝점을 탭하세요"
        "cloud" -> "클라우드: 대각선 두 점을 탭하세요"
        "leader" -> "지시선: 화살표 위치, 문자 위치 순으로 탭하세요"
        "rect" -> "사각형: 대각선 두 점을 탭하세요"
        "ellipse" -> "타원: 대각선 두 점을 탭하세요"
        "sketch" -> "스케치: 한 손가락으로 그리세요 (두 손가락으로 이동)"
        "text" -> "텍스트: 넣을 위치를 탭하세요"
        "seq" -> "시퀀스: 번호를 넣을 위치를 탭하세요"
        "dist" -> "거리: 두 점을 탭 (길게 눌러 끌면 확대경)"
        "chain" -> "연속: 점을 차례로 탭한 뒤 완료를 누르세요"
        "area" -> "영역: 꼭짓점을 차례로 탭한 뒤 완료를 누르세요"
        "angle" -> "각도: 첫 변의 점, 꼭짓점, 둘째 변의 점 순으로 탭하세요"
        "arclen" -> "호 길이: 호나 원을 탭하세요"
        "radius" -> "반지름: 호나 원을 탭하세요"
        "coord" -> "좌표: 점을 탭하세요"
        "pickHide" -> "숨길 레이어의 객체를 탭하세요"
        "pickKeep" -> "남길 레이어의 객체를 탭하세요"
        "gridpos" -> "기준 위치: 점을 탭하면 가까운 X/Y 기준선에서의 거리를 표시합니다"
        "pitch" -> "등간격: 경로의 점을 차례로 탭한 뒤 완료를 누르세요"
        "donepath" -> "완료 구간: 설치를 마친 경로의 점을 차례로 탭한 뒤 완료를 누르세요"
        "mark" -> "작업 표시: 표시할 위치를 탭하세요"
        "matpath" -> "자재 경로: 자재가 놓일 경로의 꺾이는 점을 차례로 탭한 뒤 완료를 누르세요"
        else -> ""
    }

    // ------------------------------------------------------------------ coordinates

    private fun sx(rel: Double): Float = ((rel - cx) * scale).toFloat() + width / 2f
    private fun sy(rel: Double): Float = height / 2f - ((rel - cy) * scale).toFloat()
    private fun wx(screen: Float): Double = cx + (screen - width / 2f) / scale
    private fun wy(screen: Float): Double = cy + (height / 2f - screen) / scale
    private fun ax(a: Anno, i: Int): Float = sx(a.pts[i * 2] - space!!.ox)
    private fun ay(a: Anno, i: Int): Float = sy(a.pts[i * 2 + 1] - space!!.oy)

    private fun mapColor(c: Int): Int {
        if (mono || c == COLOR_FG) return fg
        val luma = (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000
        if (bgWhite && luma > 185) return Color.rgb(Color.red(c) * 5 / 10, Color.green(c) * 5 / 10, Color.blue(c) * 5 / 10)
        if (!bgWhite && luma < 70) return 0xFF8A8A8A.toInt()
        return c
    }

    // ------------------------------------------------------------------ rendering

    private inner class Renderer {
        private val buf = FloatArray(8192)
        private var bn = 0
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.BUTT }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.SANS_SERIF }
        private val path = Path()
        private val hair = max(1f, density * 0.45f)

        private fun flush(c: Canvas) {
            if (bn > 0) {
                c.drawLines(buf, 0, bn, line); bn = 0
            }
        }

        private fun seg(c: Canvas, x1: Float, y1: Float, x2: Float, y2: Float, l: Float, t: Float, r: Float, b: Float) {
            if ((x1 < l && x2 < l) || (x1 > r && x2 > r) || (y1 < t && y2 < t) || (y1 > b && y2 > b)) return
            var ax = x1
            var ay = y1
            var bx = x2
            var by = y2
            if (abs(ax) > LIMIT || abs(ay) > LIMIT || abs(bx) > LIMIT || abs(by) > LIMIT) {
                // Liang–Barsky against a padded viewport keeps coordinates in a range the rasteriser handles
                val dx = (bx - ax).toDouble()
                val dy = (by - ay).toDouble()
                var t0 = 0.0
                var t1 = 1.0
                val p = doubleArrayOf(-dx, dx, -dy, dy)
                val q = doubleArrayOf((ax - (l - 64)).toDouble(), ((r + 64) - ax).toDouble(), (ay - (t - 64)).toDouble(), ((b + 64) - ay).toDouble())
                for (i in 0..3) {
                    if (p[i] == 0.0) {
                        if (q[i] < 0) return
                    } else {
                        val u = q[i] / p[i]
                        if (p[i] < 0) {
                            if (u > t1) return
                            if (u > t0) t0 = u
                        } else {
                            if (u < t0) return
                            if (u < t1) t1 = u
                        }
                    }
                }
                val ox = ax
                val oy = ay
                ax = (ox + t0 * dx).toFloat(); ay = (oy + t0 * dy).toFloat()
                bx = (ox + t1 * dx).toFloat(); by = (oy + t1 * dy).toFloat()
            }
            if (bn + 4 > buf.size) flush(c)
            buf[bn] = ax; buf[bn + 1] = ay; buf[bn + 2] = bx; buf[bn + 3] = by
            bn += 4
        }

        private fun stroke(color: Int, lw: Int, neon: Boolean = false) {
            // Thick mode: every line is drawn bold, and lines with their own lineweight keep their relative
            // thickness on top of that. Most drawings store "default" for nearly all lines, so showing only the
            // stored weights would change nothing visible.
            val w = if (!lineweights) hair else max(hair * 2.4f, if (lw > 25) lw / 100f * mmPx * 0.6f else 0f)
            line.alpha = 255
            if (neon) {
                line.color = hlColor; line.strokeWidth = max(w, hair * 1.9f)
            } else {
                line.color = mapColor(color); line.strokeWidth = w
            }
        }

        /** Highlighter-pen band drawn under an item on a white background, where a neon line alone would vanish. */
        private fun marker() {
            line.color = hlColor; line.alpha = 190; line.strokeWidth = hair * 6f
        }

        fun draw(c: Canvas, sp: Space, cx: Double, cy: Double, s: Double, px: Float, py: Float, l: Float, t: Float, r: Float, b: Float, depth: Int) {
            val layers = drawing?.layers ?: return
            val wl = cx + (l - px) / s
            val wr = cx + (r - px) / s
            val wt = cy + (py - t) / s
            val wb = cy + (py - b) / s

            for (f in sp.fills) {
                if (!layers[f.layer].visible) continue
                if (f.maxX < wl || f.minX > wr || f.maxY < wb || f.minY > wt) continue
                if ((f.maxX - f.minX) * s < 0.7 && (f.maxY - f.minY) * s < 0.7) continue
                path.rewind()
                path.fillType = Path.FillType.EVEN_ODD
                for (loop in f.loops) {
                    var i = 0
                    while (i + 1 < loop.size) {
                        val x = (((loop[i] - cx) * s).toFloat() + px).coerceIn(-LIMIT, LIMIT)
                        val y = (py - ((loop[i + 1] - cy) * s).toFloat()).coerceIn(-LIMIT, LIMIT)
                        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                        i += 2
                    }
                    path.close()
                }
                val fh = hlOn && (f.hl || layers[f.layer].highlight)
                fill.color = if (fh) hlColor else mapColor(f.color)
                fill.alpha = if (fh) max(f.alpha, 110) else if (focusHighlight && hlOn) f.alpha / 6 else f.alpha
                c.drawPath(path, fill)
            }

            for (bt in sp.batches) {
                if (!layers[bt.layer].visible) continue
                if (bt.maxX < wl || bt.minX > wr || bt.maxY < wb || bt.minY > wt) continue
                val h = hlOn && (bt.hl || layers[bt.layer].highlight)
                val p = bt.pts
                val n = bt.n
                // on white the highlighted lines are drawn twice: a neon band first, then the line itself
                for (pass in (if (h && bgWhite) 0 else 1)..1) {
                    if (pass == 0) marker() else stroke(bt.color, bt.lw, h && !bgWhite)
                    if (focusHighlight && hlOn && !h) line.alpha = DIM
                    var i = 0
                    while (i < n) {
                        seg(c, ((p[i] - cx) * s).toFloat() + px, py - ((p[i + 1] - cy) * s).toFloat(),
                            ((p[i + 2] - cx) * s).toFloat() + px, py - ((p[i + 3] - cy) * s).toFloat(), l, t, r, b)
                        i += 4
                    }
                    flush(c)
                }
            }

            for (a in sp.arcs) {
                if (!layers[a.layer].visible) continue
                val rp = a.r * s
                if (rp < 0.35) continue
                val scx = ((a.cx - cx) * s).toFloat() + px
                val scy = py - ((a.cy - cy) * s).toFloat()
                if (scx + rp < l || scx - rp > r || scy + rp < t || scy - rp > b) continue
                val h = hlOn && (a.hl || layers[a.layer].highlight)
                val sweep = a.sweep
                val n = min(4096, max(if (abs(sweep) > 6.2) 8 else 2, ceil(abs(sweep) * sqrt(rp / 2.0)).toInt()))
                val step = sweep / n
                val cs = cos(step)
                val sn = sin(step)
                for (pass in (if (h && bgWhite) 0 else 1)..1) {
                    flush(c)
                    if (pass == 0) marker() else stroke(a.color, a.lw, h && !bgWhite)
                    if (focusHighlight && hlOn && !h) line.alpha = DIM
                    var dx = rp * cos(a.a0)
                    var dy = rp * sin(a.a0)
                    var x0 = scx + dx.toFloat()
                    var y0 = scy - dy.toFloat()
                    for (k in 0 until n) {
                        val ndx = dx * cs - dy * sn
                        dy = dx * sn + dy * cs
                        dx = ndx
                        val x1 = scx + dx.toFloat()
                        val y1 = scy - dy.toFloat()
                        seg(c, x0, y0, x1, y1, l, t, r, b)
                        x0 = x1; y0 = y1
                    }
                    flush(c)
                }
            }
            line.alpha = 255

            for (tx in sp.texts) {
                if (!layers[tx.layer].visible) continue
                val ph = (tx.h * s).toFloat()
                if (ph < 1.2f) continue
                val ax = ((tx.x - cx) * s).toFloat() + px
                val ay = py - ((tx.y - cy) * s).toFloat()
                val reach = ph * (tx.maxLen * max(1f, tx.widthFactor) + tx.lines.size * 1.8f + 1f)
                if (ax + reach < l || ax - reach > r || ay + reach < t || ay - reach > b) continue
                val th = hlOn && (tx.hl || layers[tx.layer].highlight)
                val color = if (th && !bgWhite) hlColor else mapColor(tx.color)
                if (ph < 4f) {
                    // too small to read: draw a stand-in stroke along the baseline
                    val len = ph * tx.maxLen * 0.62f * tx.widthFactor
                    val rad = Math.toRadians(tx.rot.toDouble())
                    val ux = cos(rad).toFloat()
                    val uy = -sin(rad).toFloat()
                    val start = -len * tx.hAlign / 2f
                    line.color = color; line.alpha = if (focusHighlight && hlOn && !th) DIM else 150; line.strokeWidth = max(1f, ph * 0.5f)
                    c.drawLine(ax + ux * start, ay + uy * start, ax + ux * (start + len), ay + uy * (start + len), line)
                    line.alpha = 255
                    continue
                }
                if (ph > 3000f) continue
                text.color = color
                if (focusHighlight && hlOn && !th) text.alpha = DIM + 25
                text.typeface = typeface
                text.textSize = ph / 0.72f
                text.textScaleX = tx.widthFactor.coerceIn(0.2f, 3f)
                c.save()
                c.translate(ax, ay)
                if (tx.rot != 0f) c.rotate(-tx.rot)
                val lh = ph * 1.67f
                val total = ph + (tx.lines.size - 1) * lh
                for (k in tx.lines.indices) {
                    val str = tx.lines[k]
                    if (str.isEmpty()) continue
                    val w = if (tx.hAlign == 0 && !(th && bgWhite)) 0f else text.measureText(str)
                    val base = when (tx.vAlign) {
                        3 -> ph + k * lh
                        2 -> ph + k * lh - total / 2
                        1 -> ph + k * lh - total
                        else -> k * lh
                    }
                    if (th && bgWhite) {
                        // highlighter band behind the text
                        fill.color = hlColor; fill.alpha = 200
                        val x0 = -w * tx.hAlign / 2f
                        c.drawRect(x0 - ph * 0.15f, base - ph * 1.15f, x0 + w + ph * 0.15f, base + ph * 0.3f, fill)
                    }
                    c.drawText(str, -w * tx.hAlign / 2f, base, text)
                }
                c.restore()
            }

            if (depth == 0 && sp.viewports.isNotEmpty()) {
                val model = drawing?.model ?: return
                for (vp in sp.viewports) {
                    val vcx = ((vp.pcx - cx) * s).toFloat() + px
                    val vcy = py - ((vp.pcy - cy) * s).toFloat()
                    val hw = (vp.pw * s / 2).toFloat()
                    val hh = (vp.ph * s / 2).toFloat()
                    val cl = max(l, vcx - hw)
                    val ct = max(t, vcy - hh)
                    val cr = min(r, vcx + hw)
                    val cb = min(b, vcy + hh)
                    if (cl >= cr || ct >= cb) continue
                    c.save()
                    c.clipRect(cl, ct, cr, cb)
                    draw(c, model, vp.mcx - model.ox, vp.mcy - model.oy, s * vp.scale, vcx, vcy, cl, ct, cr, cb, 1)
                    c.restore()
                }
            }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // rotating the screen refits a drawing that was shown whole, and keeps a zoomed-in view where it was
        if ((oldw == 0 || fitted) && drawing != null) zoomExtents() else redraw()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(bg)
        val sp = space ?: return
        val heavy = isHeavy(sp)
        if (!heavy) {
            ui.draw(canvas, sp, cx, cy, scale, width / 2f, height / 2f, 0f, 0f, width.toFloat(), height.toFloat(), 0)
        } else {
            val bmp = cache
            if (bmp != null && !bmp.isRecycled) {
                val k = (scale / cacheScale).toFloat()
                canvas.save()
                canvas.translate(((cacheCx - cx) * scale).toFloat() + width / 2f, height / 2f - ((cacheCy - cy) * scale).toFloat())
                canvas.scale(k, k)
                canvas.drawBitmap(bmp, -bmp.width / 2f, -bmp.height / 2f, bmpPaint)
                canvas.restore()
            }
            if (bmp == null || cacheGen != gen || cacheCx != cx || cacheCy != cy || cacheScale != scale) requestRender(sp)
        }
        drawOverlays(canvas)
    }

    private fun requestRender(sp: Space) {
        if (rendering || width == 0 || height == 0) return
        rendering = true
        val rcx = cx
        val rcy = cy
        val rs = scale
        val rg = gen
        val w = width
        val h = height
        worker.execute {
            val bmp = try {
                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
                    val c = Canvas(it)
                    c.drawColor(bg)
                    bgRenderer.draw(c, sp, rcx, rcy, rs, w / 2f, h / 2f, 0f, 0f, w.toFloat(), h.toFloat(), 0)
                }
            } catch (_: Throwable) {
                null
            }
            post {
                rendering = false
                if (bmp != null) {
                    val old = cache
                    cache = bmp; cacheCx = rcx; cacheCy = rcy; cacheScale = rs; cacheGen = rg
                    old?.recycle()
                }
                invalidate()
            }
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        worker.shutdown()
    }

    // ------------------------------------------------------------------ overlays (annotations, tool feedback)

    private fun drawOverlays(c: Canvas) {
        val sp = space ?: return
        drawGrid(c, sp)
        drawInk(c, sp)
        drawFitMarks(c)
        highlight?.let { t ->
            val x = sx(t.x.toDouble())
            val y = sy(t.y.toDouble())
            annoPaint.color = 0xFFFFD400.toInt(); annoPaint.strokeWidth = 2.5f * density
            val r = max(18 * density, (t.h * scale * 1.4).toFloat())
            c.drawCircle(x, y, r, annoPaint)
        }
        for (a in annos) if (a.space == sp.name) drawAnno(c, a, a === selected)
        // in-progress tool
        val n = pending.size / 2
        if (n > 0 || sketch.size >= 4) {
            annoPaint.color = Store.annoColor; annoPaint.strokeWidth = 2f * density
            tmpPath.rewind()
            for (i in 0 until n) {
                val x = sx(pending[i * 2] - sp.ox)
                val y = sy(pending[i * 2 + 1] - sp.oy)
                if (i == 0) tmpPath.moveTo(x, y) else tmpPath.lineTo(x, y)
                c.drawRect(x - 4 * density, y - 4 * density, x + 4 * density, y + 4 * density, annoPaint)
            }
            if (tool == "area" && n >= 3) tmpPath.close()
            c.drawPath(tmpPath, annoPaint)
            if (sketch.size >= 4) {
                tmpPath.rewind()
                for (i in 0 until sketch.size / 2) {
                    val x = sx(sketch[i * 2] - sp.ox)
                    val y = sy(sketch[i * 2 + 1] - sp.oy)
                    if (i == 0) tmpPath.moveTo(x, y) else tmpPath.lineTo(x, y)
                }
                c.drawPath(tmpPath, annoPaint)
            }
            if ((tool == "chain" || tool == "pitch" || tool == "donepath" || tool == "matpath") && n >= 2) label(c, Fmt.length(pathLength(pending, false)), sx(pending[n * 2 - 2] - sp.ox), sy(pending[n * 2 - 1] - sp.oy) - 14 * density, Store.annoColor)
        }
        navPts?.let { p ->
            annoFill.color = 0xFFFFD400.toInt(); annoFill.alpha = 150
            val n = p.size / 2
            if (n <= 600) for (i in 0 until n) if (i != navIndex) {
                val x = sx(p[i * 2].toDouble())
                val y = sy(p[i * 2 + 1].toDouble())
                if (x > 0 && x < width && y > 0 && y < height) c.drawCircle(x, y, 5 * density, annoFill)
            }
            annoFill.alpha = 255
            annoPaint.color = 0xFFFFD400.toInt(); annoPaint.strokeWidth = 3f * density
            c.drawCircle(sx(p[navIndex * 2].toDouble()), sy(p[navIndex * 2 + 1].toDouble()), 22 * density, annoPaint)
        }
        if (precise) drawPrecise(c, sp)
        if (!snapX.isNaN() && tool != null) snapMarker(c, snapX, snapY, snapKind)
    }

    /**
     * Reference lines through the drawing's X/Y grid labels. Each line carries its name at the edge of the
     * screen it enters from, so the grid stays readable when zoomed in far from the labels themselves.
     */
    /** Positions to ring on the drawing with a tag, e.g. cross and odd-size tray fittings. Points are relative to the space origin. */
    class FitMark(val pts: FloatArray, val color: Int, val tag: String)

    var fitMarks: List<FitMark>? = null
        set(v) {
            field = v; invalidate()
        }

    private fun drawFitMarks(c: Canvas) {
        val marks = fitMarks ?: return
        val r = 11f * density
        var shown = 0
        for (m in marks) for (i in 0 until m.pts.size / 2) {
            val x = sx(m.pts[i * 2].toDouble())
            val y = sy(m.pts[i * 2 + 1].toDouble())
            if (x < -r || x > width + r || y < topInset - r || y > height + r) continue
            shown++
        }
        for (m in marks) {
            annoPaint.color = m.color; annoPaint.strokeWidth = 3f * density
            for (i in 0 until m.pts.size / 2) {
                val x = sx(m.pts[i * 2].toDouble())
                val y = sy(m.pts[i * 2 + 1].toDouble())
                if (x < -r || x > width + r || y < topInset - r || y > height + r) continue
                c.drawCircle(x, y, r, annoPaint)
                // tags only while few enough marks are in view to read them
                if (shown <= 30) label(c, m.tag, x, y - r - 9 * density, m.color)
            }
        }
        annoPaint.strokeWidth = 2f * density
    }

    /** Chalk lines for anchor marking, shown over the drawing while set (see [InkPlan]). */
    var inkRows: List<dev.cadviewer.app.cad.InkRow>? = null
        set(v) {
            field = v; invalidate()
        }

    private fun drawInk(c: Canvas, sp: Space) {
        val rows = inkRows ?: return
        val k = 5f * density
        val old = gridPaint.color
        gridPaint.color = INK_COLOR; gridPaint.alpha = 255
        annoPaint.color = INK_COLOR; annoPaint.strokeWidth = 2f * density
        // labels only while few enough lines are in view to read them
        class Vis(val i: Int, val x0: Float, val y0: Float, val x1: Float, val y1: Float)
        val vis = ArrayList<Vis>()
        val points = ArrayList<FloatArray>()
        var labelled = false
        for ((i, r) in rows.withIndex()) {
            val n = r.count
            if (n == 0) continue
            // run the line back to the reference line the first distance is measured from
            var a = if (r.vertical) r.pts[1] else r.pts[0]
            var b = if (r.vertical) r.pts[n * 2 - 1] else r.pts[n * 2 - 2]
            GridLocator.nearest(sp.gridLines, !r.vertical, r.pts[0], r.pts[1])?.let { a = min(a, it.line.pos) }
            GridLocator.nearest(sp.gridLines, !r.vertical, r.pts[n * 2 - 2], r.pts[n * 2 - 1])?.let { b = max(b, it.line.pos) }
            val x0 = (if (r.vertical) sx(r.pos) else sx(a)).coerceIn(-LIMIT, LIMIT)
            val x1 = (if (r.vertical) sx(r.pos) else sx(b)).coerceIn(-LIMIT, LIMIT)
            val y0 = (if (r.vertical) sy(a) else sy(r.pos)).coerceIn(-LIMIT, LIMIT)
            val y1 = (if (r.vertical) sy(b) else sy(r.pos)).coerceIn(-LIMIT, LIMIT)
            if (max(x0, x1) < 0 || min(x0, x1) > width || max(y0, y1) < topInset || min(y0, y1) > height) continue
            tmpPath.rewind(); tmpPath.moveTo(x0, y0); tmpPath.lineTo(x1, y1)
            c.drawPath(tmpPath, gridPaint)
            for (j in 0 until n) {
                val x = sx(r.pts[j * 2])
                val y = sy(r.pts[j * 2 + 1])
                if (x < -20 || x > width + 20 || y < -20 || y > height + 20) continue
                c.drawLine(x - k, y - k, x + k, y + k, annoPaint)
                c.drawLine(x - k, y + k, x + k, y - k, annoPaint)
                points.add(floatArrayOf(x, y, i.toFloat(), j.toFloat()))
            }
            vis.add(Vis(i, x0, y0, x1, y1))
        }
        // each anchor carries both distances, X and Y; a label that would cover one already drawn waits
        // until the view is zoomed in far enough
        if (points.size <= 60) {
            val cache = HashMap<Int, List<String>>()
            val taken = ArrayList<FloatArray>()
            for (p in points) {
                val ri = p[2].toInt()
                val texts = cache.getOrPut(ri) { dev.cadviewer.app.cad.InkPlan.labels(rows[ri], sp.gridLines) { Fmt.length(it) } }
                val t = texts[p[3].toInt()]
                val hw = labelPaint.measureText(t) / 2 + 10 * density
                val hh = labelPaint.textSize
                val y = p[1] + 20 * density
                if (taken.any { abs(it[0] - p[0]) < it[2] + hw && abs(it[1] - y) < it[3] + hh }) continue
                taken.add(floatArrayOf(p[0], y, hw, hh))
                label(c, t, p[0], y, INK_COLOR)
            }
            labelled = taken.size == points.size
        }
        if (vis.size <= 24 && !labelled) for (v in vis) {
            val r = rows[v.i]
            val s = (v.i + 1).toString() + ") " + r.base.name + (if (abs(r.offset) < 1e-6) " 선 위" else " " + Fmt.length(abs(r.offset)))
            // anchor the label where the line is on screen
            val lx = ((max(min(v.x0, v.x1), 0f) + min(max(v.x0, v.x1), width.toFloat())) / 2)
            val ly = ((max(min(v.y0, v.y1), topInset.toFloat()) + min(max(v.y0, v.y1), height.toFloat())) / 2)
            if (r.vertical) label(c, s, lx + labelPaint.measureText(s) / 2 + 10 * density, ly, INK_COLOR) else label(c, s, lx, ly - 11 * density, INK_COLOR)
        }
        gridPaint.color = old
    }

    private fun drawGrid(c: Canvas, sp: Space) {
        val lines = sp.gridLines
        if (!gridOn || lines.isEmpty()) return
        val top = topInset + 4 * density
        val tagH = gridText.textSize
        // A drawing may hold several plans, each with its own X/Y grid. Only the plan that dominates the
        // screen gets its grid drawn; zoomed out over many plans, none does.
        var only = -1
        val boxes = sp.gridBoxes
        if (boxes.size > 1) {
            only = -2
            var bestArea = 0f
            val viewH = height - topInset
            for (g in boxes.indices) {
                val b = boxes[g]
                val l = sx(b[0].toDouble())
                val r = sx(b[2].toDouble())
                val t = sy(b[3].toDouble())
                val bt = sy(b[1].toDouble())
                val w = min(r, width.toFloat()) - max(l, 0f)
                val h = min(bt, height.toFloat()) - max(t, topInset.toFloat())
                if (w <= 0 || h <= 0) continue
                // big enough on screen: the visible part spans 40% of the view one way or the other
                if (w < 0.4f * width && h < 0.4f * viewH) continue
                if (w * h > bestArea) {
                    bestArea = w * h; only = g
                }
            }
            if (only == -2) return
        }
        var lastTag = -1e9f
        var lastVertical = true
        for (g in lines) {
            if (only >= 0 && g.group != only) continue
            val color = if (g.name[0] == 'X') 0xFFFF5CCB.toInt() else 0xFF35D0FF.toInt()
            if (g.vertical != lastVertical) {
                lastVertical = g.vertical; lastTag = -1e9f
            }
            val w = gridText.measureText(g.name)
            val tx: Float
            val ty: Float
            if (g.vertical) {
                val x = sx(g.pos)
                if (x < -4 || x > width + 4) continue
                val y1 = sy(g.to).coerceIn(-LIMIT, LIMIT)
                val y2 = sy(g.from).coerceIn(-LIMIT, LIMIT)
                if (y2 < 0 || y1 > height) continue
                gridPaint.color = color; gridPaint.alpha = 215
                tmpPath.rewind(); tmpPath.moveTo(x, max(y1, -8f)); tmpPath.lineTo(x, min(y2, height + 8f))
                c.drawPath(tmpPath, gridPaint)
                if (x - lastTag < w + 14 * density) continue
                lastTag = x; tx = x; ty = max(y1, top) + tagH
            } else {
                val y = sy(g.pos)
                if (y < -4 || y > height + 4) continue
                val x1 = sx(g.from).coerceIn(-LIMIT, LIMIT)
                val x2 = sx(g.to).coerceIn(-LIMIT, LIMIT)
                if (x2 < 0 || x1 > width) continue
                gridPaint.color = color; gridPaint.alpha = 215
                tmpPath.rewind(); tmpPath.moveTo(max(x1, -8f), y); tmpPath.lineTo(min(x2, width + 8f), y)
                c.drawPath(tmpPath, gridPaint)
                if (abs(y - lastTag) < tagH + 12 * density) continue   // lines come bottom-up on screen
                lastTag = y; tx = max(x1, 4 * density) + w / 2 + 5 * density; ty = y + tagH * 0.36f
            }
            tmpRect.set(tx - w / 2 - 5 * density, ty - tagH * 0.95f, tx + w / 2 + 5 * density, ty + tagH * 0.38f)
            labelBg.color = color
            c.drawRoundRect(tmpRect, 4 * density, 4 * density, labelBg)
            gridText.color = Color.BLACK
            c.drawText(g.name, tx - w / 2, ty, gridText)
        }
    }

    /** Marker shape tells which kind of point was caught: square end, triangle mid, cross intersection, circle centre. */
    private fun snapMarker(c: Canvas, x: Float, y: Float, kind: Int) {
        val k = 7.5f * density
        annoPaint.color = 0xFF00E5FF.toInt(); annoPaint.strokeWidth = 1.8f * density
        when (kind) {
            Snapper.END -> c.drawRect(x - k, y - k, x + k, y + k, annoPaint)
            Snapper.MID -> {
                tmpPath.rewind(); tmpPath.moveTo(x, y - k); tmpPath.lineTo(x + k, y + k); tmpPath.lineTo(x - k, y + k); tmpPath.close()
                c.drawPath(tmpPath, annoPaint)
            }
            Snapper.INTERSECTION -> {
                c.drawLine(x - k, y - k, x + k, y + k, annoPaint); c.drawLine(x - k, y + k, x + k, y - k, annoPaint)
            }
            Snapper.CENTER -> c.drawCircle(x, y, k, annoPaint)
            Snapper.QUADRANT -> {
                tmpPath.rewind(); tmpPath.moveTo(x, y - k); tmpPath.lineTo(x + k, y); tmpPath.lineTo(x, y + k); tmpPath.lineTo(x - k, y); tmpPath.close()
                c.drawPath(tmpPath, annoPaint)
            }
            Snapper.NEAREST -> {
                tmpPath.rewind(); tmpPath.moveTo(x - k, y - k); tmpPath.lineTo(x + k, y - k); tmpPath.lineTo(x - k, y + k); tmpPath.lineTo(x + k, y + k); tmpPath.close()
                c.drawPath(tmpPath, annoPaint)
            }
        }
    }

    private fun isHeavy(sp: Space) = sp.segmentCount + (if (sp.viewports.isNotEmpty()) drawing!!.model.segmentCount else 0L) > HEAVY

    /** Long-press placement: cross-hair above the finger, rubber band from the last point, and a magnifier. */
    private fun drawPrecise(c: Canvas, sp: Space) {
        val color = Store.annoColor
        val n = pending.size / 2
        annoPaint.color = color; annoPaint.strokeWidth = 2f * density
        if (n > 0) {
            val lx = sx(pending[n * 2 - 2] - sp.ox)
            val ly = sy(pending[n * 2 - 1] - sp.oy)
            c.drawLine(lx, ly, hoverSx, hoverSy, annoPaint)
            if (tool == "dist" || tool == "chain" || tool == "line") {
                val d = hypot(hoverPt[0] - pending[n * 2 - 2], hoverPt[1] - pending[n * 2 - 1])
                label(c, Fmt.length(d), (lx + hoverSx) / 2, (ly + hoverSy) / 2 - 10 * density, color)
            }
        }
        val k = 16 * density
        annoPaint.color = fg; annoPaint.strokeWidth = 1.2f * density
        c.drawLine(hoverSx - k, hoverSy, hoverSx + k, hoverSy, annoPaint)
        c.drawLine(hoverSx, hoverSy - k, hoverSx, hoverSy + k, annoPaint)

        // magnifier
        val r = 66 * density
        val cxp = width / 2f
        var cyp = 106 * density + r
        if (hoverSy < cyp + r + 60 * density) cyp = height - r - 20 * density
        val hx = hoverPt[0] - sp.ox
        val hy = hoverPt[1] - sp.oy
        c.save()
        tmpPath.rewind(); tmpPath.addCircle(cxp, cyp, r, Path.Direction.CW)
        c.clipPath(tmpPath)
        c.drawColor(bg)
        val bmp = cache
        if (!isHeavy(sp)) {
            ui.draw(c, sp, hx, hy, scale * LOUPE, cxp, cyp, cxp - r, cyp - r, cxp + r, cyp + r, 0)
        } else if (bmp != null && !bmp.isRecycled) {
            val z = (scale * LOUPE / cacheScale).toFloat()
            c.save()
            c.translate(cxp + ((cacheCx - hx) * scale * LOUPE).toFloat(), cyp - ((cacheCy - hy) * scale * LOUPE).toFloat())
            c.scale(z, z)
            c.drawBitmap(bmp, -bmp.width / 2f, -bmp.height / 2f, bmpPaint)
            c.restore()
        }
        if (n > 0) {
            annoPaint.color = color; annoPaint.strokeWidth = 2f * density
            val px = cxp + ((pending[n * 2 - 2] - hoverPt[0]) * scale * LOUPE).toFloat()
            val py = cyp - ((pending[n * 2 - 1] - hoverPt[1]) * scale * LOUPE).toFloat()
            c.drawLine(px.coerceIn(-LIMIT, LIMIT), py.coerceIn(-LIMIT, LIMIT), cxp, cyp, annoPaint)
        }
        annoPaint.color = fg; annoPaint.strokeWidth = 1.2f * density
        c.drawLine(cxp - r, cyp, cxp + r, cyp, annoPaint)
        c.drawLine(cxp, cyp - r, cxp, cyp + r, annoPaint)
        if (snapKind != Snapper.NONE) snapMarker(c, cxp, cyp, snapKind)
        c.restore()
        annoPaint.color = 0xFF2F86E0.toInt(); annoPaint.strokeWidth = 3f * density
        c.drawCircle(cxp, cyp, r, annoPaint)
    }

    private fun label(c: Canvas, s: String, xIn: Float, y: Float, color: Int) {
        val w = labelPaint.measureText(s)
        // keep the whole label on screen when its anchor is near (but inside) the left or right edge
        val half = w / 2 + 8 * density
        val x = if (xIn > 0 && xIn < width && width > 2 * half) xIn.coerceIn(half, width - half) else xIn
        val h = labelPaint.textSize
        tmpRect.set(x - w / 2 - 6 * density, y - h * 0.8f - 3 * density, x + w / 2 + 6 * density, y + h * 0.35f + 3 * density)
        labelBg.color = if (bgWhite) 0xE6FFFFFF.toInt() else 0xD9101418.toInt()
        c.drawRoundRect(tmpRect, 4 * density, 4 * density, labelBg)
        labelPaint.color = if (Color.luminance(color) > 0.9f && bgWhite) Color.BLACK else color
        c.drawText(s, x - w / 2, y, labelPaint)
    }

    private fun pathLength(p: List<Double>, closed: Boolean): Double {
        var sum = 0.0
        val n = p.size / 2
        for (i in 0 until (if (closed) n else n - 1)) {
            val j = (i + 1) % n
            sum += hypot(p[j * 2] - p[i * 2], p[j * 2 + 1] - p[i * 2 + 1])
        }
        return sum
    }

    private fun polyArea(p: DoubleArray): Double {
        var sum = 0.0
        val n = p.size / 2
        for (i in 0 until n) {
            val j = (i + 1) % n
            sum += p[i * 2] * p[j * 2 + 1] - p[j * 2] * p[i * 2 + 1]
        }
        return abs(sum) / 2
    }

    private fun drawAnno(c: Canvas, a: Anno, sel: Boolean) {
        val n = a.pts.size / 2
        if (n == 0) return
        val color = if (bgWhite && a.color == Color.WHITE) Color.BLACK else a.color
        annoPaint.color = color
        annoPaint.strokeWidth = (if (sel) 3.5f else 2f) * density
        annoFill.color = color
        val x0 = ax(a, 0)
        val y0 = ay(a, 0)
        val x1 = if (n > 1) ax(a, 1) else x0
        val y1 = if (n > 1) ay(a, 1) else y0
        when (a.type) {
            "line" -> c.drawLine(x0, y0, x1, y1, annoPaint)
            "rect" -> c.drawRect(min(x0, x1), min(y0, y1), max(x0, x1), max(y0, y1), annoPaint)
            "ellipse" -> c.drawOval(min(x0, x1), min(y0, y1), max(x0, x1), max(y0, y1), annoPaint)
            "cloud" -> {
                val l = min(x0, x1)
                val t = min(y0, y1)
                val r = max(x0, x1)
                val b = max(y0, y1)
                val corners = floatArrayOf(l, t, r, t, r, b, l, b)
                tmpPath.rewind()
                tmpPath.moveTo(l, t)
                for (e in 0..3) {
                    val ex0 = corners[e * 2]
                    val ey0 = corners[e * 2 + 1]
                    val ex1 = corners[(e * 2 + 2) % 8]
                    val ey1 = corners[(e * 2 + 3) % 8]
                    val len = hypot(ex1 - ex0, ey1 - ey0)
                    val k = max(1, (len / (18 * density)).toInt())
                    val nx = (ey1 - ey0) / max(len, 1e-3f)
                    val ny = -(ex1 - ex0) / max(len, 1e-3f)
                    for (i in 1..k) {
                        val mx = ex0 + (ex1 - ex0) * (i - 0.5f) / k
                        val my = ey0 + (ey1 - ey0) * (i - 0.5f) / k
                        val bump = len / k * 0.55f
                        tmpPath.quadTo(mx + nx * bump, my + ny * bump, ex0 + (ex1 - ex0) * i / k, ey0 + (ey1 - ey0) * i / k)
                    }
                }
                tmpPath.close()
                c.drawPath(tmpPath, annoPaint)
            }
            "leader" -> {
                c.drawLine(x0, y0, x1, y1, annoPaint)
                arrow(c, x1, y1, x0, y0)
                val w = labelPaint.measureText(a.text)
                val dir = if (x1 >= x0) 1f else -1f
                c.drawLine(x1, y1, x1 + dir * (w + 12 * density), y1, annoPaint)
                labelPaint.color = color
                c.drawText(a.text, if (dir > 0) x1 + 6 * density else x1 - w - 6 * density, y1 - 5 * density, labelPaint)
            }
            "sketch" -> {
                tmpPath.rewind()
                for (i in 0 until n) if (i == 0) tmpPath.moveTo(ax(a, i), ay(a, i)) else tmpPath.lineTo(ax(a, i), ay(a, i))
                c.drawPath(tmpPath, annoPaint)
            }
            "text" -> {
                labelPaint.color = color
                val old = labelPaint.textSize
                labelPaint.textSize = 16f * density
                c.drawText(a.text, x0, y0, labelPaint)
                if (sel) c.drawLine(x0, y0 + 4 * density, x0 + labelPaint.measureText(a.text), y0 + 4 * density, annoPaint)
                labelPaint.textSize = old
            }
            "seq" -> {
                val r = 13 * density
                labelBg.color = bg
                c.drawCircle(x0, y0, r, labelBg)
                c.drawCircle(x0, y0, r, annoPaint)
                labelPaint.color = color
                c.drawText(a.text, x0 - labelPaint.measureText(a.text) / 2, y0 + labelPaint.textSize * 0.36f, labelPaint)
            }
            "dist" -> {
                c.drawLine(x0, y0, x1, y1, annoPaint)
                tick(c, x0, y0, x1, y1); tick(c, x1, y1, x0, y0)
                label(c, Fmt.length(hypot(a.pts[2] - a.pts[0], a.pts[3] - a.pts[1])), (x0 + x1) / 2, (y0 + y1) / 2 - 10 * density, color)
            }
            "chain" -> {
                tmpPath.rewind()
                for (i in 0 until n) {
                    val x = ax(a, i)
                    val y = ay(a, i)
                    if (i == 0) tmpPath.moveTo(x, y) else tmpPath.lineTo(x, y)
                    c.drawCircle(x, y, 3 * density, annoFill)
                }
                c.drawPath(tmpPath, annoPaint)
                label(c, "합계 " + Fmt.length(pathLength(a.pts.asList(), false)), ax(a, n - 1), ay(a, n - 1) - 14 * density, color)
            }
            "area" -> {
                tmpPath.rewind()
                var mx = 0f
                var my = 0f
                for (i in 0 until n) {
                    val x = ax(a, i)
                    val y = ay(a, i)
                    mx += x; my += y
                    if (i == 0) tmpPath.moveTo(x, y) else tmpPath.lineTo(x, y)
                }
                tmpPath.close()
                annoFill.alpha = 60
                c.drawPath(tmpPath, annoFill)
                annoFill.alpha = 255
                c.drawPath(tmpPath, annoPaint)
                label(c, "면적 " + Fmt.area(polyArea(a.pts)), mx / n, my / n - 2 * density, color)
                label(c, "둘레 " + Fmt.length(pathLength(a.pts.asList(), true)), mx / n, my / n + 22 * density, color)
            }
            "angle" -> if (n >= 3) {
                val x2 = ax(a, 2)
                val y2 = ay(a, 2)
                c.drawLine(x1, y1, x0, y0, annoPaint)
                c.drawLine(x1, y1, x2, y2, annoPaint)
                val a0 = atan2(a.pts[1] - a.pts[3], a.pts[0] - a.pts[2])
                val a1 = atan2(a.pts[5] - a.pts[3], a.pts[4] - a.pts[2])
                var d = Math.toDegrees(a1 - a0)
                while (d > 180) d -= 360
                while (d < -180) d += 360
                val r = min(34 * density, min(hypot(x0 - x1, y0 - y1), hypot(x2 - x1, y2 - y1)) * 0.6f)
                tmpRect.set(x1 - r, y1 - r, x1 + r, y1 + r)
                c.drawArc(tmpRect, (-Math.toDegrees(a0)).toFloat(), (-d).toFloat(), false, annoPaint)
                val mid = a0 + Math.toRadians(d) / 2
                label(c, Fmt.angle(d), x1 + (r + 26 * density) * cos(mid).toFloat(), y1 - (r + 26 * density) * sin(mid).toFloat() + 5 * density, color)
            }
            "arclen", "radius" -> if (a.nums.size >= 5) {
                val sp = space!!
                val ccx = sx(a.nums[0] - sp.ox)
                val ccy = sy(a.nums[1] - sp.oy)
                val r = (a.nums[2] * scale).toFloat()
                if (r < 30000f) {
                    tmpRect.set(ccx - r, ccy - r, ccx + r, ccy + r)
                    annoPaint.strokeWidth = (if (sel) 4.5f else 3f) * density
                    c.drawArc(tmpRect, (-Math.toDegrees(a.nums[3])).toFloat(), (-Math.toDegrees(a.nums[4])).toFloat(), false, annoPaint)
                    annoPaint.strokeWidth = 2f * density
                }
                if (a.type == "radius") {
                    c.drawLine(ccx.coerceIn(-LIMIT, LIMIT), ccy.coerceIn(-LIMIT, LIMIT), x0, y0, annoPaint)
                    label(c, "R " + Fmt.length(a.nums[2]), x0, y0 - 14 * density, color)
                } else {
                    label(c, "호 " + Fmt.length(a.nums[2] * abs(a.nums[4])), x0, y0 - 14 * density, color)
                }
            }
            "gridpos" -> {
                val sp = space!!
                val px = a.pts[0] - sp.ox
                val py = a.pts[1] - sp.oy
                val k = 6 * density
                c.drawLine(x0 - k, y0 - k, x0 + k, y0 + k, annoPaint)
                c.drawLine(x0 - k, y0 + k, x0 + k, y0 - k, annoPaint)
                GridLocator.nearest(sp.gridLines, true, px, py)?.let { g ->
                    val lx = sx(g.line.pos).coerceIn(-LIMIT, LIMIT)
                    c.drawLine(lx, y0, x0, y0, annoPaint)
                    tick(c, lx, y0, x0, y0)
                    label(c, g.line.name + "에서 " + Fmt.length(abs(g.offset)), (lx + x0) / 2, y0 - 11 * density, color)
                }
                GridLocator.nearest(sp.gridLines, false, px, py)?.let { g ->
                    val ly = sy(g.line.pos).coerceIn(-LIMIT, LIMIT)
                    c.drawLine(x0, ly, x0, y0, annoPaint)
                    tick(c, x0, ly, x0, y0)
                    val s = g.line.name + "에서 " + Fmt.length(abs(g.offset))
                    label(c, s, x0 + labelPaint.measureText(s) / 2 + 12 * density, (ly + y0) / 2 + 5 * density, color)
                }
            }
            "pitch" -> {
                tmpPath.rewind()
                for (i in 0 until n) if (i == 0) tmpPath.moveTo(ax(a, i), ay(a, i)) else tmpPath.lineTo(ax(a, i), ay(a, i))
                c.drawPath(tmpPath, annoPaint)
                val spacing = a.nums.getOrElse(0) { 0.0 }
                val m = Pitch.marks(a.pts, spacing)
                val sp = space!!
                if (spacing * scale >= 7 * density) {
                    for (i in 0 until m.size / 2) {
                        val mx = sx(m[i * 2] - sp.ox)
                        val my = sy(m[i * 2 + 1] - sp.oy)
                        if (mx < -20 || mx > width + 20 || my < -20 || my > height + 20) continue
                        labelBg.color = bg
                        c.drawCircle(mx, my, 5.5f * density, labelBg)
                        c.drawCircle(mx, my, 5.5f * density, annoPaint)
                    }
                }
                val total = Pitch.length(a.pts)
                val rest = total - (m.size / 2 - 1).coerceAtLeast(0) * spacing
                label(c, "간격 " + Fmt.length(spacing) + ", " + (m.size / 2) + "곳, 끝 " + Fmt.length(max(rest, 0.0)), ax(a, n - 1), ay(a, n - 1) - 16 * density, color)
            }
            "donepath" -> {
                tmpPath.rewind()
                for (i in 0 until n) if (i == 0) tmpPath.moveTo(ax(a, i), ay(a, i)) else tmpPath.lineTo(ax(a, i), ay(a, i))
                annoPaint.strokeWidth = (if (sel) 11f else 8f) * density
                annoPaint.alpha = 150
                c.drawPath(tmpPath, annoPaint)
                annoPaint.alpha = 255; annoPaint.strokeWidth = 2f * density
                label(c, "완료 " + Fmt.length(pathLength(a.pts.asList(), false)), ax(a, n - 1), ay(a, n - 1) - 16 * density, color)
            }
            "matpath" -> {
                tmpPath.rewind()
                for (i in 0 until n) {
                    val x = ax(a, i)
                    val y = ay(a, i)
                    if (i == 0) tmpPath.moveTo(x, y) else tmpPath.lineTo(x, y)
                    c.drawCircle(x, y, 3.5f * density, annoFill)
                }
                annoPaint.strokeWidth = (if (sel) 5f else 3.5f) * density
                c.drawPath(tmpPath, annoPaint)
                annoPaint.strokeWidth = 2f * density
                label(c, a.text.substringBefore('|') + " " + Fmt.length(pathLength(a.pts.asList(), false)), ax(a, n - 1), ay(a, n - 1) - 16 * density, color)
            }
            "mark" -> {
                val status = a.text.substringBefore('|').toIntOrNull()?.coerceIn(0, 2) ?: 0
                val memo = a.text.substringAfter('|', "")
                val r = (if (sel) 15f else 12.5f) * density
                annoFill.color = MARK_COLORS[status]
                c.drawCircle(x0, y0, r, annoFill)
                gridText.color = if (status == 1) Color.BLACK else Color.WHITE
                val glyph = MARK_GLYPHS[status]
                c.drawText(glyph, x0 - gridText.measureText(glyph) / 2, y0 + gridText.textSize * 0.36f, gridText)
                if (memo.isNotEmpty()) label(c, memo, x0 + r + labelPaint.measureText(memo) / 2 + 8 * density, y0 + 5 * density, MARK_COLORS[status])
            }
            "coord" -> {
                val k = 7 * density
                c.drawLine(x0 - k, y0, x0 + k, y0, annoPaint)
                c.drawLine(x0, y0 - k, x0, y0 + k, annoPaint)
                label(c, Fmt.coord(a.pts[0], a.pts[1]), x0, y0 - 16 * density, color)
            }
        }
    }

    private fun tick(c: Canvas, x: Float, y: Float, ox: Float, oy: Float) {
        val len = max(hypot(ox - x, oy - y), 1e-3f)
        val nx = -(oy - y) / len * 7 * density
        val ny = (ox - x) / len * 7 * density
        c.drawLine(x - nx, y - ny, x + nx, y + ny, annoPaint)
    }

    private fun arrow(c: Canvas, fromX: Float, fromY: Float, tipX: Float, tipY: Float) {
        val len = max(hypot(tipX - fromX, tipY - fromY), 1e-3f)
        val ux = (fromX - tipX) / len
        val uy = (fromY - tipY) / len
        val k = 12 * density
        tmpPath.rewind()
        tmpPath.moveTo(tipX, tipY)
        tmpPath.lineTo(tipX + ux * k - uy * k * 0.35f, tipY + uy * k + ux * k * 0.35f)
        tmpPath.lineTo(tipX + ux * k + uy * k * 0.35f, tipY + uy * k - ux * k * 0.35f)
        tmpPath.close()
        c.drawPath(tmpPath, annoFill)
    }

    // ------------------------------------------------------------------ picking

    /** Object snap at a screen position. Returns absolute drawing coordinates and remembers the marker. */
    private fun snap(x: Float, y: Float): DoubleArray {
        val sp = space!!
        val r = Snapper.snap(sp, drawing!!.layers, wx(x), wy(y), SNAP_DP * density / scale)
        snapKind = r.kind
        if (r.kind != Snapper.NONE) {
            snapX = sx(r.x); snapY = sy(r.y)
        } else {
            snapX = Float.NaN
        }
        return doubleArrayOf(r.x + sp.ox, r.y + sp.oy)
    }

    private fun arcDistance(a: ArcInfo, px: Double, py: Double) = Snapper.arcDistance(a, px, py)

    private fun pickArc(x: Float, y: Float): ArcInfo? {
        val sp = space!!
        val px = wx(x)
        val py = wy(y)
        var best = 22.0 * density / scale
        var hit: ArcInfo? = null
        val layers = drawing!!.layers
        for (a in sp.arcs) {
            if (!layers[a.layer].visible) continue
            val d = arcDistance(a, px, py)
            if (d < best) {
                best = d; hit = a
            }
        }
        return hit
    }

    private fun segDist(px: Double, py: Double, x1: Double, y1: Double, x2: Double, y2: Double): Double {
        val dx = x2 - x1
        val dy = y2 - y1
        val l2 = dx * dx + dy * dy
        val t = if (l2 == 0.0) 0.0 else (((px - x1) * dx + (py - y1) * dy) / l2).coerceIn(0.0, 1.0)
        return hypot(px - (x1 + t * dx), py - (y1 + t * dy))
    }

    private fun pickLayer(x: Float, y: Float): Int {
        val sp = space!!
        val px = wx(x)
        val py = wy(y)
        val tol = 22 * density / scale
        var best = tol
        var hit = -1
        val layers = drawing!!.layers
        for (b in sp.batches) {
            if (!layers[b.layer].visible) continue
            if (b.maxX < px - tol || b.minX > px + tol || b.maxY < py - tol || b.minY > py + tol) continue
            val p = b.pts
            var i = 0
            while (i < b.n) {
                val d = segDist(px, py, p[i].toDouble(), p[i + 1].toDouble(), p[i + 2].toDouble(), p[i + 3].toDouble())
                if (d < best) {
                    best = d; hit = b.layer
                }
                i += 4
            }
        }
        for (a in sp.arcs) {
            if (!layers[a.layer].visible) continue
            val d = arcDistance(a, px, py)
            if (d < best) {
                best = d; hit = a.layer
            }
        }
        for (t in sp.texts) {
            if (!layers[t.layer].visible) continue
            val d = hypot(px - t.x, py - t.y)
            if (d < best) {
                best = d; hit = t.layer
            }
        }
        return hit
    }

    /** The drawing text whose box contains the tap, allowing for its rotation and alignment. */
    private fun pickText(x: Float, y: Float): TextItem? {
        val sp = space ?: return null
        val layers = drawing!!.layers
        val px = wx(x)
        val py = wy(y)
        val pad = 8 * density / scale
        var best: TextItem? = null
        var bestD = Double.MAX_VALUE
        for (t in sp.texts) {
            if (!layers[t.layer].visible) continue
            val w = t.maxLen * t.h * 0.75 * t.widthFactor
            if (abs(t.x - px) > w + t.h * 4 || abs(t.y - py) > w + t.h * 4) continue
            val rad = Math.toRadians(t.rot.toDouble())
            val dx = px - t.x
            val dy = py - t.y
            val lx = dx * cos(rad) + dy * sin(rad)
            val ly = -dx * sin(rad) + dy * cos(rad)
            val left = -w * t.hAlign / 2
            val lines = t.lines.size
            // vertical extent: baseline-anchored text sits above its anchor, top-anchored text below it
            val (lo, hi) = when (t.vAlign) {
                3 -> -t.h * 1.67 * lines to 0.0
                2 -> -t.h * 0.9 * lines to t.h * 0.9 * lines
                else -> -t.h * 0.4 - t.h * 1.67 * (lines - 1) to t.h * 1.3
            }
            if (lx < left - pad || lx > left + w + pad || ly < lo - pad || ly > hi + pad) continue
            val d = hypot(lx - (left + w / 2), ly - (lo + hi) / 2)
            if (d < bestD) {
                bestD = d; best = t
            }
        }
        return best
    }

    /** The symbol (block use) whose insertion point is closest to the tap. */
    private fun pickBlock(x: Float, y: Float): dev.cadviewer.app.cad.BlockStat? {
        val sp = space ?: return null
        val px = wx(x).toFloat()
        val py = wy(y).toFloat()
        var best = (26 * density / scale).toFloat()
        var hit: dev.cadviewer.app.cad.BlockStat? = null
        for (st in sp.blockStats.values) {
            val p = st.positions
            var i = 0
            while (i + 1 < p.size) {
                val d = hypot(p[i] - px, p[i + 1] - py)
                if (d < best) {
                    best = d; hit = st
                }
                i += 2
            }
        }
        return hit
    }

    private fun pickAnno(x: Float, y: Float): Anno? {
        val sp = space ?: return null
        val tol = 22 * density
        var best = tol.toDouble()
        var hit: Anno? = null
        for (a in annos) {
            if (a.space != sp.name) continue
            val n = a.pts.size / 2
            var d = Double.MAX_VALUE
            for (i in 0 until n) {
                val x0 = ax(a, i).toDouble()
                val y0 = ay(a, i).toDouble()
                d = min(d, hypot(x - x0, y - y0))
                if (i + 1 < n && a.type != "rect" && a.type != "ellipse" && a.type != "cloud") {
                    d = min(d, segDist(x.toDouble(), y.toDouble(), x0, y0, ax(a, i + 1).toDouble(), ay(a, i + 1).toDouble()))
                }
            }
            if (n == 2 && (a.type == "rect" || a.type == "ellipse" || a.type == "cloud")) {
                val l = min(ax(a, 0), ax(a, 1)).toDouble()
                val r = max(ax(a, 0), ax(a, 1)).toDouble()
                val t = min(ay(a, 0), ay(a, 1)).toDouble()
                val b = max(ay(a, 0), ay(a, 1)).toDouble()
                d = min(min(segDist(x.toDouble(), y.toDouble(), l, t, r, t), segDist(x.toDouble(), y.toDouble(), r, t, r, b)),
                    min(segDist(x.toDouble(), y.toDouble(), r, b, l, b), segDist(x.toDouble(), y.toDouble(), l, b, l, t)))
            }
            if (a.type == "text") {
                val w = labelPaint.measureText(a.text) * 1.2
                if (x >= ax(a, 0) && x <= ax(a, 0) + w && abs(y - ay(a, 0)) < tol) d = 0.0
            }
            if (d < best) {
                best = d; hit = a
            }
        }
        return hit
    }

    // ------------------------------------------------------------------ tools

    private fun addAnno(a: Anno) {
        annos.add(a)
        listener?.onAnnosChanged()
        invalidate()
    }

    private fun onTap(x: Float, y: Float) {
        val sp = space ?: return
        val t = tool
        if (t == null) {
            highlight = null
            val anno = pickAnno(x, y)
            select(anno)
            if (anno == null && adviceMode) {
                val layer = pickLayer(x, y)
                listener?.onAdviceTap(pickText(x, y)?.text?.trim(), pickBlock(x, y), layer)
            }
            invalidate()
            return
        }
        val color = Store.annoColor
        when (t) {
            "pickHide", "pickKeep" -> {
                val layer = pickLayer(x, y)
                if (layer < 0) {
                    listener?.onMessage("객체를 찾지 못했습니다"); return
                }
                val layers = drawing!!.layers
                if (t == "pickHide") layers[layer].visible = false
                else for (i in layers.indices) layers[i].visible = i == layer
                listener?.onMessage((if (t == "pickHide") "숨김: " else "유지: ") + layers[layer].name)
                listener?.onLayersChanged()
                redraw()
            }
            "arclen", "radius" -> {
                val a = pickArc(x, y)
                if (a == null) {
                    listener?.onMessage("호나 원을 찾지 못했습니다"); return
                }
                addAnno(Anno(t, doubleArrayOf(wx(x) + sp.ox, wy(y) + sp.oy), "", color, sp.name,
                    doubleArrayOf(a.cx + sp.ox, a.cy + sp.oy, a.r, a.a0, a.sweep)))
            }
            "sketch" -> {}
            else -> placePoint(snap(x, y))
        }
    }

    private fun isPointTool() = tool != null && tool != "sketch" && tool != "pickHide" && tool != "pickKeep" && tool != "arclen" && tool != "radius"

    private fun placePoint(p: DoubleArray) {
        val sp = space ?: return
        val t = tool ?: return
        pending.add(p[0]); pending.add(p[1])
        val n = pending.size / 2
        when (t) {
            "coord" -> commit(t, "")
            "gridpos" -> if (sp.gridLines.isEmpty()) {
                pending.clear(); listener?.onMessage("이 화면에는 X/Y 기준 표기가 없습니다")
            } else commit(t, "")
            "mark" -> {
                val l = listener
                if (l == null) pending.clear() else l.onAskMark { status, memo ->
                    if (status < 0) pending.clear()
                    else {
                        addAnno(Anno("mark", pending.toDoubleArray(), "$status|$memo", MARK_COLORS[status.coerceIn(0, 2)], sp.name))
                        pending.clear()
                    }
                    invalidate()
                }
            }
            "seq" -> commit(t, ((annos.count { it.type == "seq" && it.space == sp.name }) + 1).toString())
            "text" -> askText("텍스트 입력") { s -> commit(t, s) }
            "leader" -> if (n == 2) askText("지시선 문자 입력") { s -> commit(t, s) }
            "angle" -> if (n == 3) commit(t, "")
            "line", "rect", "ellipse", "cloud", "dist" -> if (n == 2) commit(t, "")
        }
        invalidate()
    }

    /** One-line summary of an annotation for the selection bar. */
    fun describe(a: Anno): String {
        val p = a.pts
        return when (a.type) {
            "dist" -> "거리 " + Fmt.length(hypot(p[2] - p[0], p[3] - p[1])) + "   ΔX " + Fmt.length(abs(p[2] - p[0])) + "   ΔY " + Fmt.length(abs(p[3] - p[1]))
            "chain" -> "연속 합계 " + Fmt.length(pathLength(p.asList(), false)) + " (" + (p.size / 2 - 1) + "구간)"
            "area" -> "면적 " + Fmt.area(polyArea(p)) + "   둘레 " + Fmt.length(pathLength(p.asList(), true))
            "radius" -> if (a.nums.size >= 5) "반지름 " + Fmt.length(a.nums[2]) + "   지름 " + Fmt.length(a.nums[2] * 2) else "반지름"
            "arclen" -> if (a.nums.size >= 5) "호 길이 " + Fmt.length(a.nums[2] * abs(a.nums[4])) + "   반지름 " + Fmt.length(a.nums[2]) else "호 길이"
            "coord" -> Fmt.coord(p[0], p[1])
            "gridpos" -> {
                val sp = space ?: return "기준 위치"
                fun part(vertical: Boolean): String {
                    val g = GridLocator.nearest(sp.gridLines, vertical, p[0] - sp.ox, p[1] - sp.oy) ?: return ""
                    val o = g.other
                    return g.line.name + "에서 " + Fmt.length(abs(g.offset)) + (if (o != null) " (" + o.name + "까지 " + Fmt.length(abs(g.otherOffset)) + ")" else "")
                }
                listOf(part(true), part(false)).filter { it.isNotEmpty() }.joinToString("   ")
            }
            "pitch" -> {
                val spacing = a.nums.getOrElse(0) { 0.0 }
                "등간격 " + Fmt.length(spacing) + "   " + (Pitch.marks(p, spacing).size / 2) + "곳   전체 " + Fmt.length(Pitch.length(p))
            }
            "donepath" -> "완료 구간 " + Fmt.length(pathLength(p.asList(), false))
            "matpath" -> "자재 " + a.text.substringBefore('|') + "   길이 " + Fmt.length(pathLength(p.asList(), false)) + "   정척 " + a.text.substringAfter('|', "")
            "mark" -> MARK_NAMES[a.text.substringBefore('|').toIntOrNull()?.coerceIn(0, 2) ?: 0] + a.text.substringAfter('|', "").let { if (it.isEmpty()) "" else "   $it" }
            "line" -> "선 길이 " + Fmt.length(hypot(p[2] - p[0], p[3] - p[1]))
            else -> "주석이 선택되었습니다"
        }
    }

    private fun askText(title: String, done: (String) -> Unit) {
        val l = listener ?: return
        l.onAskText(title) { s ->
            if (s.isBlank()) {
                pending.clear(); invalidate()
            } else done(s)
        }
    }

    private fun commit(type: String, text: String) {
        val sp = space ?: return
        addAnno(Anno(type, pending.toDoubleArray(), text, Store.annoColor, sp.name))
        pending.clear()
    }

    // ------------------------------------------------------------------ touch

    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var lastSpan = 0f
    private var moved = false
    private var multi = false
    private var downTime = 0L
    private var lastTapTime = 0L
    private var lastTapX = 0f
    private var lastTapY = 0f
    private var precise = false
    private var hoverSx = 0f
    private var hoverSy = 0f
    private var hoverPt = DoubleArray(2)
    private val longPress = Runnable {
        if (!moved && !multi && isPointTool()) {
            precise = true
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            updateHover(lastX, lastY)
        }
    }

    /** In precise mode the target sits above the finger so it stays visible. */
    private fun updateHover(x: Float, y: Float) {
        val ty = y - 64 * density
        hoverPt = snap(x, ty)
        if (snapKind != Snapper.NONE) {
            hoverSx = snapX; hoverSy = snapY
        } else {
            hoverSx = x; hoverSy = ty
        }
        invalidate()
    }

    private fun focusX(e: MotionEvent, skip: Int): Float {
        var s = 0f
        var n = 0
        for (i in 0 until e.pointerCount) if (i != skip) {
            s += e.getX(i); n++
        }
        return s / max(n, 1)
    }

    private fun focusY(e: MotionEvent, skip: Int): Float {
        var s = 0f
        var n = 0
        for (i in 0 until e.pointerCount) if (i != skip) {
            s += e.getY(i); n++
        }
        return s / max(n, 1)
    }

    private fun span(e: MotionEvent, skip: Int): Float {
        val fx = focusX(e, skip)
        val fy = focusY(e, skip)
        var s = 0f
        var n = 0
        for (i in 0 until e.pointerCount) if (i != skip) {
            s += hypot(e.getX(i) - fx, e.getY(i) - fy); n++
        }
        return if (n < 2) 0f else s / n
    }

    private fun zoomAt(fx: Float, fy: Float, factor: Double) {
        val px = wx(fx)
        val py = wy(fy)
        scale = (scale * factor).coerceIn(1e-12, 1e12)
        cx = px - (fx - width / 2f) / scale
        cy = py + (fy - height / 2f) / scale
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (space == null) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; lastX = e.x; lastY = e.y
                moved = false; multi = false; downTime = e.eventTime
                sketch.clear()
                if (tool == "sketch") {
                    sketch.add(wx(e.x) + space!!.ox); sketch.add(wy(e.y) + space!!.oy)
                }
                parent?.requestDisallowInterceptTouchEvent(true)
                precise = false
                removeCallbacks(longPress)
                if (isPointTool()) postDelayed(longPress, 330)
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                multi = true
                sketch.clear()
                removeCallbacks(longPress)
                if (precise) {
                    precise = false; snapX = Float.NaN
                }
                val skip = if (e.actionMasked == MotionEvent.ACTION_POINTER_UP) e.actionIndex else -1
                lastX = focusX(e, skip); lastY = focusY(e, skip); lastSpan = span(e, skip)
            }
            MotionEvent.ACTION_MOVE -> {
                val fx = focusX(e, -1)
                val fy = focusY(e, -1)
                if (precise) {
                    updateHover(fx, fy)
                    lastX = fx; lastY = fy
                    return true
                }
                if (!moved && !multi && hypot(fx - downX, fy - downY) > slop) {
                    moved = true; removeCallbacks(longPress)
                }
                if (e.pointerCount >= 2) {
                    val sp = span(e, -1)
                    if (lastSpan > 10f && sp > 10f) zoomAt(fx, fy, (sp / lastSpan).toDouble())
                    lastSpan = sp
                    cx -= (fx - lastX) / scale
                    cy += (fy - lastY) / scale
                    redrawView()
                } else if (moved) {
                    if (tool == "sketch" && !multi) {
                        sketch.add(wx(fx) + space!!.ox); sketch.add(wy(fy) + space!!.oy)
                        invalidate()
                    } else {
                        cx -= (fx - lastX) / scale
                        cy += (fy - lastY) / scale
                        redrawView()
                    }
                }
                lastX = fx; lastY = fy
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                if (precise) {
                    precise = false
                    placePoint(hoverPt)
                    sketch.clear()
                    return true
                }
                if (tool == "sketch" && !multi && sketch.size >= 6) {
                    addAnno(Anno("sketch", sketch.toDoubleArray(), "", Store.annoColor, space!!.name))
                } else if (!moved && !multi && e.eventTime - downTime < 500) {
                    val dbl = tool == null && e.eventTime - lastTapTime < 300 && hypot(e.x - lastTapX, e.y - lastTapY) < 40 * density
                    val triple = tool == null && e.eventTime - doubleTapTime < 350 && hypot(e.x - lastTapX, e.y - lastTapY) < 40 * density
                    if (triple) {
                        // third tap: take back the double-tap zoom and go to the middle of the drawing
                        doubleTapTime = 0
                        zoomAt(e.x, e.y, 0.5)
                        centerDrawing()
                    } else if (dbl) {
                        zoomAt(e.x, e.y, 2.0); redrawView(); lastTapTime = 0; doubleTapTime = e.eventTime
                    } else {
                        lastTapTime = e.eventTime; lastTapX = e.x; lastTapY = e.y
                        onTap(e.x, e.y)
                    }
                }
                sketch.clear()
            }
            MotionEvent.ACTION_CANCEL -> {
                sketch.clear(); removeCallbacks(longPress); precise = false
            }
        }
        return true
    }

    /** Pan/zoom changed: snap marker positions are stale. */
    private fun redrawView() {
        fitted = false
        snapX = Float.NaN
        invalidate()
    }

    companion object {
        private const val LIMIT = 30000f
        private const val HEAVY = 120_000L
        private const val SNAP_DP = 20f
        private const val DIM = 45
        val MATERIAL_COLOR = 0xFF4FC3F7.toInt()
        val INK_COLOR = 0xFFFF7043.toInt()
        val CROSS_COLOR = 0xFFFF4FD8.toInt()
        val ODD_COLOR = 0xFF00E5FF.toInt()
        /** done, in progress, needs checking */
        val MARK_COLORS = intArrayOf(0xFF2ECC71.toInt(), 0xFFF5C518.toInt(), 0xFFFF5252.toInt())
        val MARK_NAMES = arrayOf("완료", "진행 중", "확인 필요")
        private val MARK_GLYPHS = arrayOf("✓", "…", "!")
        private const val LOUPE = 3.0
        val BACKGROUNDS = intArrayOf(Color.BLACK, Color.WHITE, 0xFF33373D.toInt())
    }
}
