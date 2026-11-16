package com.twig.app.ui

/**
 * Where a typed absolute path should be opened, or null to keep the ordinary
 * "jump under this root" descent ([PaneViewModel.revealUnder]).
 *
 * ★ `/storage/emulated` is the FUSE mount point that holds the user folders, and it is
 * `dr-x--x--x`: **nothing may list it** — not the app, not the shell, not uid 0
 * (verified on MIUI 15 / Android 15: `su -c 'ls /storage/emulated'` is EACCES; the mount
 * is `/dev/fuse ... allow_other` labelled `u:object_r:fuse:s0`). The real volumes live one
 * level lower (`/storage/emulated/0`, `/storage/XXXX-XXXX`) as separate mounts and list
 * normally. A descent from the "root filesystem" row therefore always stops one level
 * short of an internal-storage path with "Cannot read directory", and root/Shizuku cannot
 * help: elevation has nothing to override.
 *
 * So a `/storage/...` path is sent to [PaneViewModel.revealPath] instead, which expands
 * from the volume's own root row (pinning a temporary node when that row is hidden). The
 * two mount-point names themselves (`/storage`, `/storage/emulated`) mean "that volume",
 * so they open [internalRoot] — the same view the "Internal storage" row shows. Without a
 * known internal root they are opened as typed and fail like any other unlistable mount.
 *
 * ★ It lives outside `PaneViewModel` so a plain unit test can pin the mapping: this rule
 * exists only because of a mount that cannot be browsed, which is invisible to a fake
 * file system.
 */
internal fun storageJumpPath(path: String, internalRoot: String?): String? {
    val p = path.trimEnd('/')
    if (p == "/storage" || p == "/storage/emulated") return internalRoot ?: p
    if (!p.startsWith("/storage/")) return null
    return p
}

/**
 * An absolute local path that lives **outside** the current root, or null when the classic
 * under-root descent applies.
 *
 * The path box is routinely used to paste a path from somewhere else — app data such as
 * `/data/user/0/<pkg>/files` while the pane sits on internal storage. A descent under that
 * root then reports the first missing segment (`data`), which reads as "the folder does not
 * exist". Such a path goes through [PaneViewModel.revealPath] instead: it selects the
 * matching root row (the root filesystem here), expands level by level, or pins a
 * temporary node when that row is hidden. The root row itself (`/`) can reach every
 * absolute local path, so it keeps the classic descent.
 */
internal fun outsideRootJumpPath(path: String, rootPath: String?): String? {
    if (rootPath == null) return null
    val p = path.trim().trimEnd('/')
    if (!p.startsWith("/")) return null
    val base = rootPath.trimEnd('/')
    if (base.isEmpty() || base == "/") return null
    if (p == base || p.startsWith("$base/")) return null
    return p
}
