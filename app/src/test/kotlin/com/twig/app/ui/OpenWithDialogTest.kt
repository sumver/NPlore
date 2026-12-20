package com.twig.app.ui

import android.app.Application
import android.widget.ListView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.test.core.app.ApplicationProvider
import com.twig.app.Prefs
import com.twig.app.R
import com.twig.core.XFile
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.rules.TemporaryFolder
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The chooser that now stands between a file tap and its viewer.
 *
 * What is worth pinning down: the built-in viewer is *offered* rather than assumed, the
 * "Always" answer is stored under the extension and can be replayed without the dialog, and
 * a forced type reaches the viewer that was chosen (not the one the extension suggests).
 * The inflate itself also matters — the layout uses `?attr/dialogPreferredPadding`, so a
 * theme without the dialog attributes crashes at the moment the user taps a file (same
 * trap as [ActionMenuTest]).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OpenWithDialogTest {

    @get:Rule val temp = TemporaryFolder()

    private val app: Application = ApplicationProvider.getApplicationContext()
    private lateinit var activity: AppCompatActivity
    private val ctx get() = activity

    private fun prefs() = app.getSharedPreferences("twig_prefs", 0)

    @Before
    fun setUp() {
        prefs().edit().clear().commit()
        val controller = Robolectric.buildActivity(AppCompatActivity::class.java)
        activity = controller.get()
        activity.setTheme(R.style.Theme_Twig)
        controller.setup()
    }

    @After
    fun tearDown() {
        activity.finish()
        prefs().edit().clear().commit()
    }

    private fun file(name: String = "note.txt") = XFile(
        "file", temp.newFile(name).absolutePath, isDir = false, size = 3, lastModified = 1L,
    )

    private fun hooks(images: () -> Unit = {}, audios: () -> Unit = {}) =
        OpenWithDialog.Hooks(images, audios)

    @Test
    fun `the built-in viewer is offered first and Always remembers it for the extension`() {
        val f = file()
        val dialog = OpenWithDialog.show(ctx, f, null, hooks())
        val list = dialog.findViewById<ListView>(R.id.list)!!
        val first = list.adapter.getItem(0) as OpenWithDialog.Target
        assertEquals("twig:text", first.id)
        assertEquals(ctx.getString(R.string.open_text), first.label.toString())
        // Sibling apps are whatever this Robolectric image has; the built-in row must not depend on them.
        assertTrue(list.adapter.count >= 1)

        dialog.findViewById<SwitchCompat>(R.id.always)!!.isChecked = true
        list.onItemClickListener!!.onItemClick(list, null, 0, 0L)

        assertEquals("AUTO|twig:text", Prefs.openDefault(app, "txt"))
        assertEquals(TextViewerActivity::class.java.name, shadowOf(activity).nextStartedActivity.component?.className)
        assertEquals(OpenWithDialog.Kind.AUTO to "twig:text", OpenWithDialog.saved(app, f))
    }

    @Test
    fun `without Always nothing is remembered`() {
        val f = file()
        val dialog = OpenWithDialog.show(ctx, f, null, hooks())
        val list = dialog.findViewById<ListView>(R.id.list)!!
        assertFalse(dialog.findViewById<SwitchCompat>(R.id.always)!!.isChecked)
        list.onItemClickListener!!.onItemClick(list, null, 0, 0L)
        assertNull(Prefs.openDefault(app, "txt"))
        assertNull(OpenWithDialog.saved(app, f))
    }

    @Test
    fun `a remembered forced type opens the viewer it names, not the extension's own`() {
        val f = file()
        var images = 0
        val launched = OpenWithDialog.launchSaved(
            ctx, f, OpenWithDialog.Kind.IMAGE to "twig:image", hooks(images = { images++ }),
        )
        assertTrue(launched)
        assertEquals(1, images)
    }

    @Test
    fun `an unknown remembered target is reported as unusable`() {
        val f = file()
        assertFalse(OpenWithDialog.launchSaved(ctx, f, OpenWithDialog.Kind.AUTO to "twig:no-such-viewer", hooks()))
    }

    @Test
    fun `the most used row is offered first`() {
        val f = file()
        // Any row can move up, including a second built-in: picks of Hex beat the natural
        // "text first" order that equal counts keep.
        repeat(2) { Prefs.bumpOpenUse(app, "twig:hex") }
        val dialog = OpenWithDialog.show(ctx, f, null, hooks())
        val list = dialog.findViewById<ListView>(R.id.list)!!
        assertEquals("twig:hex", (list.adapter.getItem(0) as OpenWithDialog.Target).id)
    }

    @Test
    fun `picking a row counts towards that order`() {
        val f = file()
        val dialog = OpenWithDialog.show(ctx, f, null, hooks())
        val list = dialog.findViewById<ListView>(R.id.list)!!
        assertEquals("twig:text", (list.adapter.getItem(0) as OpenWithDialog.Target).id)
        list.onItemClickListener!!.onItemClick(list, null, 1, 1L) // hex
        assertEquals(1, Prefs.openUseCount(app, "twig:hex"))
        // The next opening puts the picked row first.
        val again = OpenWithDialog.show(ctx, f, null, hooks())
        val second = again.findViewById<ListView>(R.id.list)!!
        assertEquals("twig:hex", (second.adapter.getItem(0) as OpenWithDialog.Target).id)
    }

    @Test
    fun `an existing Always answer shows the switch on and another row replaces it`() {
        val f = file()
        Prefs.setOpenDefault(app, "txt", "AUTO|twig:hex")
        val dialog = OpenWithDialog.show(ctx, f, null, hooks())
        assertTrue(dialog.findViewById<SwitchCompat>(R.id.always)!!.isChecked)
        val list = dialog.findViewById<ListView>(R.id.list)!!
        list.onItemClickListener!!.onItemClick(list, null, 0, 0L) // text
        assertEquals("AUTO|twig:text", Prefs.openDefault(app, "txt"))
    }

    @Test
    fun `switching Always off clears the remembered answer`() {
        val f = file()
        Prefs.setOpenDefault(app, "txt", "AUTO|twig:hex")
        val dialog = OpenWithDialog.show(ctx, f, null, hooks())
        val sw = dialog.findViewById<SwitchCompat>(R.id.always)!!
        assertTrue(sw.isChecked)
        sw.isChecked = false
        val list = dialog.findViewById<ListView>(R.id.list)!!
        list.onItemClickListener!!.onItemClick(list, null, 0, 0L)
        assertNull(Prefs.openDefault(app, "txt"))
        assertNull(OpenWithDialog.saved(app, f))
    }

    @Test
    fun `switching Always off clears the answer immediately, before any row is picked`() {
        val f = file()
        Prefs.setOpenDefault(app, "txt", "AUTO|twig:hex")
        val dialog = OpenWithDialog.show(ctx, f, null, hooks())
        val sw = dialog.findViewById<SwitchCompat>(R.id.always)!!
        assertTrue(sw.isChecked)
        sw.isChecked = false
        assertNull(Prefs.openDefault(app, "txt"))
        assertNull(OpenWithDialog.saved(app, f))
    }

    @Test
    fun `clearing remembered apps drops every extension`() {
        Prefs.setOpenDefault(app, "txt", "AUTO|twig:text")
        Prefs.setOpenDefault(app, "pdf", "AUTO|twig:pdf")
        assertEquals(2, Prefs.openDefaultCount(app))
        Prefs.clearOpenDefaults(app)
        assertEquals(0, Prefs.openDefaultCount(app))
        assertNull(Prefs.openDefault(app, "txt"))
        assertNull(Prefs.openDefault(app, "pdf"))
    }
}
