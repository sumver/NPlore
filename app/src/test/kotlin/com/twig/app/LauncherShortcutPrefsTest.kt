package com.twig.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The launcher's long-press menu is built from dynamic shortcuts; which entries are
 * published is a preference (Settings → 桌面图标菜单). Both default on, matching the
 * menu before it became configurable, and the two ids are independent.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LauncherShortcutPrefsTest {

    private val app: Application = ApplicationProvider.getApplicationContext()

    @Before fun setup() {
        app.getSharedPreferences("twig_prefs", 0).edit().clear().commit()
    }

    @Test fun `both entries default to visible`() {
        assertTrue(Prefs.launcherShortcut(app, "music"))
        assertTrue(Prefs.launcherShortcut(app, "terminal"))
    }

    @Test fun `entries can be hidden independently`() {
        Prefs.setLauncherShortcut(app, "music", false)
        assertFalse(Prefs.launcherShortcut(app, "music"))
        assertTrue("terminal must keep its own switch", Prefs.launcherShortcut(app, "terminal"))

        Prefs.setLauncherShortcut(app, "terminal", false)
        assertFalse(Prefs.launcherShortcut(app, "terminal"))
        // Hiding a launcher entry must not touch the toolbar entry's preference.
        assertTrue(Prefs.showMusicEntry(app))
        assertTrue(Prefs.showTerminalEntry(app))
    }

    @Test fun `settings survive a round trip`() {
        Prefs.setLauncherShortcut(app, "music", false)
        Prefs.setLauncherShortcut(app, "terminal", false)
        assertFalse(Prefs.launcherShortcut(app, "music"))
        Prefs.setLauncherShortcut(app, "music", true)
        assertTrue(Prefs.launcherShortcut(app, "music"))
        assertFalse(Prefs.launcherShortcut(app, "terminal"))
    }
}
