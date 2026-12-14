package dev.cadviewer.app.ui

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import kotlin.math.max
import kotlin.math.min

class PdfActivity : Activity() {
    private var renderer: PdfRenderer? = null
    private var pfd: ParcelFileDescriptor? = null
    private var pageIndex = 0
    private lateinit var view: PageView
    private lateinit var indicator: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val file = File(intent.getStringExtra("path") ?: run { finish(); return })
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; fitsSystemWindows = true; setBackgroundColor(Color.WHITE) }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; pad(4, 0, 4, 0) }
        top.addView(icon("back", BLUE, 48, 10) { finish() })
        top.addView(label(file.nameWithoutExtension, 18f, TEXT_DARK).apply { gravity = Gravity.CENTER }.marquee(), lp(0, WRAP, 1f))
        top.addView(icon("share", BLUE, 48, 10) { shareFile(file) })
        root.addView(top, lp(MATCH, dp(54)))
        view = PageView(this)
        root.addView(view, lp(MATCH, 0, 1f))
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER; setBackgroundColor(0xFF4A4D50.toInt()) }
        bar.addView(icon("prev", Color.WHITE, 56, 14) { show(pageIndex - 1) })
        indicator = label("", 16f, Color.WHITE).apply { gravity = Gravity.CENTER }
        bar.addView(indicator, lp(dp(120), WRAP))
        bar.addView(icon("next", Color.WHITE, 56, 14) { show(pageIndex + 1) })
        root.addView(bar, lp(MATCH, dp(56)))
        setContentView(root)
        try {
            pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            renderer = PdfRenderer(pfd!!)
            view.post { show(0) }
        } catch (e: Exception) {
            toast("PDF를 열 수 없습니다: ${e.message}")
            finish()
        }
    }

    private fun show(index: Int) {
        val r = renderer ?: return
        if (index < 0 || index >= r.pageCount) return
        pageIndex = index
        try {
            r.openPage(index).use { page ->
                val w = min(max(view.width, 600) * 2, 2600)
                val h = max(1, (w.toLong() * page.height / max(page.width, 1)).toInt())
                val bmp = Bitmap.createBitmap(w, min(h, 5200), Bitmap.Config.ARGB_8888)
                bmp.eraseColor(Color.WHITE)
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                view.setBitmap(bmp)
            }
        } catch (e: Throwable) {
            toast("페이지를 표시할 수 없습니다")
        }
        indicator.text = "${index + 1} / ${r.pageCount}"
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            renderer?.close(); pfd?.close()
        } catch (_: Exception) {
        }
    }

    /** Single page with pinch-zoom and pan. */
    class PageView(context: Context) : View(context) {
        private var bmp: Bitmap? = null
        private val m = Matrix()
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        private var base = 1f
        private var zoom = 1f
        private var tx = 0f
        private var ty = 0f
        private var lastX = 0f
        private var lastY = 0f
        private val detector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                val nz = (zoom * d.scaleFactor).coerceIn(1f, 8f)
                val k = nz / zoom
                tx = d.focusX - (d.focusX - tx) * k
                ty = d.focusY - (d.focusY - ty) * k
                zoom = nz
                clamp(); invalidate()
                return true
            }
        })

        fun setBitmap(b: Bitmap) {
            bmp?.recycle()
            bmp = b
            base = min(width.toFloat() / b.width, height.toFloat() / b.height)
            zoom = 1f
            tx = (width - b.width * base) / 2
            ty = (height - b.height * base) / 2
            invalidate()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            // rotation: fit the page to the new shape
            bmp?.let { b ->
                base = minOf(w.toFloat() / b.width, h.toFloat() / b.height)
                zoom = 1f
                tx = (w - b.width * base) / 2
                ty = (h - b.height * base) / 2
            }
        }

        private fun clamp() {
            val b = bmp ?: return
            val w = b.width * base * zoom
            val h = b.height * base * zoom
            tx = if (w <= width) (width - w) / 2 else tx.coerceIn(width - w, 0f)
            ty = if (h <= height) (height - h) / 2 else ty.coerceIn(height - h, 0f)
        }

        override fun onDraw(canvas: Canvas) {
            canvas.drawColor(0xFF2A2B2D.toInt())
            val b = bmp ?: return
            m.reset()
            m.postScale(base * zoom, base * zoom)
            m.postTranslate(tx, ty)
            canvas.drawBitmap(b, m, paint)
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            detector.onTouchEvent(e)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { lastX = e.x; lastY = e.y }
                MotionEvent.ACTION_MOVE -> if (e.pointerCount == 1 && !detector.isInProgress) {
                    tx += e.x - lastX; ty += e.y - lastY
                    lastX = e.x; lastY = e.y
                    clamp(); invalidate()
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    val keep = if (e.actionIndex == 0) 1 else 0
                    lastX = e.getX(keep); lastY = e.getY(keep)
                }
            }
            return true
        }
    }
}
