package dev.cadviewer.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.max
import kotlin.math.min

/** Shows one bitmap fitted to the view; pinch to zoom, drag to pan, double tap to zoom in or back out. */
class ZoomImageView(context: Context, private val bmp: Bitmap) : View(context) {
    private val m = Matrix()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private var fit = 1f
    private var scale = 1f
    private var tx = 0f
    private var ty = 0f

    private val scaler = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            zoom(d.scaleFactor, d.focusX, d.focusY); return true
        }
    })
    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            tx -= dx; ty -= dy; clamp(); invalidate(); return true
        }
        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (scale > fit * 1.5f) reset() else zoom(3f, e.x, e.y); return true
        }
    })

    init {
        setBackgroundColor(Color.WHITE)
    }

    private fun reset() {
        fit = min(width / bmp.width.toFloat(), height / bmp.height.toFloat())
        scale = fit
        tx = (width - bmp.width * scale) / 2
        ty = (height - bmp.height * scale) / 2
        invalidate()
    }

    private fun zoom(f: Float, fx: Float, fy: Float) {
        val next = (scale * f).coerceIn(fit, fit * 12)
        val k = next / scale
        tx = fx - (fx - tx) * k
        ty = fy - (fy - ty) * k
        scale = next
        clamp(); invalidate()
    }

    /** Keeps the image over the view: centred while smaller than it, edge to edge once larger. */
    private fun clamp() {
        val w = bmp.width * scale
        val h = bmp.height * scale
        tx = if (w <= width) (width - w) / 2 else tx.coerceIn(width - w, 0f)
        ty = if (h <= height) (height - h) / 2 else ty.coerceIn(height - h, 0f)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (w > 0 && h > 0) reset()
    }

    override fun onDraw(c: Canvas) {
        m.reset(); m.postScale(scale, scale); m.postTranslate(tx, ty)
        c.drawBitmap(bmp, m, paint)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        scaler.onTouchEvent(e)
        if (!scaler.isInProgress) gestures.onTouchEvent(e)
        return true
    }
}
