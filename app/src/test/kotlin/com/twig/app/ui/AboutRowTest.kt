package com.twig.app.ui

import android.content.Context
import android.content.Intent
import android.os.Looper
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.twig.app.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/**
 * The criterion for the "About" row is **what the user actually sees**: the row exists on
 * the settings page, the dialog shows the version, the licence, the fork statement and the
 * upstream address (with a working copy button).
 *
 * The fork's own address is intentionally empty for now — the row is kept, but no copy
 * button may appear for an address that does not exist yet. The upstream address is a
 * constant in [SettingsActivity] rather than a string resource, so this also pins its
 * literal value: re-homing the project should be a deliberate edit.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AboutRowTest {

    private fun openSettings(): SettingsActivity =
        Robolectric.buildActivity(SettingsActivity::class.java).setup().get()

    /** The hand-written layout has no ids: find the TextView by its title text, then walk up to the ancestor that actually holds the click listener. */
    private fun rowWithTitle(activity: SettingsActivity, title: String): View? {
        val root = activity.findViewById<View>(android.R.id.content)
        var hit: View? = null
        fun walk(v: View) {
            if (hit == null && v is TextView && v.text?.toString() == title) hit = v
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
        var cur: View? = hit
        while (cur != null && !cur.hasOnClickListeners()) cur = cur.parent as? View
        return cur
    }

    private fun textsIn(dialog: AlertDialog): List<String> {
        val out = ArrayList<String>()
        fun walk(v: View) {
            if (v is TextView) out += v.text?.toString().orEmpty()
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        dialog.window?.decorView?.let { walk(it) }
        return out
    }

    private fun openAbout(activity: SettingsActivity): AlertDialog {
        rowWithTitle(activity, activity.getString(R.string.settings_section_about))!!.performClick()
        return ShadowDialog.getLatestDialog() as AlertDialog
    }

    @Test
    fun `settings page has an About row showing version licence statement and the project URLs`() {
        val activity = openSettings()
        assertNotNull(
            "settings page is missing the About row",
            rowWithTitle(activity, activity.getString(R.string.settings_section_about)),
        )
        val dialog = openAbout(activity)
        val texts = textsIn(dialog)
        assertTrue("dialog does not show the Twig address", texts.any { it.contains(SettingsActivity.TWIG_PROJECT_URL) })
        assertTrue("dialog does not show the NPlore project address",
            texts.any { it.contains(SettingsActivity.NPLORE_PROJECT_URL) })
        assertTrue("dialog does not show the NPlore website address",
            texts.any { it.contains(SettingsActivity.NPLORE_WEBSITE_URL) })
        assertTrue("dialog does not show the fork statement",
            texts.any { it.contains(activity.getString(R.string.about_fork_statement)) })
        assertEquals("GPL-3.0-only", dialog.findViewById<TextView>(R.id.license)!!.text.toString())
        assertTrue("dialog does not show the version",
            dialog.findViewById<TextView>(R.id.version)!!.text.toString().isNotEmpty())
        assertEquals(SettingsActivity.NPLORE_PROJECT_URL,
            dialog.findViewById<TextView>(R.id.nplore_url)!!.text.toString())
        assertEquals(SettingsActivity.NPLORE_WEBSITE_URL,
            dialog.findViewById<TextView>(R.id.nplore_website_url)!!.text.toString())
    }

    @Test
    fun `each project address copies its own link`() {
        val activity = openSettings()
        val dialog = openAbout(activity)
        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager

        dialog.findViewById<View>(R.id.copy_twig)!!.performClick()
        assertEquals(SettingsActivity.TWIG_PROJECT_URL, cm.primaryClip?.getItemAt(0)?.text?.toString())
        dialog.findViewById<View>(R.id.copy_nplore)!!.performClick()
        assertEquals(SettingsActivity.NPLORE_PROJECT_URL, cm.primaryClip?.getItemAt(0)?.text?.toString())
        dialog.findViewById<View>(R.id.copy_nplore_website)!!.performClick()
        assertEquals(SettingsActivity.NPLORE_WEBSITE_URL, cm.primaryClip?.getItemAt(0)?.text?.toString())
    }

    @Test
    fun `tapping each project address opens it`() {
        val links = listOf(
            R.id.twig_url to SettingsActivity.TWIG_PROJECT_URL,
            R.id.nplore_url to SettingsActivity.NPLORE_PROJECT_URL,
            R.id.nplore_website_url to SettingsActivity.NPLORE_WEBSITE_URL,
        )
        for ((id, url) in links) {
            val activity = openSettings()
            val dialog = openAbout(activity)
            dialog.findViewById<TextView>(id)!!.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            val started = shadowOf(activity).nextStartedActivity
            assertNotNull("address $url did not start any Activity", started)
            assertEquals(Intent.ACTION_VIEW, started.action)
            assertEquals(url, started.data?.toString())
        }
    }

    @Test
    fun `project URLs are the upstream fork and website`() {
        assertEquals("https://github.com/dev2ex/twig", SettingsActivity.TWIG_PROJECT_URL)
        assertEquals("https://github.com/sumver/NPlore", SettingsActivity.NPLORE_PROJECT_URL)
        assertEquals("https://nplore.sumver.cn", SettingsActivity.NPLORE_WEBSITE_URL)
    }
}
