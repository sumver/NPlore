package com.twig.app.ui

import android.app.Application
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.twig.app.R
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The directory long-press menu's quick row ([R.layout.dialog_action_menu] +
 * [R.layout.item_menu_quick]).
 *
 * ★ These layouts use `?attr/dialogPreferredPadding`, the same attribute whose absence
 * once crashed the ordinary menu at inflate time (see [menuAdapter]). The test inflates and
 * measures them so a theme change cannot take the shortcut row down unnoticed; it also
 * pins the equal-width arrangement the four shortcuts rely on.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24, 34], application = Application::class, qualifiers = "mdpi")
class ActionMenuQuickRowTest {

    private val ctx = ContextThemeWrapper(
        ApplicationProvider.getApplicationContext<Application>(), R.style.Theme_Twig,
    )

    private fun shortcut(row: LinearLayout, act: MenuAct) {
        val cell = LayoutInflater.from(ctx).inflate(R.layout.item_menu_quick, row, false)
        cell.findViewById<TextView>(R.id.label).text = act.label
        cell.findViewById<android.widget.ImageView>(R.id.icon).setImageResource(act.icon)
        row.addView(cell)
    }

    @Test
    fun `four shortcuts share the row equally above the list`() {
        val root = LayoutInflater.from(ctx).inflate(R.layout.dialog_action_menu, null)
        val row = root.findViewById<LinearLayout>(R.id.quick_row)
        val quick = listOf(
            MenuAct("copy", R.drawable.ic_copy, run = {}),
            MenuAct("rename", R.drawable.ic_rename, run = {}),
            MenuAct("delete", R.drawable.ic_delete, run = {}),
            MenuAct("properties", R.drawable.ic_info, run = {}),
        )
        quick.forEach { shortcut(row, it) }

        assertEquals(4, row.childCount)
        assertEquals("properties", (row.getChildAt(3) as LinearLayout)
            .findViewById<TextView>(R.id.label).text.toString())

        row.measure(
            View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        // The row carries the dialog padding; the four weighted cells share what is left.
        val avail = 400 - row.paddingLeft - row.paddingRight
        for (i in 0 until row.childCount) {
            val w = row.getChildAt(i).measuredWidth
            org.junit.Assert.assertTrue("width of shortcut $i: $w", kotlin.math.abs(w - avail / 4) <= 1)
        }
        assertEquals(0, root.findViewById<android.widget.ListView>(R.id.list).adapter?.count ?: 0)
    }

    @Test
    fun `the list below keeps the remaining actions`() {
        val actions = listOf(
            MenuAct("favorite", R.drawable.ic_star, run = {}),
            MenuAct("new text", R.drawable.ic_file_doc, run = {}),
            MenuAct("new folder", R.drawable.ic_new_folder, run = {}),
            MenuAct("search", R.drawable.ic_search, run = {}),
        )
        val adapter = menuAdapter(ctx, actions)
        assertEquals(4, adapter.count)
        val view = adapter.getView(0, null, LinearLayout(ctx))
        assertEquals("favorite", view.findViewById<TextView>(R.id.label).text.toString())
    }
}
