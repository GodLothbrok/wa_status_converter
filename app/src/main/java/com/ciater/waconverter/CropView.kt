package com.ciater.waconverter

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.max
import kotlin.math.min

/** Pratinjau dengan kotak 9:16 yang bisa digeser untuk memilih bagian yang di-crop. */
class CropView(context: Context) : View(context) {
    private var bmp: Bitmap? = null
    private var cw = 1f   // lebar jendela crop (fraksi dari gambar)
    private var ch = 1f   // tinggi jendela crop (fraksi dari gambar)
    private var ox = 0f   // posisi kiri jendela (fraksi)
    private var oy = 0f   // posisi atas jendela (fraksi)
    private var lastX = 0f
    private var lastY = 0f
    private val dst = RectF()
    private val density = resources.displayMetrics.density
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val dimPaint = Paint().apply { color = 0xB3000000.toInt() }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFB6F23A.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
    }
    private val maxH = (420 * density).toInt()

    fun setImage(b: Bitmap) {
        bmp = b
        val a = b.width.toFloat() / b.height
        val t = 9f / 16f
        if (a > t) { cw = t / a; ch = 1f } else { cw = 1f; ch = a / t }
        ox = (1f - cw) / 2f
        oy = (1f - ch) / 2f
        requestLayout()
        invalidate()
    }

    /** Jendela crop sebagai fraksi (0..1) dari gambar. */
    fun cropRect() = RectF(ox, oy, ox + cw, oy + ch)

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec)
        val b = bmp
        val h = if (b == null) 0 else min((w.toFloat() * b.height / b.width).toInt(), maxH)
        setMeasuredDimension(w, h)
    }

    override fun onDraw(c: Canvas) {
        val b = bmp ?: return
        val s = min(width.toFloat() / b.width, height.toFloat() / b.height)
        val dw = b.width * s
        val dh = b.height * s
        dst.set((width - dw) / 2f, (height - dh) / 2f, (width + dw) / 2f, (height + dh) / 2f)
        c.drawBitmap(b, null, dst, bmpPaint)
        val l = dst.left + ox * dw
        val t = dst.top + oy * dh
        val r = l + cw * dw
        val bt = t + ch * dh
        c.drawRect(dst.left, dst.top, dst.right, t, dimPaint)
        c.drawRect(dst.left, bt, dst.right, dst.bottom, dimPaint)
        c.drawRect(dst.left, t, l, bt, dimPaint)
        c.drawRect(r, t, dst.right, bt, dimPaint)
        c.drawRect(l, t, r, bt, borderPaint)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                lastX = e.x; lastY = e.y
            }
            MotionEvent.ACTION_MOVE -> {
                if (dst.width() > 0f && dst.height() > 0f) {
                    ox = (ox + (e.x - lastX) / dst.width()).coerceIn(0f, max(0f, 1f - cw))
                    oy = (oy + (e.y - lastY) / dst.height()).coerceIn(0f, max(0f, 1f - ch))
                }
                lastX = e.x; lastY = e.y
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                parent?.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }
}
