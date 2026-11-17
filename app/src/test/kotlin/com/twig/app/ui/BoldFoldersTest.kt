package com.twig.app.ui

import android.app.Application
import android.graphics.Typeface
import android.view.ContextThemeWrapper
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.twig.app.Prefs
import com.twig.app.R
import com.twig.core.XFile
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * "Bold folder names" is a display preference for the **directory** rows only: it must leave
 * file names (and every other row) at the normal weight, and views are recycled, so a row
 * that used to be a folder has to be reset when it becomes a file.
 *
 * The assertion reads the rendered `TextView`'s typeface, not the preference value — the
 * preference can be stored correctly while the adapter never applies it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BoldFoldersTest {

    private val app: Application = ApplicationProvider.getApplicationContext()

    private fun themed() = FrameLayout(ContextThemeWrapper(app, R.style.Theme_Twig))

    /**
     * Normal weight is the platform default, which Android represents as a null typeface.
     * Read `style` rather than `isBold()`: that getter goes through native code, and
     * Robolectric's shadow reports `false` even for the bold face `defaultFromStyle` returns.
     */
    private fun TextView.isBoldName() =
        ((typeface?.style ?: Typeface.NORMAL) and Typeface.BOLD) != 0

    private fun node(path: String, isDir: Boolean) = PaneViewModel.FileNode(
        XFile("file", path, isDir = isDir),
        depth = 1, expandable = isDir, expanded = false,
    )

    private fun adapter(bold: Boolean) =
        FileAdapter(1, {}, {}, {}, { _, _ -> }, {}, boldFolders = bold)

    /**
     * One list per adapter: `ListAdapter.submitList` is only synchronous for the first
     * submission (it diffs later ones on a background executor, which a paused Robolectric
     * looper never applies).
     */
    private fun row(bold: Boolean, path: String, isDir: Boolean): TextView {
        val a = adapter(bold)
        a.submitList(listOf(node(path, isDir)))
        val vh = a.createViewHolder(themed(), a.getItemViewType(0))
        a.bindViewHolder(vh, 0)
        return vh.itemView.findViewById(R.id.name)
    }

    @Test
    fun `only directory names are bold when the preference is on`() {
        assertTrue("a folder name should be bold", row(true, "/sdcard/DCIM", isDir = true).isBoldName())
        assertFalse("a file name must stay normal", row(true, "/sdcard/a.txt", isDir = false).isBoldName())
    }

    @Test
    fun `nothing is bold when the preference is off`() {
        assertFalse(row(false, "/sdcard/DCIM", isDir = true).isBoldName())
        assertFalse(row(false, "/sdcard/a.txt", isDir = false).isBoldName())
    }

    /** Recycled views: the same holder rebound from a folder to a file must drop the bold. */
    @Test
    fun `a reused row loses bold when it becomes a file`() {
        val a = adapter(bold = true)
        a.submitList(listOf(node("/sdcard/DCIM", isDir = true), node("/sdcard/a.txt", isDir = false)))
        val holder = a.createViewHolder(themed(), a.getItemViewType(0))
        a.bindViewHolder(holder, 0)
        val name = holder.itemView.findViewById<TextView>(R.id.name)
        assertTrue("the folder row starts bold", name.isBoldName())
        a.bindViewHolder(holder, 1)
        assertFalse("rebinding the same row as a file clears it", name.isBoldName())
    }

    @Test
    fun `the preference participates in the ui signature`() {
        Prefs.setBoldFolders(app, false)
        val before = Prefs.uiSignature(app)
        Prefs.setBoldFolders(app, true)
        assertNotEquals(before, Prefs.uiSignature(app))
    }
}
