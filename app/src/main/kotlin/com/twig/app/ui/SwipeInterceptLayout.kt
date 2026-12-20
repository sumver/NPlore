package com.twig.app.ui

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.widget.LinearLayout

/**
 * The action strip's container.
 *
 * The strip sits **between** the two panes (the visible one and the off-screen one in
 * single-pane mode, both in dual-pane mode), so a pane-switch swipe started there has to work
 * like one started on the file list. A plain [LinearLayout] would let the touch go straight to
 * whichever button is under the finger and the vertical ScrollView, which is why the gesture
 * area used to stop at the pane's edge.
 *
 * Only a clearly horizontal drag is claimed, and only once it passes the same 48 dp threshold
 * the file list uses: taps still reach the buttons (a claimed gesture sends them
 * `ACTION_CANCEL`, so no stray click), and a vertical drag marks the gesture as scrolling so a
 * later wobble cannot steal it.
 */
class SwipeInterceptLayout @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null,
) : LinearLayout(context, attrs) {

    /** Fires once per gesture with the net horizontal displacement (negative = swipe left). */
    var onHorizontalSwipe: ((Float) -> Unit)? = null

    private val slop = 48 * resources.displayMetrics.density
    private var downX = 0f
    private var downY = 0f
    private var claimed = false
    private var scrolling = false

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean = detect(event)

    override fun onTouchEvent(event: MotionEvent): Boolean =
        detect(event) || super.onTouchEvent(event)

    private fun detect(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                claimed = false
                scrolling = false
            }
            MotionEvent.ACTION_MOVE -> if (!claimed && !scrolling) {
                val dx = event.x - downX
                val dy = event.y - downY
                when (SwipeGesture.axis(dx, dy, slop)) {
                    SwipeGesture.HORIZONTAL -> {
                        claimed = true
                        onHorizontalSwipe?.invoke(dx)
                        return true
                    }
                    SwipeGesture.VERTICAL -> scrolling = true
                }
            }
        }
        return claimed
    }
}
