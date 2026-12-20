package com.twig.app.ui

import android.app.Activity
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The action strip is part of the pane-switch gesture area: it sits between the two panes, so
 * a horizontal drag started on it must switch panes just like one started on the file list,
 * while taps and vertical scrolling keep going to the buttons and the ScrollView.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SwipeInterceptLayoutTest {

    private class Screen {
        private val activity: Activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val strip = SwipeInterceptLayout(activity)
        var clicks = 0
        val swipes = mutableListOf<Float>()
        private val button = View(activity)

        init {
            strip.orientation = LinearLayout.VERTICAL
            strip.onHorizontalSwipe = { swipes += it }
            button.isClickable = true
            button.setOnClickListener { clicks++ }
            strip.addView(button, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 400))
            activity.setContentView(FrameLayout(activity).apply { addView(strip) })
            shadowOf(Looper.getMainLooper()).idle()
            strip.measure(
                View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
            )
            strip.layout(0, 0, 200, 800)
        }

        fun touch(action: Int, x: Float, y: Float) {
            MotionEvent.obtain(0, 0, action, x, y, 0).also {
                strip.dispatchTouchEvent(it)
                it.recycle()
            }
        }

        fun finish() = shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun `a horizontal swipe on the strip reports once and never clicks the button`() {
        val s = Screen()
        s.touch(MotionEvent.ACTION_DOWN, 100f, 100f)
        s.touch(MotionEvent.ACTION_MOVE, 20f, 105f) // 80px left, past the 48dp threshold
        s.touch(MotionEvent.ACTION_MOVE, 10f, 105f)
        s.touch(MotionEvent.ACTION_UP, 10f, 105f)
        s.finish()
        assertEquals(listOf(-80f), s.swipes)
        assertEquals(0, s.clicks)
    }

    @Test fun `a vertical drag stays with the strip instead of switching panes`() {
        val s = Screen()
        s.touch(MotionEvent.ACTION_DOWN, 100f, 300f)
        s.touch(MotionEvent.ACTION_MOVE, 105f, 100f)
        s.touch(MotionEvent.ACTION_UP, 105f, 90f)
        s.finish()
        // No pane switch: in the real strip the vertical ScrollView owns this gesture (it also
        // cancels the button press); here only the "did not become a swipe" part is asserted.
        assertTrue(s.swipes.isEmpty())
    }

    @Test fun `a tap still reaches the button`() {
        val s = Screen()
        s.touch(MotionEvent.ACTION_DOWN, 100f, 100f)
        s.touch(MotionEvent.ACTION_UP, 101f, 101f)
        s.finish()
        assertTrue(s.swipes.isEmpty())
        assertEquals(1, s.clicks)
    }
}
