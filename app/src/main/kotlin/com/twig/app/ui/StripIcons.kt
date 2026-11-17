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
 * Draw the labels under the icons as heavy as possible.
 *
 * Applied to **every action strip** (the dual-pane middle one and the single-pane edge one):
 * the same screen switches between them on rotation, so they must look alike. Plain
 * [Typeface.BOLD] is nearly invisible at 9sp — Android's CJK fallback font has no real bold
 * face, so the system only synthesises a thin one, and `sans-serif-black` usually falls back
 * to the regular weight for Chinese glyphs. The only dependable way to thicken them is to
 * **stroke the glyph outline and fill it** (FILL_AND_STROKE), on top of the black face.
 *
 * Font size is unchanged. The stroke is measured in em (`strokeWidth = textSize * factor`) so
 * it keeps looking the same at every text-size level and font scale.
 */
fun ActionStripBinding.boldStripLabels() = boldStripLabels(root)

fun boldStripLabels(root: View) {
    val black = Typeface.create("sans-serif-black", Typeface.BOLD)
    fun walk(v: View) {
        when (v) {
            is TextView -> {
                v.typeface = black
                // FILL_AND_STROKE thickens the glyph outline itself; fake bold on top of it
                // smears the small CJK strokes into blobs at 9sp, so this is the only weight
                // trick used. ~0.07em keeps the counters open while clearly heavier.
                v.paint.isFakeBoldText = false
                v.paint.style = android.graphics.Paint.Style.FILL_AND_STROKE
                v.paint.strokeWidth = v.textSize * 0.07f
                v.paint.strokeJoin = android.graphics.Paint.Join.ROUND
                v.paint.strokeCap = android.graphics.Paint.Cap.ROUND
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
