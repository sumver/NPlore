package com.twig.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Slideshow preferences as the image viewer's own dialog uses them: the interval is a
 * continuous 0.5 s … 2 min slider (plus manual input), so anything stored must be snapped to
 * the 0.5 s grid and clamped — the old code snapped to a fixed list of intervals instead.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SlideshowPrefsTest {

    private val app: Application = ApplicationProvider.getApplicationContext()

    @Before fun setup() {
        app.getSharedPreferences("twig_prefs", 0).edit().clear().commit()
    }

    @Test fun `interval defaults to two seconds`() {
        assertEquals(2000L, Prefs.slideshowIntervalMs(app))
    }

    @Test fun `interval snaps to half-second steps`() {
        Prefs.setSlideshowIntervalMs(app, 1234L)
        assertEquals(1000L, Prefs.slideshowIntervalMs(app)) // nearest step, not truncated
        Prefs.setSlideshowIntervalMs(app, 1740L)
        assertEquals(1500L, Prefs.slideshowIntervalMs(app))
        Prefs.setSlideshowIntervalMs(app, 120_000L)
        assertEquals(120_000L, Prefs.slideshowIntervalMs(app))
    }

    @Test fun `interval is clamped to half a second through two minutes`() {
        Prefs.setSlideshowIntervalMs(app, 0L)
        assertEquals(Prefs.SLIDESHOW_MIN_MS, Prefs.slideshowIntervalMs(app))
        Prefs.setSlideshowIntervalMs(app, 999_999L)
        assertEquals(Prefs.SLIDESHOW_MAX_MS, Prefs.slideshowIntervalMs(app))
    }

    @Test fun `loop defaults off and keep-awake defaults on`() {
        assertFalse(Prefs.slideshowLoop(app))
        assertTrue(Prefs.slideshowKeepAwake(app))
    }

    @Test fun `shuffle is remembered`() {
        assertFalse(Prefs.slideshowShuffle(app))
        Prefs.setSlideshowShuffle(app, true)
        assertTrue(Prefs.slideshowShuffle(app))
        Prefs.setSlideshowShuffle(app, false)
        assertFalse(Prefs.slideshowShuffle(app))
    }

    @Test fun `max images keeps the old options and default`() {
        assertEquals(3000, Prefs.slideshowMaxImages(app))
        Prefs.setSlideshowMaxImages(app, 10_000)
        assertEquals(10_000, Prefs.slideshowMaxImages(app))
    }
}
