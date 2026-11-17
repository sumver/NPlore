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
 * Every action strip (dual-pane middle and single-pane edge) draws its labels heavy:
 * `boldStripLabels` is what `MainActivity.wireStrip` and `PickerBrowser` apply, and the same
 * screen switches between the strips on rotation, so both must look alike.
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
    fun `every strip label is heavy and keeps the designed size`() {
        val strips = listOf(inflate(), inflate())
        strips.forEach { it.boldStripLabels() }
        val scaled = app.resources.displayMetrics.scaledDensity
        for (strip in strips) {
            val labels = labels(strip.root)
            assertTrue("the strip should have labels", labels.size > 3)
            assertTrue("every label under the icons is bold", labels.all { it.isBoldLabel() })
            // Font size is untouched (9sp): the weight comes from the black face plus the
            // stroked outline, never from a size bump.
            assertTrue("labels keep the 9sp size", labels.all { Math.abs(it.textSize - 9f * scaled) < 0.6f })
        }
    }
}
