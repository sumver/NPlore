package com.twig.app.ui

import android.content.Context
import android.graphics.Typeface
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import com.twig.app.Prefs
import com.twig.app.databinding.ActionStripBinding

/**
 * Make the side strip's icons the same size as the file list row icons ([FileAdapter.rowIconDp]) —
 * the 20dp in the layout's `StripIcon` is just the default; the actual size scales with the row
 * density level.
 */
fun ActionStripBinding.sizeIconsLikeRows(ctx: Context) = sizeStripIcons(root, ctx)

/** Same as above, for action strips that don't use `ActionStripBinding` (the compare page has its own layout). */
fun sizeStripIcons(root: View, ctx: Context) {
    val px = (FileAdapter.rowIconDp(Prefs.density(ctx)) * ctx.resources.displayMetrics.density).toInt()
    resizeIcons(root, px)
}

/**
 * Style the labels under the icons: **bold**, and **2sp larger** than the layout's 9sp.
 *
 * Applied to **every action strip** (the dual-pane middle one and the single-pane edge one):
 * the same screen switches between them on rotation, so they must look alike. The size is
 * measured from the label's own current size, so a style change stays one place; no stroke or
 * synthesised weight is added.
 */
fun ActionStripBinding.styleStripLabels() = styleStripLabels(root)

fun styleStripLabels(root: View) {
    fun walk(v: View) {
        when (v) {
            is TextView -> {
                v.setTypeface(null, Typeface.BOLD)
                v.paint.isFakeBoldText = false
                // Reset in case a previous pass left the outline style behind.
                v.paint.style = android.graphics.Paint.Style.FILL
                v.paint.strokeWidth = 0f
                // "Two sizes bigger" in sp, converted with the same scaled density the style
                // uses, so the system font scale still applies.
                v.setTextSize(
                    android.util.TypedValue.COMPLEX_UNIT_PX,
                    v.textSize + 2f * v.resources.displayMetrics.scaledDensity,
                )
            }
            is ViewGroup -> for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
    }
    walk(root)
}

private fun resizeIcons(v: View, px: Int) {
    when (v) {
        is ImageView -> v.layoutParams = v.layoutParams.apply { width = px; height = px }
        is ViewGroup -> for (i in 0 until v.childCount) resizeIcons(v.getChildAt(i), px)
    }
}
