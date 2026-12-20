package com.twig.app.ui

import android.content.Context
import android.util.AttributeSet
import android.widget.FrameLayout

/**
 * A [FrameLayout] that wraps its content but never grows past [maxHeight].
 *
 * Only exists for `dialog_open_with.xml`'s list box: a plain `wrap_content` ListView reports
 * itself as tall as *all* its rows (the dialog runs off screen), while a fixed height leaves a
 * large empty area under a short list. `ListView` honours an AT_MOST spec by measuring rows
 * until the cap, so handing it one is the only variant that fits both a two-row and a
 * forty-row list. The empty-state TextView shares the box, so the cap has to sit on the
 * container rather than the list.
 */
class MaxHeightFrameLayout(context: Context, attrs: AttributeSet?) : FrameLayout(context, attrs) {

    var maxHeight: Int = Int.MAX_VALUE

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (maxHeight == Int.MAX_VALUE) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }
        val mode = MeasureSpec.getMode(heightMeasureSpec)
        val spec = if (mode == MeasureSpec.UNSPECIFIED) {
            MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST)
        } else {
            MeasureSpec.makeMeasureSpec(minOf(MeasureSpec.getSize(heightMeasureSpec), maxHeight), mode)
        }
        super.onMeasure(widthMeasureSpec, spec)
    }
}
