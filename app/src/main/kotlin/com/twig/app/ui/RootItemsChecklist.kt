package com.twig.app.ui

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.twig.app.Prefs
import com.twig.app.R
import com.twig.app.RootItems
import com.twig.app.databinding.DialogRootChecklistBinding
import com.twig.app.databinding.ItemRootCheckBinding

/**
 * The pane's "Show" dialog: a scrollable, reorderable checklist of the top-level roots
 * (favourites, internal storage, root directory, private space, server groups, apps …).
 *
 * Both the **visibility and the order** are stored per pane, so the two panes can list
 * different roots in different orders. Drag a row by its handle to reorder; Reset restores
 * the built-in order and default visibility for this pane.
 */
object RootItemsChecklist {
    /**
     * @param includeShare the main screen offers the "Wi-Fi sharing" row; pickers hide it,
     *   so their dialog must not list it either (enabling it there would do nothing).
     */
    fun show(activity: AppCompatActivity, pane: Int, includeShare: Boolean = true, onSaved: () -> Unit) {
        val items = Prefs.rootItemOrder(activity, pane)
            .filter { includeShare || it.id != "share" }.toMutableList()
        val checked = items.associate { it.id to Prefs.rootItemVisible(activity, pane, it.id) }.toMutableMap()
        // Inflate against a throwaway parent so the root keeps real LayoutParams
        // (inflating with a null root leaves them null and resizing the list crashes).
        val parent = FrameLayout(activity)
        val content = DialogRootChecklistBinding.inflate(LayoutInflater.from(activity), parent, false)
        val metrics = activity.resources.displayMetrics
        val rowPx = (56 * metrics.density).toInt()
        content.list.layoutParams = content.list.layoutParams.apply {
            height = minOf(items.size * rowPx, (metrics.heightPixels * 0.6f).toInt())
        }
        content.list.layoutManager = LinearLayoutManager(activity)

        class Holder(val row: ItemRootCheckBinding) : RecyclerView.ViewHolder(row.root)
        lateinit var drag: ItemTouchHelper
        val adapter = object : RecyclerView.Adapter<Holder>() {
            override fun getItemCount() = items.size
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
                Holder(ItemRootCheckBinding.inflate(LayoutInflater.from(parent.context), parent, false))

            @SuppressLint("ClickableViewAccessibility")
            override fun onBindViewHolder(holder: Holder, position: Int) {
                val item = items[position]
                val row = holder.row
                row.root.tag = item.id
                row.icon.setImageResource(item.icon)
                row.label.setText(item.label)
                row.dragHandle.setOnTouchListener { _, event ->
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) drag.startDrag(holder)
                    false
                }
                row.check.setOnCheckedChangeListener(null)
                row.check.isChecked = checked[item.id] == true
                row.check.contentDescription = activity.getString(item.label)
                row.check.setOnCheckedChangeListener { _, on -> checked[item.id] = on }
                row.root.setOnClickListener { row.check.performClick() }
            }
        }
        content.list.adapter = adapter
        drag = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) {
            override fun onMove(rv: RecyclerView, source: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder): Boolean {
                val from = source.bindingAdapterPosition
                val to = target.bindingAdapterPosition
                if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION) return false
                items.add(to, items.removeAt(from))
                adapter.notifyItemMoved(from, to)
                return true
            }

            override fun onSwiped(holder: RecyclerView.ViewHolder, direction: Int) = Unit
        })
        drag.attachToRecyclerView(content.list)

        val dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.root_show)
            .setView(content.root)
            .setNeutralButton(R.string.dialog_reset, null)
            .setPositiveButton(R.string.dialog_ok) { _, _ ->
                Prefs.setRootItemOrder(activity, pane, items.map { it.id })
                for (item in items) {
                    Prefs.setRootItemVisible(activity, pane, item.id, checked[item.id] == true)
                }
                onSaved()
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .create()
        dialog.show()
        // Replacing the button's listener after show() keeps the dialog open and is
        // synchronous (an onShowListener would only run after the looper idles).
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            items.clear()
            items.addAll(RootItems.all.filter { includeShare || it.id != "share" })
            checked.clear()
            items.forEach { checked[it.id] = it.visibleByDefault }
            adapter.notifyDataSetChanged()
        }
    }
}
