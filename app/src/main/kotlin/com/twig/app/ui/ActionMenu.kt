package com.twig.app.ui

import android.content.Context
import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import com.twig.app.EntryMenuItem
import com.twig.app.Prefs
import com.twig.app.R

/**
 * The long-press menu with icons (shared by the file / directory / server /
 * favourites sets).
 *
 * `AlertDialog.setItems` only takes a String array — no room for icons —
 * so we switch to `setAdapter` backed by [R.layout.item_menu_action].
 * Icons are **tinted in code**: the project's vector drawables come with
 * `android:tint="@color/white"` (set up for the toolbar), so when dropped
 * into a dialog they end up pure white and invisible; the default tint is
 * [R.color.menu_icon] (which shares the action strip's primary color), and irreversible
 * actions like delete / uninstall are tinted with [DANGER] — those are the
 * entries the menu user should recognise at a glance.
 */
class MenuAct(
    val label: String,
    @DrawableRes val icon: Int,
    @ColorRes val tint: Int = R.color.menu_icon,
    val entryItem: EntryMenuItem? = null,
    val run: () -> Unit,
) {
    /** ArrayAdapter fills the label via toString(). */
    override fun toString(): String = label
}

/** Icon colour for dangerous actions (delete, uninstall, remove from server, ...). */
@ColorRes
val DANGER: Int = R.color.menu_icon_danger

/** Add one item to the menu; the syntax stays close to the old `actions += "label" to {}`. */
fun MutableList<MenuAct>.item(
    label: String,
    @DrawableRes icon: Int,
    @ColorRes tint: Int = R.color.menu_icon,
    run: () -> Unit,
) {
    add(MenuAct(label, icon, tint, run = run))
}

internal fun entryMenuActions(ctx: Context, folder: Boolean, actions: List<MenuAct>): List<MenuAct> {
    val order = Prefs.entryMenuItemOrder(ctx)
    val ordered = if (order.isEmpty()) {
        actions
    } else {
        val positions = EntryMenuItem.ordered(order).withIndex().associate { it.value to it.index }
        val configurable = actions.filter { it.entryItem != null }
            .sortedBy { positions[it.entryItem] ?: Int.MAX_VALUE }
            .iterator()
        // Only configurable actions trade positions. Keep source-specific actions in their original slots.
        actions.map { if (it.entryItem == null) it else configurable.next() }
    }
    val hidden = Prefs.hiddenEntryMenuItems(ctx, folder)
    return ordered.filter { it.entryItem?.name?.let(hidden::contains) != true }
}

/** Pop up the menu; selecting an item runs its action immediately. */
fun showActionMenu(
    ctx: Context,
    title: CharSequence,
    actions: List<MenuAct>,
    /**
     * Shortcuts shown as an equal-width icon row above the list (the directory menu's
     * copy / rename / delete / properties). Empty = the classic title + list dialog.
     */
    quick: List<MenuAct> = emptyList(),
    onSelected: (() -> Unit)? = null,
) {
    val builder = AlertDialog.Builder(ctx).setTitle(title)
    if (quick.isEmpty()) {
        builder.setAdapter(menuAdapter(ctx, actions)) { _, w ->
            onSelected?.invoke()
            actions[w].run()
        }.show()
        return
    }
    val view = LayoutInflater.from(ctx).inflate(R.layout.dialog_action_menu, null)
    val row = view.findViewById<LinearLayout>(R.id.quick_row)
    for (act in quick) {
        val cell = LayoutInflater.from(ctx).inflate(R.layout.item_menu_quick, row, false)
        cell.findViewById<ImageView>(R.id.icon).apply {
            setImageResource(act.icon)
            imageTintList = ColorStateList.valueOf(ContextCompat.getColor(context, act.tint))
        }
        cell.findViewById<TextView>(R.id.label).text = act.label
        row.addView(cell)
    }
    val list = view.findViewById<ListView>(R.id.list)
    list.adapter = menuAdapter(ctx, actions)
    if (actions.isEmpty()) {
        list.visibility = View.GONE
    } else {
        // Keep the list scrollable: six 48 dp rows at most, fewer when the menu is short.
        val rowPx = (48 * ctx.resources.displayMetrics.density).toInt()
        val height = minOf(actions.size * rowPx, 6 * rowPx)
        list.layoutParams = list.layoutParams.apply { this.height = height }
    }
    val dialog = builder.setView(view).create()
    list.setOnItemClickListener { _, _, position, _ ->
        dialog.dismiss()
        onSelected?.invoke()
        actions[position].run()
    }
    for (i in 0 until row.childCount) {
        row.getChildAt(i).setOnClickListener {
            dialog.dismiss()
            onSelected?.invoke()
            quick[i].run()
        }
    }
    dialog.show()
    // The platform dialog stretches to its content's intrinsic width, which a four-icon
    // shortcut row plus long labels pushes almost edge to edge. Keep it a comfortable
    // menu width instead.
    val dm = ctx.resources.displayMetrics
    val width = minOf((dm.widthPixels * 0.74f).toInt(), (300 * dm.density).toInt())
    dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
}

/** A dedicated layer so unit tests can grab the view directly (the layout uses `?attr/dialogPreferredPadding`, and missing that attribute makes inflate crash on the spot — by which time the menu is already in the user's hand). */
internal fun menuAdapter(ctx: Context, actions: List<MenuAct>): ArrayAdapter<MenuAct> =
    object : ArrayAdapter<MenuAct>(ctx, R.layout.item_menu_action, R.id.label, actions) {
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val v = super.getView(position, convertView, parent)
            val a = getItem(position) ?: return v
            v.findViewById<ImageView>(R.id.icon).apply {
                setImageResource(a.icon)
                imageTintList = ColorStateList.valueOf(ContextCompat.getColor(context, a.tint))
            }
            return v
        }
    }
