package com.twig.app.ui

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.twig.app.Prefs
import com.twig.app.R
import com.twig.core.FsRegistry
import com.twig.fs.local.LocalFileSystem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The "Wi-Fi sharing" entry is a synthetic root (no filesystem behind it), so only its row
 * shape is testable here; the tap/long-press wiring lives in `PaneFragment`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ShareRootRowTest {
    private lateinit var app: Application
    private val dispatcher = StandardTestDispatcher()

    @Before fun setup() {
        app = ApplicationProvider.getApplicationContext()
        app.getSharedPreferences("twig_prefs", 0).edit().clear().commit()
        Dispatchers.setMain(dispatcher)
        FsRegistry.register(LocalFileSystem())
    }

    @After fun teardown() {
        FsRegistry.unregister("file")
        Dispatchers.resetMain()
    }

    private fun shareRow(vm: PaneViewModel) = vm.state.value.rows
        .filterIsInstance<PaneViewModel.FileNode>()
        .singleOrNull { it.file.scheme == ShareDialogs.ROOT_SCHEME }

    @Test fun `share root is hidden by default and shows the start hint when enabled`() {
        val vm = PaneViewModel(app).apply { io = dispatcher; showShareRoot = true }
        vm.bootstrap()
        assertNull("Wi-Fi sharing must stay off the default root list", shareRow(vm))

        Prefs.setRootItemVisible(app, 0, "share", true)
        vm.refreshRootItems()
        val row = shareRow(vm)
        assertNotNull(row)
        assertEquals(app.getString(R.string.share_title), row!!.label)
        assertFalse("The row starts/stops the server, it never expands", row.expandable)
        // Not running: the meta line is the start hint; while running it becomes the address.
        assertEquals(app.getString(R.string.share_start), row.capacity)
        // Visibility stays per pane, like every other root.
        assertNull(shareRow(PaneViewModel(app).apply {
            io = dispatcher; paneIndex = 1; showShareRoot = true
        }.also { it.bootstrap() }))
        // Pickers hide the row even when the pane's preference says it is on.
        assertNull(shareRow(PaneViewModel(app).apply {
            io = dispatcher; showShareRoot = false
        }.also { it.bootstrap() }))
    }

    @Test fun `share root follows the saved root order`() {
        Prefs.setRootItemOrder(app, 0, listOf("share", "fav"))
        Prefs.setRootItemVisible(app, 0, "share", true)
        val vm = PaneViewModel(app).apply { io = dispatcher; showShareRoot = true }
        vm.bootstrap()
        val firstRoot = vm.state.value.rows.firstOrNull { it.depth == 0 && it is PaneViewModel.FileNode }
            as? PaneViewModel.FileNode
        assertNotNull(firstRoot)
        assertEquals(ShareDialogs.ROOT_SCHEME, firstRoot!!.file.scheme)
    }
}
