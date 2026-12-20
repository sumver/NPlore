package com.twig.app.ui

import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Drawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.PopupMenu
import com.twig.app.OpenFiles
import com.twig.app.Prefs
import com.twig.app.R
import com.twig.app.databinding.DialogOpenWithBinding
import com.twig.app.databinding.ItemOpenTargetBinding
import com.twig.core.XFile

/**
 * The "Open with" chooser a tap on a file opens, in place of silently handing the file to
 * Twig's built-in viewer.
 *
 * The list holds both kinds of candidate in one place — **Twig's own viewers** first, then
 * every installed app that claims the type — because the point of the screen is that Twig
 * must not decide for the user which of them gets the file. The overflow in the title bar
 * forces a type ([Kind]) so a `.log` can be sent to an image viewer, or an extensionless
 * file to any app at all (`*`); the footer switch remembers the row for this extension
 * ("Always"), after which tapping such a file skips the dialog entirely.
 *
 * The remembered answer is [Prefs.setOpenDefault] — `<kind>|<target>` under `open_default_<ext>`
 * — and it lives in `twig_prefs`, so it rides along in configuration backups. It is stored by
 * **extension**, not by MIME: extension is what the row already knows before any file is read,
 * and "always open .pdf in this reader" is what a user means. An app that has since been
 * uninstalled makes [launchSaved] return false, and the caller forgets the stale answer.
 *
 * Installed apps are resolved on every open rather than cached: the set changes whenever the
 * user installs something, and even a forced filter is only a handful of PackageManager
 * queries.
 */
object OpenWithDialog {

    /** Type filter from the title-bar overflow; [AUTO] follows the file's own extension. */
    enum class Kind(val mime: String?, @StringRes val label: Int) {
        AUTO(null, R.string.open_type_auto),
        TEXT("text/*", R.string.open_type_text),
        IMAGE("image/*", R.string.open_type_image),
        VIDEO("video/*", R.string.open_type_video),
        AUDIO("audio/*", R.string.open_type_audio),
        ANY("*/*", R.string.open_type_any),
    }

    /**
     * The two actions only the pane can perform: paging through same-directory images, and
     * loading the directory into "Now playing" (playlist parsing included). [extras] are
     * pane-specific rows that belong in the same list without being a file-type viewer — the
     * "open as SQLite" entry, which needs the pane's node. Built lazily because that decision
     * depends on the current tree.
     */
    class Hooks(
        val image: () -> Unit,
        val audio: () -> Unit,
        val extras: () -> List<Target> = { emptyList() },
    )

    /** One row: a built-in viewer ([iconRes], tinted like the long-press menu) or an app ([icon]). */
    class Target(
        val id: String,
        val label: CharSequence,
        @DrawableRes val iconRes: Int = 0,
        val icon: Drawable? = null,
        val run: () -> Unit,
    )

    private const val TWIG = "twig:"
    private const val APP = "app:"
    private const val EXTRA = "extra:"

    /** Build a [Hooks.extras] row; its id is namespaced so a remembered answer can find it again. */
    fun extra(id: String, label: CharSequence, @DrawableRes iconRes: Int, run: () -> Unit): Target =
        Target(EXTRA + id, label, iconRes, run = run)

