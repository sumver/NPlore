package com.twig.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View

/**
 * Full-screen overlay that draws the neighbouring picture during a manual page drag, so
 * sliding already shows part of the next/previous picture instead of black.
 *
 * It is its own view (behind the zoomable one) rather than drawing inside that view: hardware
 * rendering clips a view's canvas to its own bounds, and the neighbour lives outside them.
 * Drawing here also keeps the transform explicit — the bitmap is fitted and rotated on the
 * canvas, without allocating a rotated copy or depending on ImageView's matrix rules.
 */
class PagePeekView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null,
) : View(context, attrs) {

    private var bitmap: Bitmap? = null
    private var rotation = 0
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    fun setPeek(bitmap: Bitmap?, rotation: Int) {
        this.bitmap = bitmap
        this.rotation = rotation
        visibility = if (bitmap == null) GONE else VISIBLE
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val bmp = bitmap ?: return
        if (bmp.isRecycled || width == 0 || height == 0) return
        val rot = ((rotation % 360) + 360) % 360
        // Fit the picture as it will appear when it becomes the current one: rotated dimensions
        // decide the scale, and the drag translates this whole view into the opened gap.
        val rw = if (rot % 180 == 0) bmp.width else bmp.height
        val rh = if (rot % 180 == 0) bmp.height else bmp.width
        val s = minOf(width / rw.toFloat(), height / rh.toFloat())
        canvas.save()
        canvas.translate(width / 2f, height / 2f)
        canvas.rotate(rot.toFloat())
        canvas.scale(s, s)
        canvas.translate(-bmp.width / 2f, -bmp.height / 2f)
        canvas.drawBitmap(bmp, 0f, 0f, paint)
        canvas.restore()
    }
}
