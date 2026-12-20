package com.twig.app.share

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.LruCache
import com.twig.app.OpenFiles
import com.twig.app.R
import com.twig.app.TextCodec
import com.twig.app.ui.FileIcons
import com.twig.app.ui.Thumbs
import com.twig.core.CopyEngine
import com.twig.core.FsRegistry
import com.twig.core.SafeWrite
import com.twig.core.XFile
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * The browser-side face of the share: a compact two-pane file manager, in the spirit of
 * the page X-plore serves — tree on the left, icon grid on the right, one toolbar, an
 * upload queue at the bottom and inline viewers.
 *
 * Layout, style and script live in `assets/share/page.css` / `assets/share/page.js`; this
 * class only owns the HTML shell and the small JSON/write API the page calls. Two
 * deliberate limits:
 *  - **no external resources** — the other end is usually on this phone's hotspot with no
 *    internet, so a CDN reference is a blank page;
 *  - **the browser only sorts/filters what it already has** — one request ships the whole
 *    listing, then typing in no filter re-lists an SMB directory.
 */
class WebUi(
    private val ctx: Context,
    private val cfg: ShareConfig,
    private val root: ShareRoot,
) {

    private fun str(id: Int): String = ctx.getString(id)
    private fun str(id: Int, vararg a: Any): String = ctx.getString(id, *a)

    private val css: String by lazy { asset("share/page.css") }
    private val js: String by lazy { asset("share/page.js") }

    private fun asset(name: String): String =
        ctx.assets.open(name).use { it.readBytes().toString(Charsets.UTF_8) }

    // ---- Pages ----

    /** "All sources" mode's virtual root: the shell is the same, its listing comes from [listJson]. */
    fun renderSources(res: HttpResponder) = shell(res)

    fun renderDir(req: HttpRequest, res: HttpResponder) = shell(res)

    /**
     * The page is one HTML shell for every directory; the current path is read from
     * `location.pathname` and every listing comes from [listJson]. That keeps direct links
     * and refreshes working, and avoids re-rendering a tree we already have in the browser.
     */
    private fun shell(res: HttpResponder) {
        val device = cfg.nameOrModel()
        val body = buildString {
            append("<!doctype html><html><head><meta charset=\"utf-8\">")
            append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
            append("<title>").append(html(device)).append(" · NPlore</title>")
            append("<style>").append(css).append("</style></head><body>")
            append(WebPage.SPRITE)
            append("<div id=\"top\">")
            append("<svg><use href=\"#i-device\"/></svg>")
            append("<span id=\"title\">NPlore</span>")
            append("<span id=\"dev\">").append(html(device)).append("</span>")
            append("<button id=\"menuBtn\" title=\"").append(attr(str(R.string.share_web_help)))
                .append("\">").append(icon("i-menu", "")).append("</button>")
            append("</div>")
            append("<div id=\"wrap\">")
            append("<aside id=\"treePane\"><div id=\"tree\"></div></aside>")
            append("<section id=\"gridPane\">")
            append("<div id=\"tools\">")
            append(tb("bTree", "i-tree", ""))
            append(tb("bUp", "i-up", str(R.string.strip_up)))
            append("<span class=\"sep\"></span>")
            append(tb("bDel", "i-x", str(R.string.action_delete)))
            append(tb("bNew", "i-plus", str(R.string.action_new_folder)))
            append(tb("bRen", "i-pen", str(R.string.action_rename)))
            append("<label id=\"bUpload\" class=\"tb\" title=\"").append(attr(str(R.string.share_web_upload)))
                .append("\">").append(icon("i-up-arrow", "")).append("<input id=\"fileInput\" type=\"file\" multiple hidden></label>")
            append(tb("bZip", "i-zip", str(R.string.share_web_zip)))
            append("<span class=\"sep\"></span>")
            append("<span id=\"counts\">").append(icon("i-folder", "dir"))
                .append("<b id=\"cDirs\">0</b>").append(icon("i-file", "")).append("<b id=\"cFiles\">0</b>")
                .append("<span id=\"cHidden\"></span></span>")
            append("<span id=\"markedBox\" class=\"hidden\">").append(icon("i-check", ""))
                .append("<b id=\"cMark\">0</b></span>")
            append("<span class=\"spacer\"></span>")
            append(tb("bHidden", "i-eye", str(R.string.settings_show_hidden)))
            append(tb("bMark", "i-check", str(R.string.action_select)))
            append(tb("bRefresh", "i-refresh", str(R.string.action_refresh)))
            append("</div>")
            append("<div id=\"gridScroll\"><div id=\"grid\"></div>")
            append("<div id=\"empty\" class=\"hidden\">").append(html(str(R.string.share_web_empty))).append("</div></div>")
            append("</section></div>")
            append("<div id=\"bottom\"><div id=\"info\"></div></div>")
            append("<div id=\"uploadBox\" class=\"hidden\"><div class=\"uhead\"><b id=\"uTitle\"></b>")
                .append("<button id=\"uCancelAll\">").append(html(str(R.string.share_web_cancel_all))).append("</button></div>")
                .append("<div id=\"uList\"></div></div>")
            append("<div id=\"cover\" class=\"hidden\"></div>")
            append("<div id=\"dlg\" class=\"dlg hidden\"><div class=\"dtitle\" id=\"dlgTitle\"></div>")
                .append("<div class=\"dbody\"><div class=\"dmsg\" id=\"dlgMsg\"></div>")
                .append("<input id=\"dlgInput\" type=\"text\" autocomplete=\"off\" spellcheck=\"false\"></div>")
                .append("<div class=\"dbuttons\" id=\"dlgButtons\"></div></div>")
            append("<div id=\"viewer\" class=\"hidden\">")
            append("<div id=\"vTop\"><span id=\"vCounter\"></span><span id=\"vName\"></span><span id=\"vInfo\"></span></div>")
            append("<div id=\"vBody\"></div>")
            append("<div id=\"vTools\">")
            append(tb("vPrev", "i-prev", str(R.string.share_web_prev)))
            append(tb("vNext", "i-next", str(R.string.share_web_next)))
            append(tb("vSlide", "i-slide", str(R.string.slideshow)))
            append(tb("vRen", "i-pen", str(R.string.action_rename)))
            append(tb("vDl", "i-dl", str(R.string.share_web_download)))
            append(tb("vDel", "i-x", str(R.string.action_delete)))
            append("<span class=\"spacer\"></span>")
            append(tb("vFs", "i-fs", str(R.string.action_fullscreen)))
            append(tb("vClose", "i-x", str(R.string.dialog_close)))
            append("</div></div>")
            append("<div id=\"textv\" class=\"hidden\"><div id=\"tTop\"><span class=\"tn\" id=\"tName\"></span>")
            append(tb("tWrap", "i-wrap", str(R.string.viewer_wrap)))
            append(tb("tEdit", "i-edit", str(R.string.viewer_edit)))
            append(tb("tSave", "i-save", str(R.string.viewer_save)))
            append(tb("tClose", "i-x", str(R.string.dialog_close)))
            append("</div><textarea id=\"tArea\" spellcheck=\"false\"></textarea></div>")
            append("<div id=\"toast\"></div>")
            append("<script>window.TWIG_CFG=").append(configJson()).append(";")
            append("window.TWIG_L=").append(labelsJson()).append(";</script>")
            append("<script>").append(js).append("</script></body></html>")
        }
        res.send(200, "text/html; charset=utf-8", body.toByteArray(Charsets.UTF_8))
    }

    /** One toolbar / viewer icon button; [iconId] names a symbol in [WebPage.SPRITE]. */
    private fun tb(id: String, iconId: String, title: String): String =
        "<button id=\"$id\" class=\"tb\" title=\"${attr(title)}\">${icon(iconId, "")}</button>"

    private fun icon(id: String, cls: String): String =
        if (cls.isEmpty()) "<svg><use href=\"#$id\"/></svg>" else "<svg class=\"$cls\"><use href=\"#$id\"/></svg>"

    private fun configJson(): String = buildString {
        append('{')
        append("\"readOnly\":").append(cfg.readOnly).append(',')
        append("\"csrfHeader\":").append(jsonStr(ShareHandler.CSRF_HEADER)).append(',')
        append("\"label\":").append(jsonStr(scopeLabel())).append(',')
        // Tree roots: a directory share opens with the shared folder and installed apps as
        // siblings; all-sources mode keeps its single virtual root.
        append("\"roots\":[")
        when (cfg.scope) {
            is ShareScope.Dir -> {
                append("{\"path\":").append(jsonStr("/" + ShareRoot.SHARE_SEGMENT))
                    .append(",\"label\":").append(jsonStr(scopeLabel())).append("},")
                append("{\"path\":").append(jsonStr("/" + ShareRoot.APPS_SEGMENT))
                    .append(",\"label\":").append(jsonStr(str(R.string.apps_root))).append('}')
            }
            ShareScope.AllSources -> append("{\"path\":\"/\",\"label\":")
                .append(jsonStr(str(R.string.share_scope_all))).append('}')
        }
        append(']')
        append('}')
    }

    private fun labelsJson(): String = buildString {
        append('{')
        var first = true
        fun put(key: String, value: String) {
            if (!first) append(','); first = false
            append(jsonStr(key)).append(':').append(jsonStr(value))
        }
        put("net", str(R.string.share_web_net_error))
        put("readErr", str(R.string.share_web_read_error))
        put("download", str(R.string.share_web_download))
        put("zip", str(R.string.share_web_zip))
        put("dropHint", str(R.string.share_web_drop_hint))
        put("loading", str(R.string.share_web_loading))
        put("selectHint", str(R.string.share_web_select_hint))
        put("empty", str(R.string.share_web_empty))
        put("newFolder", str(R.string.action_new_folder))
        put("rename", str(R.string.action_rename))
        put("del", str(R.string.action_delete))
        put("delConfirm", str(R.string.share_web_confirm_delete))
        put("copied", str(R.string.share_web_copied))
        put("copy", str(R.string.strip_copy))
        put("copyAsk", str(R.string.share_web_copy_ask))
        put("move", str(R.string.strip_move))
        put("moved", str(R.string.share_web_moved))
        put("readonly", str(R.string.share_web_readonly))
        put("uploading", str(R.string.share_web_uploading))
        put("done", str(R.string.share_web_done))
        put("failed", str(R.string.share_web_failed))
        put("uploadFailed", str(R.string.share_web_upload_failed))
        put("cancel", str(R.string.dialog_cancel))
        put("ok", str(R.string.dialog_ok))
        put("help", str(R.string.share_web_help))
        put("helpBody", str(R.string.share_web_help_body))
        put("reload", str(R.string.share_web_reload))
        put("saveFailed", str(R.string.share_web_save_failed))
        put("saved", str(R.string.viewer_saved))
        put("truncated", str(R.string.share_web_truncated))
        put("conflictTitle", str(R.string.conflict_title))
        put("applyAll", str(R.string.conflict_apply_all))
        put("skip", str(R.string.conflict_skip))
        put("renameAuto", str(R.string.conflict_rename))
        put("overwrite", str(R.string.conflict_overwrite))
        put("close", str(R.string.dialog_close))
        append('}')
    }

    private fun scopeLabel(): String = when (val s = cfg.scope) {
        is ShareScope.Dir -> s.label
        ShareScope.AllSources -> str(R.string.share_scope_all)
    }

    // ---- JSON API ----

    fun listJson(req: HttpRequest, res: HttpResponder) {
        if (root.isVirtualRoot(req.path)) {
            val entries = root.sources().joinToString(",") { s ->
                "{\"name\":${jsonStr(s.segment)},\"label\":${jsonStr(s.label)},\"dir\":true,\"size\":-1,\"mtime\":0}"
            }
            res.send(
                200, JSON,
                ("{\"path\":\"/\",\"parent\":null,\"root\":${jsonStr(scopeLabel())}," +
                    "\"writable\":${!cfg.readOnly},\"entries\":[$entries]}").toByteArray(Charsets.UTF_8),
            )
            return
        }
        val dir = root.resolve(req.path)
        if (dir == null || !dir.isDir) { jsonError(res, 404, "Not found"); return }
        // A directory-scoped share opens on a home page with two sibling roots: the shared
        // folder and installed apps. WebDAV's "/" is unaffected — it still resolves to the
        // shared folder (see ShareRoot.entry).
        if (cfg.scope is ShareScope.Dir && req.path.trim('/').isEmpty()) {
            val home = "{\"path\":\"/\",\"parent\":null,\"root\":${jsonStr(scopeLabel())},\"writable\":false,\"entries\":[" +
                "{\"name\":${jsonStr(ShareRoot.SHARE_SEGMENT)},\"label\":${jsonStr(scopeLabel())}," +
                "\"dir\":true,\"size\":-1,\"mtime\":0}," +
                "{\"name\":${jsonStr(ShareRoot.APPS_SEGMENT)},\"label\":${jsonStr(str(R.string.apps_root))}," +
                "\"dir\":true,\"size\":-1,\"mtime\":0}]}"
            res.send(200, JSON, home.toByteArray(Charsets.UTF_8))
            return
        }
        val children = runCatching { root.list(dir) }.getOrElse {
            jsonError(res, 500, it.message ?: it::class.java.simpleName)
            return
        }
        val sb = StringBuilder(64 + children.size * 48)
        sb.append("{\"path\":").append(jsonStr(req.path))
        val parent = parentOf(req.path)
        sb.append(",\"parent\":").append(if (parent == null) "null" else jsonStr(parent))
        sb.append(",\"root\":").append(jsonStr(scopeLabel()))
        sb.append(",\"writable\":").append(!cfg.readOnly && root.writable(dir) && dir.isWritable)
        sb.append(",\"entries\":[")
        var first = true
        children.forEach { f ->
            if (!first) sb.append(',')
            first = false
            sb.append("{\"name\":").append(jsonStr(f.name))
            sb.append(",\"dir\":").append(f.isDir)
            sb.append(",\"size\":").append(if (f.isDir) -1L else maxOf(0L, f.size))
            sb.append(",\"mtime\":").append(f.lastModified)
            sb.append('}')
        }
        sb.append("]}")
        res.send(200, JSON, sb.toString().toByteArray(Charsets.UTF_8))
    }

    /** A text file for the inline viewer/editor; capped so a 4 GB log cannot be pulled into a browser. */
    fun readText(req: HttpRequest, res: HttpResponder) {
        val dir = root.resolve(req.path)
        if (dir == null || !dir.isDir) { jsonError(res, 404, "Not found"); return }
        val name = req.query["name"] ?: run { jsonError(res, 400, "Missing name"); return }
        val file = runCatching { root.list(dir) }.getOrNull()?.firstOrNull { it.name == name }
        if (file == null) { jsonError(res, 404, "Not found"); return }
        if (file.isDir) { jsonError(res, 400, "Not a file"); return }
        val bytes = runCatching {
            FsRegistry.of(file).openInput(file).use { readAtMost(it, MAX_TEXT + 1) }
        }.getOrElse { jsonError(res, 500, it.message ?: "Read failed"); return }
        val truncated = bytes.size > MAX_TEXT
        val slice = if (truncated) bytes.copyOf(MAX_TEXT) else bytes
        val dec = TextCodec.decode(slice)
        val body = StringBuilder(slice.size + 64)
        body.append("{\"ok\":true,\"text\":").append(jsonStr(dec.text))
        body.append(",\"charset\":").append(jsonStr(dec.charset?.name() ?: ""))
        body.append(",\"bom\":").append(dec.bom != null)
        body.append(",\"truncated\":").append(truncated).append('}')
        res.send(200, JSON, body.toString().toByteArray(Charsets.UTF_8))
    }

    /**
     * Streams the marked entries (or the whole current directory) as a zip.
     *
     * The selection arrives base64-encoded in one query parameter — `HttpRequest.query`
     * holds one value per key, and file names may contain anything except `/` and NUL.
     */
    fun zip(req: HttpRequest, res: HttpResponder) {
        val dir = root.resolve(req.path)
        if (dir == null || !dir.isDir) { res.sendText(404, "Not found"); return }
        val children = runCatching { root.list(dir) }.getOrElse {
            res.sendText(500, it.message ?: "List failed"); return
        }
        val wanted = decodeSelection(req.query["sel"])
        val items = if (wanted == null) children else wanted.mapNotNull { n -> children.firstOrNull { it.name == n } }
        if (items.isEmpty()) { res.sendText(404, "Nothing to pack"); return }
        val zipName = (dir.name.ifEmpty { "twig" }) + ".zip"
        res.sendStream(
            200, "application/zip", -1,
            listOf(
                "Content-Disposition: attachment; filename*=UTF-8''" + HttpServer.encodeSegment(zipName),
                "X-Content-Type-Options: nosniff",
            ),
        ) { out ->
            val zos = ZipOutputStream(out)
            try {
                for (item in items) addZipEntry(zos, item, item.name)
                zos.finish()
            } finally {
                zos.flush()
            }
        }
    }

    private fun addZipEntry(zos: ZipOutputStream, file: XFile, name: String) {
        if (file.isDir) {
            zos.putNextEntry(ZipEntry("$name/"))
            zos.closeEntry()
            val kids = runCatching { FsRegistry.of(file).list(file) }.getOrNull() ?: return
            for (k in kids) addZipEntry(zos, k, "$name/${k.name}")
            return
        }
        zos.putNextEntry(ZipEntry(name))
        try {
            FsRegistry.of(file).openInput(file).use { input ->
                val buf = ByteArray(1 shl 16)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    zos.write(buf, 0, n)
                }
            }
        } finally {
            zos.closeEntry()
        }
    }

    private fun decodeSelection(sel: String?): List<String>? {
        if (sel.isNullOrEmpty()) return null
        val raw = runCatching { String(Base64.decode(sel, Base64.NO_WRAP), Charsets.UTF_8) }.getOrNull()
            ?: return null
        return raw.split('\n').map { it.trim('\r') }.filter { it.isNotEmpty() }
    }

    /**
     * A cover for one grid cell — image, video frame or APK icon — so the browser does not
     * have to open a file to recognise it.
     *
     * Blocking on purpose: this runs on an HTTP worker thread, and [Thumbs] is the app's own
     * engine (memory cache → disk cache → generate), so the share page pays exactly the same
     * cost as the app's own grid. Encoded bytes are cached by path+size+mtime and the
     * response carries `Last-Modified` + a day of caching, so a reload does not re-encode.
     */
    fun thumb(req: HttpRequest, res: HttpResponder) {
        val dir = root.resolve(req.path)
        if (dir == null || !dir.isDir) { res.sendText(404, "Not found"); return }
        val name = req.query["name"] ?: run { res.sendText(400, "Missing name"); return }
        val file = runCatching { root.list(dir) }.getOrNull()?.firstOrNull { it.name == name }
        if (file == null || file.isDir) { res.sendText(404, "Not found"); return }
        val isApk = OpenFiles.isApk(file) || OpenFiles.isApkBundle(file)
        val isMedia = !isApk && (OpenFiles.isImage(file) || OpenFiles.isVideo(file))
        if (!isApk && !isMedia) { res.sendText(404, "No preview"); return }
        val key = file.scheme + ":" + file.path + ":" + file.size + ":" + file.lastModified + ":" + isApk
        val hit = thumbCache.get(key)
        if (hit != null) { sendThumb(res, file, hit.first, hit.second); return }
        val made = if (isApk) apkThumb(file) else coverThumb(file)
        if (made == null) { res.sendText(404, "No preview"); return }
        thumbCache.put(key, made)
        sendThumb(res, file, made.first, made.second)
    }

    private fun sendThumb(res: HttpResponder, file: XFile, type: String, bytes: ByteArray) {
        val extra = ArrayList<String>()
        if (file.lastModified > 0) extra += "Last-Modified: " + HttpResponder.httpDate(file.lastModified)
        extra += "Cache-Control: private, max-age=86400"
        res.send(200, type, bytes, extra)
    }

    /** Image / video cover from [Thumbs]; PNG when the bitmap has transparency, JPEG otherwise. */
    private fun coverThumb(file: XFile): Pair<String, ByteArray>? {
        val bmp = Thumbs.loadNow(ctx, file) ?: return null
        val out = ByteArrayOutputStream()
        return if (bmp.hasAlpha()) {
            if (!bmp.compress(Bitmap.CompressFormat.PNG, 100, out)) return null
            "image/png" to out.toByteArray()
        } else {
            if (!bmp.compress(Bitmap.CompressFormat.JPEG, 82, out)) return null
            "image/jpeg" to out.toByteArray()
        }
    }

    /** The APK's own icon, drawn into a 96 px tile (the package icon has no fixed size). */
    private fun apkThumb(file: XFile): Pair<String, ByteArray>? {
        val drawable = FileIcons.loadNow(ctx, file) ?: return null
        val bmp = rasterIcon(drawable) ?: return null
        val out = ByteArrayOutputStream()
        if (!bmp.compress(Bitmap.CompressFormat.PNG, 100, out)) return null
        return "image/png" to out.toByteArray()
    }

    /**
     * Rasterise an app icon.
     *
     * ★ App icons are `AdaptiveIconDrawable`s **owned by `FileIcons`' cache** and drawn by
     * the app's own grid. Drawing that shared instance from an HTTP worker raced with the
     * RecyclerView's draw and crashed in libhwui (`SIGSEGV` in `SkCanvas::isClipEmpty`,
     * seen on Lineage 22 / MIUI). So: take a private copy from the constant state, and draw
     * it on the main thread, where drawables are meant to be drawn; the worker only waits.
     */
    private fun rasterIcon(drawable: Drawable): Bitmap? {
        val copy = runCatching {
            drawable.constantState?.newDrawable(ctx.resources)?.mutate()
        }.getOrNull() ?: drawable
        fun render(): Bitmap {
            val bmp = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
            copy.setBounds(0, 0, 96, 96)
            copy.draw(Canvas(bmp))
            return bmp
        }
        if (Looper.myLooper() == Looper.getMainLooper()) return runCatching { render() }.getOrNull()
        val latch = java.util.concurrent.CountDownLatch(1)
        var out: Bitmap? = null
        val posted = Handler(Looper.getMainLooper()).post {
            try {
                out = runCatching { render() }.getOrNull()
            } finally {
                latch.countDown()
            }
        }
        if (!posted) return null
        latch.await(3, java.util.concurrent.TimeUnit.SECONDS)
        return out
    }

    // ---- Write operations (browser form) ----

    /**
     * Browser-side writes, distinguished by `?op=`:
     *  - `upload`: multipart/form-data, **written as it arrives** (see [Multipart]), no temporary file;
     *  - `merge-folder` / `upload-file`: one child of the addressed directory, with file data
     *    streamed through [SafeWrite] (the page's upload queue checks for collisions first and
     *    resolves them with `overwrite` / `rename` / skip);
     *  - `mkdir` / `delete` / `rename`: also multipart (the front-end uses FormData everywhere);
     *  - `write`: save a text file from the inline editor, in the encoding it was read with;
     *  - `copy` / `move`: transfer marked entries into `dst` (drag onto a tree folder).
     */
    fun post(req: HttpRequest, res: HttpResponder) {
        val op = req.query["op"]
        val transfer = op == "merge-folder" || op == "upload-file"
        val dir = root.resolve(req.path, followLinks = !transfer)
        if (dir == null || !dir.isDir) { res.sendText(404, "Not found"); return }
        if (!root.writable(dir) || !dir.isWritable) { res.sendText(403, "Read-only"); return }
        if (transfer) {
            uploadEntry(req, res, dir, folder = op == "merge-folder")
            return
        }
        val boundary = boundaryOf(req.header("content-type"))
            ?: run { res.sendText(400, "Expected multipart/form-data"); return }
        val fs = FsRegistry.of(dir)

        when (op) {
            "upload" -> {
                var count = 0
                try {
                    Multipart(req.body, boundary).forEachPart { _, filename, body ->
                        if (filename.isNullOrEmpty()) { body.drain(); return@forEachPart }
                        val safe = safeName(filename) ?: run { body.drain(); return@forEachPart }
                        val existing = root.list(dir).firstOrNull { it.name == safe }
                        if (existing?.isDir == true) { body.drain(); return@forEachPart }
                        // Temp file first (SafeWrite): the part stream throws if the browser
                        // drops mid-upload, and the file being replaced stays as it was.
                        SafeWrite.replace(fs, dir, safe, existing) { out -> body.pump(out) }
                        root.invalidate(dir.path)
                        count++
                    }
                } finally {
                    root.invalidate(dir.path)
                }
                res.sendText(200, "ok:$count")
            }
            "mkdir" -> {
                val name = fields(req.body, boundary)["name"]?.firstOrNull()?.let { safeName(it) }
                    ?: run { res.sendText(400, "Bad name"); return }
                fs.mkdir(dir, name)
                root.invalidate(dir.path)
                res.sendText(200, "ok")
            }
            "delete" -> {
                val names = fields(req.body, boundary)["name"].orEmpty().mapNotNull { safeName(it) }
                if (names.isEmpty()) { res.sendText(400, "Bad name"); return }
                val byName = root.list(dir).associateBy { it.name }
                var done = 0
                for (n in names) {
                    val victim = byName[n] ?: continue
                    FsRegistry.of(victim).delete(victim)
                    done++
                }
                root.invalidate(dir.path)
                if (done == 0) res.sendText(404, "Not found") else res.sendText(200, "ok:$done")
            }
            "rename" -> {
                val f = fields(req.body, boundary)
                val from = f["name"]?.firstOrNull()?.let { safeName(it) }
                val to = f["to"]?.firstOrNull()?.let { safeName(it) }
                if (from == null || to == null) { res.sendText(400, "Bad name"); return }
                val victim = root.list(dir).firstOrNull { it.name == from }
                    ?: run { res.sendText(404, "Not found"); return }
                // When a same-name target already exists, FileSystem.rename
                // is contracted to throw rather than silently overwrite
                FsRegistry.of(victim).rename(victim, to)
                root.invalidate(dir.path)
                res.sendText(200, "ok")
            }
            "write" -> {
                val f = fields(req.body, boundary)
                val name = f["name"]?.firstOrNull()?.let { safeName(it) }
                    ?: run { res.sendText(400, "Bad name"); return }
                val text = f["text"]?.firstOrNull().orEmpty()
                if (text.length > MAX_TEXT) { res.sendText(413, "Too large"); return }
                val charset = f["charset"]?.firstOrNull()?.takeIf { it.isNotEmpty() }
                    ?.let { runCatching { Charset.forName(it) }.getOrNull() } ?: Charsets.UTF_8
                val bytes = text.toByteArray(charset)
                val withBom = f["bom"]?.firstOrNull() == "1" && charset == Charsets.UTF_8
                val existing = root.list(dir).firstOrNull { it.name == name }
                if (existing?.isDir == true) { res.sendText(400, "Is a directory"); return }
                SafeWrite.replace(fs, dir, name, existing) { out ->
                    if (withBom) out.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
                    out.write(bytes)
                }
                root.invalidate(dir.path)
                res.sendText(200, "ok")
            }
            "copy", "move" -> {
                val f = fields(req.body, boundary)
                val dst = f["dst"]?.firstOrNull() ?: run { res.sendText(400, "Missing dst"); return }
                val dest = root.resolve(dst, followLinks = false) ?: run { res.sendText(404, "Destination not found"); return }
                if (!dest.isDir) { res.sendText(400, "Destination is not a directory"); return }
                if (!root.writable(dest) || !dest.isWritable) { res.sendText(403, "Destination is read-only"); return }
                val names = f["name"].orEmpty().mapNotNull { safeName(it) }
                if (names.isEmpty()) { res.sendText(400, "Bad name"); return }
                val byName = root.list(dir).associateBy { it.name }
                val items = names.mapNotNull { byName[it] }
                if (items.isEmpty()) { res.sendText(404, "Not found"); return }
                // A directory must not be copied into itself (or a subtree): the engine
                // would recurse into what it is creating.
                for (item in items) {
                    if (dest.path == item.path || dest.path.startsWith(item.path.trimEnd('/') + "/")) {
                        res.sendText(400, "Cannot copy into itself")
                        return
                    }
                }
                CopyEngine.transfer(items, dest, move = req.query["op"] == "move")
                root.invalidateAll()
                res.sendText(200, "ok")
            }
            else -> res.sendText(400, "Unknown op")
        }
    }

    private fun uploadEntry(req: HttpRequest, res: HttpResponder, dir: XFile, folder: Boolean) {
        val name = req.query["name"]
        if (name.isNullOrEmpty() || name == "." || name == ".." ||
            name.any { it == '/' || it == '\\' || it == '\u0000' }
        ) {
            res.sendText(400, "Bad name")
            return
        }
        val fs = FsRegistry.of(dir)
        val checking = !folder && req.query["check"] == "1"
        // Include hidden entries in collision checks so creating a file cannot target them.
        val children = if (checking) root.list(dir) else fs.list(dir)
        val existing = children.firstOrNull { it.name == name }
        if (existing != null && (existing.isSymbolicLink || existing.isDir != folder)) {
            res.sendText(409, "Cannot copy over ${existing.name}")
            return
        }
        val rename = !folder && !checking && req.query["rename"] == "1"
        if (!folder && existing != null && !rename && req.query["overwrite"] != "1") {
            res.send(412)
            return
        }
        if (!folder && !checking && !rename && existing != null && !fs.atomicOverwrite() &&
            children.any { it.name == name + SafeWrite.PART_SUFFIX }
        ) {
            res.sendText(409, "Temporary file already exists for $name")
            return
        }
        try {
            if (folder && existing == null) fs.mkdir(dir, name)
            if (!folder && !checking) {
                val target = if (rename) {
                    CopyEngine.freeName(children.mapTo(HashSet()) { it.name }, name)
                } else name
                SafeWrite.replace(fs, dir, target, existing.takeUnless { rename }, fallbackToDirect = false) { out ->
                    req.body.pump(out)
                }
            }
        } finally {
            if (!checking) root.invalidate(dir.path)
        }
        res.send(204)
    }

    /**
     * Narrow a raw uploaded name down to something safe: only the last
     * segment (the browser can include `webkitRelativePath` when uploading
     * a whole directory), separators and `.`/`..` are stripped.
     * **Do not rely on the downstream FileSystem to filter this out** —
     * every implementation has its own path-joining rules and whether it
     * defends against this is a matter of luck; failing here means writing
     * outside the shared directory.
     */
    private fun safeName(raw: String): String? {
        val n = raw.replace('\\', '/').substringAfterLast('/').trim()
        if (n.isEmpty() || n == "." || n == "..") return null
        if ('/' in n) return null
        return n
    }

    /** Read all non-file fields at once (same name may repeat; bulk delete and copy rely on this). */
    private fun fields(body: InputStream, boundary: String): Map<String, List<String>> {
        val out = HashMap<String, MutableList<String>>()
        Multipart(body, boundary).forEachPart { name, filename, part ->
            if (name != null && filename == null) {
                out.getOrPut(name) { ArrayList() }
                    .add(part.readBytes().toString(Charsets.UTF_8).trim())
            } else {
                part.drain()
            }
        }
        return out
    }

    private fun boundaryOf(contentType: String?): String? {
        val ct = contentType ?: return null
        if (!ct.startsWith("multipart/", ignoreCase = true)) return null
        val b = ct.split(';').map { it.trim() }.firstOrNull { it.startsWith("boundary=", true) }
            ?.substringAfter('=')?.trim() ?: return null
        return b.trim('"')
    }

    private fun readAtMost(input: InputStream, limit: Int): ByteArray {
        val buf = java.io.ByteArrayOutputStream(minOf(limit, 1 shl 16))
        val chunk = ByteArray(1 shl 16)
        var left = limit
        while (left > 0) {
            val n = input.read(chunk, 0, minOf(left, chunk.size))
            if (n < 0) break
            buf.write(chunk, 0, n)
            left -= n
        }
        return buf.toByteArray()
    }

    private fun parentOf(path: String): String? {
        val trimmed = path.trimEnd('/')
        if (trimmed.isEmpty() || trimmed == "/") return null
        val i = trimmed.lastIndexOf('/')
        return if (i <= 0) "/" else trimmed.substring(0, i)
    }

    private fun jsonError(res: HttpResponder, status: Int, message: String) {
        res.send(status, JSON, "{\"ok\":false,\"error\":${jsonStr(message)}}".toByteArray(Charsets.UTF_8))
    }

    companion object {
        const val CSRF_HEADER = ShareHandler.CSRF_HEADER
        private const val JSON = "application/json; charset=utf-8"
        private const val MAX_TEXT = 2 * 1024 * 1024

        /** Encoded covers, keyed by path+size+mtime; 12 MB is ~1000 grid cells. */
        private val thumbCache = object : LruCache<String, Pair<String, ByteArray>>(12 * 1024 * 1024) {
            override fun sizeOf(key: String, value: Pair<String, ByteArray>) = value.second.size
        }

        fun html(s: String): String = ShareHandler.xml(s)

        /** Attribute value: same escape set as text (including the quote), which is enough. */
        fun attr(s: String): String = ShareHandler.xml(s)

        /** A JSON/JS string literal, safe inside `<script>` and JSON alike. */
        fun jsonStr(s: String): String = buildString {
            append('"')
            for (c in s) when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '<' -> append("\\u003c") // do not let a </script> in the string end the script block early
                '&' -> append("\\u0026")
                '\u2028' -> append("\\u2028")
                '\u2029' -> append("\\u2029")
                else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
            }
            append('"')
        }
    }
}