    /** The dialog's list, built for the current [filter] (same call also serves [launchSaved]). */
    fun show(ctx: Context, file: XFile, ext: String?, hooks: Hooks): AlertDialog {
        val inflater = LayoutInflater.from(ctx)
        val b = DialogOpenWithBinding.inflate(inflater)
        val dm = ctx.resources.displayMetrics
        b.listBox.maxHeight = minOf((440 * dm.density).toInt(), (dm.heightPixels * 0.62f).toInt())
        var filter = Kind.AUTO
        val adapter = object : ArrayAdapter<Target>(ctx, 0) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = convertView?.let(ItemOpenTargetBinding::bind)
                    ?: ItemOpenTargetBinding.inflate(inflater, parent, false)
                val target = getItem(position) ?: return row.root
                row.label.text = target.label
                // Built-in rows use the same self-coloured vector as the file list (their colour
                // lives in the drawable's own android:tint); installed apps bring a real icon.
                // Never touch imageTintList here: setting it — even to null — mutates the
                // drawable and wipes the colour it carries (see IconTintLeakTest).
                val icon = target.icon
                if (icon != null) row.icon.setImageDrawable(icon) else row.icon.setImageResource(target.iconRes)
                return row.root
            }
        }
        b.list.adapter = adapter
        b.list.emptyView = b.empty
        b.always.contentDescription = ctx.getString(R.string.open_always)
        // An existing "Always" answer is shown as on: picking another row then replaces it, and
        // turning the switch off clears it — the long-press chooser is also the way to undo one.
        b.always.isChecked = Prefs.openDefault(ctx, keyOf(file)) != null
        b.always.setOnCheckedChangeListener { _, checked ->
            // Switching off *is* the instruction to forget this extension's answer, and it has
            // to happen right there: the user may back out without picking a row at all, or
            // expect the next tap to ask again even if they only wanted a one-off open.
            if (!checked && Prefs.openDefault(ctx, keyOf(file)) != null) {
                Prefs.setOpenDefault(ctx, keyOf(file), null)
                Toast.makeText(ctx, R.string.open_always_cleared, Toast.LENGTH_SHORT).show()
            }
        }

        fun load() {
            // The forced type is part of the title: once the overflow has narrowed the list,
            // the dialog otherwise gives no sign that the rows are no longer the automatic set.
            b.title.text = if (filter == Kind.AUTO) {
                ctx.getString(R.string.open_how)
            } else {
                ctx.getString(R.string.open_how) + " · " + ctx.getString(filter.label)
            }
            adapter.setNotifyOnChange(false)
            adapter.clear()
            adapter.addAll(targets(ctx, file, ext, filter, hooks))
            adapter.notifyDataSetChanged()
        }

        b.filterButton.setOnClickListener { anchor ->
            PopupMenu(ctx, anchor).apply {
                Kind.entries.forEachIndexed { i, kind -> menu.add(0, i, i, kind.label) }
                menu.setGroupCheckable(0, true, true)
                menu.findItem(filter.ordinal)?.isChecked = true
                setOnMenuItemClickListener { item ->
                    filter = Kind.entries[item.itemId]
                    load()
                    true
                }
                show()
            }
        }

        val dialog = AlertDialog.Builder(ctx).setView(b.root).create()
        b.list.setOnItemClickListener { _, _, position, _ ->
            val target = adapter.getItem(position) ?: return@setOnItemClickListener
            dialog.dismiss()
            Prefs.bumpOpenUse(ctx, target.id)
            // Checked: remember this row (replacing any previous answer). Unchecked: forget the
            // extension's answer, so the next tap asks again.
            if (b.always.isChecked) {
                Prefs.setOpenDefault(ctx, keyOf(file), "${filter.name}|${target.id}")
            } else {
                Prefs.setOpenDefault(ctx, keyOf(file), null)
            }
            target.run()
        }
        load()
        dialog.show()
        return dialog
    }

    private fun extensionOf(file: XFile, ext: String?): String =
        (ext ?: file.extension).lowercase()

    /** Remembered "Always" answer for this file's extension, if any. */
    fun saved(ctx: Context, file: XFile): Pair<Kind, String>? {
        val raw = Prefs.openDefault(ctx, keyOf(file)) ?: return null
        val kind = Kind.entries.firstOrNull { it.name == raw.substringBefore('|') } ?: return null
        val id = raw.substringAfter('|', "")
        return if (id.isEmpty()) null else kind to id
    }

    /** Run a remembered answer; false when the target no longer exists on this device. */
    fun launchSaved(ctx: Context, file: XFile, answer: Pair<Kind, String>, hooks: Hooks): Boolean =
        run(ctx, file, null, answer.first, answer.second, hooks)

    /** Drop a remembered answer that no longer works (the app was uninstalled). */
    fun forget(ctx: Context, file: XFile) {
        Prefs.setOpenDefault(ctx, keyOf(file), null)
    }

    /**
     * Key a remembered answer by the file's own extension; extensionless files share `*`.
     * Never the sniffed extension — the answer is looked up again before sniffing runs.
     */
    private fun keyOf(file: XFile): String = file.extension.ifEmpty { "*" }

    private fun run(
        ctx: Context,
        file: XFile,
        ext: String?,
        kind: Kind,
        id: String,
        hooks: Hooks,
    ): Boolean {
        val started = when {
            id.startsWith(EXTRA) -> {
                val target = hooks.extras().firstOrNull { it.id == id }
                target?.run?.invoke()
                target != null
            }
            id.startsWith(APP) -> {
                val component = ComponentName.unflattenFromString(id.removePrefix(APP))
                component != null && OpenFiles.openWithComponent(
                    ctx, file, component, kind.mime ?: OpenFiles.mimeOf(file, ext),
                )
            }
            else -> {
                val target = builtin(
                    ctx, file, extensionOf(file, ext), id.removePrefix(TWIG), hooks,
                )
                target?.run?.invoke()
                target != null
            }
        }
        // A remembered answer is still a use: it keeps the row near the top next time the
        // chooser is opened for some other file.
        if (started) Prefs.bumpOpenUse(ctx, id)
        return started
    }

    private fun targets(
        ctx: Context,
        file: XFile,
        ext: String?,
        filter: Kind,
        hooks: Hooks,
    ): List<Target> {
        val extKey = extensionOf(file, ext)
        val type = OpenFiles.kindOf(extKey)
        val out = ArrayList<Target>()
        builtinIds(type, filter).forEach { id ->
            builtin(ctx, file, extKey, id, hooks)?.let(out::add)
        }
        // Pane extras ("open as SQLite") only belong in the unfiltered list: forcing "image"
        // means the user wants an image viewer, not the database inspector.
        if (filter == Kind.AUTO || filter == Kind.ANY) out.addAll(hooks.extras())
        val launchMime = mimeForLaunch(file, ext, filter)
        // A wildcard intent only matches filters that declare the same wildcard, so a forced
        // type also asks for the common concrete subtypes — otherwise "Video" would offer only
        // the handful of players that happen to declare `video/*`. `*` asks for `*/*` itself,
        // which is the one wildcard the platform matches against every type.
        val queries = when (filter) {
            Kind.AUTO -> listOf(launchMime)
            Kind.ANY -> listOf("*/*")
            else -> listOf(launchMime) + subtypes(filter)
        }
        val pm = ctx.packageManager
        val seen = HashSet<String>()
        val apps = queries.asSequence()
            .flatMap { OpenFiles.resolveHandlers(ctx, file, it).asSequence() }
            .filter { seen.add(it.activityInfo.packageName + "/" + it.activityInfo.name) }
            .map { ri ->
                val component = ComponentName(ri.activityInfo.packageName, ri.activityInfo.name)
                Target(
                    id = APP + component.flattenToString(),
                    label = runCatching { ri.loadLabel(pm) }.getOrNull() ?: ri.activityInfo.packageName,
                    icon = runCatching { ri.loadIcon(pm) }.getOrNull(),
                ) {
                    if (!OpenFiles.openWithComponent(ctx, file, component, launchMime)) {
                        Toast.makeText(ctx, R.string.open_no_app, Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .toList()
            .sortedBy { it.label.toString().lowercase() }
        out.addAll(apps)
        // Most-used first, no matter whether the row is a built-in viewer, a pane extra or an
        // app — someone who always opens .pdf in a third-party reader should find it at the
        // top. The sort is stable, so equal counts keep the natural order above.
        return out.sortedByDescending { Prefs.openUseCount(ctx, it.id) }
    }

    /**
     * The type sent to the receiving app. The file's own MIME when it agrees with the chosen
     * filter (a `.png` "opened as image" should arrive as `image/png`), otherwise the filter's
     * wildcard, which is all anyone can say about a `.log` forced to an image viewer.
     */
    private fun mimeForLaunch(file: XFile, ext: String?, filter: Kind): String {
        val own = OpenFiles.mimeOf(file, ext)
        val forced = filter.mime ?: return own
        if (filter == Kind.ANY) return own
        val major = forced.substringBefore('/')
        return if (own.substringBefore('/') == major) own else forced
    }

    /** Concrete types to ask for on top of the wildcard of a forced filter. */
    private fun subtypes(filter: Kind): List<String> = when (filter) {
        Kind.TEXT -> listOf("text/plain", "application/json", "application/xml")
        Kind.IMAGE -> listOf("image/jpeg", "image/png", "image/gif", "image/webp", "image/bmp", "image/svg+xml")
        Kind.VIDEO -> listOf("video/mp4", "video/x-matroska", "video/webm", "video/3gpp", "video/x-msvideo", "video/mp2t")
        Kind.AUDIO -> listOf("audio/mpeg", "audio/mp4", "audio/flac", "audio/ogg", "audio/x-wav", "audio/x-ms-wma")
        Kind.AUTO, Kind.ANY -> emptyList()
    }

    /**
     * Which of Twig's viewers this file is offered for. Every entry goes through one stable
     * id, so an "Always" answer still means the same viewer after a restart or an upgrade.
     */
    private fun builtinIds(type: OpenFiles.Kind, filter: Kind): List<String> = when (filter) {
        Kind.AUTO -> when (type) {
            OpenFiles.Kind.PDF -> listOf("pdf", "text", "hex")
            OpenFiles.Kind.APK, OpenFiles.Kind.APK_BUNDLE -> listOf("install", "text", "hex")
            OpenFiles.Kind.TEXT -> listOf("text", "hex")
            OpenFiles.Kind.IMAGE -> listOf("image", "text", "hex")
            OpenFiles.Kind.VIDEO -> listOf("video", "text", "hex")
            OpenFiles.Kind.AUDIO, OpenFiles.Kind.PLAYLIST -> listOf("audio", "text", "hex")
            OpenFiles.Kind.OTHER -> listOf("text", "hex")
        }
        Kind.TEXT -> listOf("text")
        Kind.IMAGE -> listOf("image")
        Kind.VIDEO -> listOf("video")
        Kind.AUDIO -> listOf("audio")
        Kind.ANY -> buildList {
            add("text")
            if (type == OpenFiles.Kind.IMAGE) add("image")
            if (type == OpenFiles.Kind.VIDEO) add("video")
            if (type == OpenFiles.Kind.AUDIO || type == OpenFiles.Kind.PLAYLIST) add("audio")
            if (type == OpenFiles.Kind.PDF) add("pdf")
            if (type == OpenFiles.Kind.APK || type == OpenFiles.Kind.APK_BUNDLE) add("install")
            add("hex")
        }
    }

    private fun builtin(
        ctx: Context,
        file: XFile,
        ext: String,
        id: String,
        hooks: Hooks,
    ): Target? = when (id) {
        "text" -> Target(TWIG + id, ctx.getString(R.string.open_text), R.drawable.ic_file_doc) {
            TextViewerActivity.start(ctx, file)
        }
        "hex" -> Target(TWIG + id, ctx.getString(R.string.open_hex), R.drawable.ic_file) {
            HexViewerActivity.start(ctx, file)
        }
        "image" -> Target(TWIG + id, ctx.getString(R.string.open_view_image), R.drawable.ic_file_image) {
            hooks.image()
        }
        "video" -> Target(TWIG + id, ctx.getString(R.string.open_video), R.drawable.ic_file_video) {
            MediaPlayerActivity.start(ctx, file, asVideo = true)
        }
        "audio" -> Target(TWIG + id, ctx.getString(R.string.open_view_audio), R.drawable.ic_file_audio) {
            hooks.audio()
        }
        "pdf" -> Target(TWIG + id, ctx.getString(R.string.open_view_pdf), R.drawable.ic_file_pdf) {
            PdfViewerActivity.start(ctx, file)
        }
        // An APK is also a zip, but expanding it is not a tap's job (see OpenFiles.isInstallable);
        // the bundle formats go through PackageInstaller, a single APK through the system installer.
        "install" -> {
            val bundle = OpenFiles.kindOf(ext) == OpenFiles.Kind.APK_BUNDLE
            Target(
                TWIG + id,
                ctx.getString(R.string.open_view_install),
                if (bundle) R.drawable.ic_file_apk_bundle else R.drawable.ic_file_apk,
            ) {
                if (bundle) {
                    ApkBundleInstall.start(ctx, file)
                } else if (!OpenFiles.openWith(ctx, file)) {
                    Toast.makeText(ctx, R.string.open_no_app, Toast.LENGTH_SHORT).show()
                }
            }
        }
        else -> null
    }
}
