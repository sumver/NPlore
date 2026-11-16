package com.twig.app.ui

import android.view.LayoutInflater
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.twig.app.Prefs
import com.twig.app.R
import com.twig.app.databinding.DialogRootChecklistBinding
import com.twig.app.databinding.ItemRootCheckBinding

/**
 * The bottom "Show" entry's popup: a single-pane checklist of the top-level roots
 * (favorites, internal storage, root directory, private space, server groups, apps …).
 *
 * Visibility is **per pane** — the checkbox state is read and written for [pane] only, so
 * the two panes can show different root lists. The saved root *order* is shared and is not
 * edited here; the full "Root items" dialog (main menu or a long press on the bar) still
 * handles ordering.
 */
object RootItemsChecklist {
    fun show(activity: AppCompatActivity, pane: Int, onSaved: () -> Unit) {
        val items = Prefs.rootItemOrder(activity)
        val checked = items.associate { it.id to Prefs.rootItemVisible(activity, pane, it.id) }.toMutableMap()
        // Inflate against a throwaway parent so the root keeps real LayoutParams
        // (inflating with a null root leaves them null and resizing the list crashes).
        val parent = android.widget.FrameLayout(activity)
        val content = DialogRootChecklistBinding.inflate(LayoutInflater.from(activity), parent, false)
        val dm = activity.resources.displayMetrics
        val rowPx = (56 * dm.density).toInt()
        content.list.layoutParams.height = minOf(items.size * rowPx, (dm.heightPixels * 0.6f).toInt())
        val inflater = LayoutInflater.from(activity)
        for (item in items) {
            val row = ItemRootCheckBinding.inflate(inflater, content.rows, false)
            row.icon.setImageResource(item.icon)
            row.label.setText(item.label)
            row.check.isChecked = checked[item.id] == true
            row.check.setOnCheckedChangeListener { _, on -> checked[item.id] = on }
            row.root.setOnClickListener { row.check.performClick() }
            content.rows.addView(row.root)
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.root_show)
            .setView(content.root)
            .setNeutralButton(R.string.action_sort, null)
            .setPositiveButton(R.string.dialog_ok) { _, _ ->
                for (item in items) {
                    Prefs.setRootItemVisible(activity, pane, item.id, checked[item.id] == true)
                }
                onSaved()
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .create()
        dialog.setOnShowListener {
            // Ordering (shared by both panes) stays in the full dialog; the checklist is
            // per-pane visibility only.
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                dialog.dismiss()
                RootItemsDialog.show(activity) { onSaved() }
            }
        }
        dialog.show()
    }
}
