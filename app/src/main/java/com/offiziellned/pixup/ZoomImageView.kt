package com.offiziellned.pixup

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.ViewConfiguration
import android.widget.ImageView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Image view with pinch zoom, pan, double-tap zoom and a press-and-hold callback. */
class ZoomImageView(context: Context) : ImageView(context) {

    var onHoldChanged: ((Boolean) -> Unit)? = null

    private var bmp: Bitmap? = null
    private var userScale = 1f
    private var transX = 0f
    private var transY = 0f
    private val maxScale = 6f

    private val handler = Handler(Looper.getMainLooper())
    private var holding = false
    private var downX = 0f
    private var downY = 0f
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val holdRunnable = Runnable {
        holding = true
        onHoldChanged?.invoke(true)
    }

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            zoomBy(d.scaleFactor, d.focusX, d.focusY)
            return true
        }
    })

    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (userScale > 1f) {
                transX -= dx; transY -= dy
                applyMatrix()
            }
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (userScale > 1.05f) resetZoom() else zoomBy(2.5f, e.x, e.y)
            return true
        }
    })

    init {
        scaleType = ScaleType.MATRIX
    }

    fun setBitmapKeepZoom(b: Bitmap?) {
        bmp = b
        setImageBitmap(b)
        applyMatrix()
    }

    fun resetZoom() {
        userScale = 1f; transX = 0f; transY = 0f
        applyMatrix()
    }

    fun zoomStep(factor: Float) = zoomBy(factor, width / 2f, height / 2f)

    val zoomPercent: Int get() = (userScale * 100).toInt()

    var onZoomChanged: (() -> Unit)? = null

    private fun zoomBy(factor: Float, fx: Float, fy: Float) {
        val newScale = min(maxScale, max(1f, userScale * factor))
        val f = newScale / userScale
        // keep the focus point fixed: translation is relative to the view centre
        val cx = width / 2f; val cy = height / 2f
        transX = (transX - (fx - cx)) * f + (fx - cx)
        transY = (transY - (fy - cy)) * f + (fy - cy)
        userScale = newScale
        if (userScale <= 1f) { transX = 0f; transY = 0f }
        applyMatrix()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        applyMatrix()
    }

    private fun applyMatrix() {
        val b = bmp ?: return
        if (width == 0 || height == 0) return
        val base = min(width.toFloat() / b.width, height.toFloat() / b.height)
        val dw = b.width * base * userScale
        val dh = b.height * base * userScale
        // clamp panning so the image never leaves the screen edges
        val maxTx = max(0f, (dw - width) / 2f)
        val maxTy = max(0f, (dh - height) / 2f)
        transX = transX.coerceIn(-maxTx, maxTx)
        transY = transY.coerceIn(-maxTy, maxTy)
        val m = Matrix()
        m.postScale(base * userScale, base * userScale)
        m.postTranslate((width - dw) / 2f + transX, (height - dh) / 2f + transY)
        imageMatrix = m
        onZoomChanged?.invoke()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x; downY = event.y
                handler.postDelayed(holdRunnable, 280)
            }
            MotionEvent.ACTION_POINTER_DOWN -> cancelHold()
            MotionEvent.ACTION_MOVE -> {
                if (abs(event.x - downX) > slop || abs(event.y - downY) > slop) {
                    if (!holding) handler.removeCallbacks(holdRunnable)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> cancelHold()
        }
        return true
    }

    private fun cancelHold() {
        handler.removeCallbacks(holdRunnable)
        if (holding) {
            holding = false
            onHoldChanged?.invoke(false)
        }
    }
}
