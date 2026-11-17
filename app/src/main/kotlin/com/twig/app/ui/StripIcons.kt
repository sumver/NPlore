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
 * Draw the labels under the icons in bold.
 *
 * Only the **dual-pane middle strip** does this by default: it is the seam between the two
 * panes, and its 9sp labels read better with some weight. The single-pane strips keep the
 * normal weight, so they stay as light as the file rows beside them.
 */
fun ActionStripBinding.boldStripLabels() = boldStripLabels(root)

fun boldStripLabels(root: View) {
    when (root) {
        is TextView -> root.setTypeface(null, Typeface.BOLD)
        is ViewGroup -> for (i in 0 until root.childCount) boldStripLabels(root.getChildAt(i))
    }
}

private fun resizeIcons(v: View, px: Int) {
    when (v) {
        is ImageView -> v.layoutParams = v.layoutParams.apply { width = px; height = px }
        is ViewGroup -> for (i in 0 until v.childCount) resizeIcons(v.getChildAt(i), px)
    }
}
