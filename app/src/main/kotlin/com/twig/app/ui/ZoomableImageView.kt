package com.twig.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Region
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.animation.ValueAnimator
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.ImageView
import androidx.appcompat.widget.AppCompatImageView

/**
 * Zoomable image view (modelled on SambaGallery interactions, self-drawn without
 * a third-party library):
 * - Double-tap cycles between FIT (centred, no cropping) / CROP (one direction
 *   cropped) / ACTUAL (1:1, draggable to see local details).
 * - Drag pans (when the image exceeds the view); pinch for free zoom.
 * - Single-tap callback ([onTap]); a quick swipe triggers page-turn ([onPage])
 *   when the image fits along the swipe axis.
 * - When zoomed in enough that the base bitmap gets interpolated ([scale] > 1),
 *   requests a hi-res region from outside ([onNeedHiRes]) and overlays it on
 *   top of the base bitmap — the base bitmap is decoded down-sampled to save
 *   memory, and zoom-in details come from this layer.
 */
class ZoomableImageView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null,
) : AppCompatImageView(context, attrs) {

    var onTap: (() -> Unit)? = null

    /** Long-press callback (pops up an action menu). */
    var onLongPress: (() -> Unit)? = null

    /** Page-turn callback: dir=-1 previous, +1 next. */
    var onPage: ((Int) -> Unit)? = null

    /** Neighbour preview for the page drag; asked when the drag starts or reverses. */
    var onPagePeek: ((Int) -> PagePeek?)? = null

    /**
     * Full-screen sibling that shows the neighbour during a page drag. It has to be its own
     * view: hardware rendering clips a view's canvas to its own bounds, and the neighbour is
     * drawn outside this view's bounds.
     */
    var pagePeekView: ImageView? = null

    /** A neighbour picture to draw beside the current one while dragging to page. */
    class PagePeek(val bitmap: Bitmap, val rotation: Int)

    /**
     * Need a hi-res region: parameter is the visible area (with padding) as a rect
     * in **the current displayed bitmap**'s coordinate system, plus the current
     * zoom factor (used to determine the region's own down-sampling). Once decoded
     * asynchronously, calls back via [setHiRes].
     */
    var onNeedHiRes: ((RectF, Float) -> Unit)? = null

    /**
     * Viewport changed (zoom / pan / mode switch). The image-compare page uses it
     * to sync the other side; changes caused by [applyViewport] do **not** callback,
     * otherwise both sides would feed each other endlessly.
     */
    var onViewport: (() -> Unit)? = null
    private var syncing = false

    private val m = Matrix()
    private var imgW = 0f
    private var imgH = 0f
    private var scale = 1f
    private var tx = 0f
    private var ty = 0f
    private var mode = 0 // 0 FIT, 1 CROP, 2 ACTUAL
    private var suppressLongPress = false
    private var scaledTouch = false
    /** Bitmap → original image pixels ratio (decoded down-sampling ratio); the actual-size mode scales up by this to render the image at its true size. */
    private var actualScale = 1f
    private var vectorImage = false
    private var animatedImage = false

    private var hiRes: Bitmap? = null
    private var hiResRect: RectF? = null // in displayed bitmap coordinates, corresponds 1:1 with hiRes
    private var hiResScale = 0f          // the scale when this region was requested, used to decide whether to re-decode at the new factor
    private val hiResViewRect = RectF()
    private val hiResPaint = Paint().apply { isFilterBitmap = true }
    private val hiResReq = Runnable { requestHiRes() }

    /** Slideshow push-in; null when idle. Cancelled by touches and whenever the image changes. */
    private var kenBurns: ValueAnimator? = null

    // ---- manual page drag (fitted images only) ----
    private var pageAxis = 0          // 0 = undecided, 1 = dragging to page, 2 = panning
    private var pageOffset = 0f       // translationX while dragging, 0 when settled
    private var flingVx = 0f          // horizontal velocity of the gesture, for a fast flick
    private var downRawX = 0f         // screen coordinates of the DOWN: see onScroll
    private var downRawY = 0f
    private var pagePeek: PagePeek? = null
    private var peekDir = 0           // >0: preview on the right (next), <0: on the left (previous)
    private var peekFromX = Float.NaN // where the incoming picture starts after a committed drag

    /** A fitted image has nothing to pan, so a horizontal drag there pages instead. */
    private val pageable get() = imgW > 0f && imgW * scale <= width + 1f && imgH * scale <= height + 1f

    private val fitScale get() = if (imgW == 0f) 1f else minOf(width / imgW, height / imgH)
    private val cropScale get() = if (imgW == 0f) 1f else maxOf(width / imgW, height / imgH)
    private val maxScale get() = maxOf(cropScale, actualScale) * if (vectorImage) 16f else 2f

    /**
     * Zoom lower bound. ★ Cannot unconditionally use [fitScale]: under [MODE_FIT_ACTUAL]
     * an image smaller than the container should display at 1:1, and that scale is
     * smaller than fitScale — capping the lower bound at fitScale would snap it back
     * to fill as soon as it's synced / pinched.
     */
    private val minScale get() =
        if (initialMode == MODE_FIT_ACTUAL) minOf(fitScale, actualScale) else fitScale

    /** Which mode to use after changing the image, and where the double-tap cycle starts. Defaults to [MODE_FIT]. */
    var initialMode = MODE_FIT

    /** The double-tap cycle's stages. CROP is meaningless in compare scenarios, so it switches to cycling between "actual / fit". */
    private val modeCycle get() =
        if (initialMode == MODE_FIT_ACTUAL) intArrayOf(MODE_FIT_ACTUAL, MODE_FIT, MODE_ACTUAL)
        else intArrayOf(MODE_FIT, MODE_CROP, MODE_ACTUAL)

    init {
        scaleType = ScaleType.MATRIX
    }

    private val gesture = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean { onTap?.invoke(); return true }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            // Quick-scale starts with the second DOWN, before ScaleGestureDetector is in progress.
            suppressLongPress = true
            stopKenBurns() // a manual zoom takes over from the slideshow push-in
            val cycle = modeCycle
            val i = cycle.indexOf(mode)
            mode = cycle[(if (i < 0) 0 else i + 1) % cycle.size]
            applyMode()
            notifyViewport()
            return true
        }

        // ★ Same-named member: omitting this@ZoomableImageView would resolve to the listener's own onLongPress
        override fun onLongPress(e: MotionEvent) {
            if (!suppressLongPress) this@ZoomableImageView.onLongPress?.invoke()
        }

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (scaleGesture.isInProgress || e2.pointerCount > 1) return true
            stopKenBurns() // panning takes over: don't fight the animator for the same matrix
            if (pageAxis == 0) {
                // ★ Decide from the total screen displacement, and keep using raw coordinates
                // below. The view is being translated by the drag, and dispatch transforms the
                // next event into the view's *current* frame — so the GestureDetector's
                // incremental dx already contains (minus) the translation we just applied, and
                // feeding it back makes the picture vibrate under a slow finger.
                val rawDx = e2.rawX - downRawX
                val rawDy = e2.rawY - downRawY
                pageAxis = if (pageable && kotlin.math.abs(rawDx) > kotlin.math.abs(rawDy)) 1 else 2
            }
            if (pageAxis == 1) {
                // The picture follows the finger; the release decides whether it commits.
                pageOffset = (e2.rawX - downRawX).coerceIn(-width.toFloat(), width.toFloat())
                translationX = pageOffset
                // Peek at the neighbour on the side the drag exposes: left → next, right → previous.
                updatePagePeek(if (pageOffset < 0f) 1 else -1)
                positionPeek()
                return true
            }
            tx -= dx; ty -= dy; clampAndApply(); notifyViewport()
            return true
        }

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            if (scaledTouch) return true // Scaling may already have ended while processing this UP.
            // A fitted picture pages (see finishPageDrag); a zoomed one keeps the old behaviour
            // of letting the fling pan it instead.
            if (pageable && kotlin.math.abs(vx) > kotlin.math.abs(vy)) {
                flingVx = vx
                return true
            }
            return false
        }
    })

    private val scaleGesture = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(d: ScaleGestureDetector): Boolean {
            suppressLongPress = true
            scaledTouch = true
            stopKenBurns() // pinching takes over from the slideshow push-in
            return true
        }

        override fun onScale(d: ScaleGestureDetector): Boolean {
            val f = d.scaleFactor
            val ns = (scale * f).coerceIn(minScale, maxScale)
            // Zoom around the pinch focus
            tx = d.focusX - (d.focusX - tx) * (ns / scale)
            ty = d.focusY - (d.focusY - ty) * (ns / scale)
            scale = ns
            clampAndApply()
            notifyViewport()
            return true
        }
    })

    /**
     * Set a new image: reset to [initialMode].
     * @param actual bitmap → original image pixels ratio (decoded down-sampling ratio),
     *   used by the "actual size" mode to render the image at its true size.
     */
    fun setImage(bmp: Bitmap, actual: Float = 1f, vector: Boolean = false) {
        stopKenBurns()
        clearPageTranslation()
        animatedImage = false
        clearHiRes()
        setImageBitmap(bmp)
        imgW = bmp.width.toFloat(); imgH = bmp.height.toFloat()
        actualScale = actual
        vectorImage = vector
        mode = initialMode
        if (width > 0) applyMode()
    }

    /** Animated frames share the ordinary pan/zoom matrix, without static region overlays. */
    fun setAnimatedImage(image: Drawable, actual: Float) {
        stopKenBurns()
        clearPageTranslation()
        clearHiRes()
        animatedImage = true
        vectorImage = false
        setImageDrawable(image)
        imgW = image.intrinsicWidth.toFloat(); imgH = image.intrinsicHeight.toFloat()
        actualScale = actual
        mode = initialMode
        if (width > 0) applyMode()
    }

    /**
     * Slideshow transition: push in slowly from the current (fitted) scale, centered on the
     * image, until the next picture replaces this one. The next image resets to fit and starts
     * its own push-in, which is what makes the motion repeat.
     *
     * Deliberately no hi-res region decodes while it runs (see [scheduleHiRes]): the whole
     * frame is moving, so a region decode would only chase the animation and burn memory on a
     * picture that is about to disappear. Panning, pinching or a double-tap cancels it so the
     * user can take over — a plain tap only toggles the floating bars and must not interrupt
     * the slideshow (that tap is the most common thing to do while watching).
     */
    fun startKenBurns(durationMs: Long) {
        stopKenBurns()
        if (imgW <= 0f || imgH <= 0f || width == 0 || height == 0) return
        val from = scale
        val to = (from * KEN_BURNS_ZOOM).coerceAtMost(maxScale)
        if (to <= from + 0.001f) return
        clearHiRes()
        val anim = ValueAnimator.ofFloat(0f, 1f)
        anim.duration = durationMs.coerceAtLeast(1L)
        anim.interpolator = LinearInterpolator() // a steady push-in; easing would read as a pulse
        anim.addUpdateListener {
            val f = it.animatedFraction
            scale = from + (to - from) * f
            // Centre the growing image in the viewport instead of letting a corner run away.
            tx = (width - imgW * scale) / 2f
            ty = (height - imgH * scale) / 2f
            clampAndApply()
        }
        anim.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                if (kenBurns === anim) kenBurns = null
            }
        })
        kenBurns = anim
        anim.start()
    }

    /** Stop the slideshow push-in, leaving the image where it currently is. */
    fun stopKenBurns() {
        val anim = kenBurns ?: return
        kenBurns = null
        anim.cancel()
        removeCallbacks(hiResReq)
    }

    /** Whether the slideshow push-in is active (a tap must leave it alone; a drag ends it). */
    internal val kenBurnsRunning: Boolean get() = kenBurns != null

    // ---- manual page transition ----

    /**
     * Release handler for a horizontal drag on a fitted picture: past ~22% of the width, or a
     * fast flick, the picture slides off towards the swipe and [onPage] asks for the next one;
     * otherwise it springs back. The incoming picture is slid in by [animatePageIn] once it is
     * ready, so the transition brackets the (possibly asynchronous) load.
     */
    private fun finishPageDrag() {
        val offset = pageOffset
        val dir = when {
            offset < -width * PAGE_COMMIT_FRACTION -> 1
            offset > width * PAGE_COMMIT_FRACTION -> -1
            flingVx < -PAGE_FLING_VX -> 1
            flingVx > PAGE_FLING_VX -> -1
            else -> 0
        }
        pageAxis = 0
        pageOffset = 0f
        flingVx = 0f
        hidePeek()
        if (dir == 0) {
            peekFromX = Float.NaN
            animate().translationX(0f).setDuration(PAGE_SPRING_MS).start()
            return
        }
        // The incoming picture starts exactly where its preview was, so the commit has no jump.
        peekFromX = (if (dir > 0) width.toFloat() else -width.toFloat()) + offset
        // Ask for the next picture immediately and let the slide-out play while it loads; the
        // incoming one resets this translation and slides in (animatePageIn). Waiting for the
        // animation to end would only add 150 ms to every page turn and lose the turn if the
        // user grabbed the picture in between.
        animate()
            .translationX(if (dir > 0) -width.toFloat() else width.toFloat())
            .setDuration(PAGE_OUT_MS)
            .start()
        onPage?.invoke(dir)
    }

    /** Slide a freshly shown picture in from the side the manual swipe was heading to. */
    fun animatePageIn(dir: Int) {
        animate().cancel()
        translationX = if (!peekFromX.isNaN()) peekFromX
        else if (dir > 0) width.toFloat() else -width.toFloat()
        peekFromX = Float.NaN
        animate()
            .translationX(0f)
            .setDuration(PAGE_IN_MS)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    /** Drop any page transition: a failed load, autoplay, or the user grabbing the picture. */
    fun resetPageTransition() {
        clearPageTranslation()
        peekFromX = Float.NaN
    }

    /**
     * Reset the view offset for a newly shown picture, keeping [peekFromX]: [setImage] runs
     * before [animatePageIn] and the slide-in origin belongs to the drag that just ended.
     */
    private fun clearPageTranslation() {
        animate().cancel()
        translationX = 0f
        hidePeek()
    }

    /** Deliver a hi-res region ([rect] must be the rectangle given when [onNeedHiRes] was issued). */
    fun setHiRes(bmp: Bitmap, rect: RectF) {
        hiRes = bmp
        hiResRect = rect
        invalidate()
    }

    private fun clearHiRes() {
        removeCallbacks(hiResReq)
        // Don't recycle: this bitmap may still be referenced by the previous frame's canvas, GC is safer
        hiRes = null
        hiResRect = null
        hiResScale = 0f
    }

    @Suppress("DEPRECATION") // DIFFERENCE clipping also works on API 24/25, before clipOutRect.
    override fun onDraw(canvas: Canvas) {
        val h = hiRes
        val r = hiResRect
        if (vectorImage && h != null && r != null) {
            // Replace the base pixels: compositing a translucent SVG twice darkens its colours.
            m.mapRect(hiResViewRect, r)
            canvas.save()
            canvas.clipRect(hiResViewRect, Region.Op.DIFFERENCE)
            super.onDraw(canvas)
            canvas.restore()
        } else {
            super.onDraw(canvas)
        }
        if (h == null || r == null) return
        canvas.save()
        canvas.concat(m) // same transform as the base bitmap, hi-res region falls into bitmap coordinates
        canvas.drawBitmap(h, null, r, hiResPaint)
        canvas.restore()
    }

    private fun updatePagePeek(dir: Int) {
        if (dir == peekDir) return
        peekDir = dir
        pagePeek = onPagePeek?.invoke(dir)
        val v = pagePeekView ?: return
        val peek = pagePeek
        if (peek == null || peek.bitmap.isRecycled) {
            hidePeek()
            return
        }
        if (v.tag !== peek.bitmap) {
            v.setImageBitmap(peek.bitmap)
            v.tag = peek.bitmap
            v.imageMatrix = peekMatrix(peek)
        }
        v.visibility = View.VISIBLE
        positionPeek()
    }

    /**
     * Fit-and-rotate matrix for the neighbour, in its own full-screen view: the same transform
     * `show()` bakes into the bitmap, applied here at draw time so a drag start costs nothing.
     */
    private fun peekMatrix(peek: PagePeek): Matrix {
        val bmp = peek.bitmap
        val rot = ((peek.rotation % 360) + 360) % 360
        val rw = if (rot % 180 == 0) bmp.width else bmp.height
        val rh = if (rot % 180 == 0) bmp.height else bmp.width
        val s = minOf(width / rw.toFloat(), height / rh.toFloat())
        return Matrix().apply {
            postTranslate(width / 2f, height / 2f)
            postRotate(rot.toFloat())
            postScale(s, s)
            postTranslate(-bmp.width / 2f, -bmp.height / 2f)
        }
    }

    /** Slide the neighbour exactly into the gap the drag opened on its side. */
    private fun positionPeek() {
        val v = pagePeekView ?: return
        if (v.visibility != View.VISIBLE) return
        v.translationX = (if (peekDir > 0) width.toFloat() else -width.toFloat()) + pageOffset
    }

    private fun hidePeek() {
        pagePeek = null
        peekDir = 0
        pagePeekView?.let {
            it.visibility = View.GONE
            it.setImageDrawable(null)
            it.tag = null
        }
    }

    /** Request a hi-res region after zoom/pan settles; drop it when zoomed back out so the bitmap isn't interpolated, saving memory. */
    private fun scheduleHiRes() {
        removeCallbacks(hiResReq)
        if (animatedImage || kenBurns != null) return
        if ((!vectorImage && actualScale <= 1f) || scale <= 1.01f) { // original image has no more pixels, or the bitmap isn't zoomed yet
            if (hiRes != null) { clearHiRes(); invalidate() }
            return
        }
        postDelayed(hiResReq, HIRES_DELAY_MS)
    }

    private fun requestHiRes() {
        if (imgW == 0f) return
        // Reverse-transform the visible area back to bitmap coordinates, then pad it — small pans don't need a re-decode
        val pad = HIRES_PAD
        val vw = width / scale; val vh = height / scale
        val rect = RectF(
            ((-tx / scale) - vw * pad).coerceAtLeast(0f),
            ((-ty / scale) - vh * pad).coerceAtLeast(0f),
            ((-tx + width) / scale + vw * pad).coerceAtMost(imgW),
            ((-ty + height) / scale + vh * pad).coerceAtMost(imgH),
        )
        if (rect.width() < 1f || rect.height() < 1f) return
        val have = hiResRect
        // If the existing region covers the current view and the scale hasn't changed much, don't re-decode
        if (have != null && have.contains(rect) && scale / hiResScale in 0.7f..1.4f) return
        hiResScale = scale
        onNeedHiRes?.invoke(rect, scale)
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        if (imgW > 0) applyMode()
    }

    private fun applyMode() {
        scale = when (mode) {
            MODE_FIT -> fitScale
            MODE_CROP -> cropScale
            // Display at the image's true pixel size, but not exceeding the container — large
            // images scale down just enough to fit, small images stay at 1:1 and aren't enlarged
            MODE_FIT_ACTUAL -> minOf(actualScale, fitScale)
            else -> actualScale // actual size: at the image's true pixel size (draggable to see local details)
        }
        val sw = imgW * scale; val sh = imgH * scale
        tx = (width - sw) / 2f
        ty = (height - sh) / 2f
        clampAndApply()
    }

    private fun clampAndApply() {
        val sw = imgW * scale; val sh = imgH * scale
        tx = if (sw <= width) (width - sw) / 2f else tx.coerceIn(width - sw, 0f)
        ty = if (sh <= height) (height - sh) / 2f else ty.coerceIn(height - sh, 0f)
        m.reset(); m.postScale(scale, scale); m.postTranslate(tx, ty)
        imageMatrix = m
        scheduleHiRes()
    }

    /**
     * Push viewport changes outward. **Only call after user gestures**, never for
     * image swap or layout (applyMode on first sizing) — each side settling at its
     * own actual size is part of the initial state; whichever finishes loading
     * later would push its viewport onto the other side, and then neither would
     * be at actual size.
     */
    private fun notifyViewport() {
        if (!syncing) onViewport?.invoke()
    }

    /**
     * The current viewport's position within the image, **normalised to the image's
     * own dimensions**: [top-left u, top-left v, viewport-covered width ratio].
     * Normalising lets two **differently-sized** images align to the same content —
     * syncing by viewport pixel offsets would misalign immediately when the same
     * photo changes resolution.
     */
    fun viewport(): FloatArray? {
        if (imgW <= 0f || imgH <= 0f || scale <= 0f || width == 0) return null
        return floatArrayOf(-tx / scale / imgW, -ty / scale / imgH, width / (scale * imgW))
    }

    /** Move the viewport to the position described by [viewport]. If the other image is smaller, scale is clamped by the fit lower bound — that's a physical limit. */
    fun applyViewport(v: FloatArray) {
        if (imgW <= 0f || imgH <= 0f || width == 0 || v[2] <= 0f) return
        syncing = true
        scale = (width / (v[2] * imgW)).coerceIn(minScale, maxScale)
        tx = -v[0] * imgW * scale
        ty = -v[1] * imgH * scale
        clampAndApply()
        syncing = false
    }

    /** Left/right edges are left for the system edge-back gesture; touches inside this width are not handled at all, so the page-turn gesture and it don't fight. */
    private val edgeGuardPx get() = 24f * resources.displayMetrics.density

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN &&
            (event.x < edgeGuardPx || event.x > width - edgeGuardPx)
        ) {
            return false
        }
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            suppressLongPress = false
            scaledTouch = false
            pageAxis = 0
            pageOffset = 0f
            flingVx = 0f
            downRawX = event.rawX
            downRawY = event.rawY
            resetPageTransition()
        }
        scaleGesture.onTouchEvent(event)
        gesture.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            if (pageAxis == 1 || flingVx != 0f) finishPageDrag()
        }
        // Allow pan after zoom-in, prevent parent interception
        if (imgW * scale > width + 1f || imgH * scale > height + 1f)
            parent?.requestDisallowInterceptTouchEvent(true)
        return true
    }

    companion object {
        private const val HIRES_DELAY_MS = 150L // only decode after the gesture settles, don't fire repeatedly during a pinch
        private const val HIRES_PAD = 0.15f     // visible area padding ratio (padding is quadratic in memory, don't be greedy)

        /** How far the slideshow pushes in over one interval — noticeable, but never a crop. */
        private const val KEN_BURNS_ZOOM = 1.10f

        /** Share of the width a manual drag must cover to commit the page change. */
        private const val PAGE_COMMIT_FRACTION = 0.22f
        /** A flick this fast pages even if the finger barely moved (px/s). */
        private const val PAGE_FLING_VX = 500f
        private const val PAGE_OUT_MS = 150L
        private const val PAGE_IN_MS = 180L
        private const val PAGE_SPRING_MS = 140L

        /** Fit the container (may enlarge small images to fill). */
        const val MODE_FIT = 0
        /** Crop to fill. */
        const val MODE_CROP = 1
        /** The image's true pixel size. */
        const val MODE_ACTUAL = 2
        /** True pixel size, but scale down to just fit when exceeding the container. */
        const val MODE_FIT_ACTUAL = 3
    }
}
