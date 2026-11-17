package com.twig.app.ui

import android.app.Application
import android.graphics.Typeface
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.twig.app.R
import com.twig.app.databinding.ActionStripBinding
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The dual-pane **middle** strip draws its labels bold by default — it is the seam between
 * the two panes. `boldStripLabels` is what `MainActivity` and `PickerBrowser` apply to
 * `strip_mid`; the single-pane strips are left untouched.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ActionStripBoldTest {

    private val app: Application = ApplicationProvider.getApplicationContext()

    private fun inflate(): ActionStripBinding =
        ActionStripBinding.inflate(LayoutInflater.from(ContextThemeWrapper(app, R.style.Theme_Twig)))

    private fun labels(v: View, out: MutableList<TextView> = mutableListOf()): List<TextView> {
        when (v) {
            is TextView -> out += v
            is ViewGroup -> for (i in 0 until v.childCount) labels(v.getChildAt(i), out)
        }
        return out
    }

    private fun TextView.isBoldLabel() = ((typeface?.style ?: Typeface.NORMAL) and Typeface.BOLD) != 0

    @Test
    fun `middle strip labels become bold and the others stay normal`() {
        val mid = inflate()
        val side = inflate()
        mid.boldStripLabels()
        val midLabels = labels(mid.root)
        val sideLabels = labels(side.root)
        assertTrue("the strip should have labels", midLabels.size > 3)
        assertTrue("every label under the icons is bold", midLabels.all { it.isBoldLabel() })
        // A real bold face is not enough at 9sp on CJK fallback fonts, so the strip also bumps
        // the size by one sp. (The synthesised bold flag is a Paint native call that Robolectric
        // cannot read back, so it is not asserted here.)
        val scaled = app.resources.displayMetrics.scaledDensity
        assertTrue("labels are one sp larger", midLabels.all { Math.abs(it.textSize - 10f * scaled) < 0.6f })
        assertTrue("an untouched strip keeps normal weight", sideLabels.none { it.isBoldLabel() })
        val untouched = sideLabels.first()
        assertTrue("and keeps the original 9sp", Math.abs(untouched.textSize - 9f * scaled) < 0.6f)
    }
}
