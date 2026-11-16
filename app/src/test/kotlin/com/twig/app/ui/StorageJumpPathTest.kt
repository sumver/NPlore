package com.twig.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The `/storage` mapping behind the path box (see [storageJumpPath]).
 *
 * `/storage/emulated` is a FUSE mount point that refuses to be listed even for uid 0, so
 * internal-storage paths must be opened from the volume's own root instead of being
 * descended from "/". These cases pin both halves of that decision: what is redirected,
 * and what still belongs to the ordinary under-root jump.
 */
class StorageJumpPathTest {
    private val internal = "/storage/emulated/0"

    @Test
    fun `internal storage paths are redirected as typed`() {
        assertEquals("/storage/emulated/0/Download", storageJumpPath("/storage/emulated/0/Download", internal))
        assertEquals("/storage/emulated/0/A2B", storageJumpPath("/storage/emulated/0/A2B/", internal))
        assertEquals(internal, storageJumpPath(internal, internal))
        assertEquals(internal, storageJumpPath("$internal/", internal))
    }

    @Test
    fun `the mount point names open the internal storage view`() {
        assertEquals(internal, storageJumpPath("/storage", internal))
        assertEquals(internal, storageJumpPath("/storage/", internal))
        assertEquals(internal, storageJumpPath("/storage/emulated", internal))
        assertEquals(internal, storageJumpPath("/storage/emulated/", internal))
    }

    @Test
    fun `without a known internal root the mount point is opened as typed`() {
        assertEquals("/storage", storageJumpPath("/storage", null))
        assertEquals("/storage/emulated", storageJumpPath("/storage/emulated", null))
    }

    @Test
    fun `removable volumes are redirected too`() {
        assertEquals("/storage/1A2B-3C4D/Music", storageJumpPath("/storage/1A2B-3C4D/Music", internal))
        assertEquals("/storage/1A2B-3C4D", storageJumpPath("/storage/1A2B-3C4D", internal))
    }

    @Test
    fun `every other path keeps the under-root jump`() {
        assertNull(storageJumpPath("/data/user/0/com.twig.app", internal))
        assertNull(storageJumpPath("/system/bin", internal))
        assertNull(storageJumpPath("/sdcard/Download", internal))
        assertNull(storageJumpPath("Download/notes.txt", internal))
        // Not a child of /storage: the prefix must end at a slash.
        assertNull(storageJumpPath("/storagex/foo", internal))
    }

    // ---- absolute paths outside the current root (see [outsideRootJumpPath]) ----

    @Test
    fun `app data typed while browsing internal storage is opened from its own root`() {
        assertEquals(
            "/data/user/0/com.tencent.tmgp.sgame/files",
            outsideRootJumpPath("/data/user/0/com.tencent.tmgp.sgame/files", internal),
        )
        assertEquals("/data/user/0/com.twig.app", outsideRootJumpPath("/data/user/0/com.twig.app/", internal))
        assertEquals("/system/bin", outsideRootJumpPath("/system/bin", internal))
    }

    @Test
    fun `paths under the current root keep the classic descent`() {
        assertNull(outsideRootJumpPath("$internal/Download", internal))
        assertNull(outsideRootJumpPath(internal, internal))
        assertNull(outsideRootJumpPath("$internal/Download/", internal))
    }

    @Test
    fun `the root filesystem can descend to any absolute path`() {
        assertNull(outsideRootJumpPath("/data/user/0/com.tencent.tmgp.sgame/files", "/"))
        assertNull(outsideRootJumpPath("/system/bin", ""))
    }

    @Test
    fun `private space still redirects paths outside it`() {
        val privateSpace = "/data/user/0/com.twig.app/private_space"
        assertNull(outsideRootJumpPath("$privateSpace/notes", privateSpace))
        assertEquals("/data/user/0/com.tencent.tmgp.sgame/files",
            outsideRootJumpPath("/data/user/0/com.tencent.tmgp.sgame/files", privateSpace))
    }

    @Test
    fun `relative and unknown paths are left to the under-root jump`() {
        assertNull(outsideRootJumpPath("Download/notes.txt", internal))
        assertNull(outsideRootJumpPath("/data/user/0/x", null))
    }
}
