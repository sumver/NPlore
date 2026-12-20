package com.twig.app

import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.BitmapFactory
import androidx.exifinterface.media.ExifInterface
import androidx.exifinterface.media.ExifInterface.TAG_COLOR_SPACE
import androidx.exifinterface.media.ExifInterface.TAG_DATETIME
import androidx.exifinterface.media.ExifInterface.TAG_DATETIME_ORIGINAL
import androidx.exifinterface.media.ExifInterface.TAG_DIGITAL_ZOOM_RATIO
import androidx.exifinterface.media.ExifInterface.TAG_EXPOSURE_BIAS_VALUE
import androidx.exifinterface.media.ExifInterface.TAG_EXPOSURE_MODE
import androidx.exifinterface.media.ExifInterface.TAG_EXPOSURE_TIME
import androidx.exifinterface.media.ExifInterface.TAG_F_NUMBER
import androidx.exifinterface.media.ExifInterface.TAG_FLASH
import androidx.exifinterface.media.ExifInterface.TAG_FOCAL_LENGTH
import androidx.exifinterface.media.ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM
import androidx.exifinterface.media.ExifInterface.TAG_GPS_ALTITUDE
import androidx.exifinterface.media.ExifInterface.TAG_GPS_ALTITUDE_REF
import androidx.exifinterface.media.ExifInterface.TAG_GPS_DATESTAMP
import androidx.exifinterface.media.ExifInterface.TAG_GPS_TIMESTAMP
import androidx.exifinterface.media.ExifInterface.TAG_ISO_SPEED_RATINGS
import androidx.exifinterface.media.ExifInterface.TAG_LENS_MODEL
import androidx.exifinterface.media.ExifInterface.TAG_MAKE
import androidx.exifinterface.media.ExifInterface.TAG_MAX_APERTURE_VALUE
import androidx.exifinterface.media.ExifInterface.TAG_MODEL
import androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION
import androidx.exifinterface.media.ExifInterface.TAG_WHITE_BALANCE
import android.media.MediaMetadataRetriever
import android.media.MediaDataSource
import android.os.Build
import com.twig.core.FsRegistry
import com.twig.core.MediaDetails
import com.twig.core.MediaInfoSource
import com.twig.core.MediaStream
import com.twig.core.XFile
import com.twig.core.UnixMetadata
import com.twig.core.UnixMetadataSource
import com.twig.core.UnixPermissions
import com.twig.fs.local.LocalFileSystem
import com.twig.fs.network.SftpFileSystem
import java.io.ByteArrayInputStream

/**
 * Data source for the properties card: basic info +
 * EXIF (images) / media info (audio & video) / app info (apk) appended by type.
 * All via system APIs (ExifInterface / MediaMetadataRetriever / PackageManager), zero extra
 * dependencies; non-local sources are read via openInput stream or StreamProvider's content
 * URI, apk needs to be materialised into cache. Blocking I/O, must be called on a worker thread.
 */
object FileInfo {

    /** Fetch the string resource (following AppCompatDelegate's current locale); all copy at this layer goes through resources. */
    private fun s(ctx: Context, id: Int, vararg args: Any): String = ctx.getString(id, *args)

    data class Section(
        val title: String,
        val rows: List<Pair<String, String>>,
        val appGroups: List<AppDetails.Group> = emptyList(),
        val loading: Boolean = false,
        /** Row index that starts a new block (a hairline is drawn above it); the dialog uses it for merged Media rows. */
        val dividerBefore: Int? = null,
        val unixEdits: Map<UnixField, Long> = emptyMap(),
    )
    enum class UnixField(val label: Int) {
        PERMISSIONS(R.string.info_permissions), UID(R.string.info_uid), GID(R.string.info_gid),
    }

    data class Details(val sections: List<Section>, val error: String? = null)

    /** Visible page order; null section denotes the lazily computed Hash page. */
    data class Tab(val title: String, val section: Int?)

    fun tabs(ctx: Context, file: XFile, details: Details?, selection: Boolean = false): List<Tab> {
        val sections = details?.sections.orEmpty()
        if (sections.isEmpty()) return emptyList()
        val pages = sections.mapIndexed { index, section -> Tab(section.title, index) }
        val unixTitle = s(ctx, R.string.info_section_unix)
        return buildList {
            addAll(pages.filter { it.title != unixTitle })
            if (!selection && !file.isDir && file.isReadable) add(Tab(s(ctx, R.string.info_tab_hash), null))
            addAll(pages.filter { it.title == unixTitle })
        }
    }

    /**
     * The dialog puts Basic plus the media-ish sections (Media for audio/video, Image for
     * photo EXIF, App for APK / installed apps) in one first tab: a properties popup reads
     * as "everything about the file". The merged rows are appended under a hairline
     * ([Section.dividerBefore]); the name and path rows are dropped — the dialog's header
     * carries the thumbnail, the name and the path, each with its own copy button. The
     * inline card keeps the sections split.
     */
    fun mergeForDialog(ctx: Context, details: Details): Details {
        val basicTitle = s(ctx, R.string.info_section_basic)
        val mergeTitles = setOf(
            s(ctx, R.string.info_section_media),
            s(ctx, R.string.info_section_image),
            s(ctx, R.string.info_section_app),
        )
        val headerLabels = setOf(s(ctx, R.string.info_name), s(ctx, R.string.info_path))
        val basicIndex = details.sections.indexOfFirst { it.title == basicTitle }
        val merged = if (basicIndex >= 0) {
            val basic = details.sections[basicIndex]
            // Loading placeholders (or probes that found nothing) are not merged: the dialog
            // shows the basic rows right away and gains the media block when it lands.
            val extras = details.sections.filterIndexed { i, s -> i != basicIndex && s.title in mergeTitles }
                .filter { it.rows.isNotEmpty() || it.appGroups.isNotEmpty() }
            // The merged sections repeat some basic labels (EXIF 修改时间 next to the file's
            // own): the detailed value wins, the basic one is dropped instead of showing twice.
            val extraLabels = extras.flatMapTo(HashSet()) { s -> s.rows.map { it.first } }
            val basicRows = basic.rows.filterNot { it.first in headerLabels || it.first in extraLabels }
            if (extras.isEmpty()) {
                basic.copy(rows = basicRows)
            } else {
                basic.copy(
                    rows = basicRows + extras.flatMap { it.rows },
                    appGroups = basic.appGroups + extras.flatMap { it.appGroups },
                    dividerBefore = basicRows.size,
                )
            }
        } else null
        return Details(
            details.sections.mapIndexedNotNull { i, section ->
                when {
                    section.title in mergeTitles -> null
                    i == basicIndex -> merged
                        ?: section.copy(rows = section.rows.filterNot { it.first in headerLabels })
                    else -> section
                }
            },
            details.error,
        )
    }

    /** Aggregate fields use the same Basic tab and row renderer as single-item properties. */
    fun selection(ctx: Context, files: List<XFile>, stat: com.twig.app.ui.DirStat): Details {
        val dirs = files.count { it.isDir }
        val rows = buildList {
            add(s(ctx, R.string.info_selected) to files.size.toString())
            add(s(ctx, R.string.info_contains) to s(ctx, R.string.info_contains_value, dirs, files.size - dirs))
            if (dirs > 0 && !stat.failed) add(s(ctx, R.string.info_contains_all) to s(ctx, R.string.info_contains_value, stat.dirs, stat.files))
            if (stat.failed) add("" to s(ctx, R.string.index_read_failed))
            else add(s(ctx, if (stat.incomplete) R.string.index_known_bytes else R.string.info_total_size) to
                s(ctx, R.string.info_size_value, Format.size(stat.bytes), "%,d".format(stat.bytes)))
        }
        return Details(listOf(Section(s(ctx, R.string.info_section_basic), rows)))
    }

    /** Properties from stored metadata only; never inspect or open the original source. */
    fun stored(ctx: Context, file: XFile, name: String = file.name,
        totals: com.twig.app.index.IndexTotals? = null,
        directCounts: Pair<Long, Long>? = null): Details {
        val rows = buildList {
            add(s(ctx, R.string.common_name) to name)
            add(s(ctx, R.string.info_path) to file.path)
            if (file.scheme != "index") add(s(ctx, R.string.info_source) to Format.schemeLabel(file.scheme))
            add(s(ctx, R.string.info_type) to (if (file.isSymbolicLink) s(ctx, R.string.info_symbolic_link) else if (file.isDir) s(ctx, R.string.info_folder) else OpenFiles.mimeOf(file.name)))
            file.linkTarget?.let { add(s(ctx, R.string.info_link_target) to it) }
            val modified = s(ctx, R.string.info_modified) to if (file.lastModified > 0)
                Format.time(file.lastModified, ctx) else s(ctx, R.string.info_unavailable)
            if (file.isDir) add(s(ctx, R.string.info_contains) to (directCounts?.let { (dirs, files) ->
                s(ctx, R.string.info_contains_value, dirs, files)
            } ?: s(ctx, R.string.info_unavailable)))
            if (file.isDir) add(modified)
            if (totals != null) {
                add(s(ctx, R.string.info_contains_all) to s(ctx, R.string.info_contains_value, totals.directories, totals.files))
                add(s(ctx, if (totals.exact) R.string.info_total_size else R.string.index_known_bytes) to
                    s(ctx, R.string.info_size_value, Format.size(totals.knownBytes), "%,d".format(totals.knownBytes)))
            } else if (!file.isDir && file.size >= 0) {
                add(s(ctx, R.string.common_size) to s(ctx, R.string.info_size_value, Format.size(file.size), "%,d".format(file.size)))
            }
            if (!file.isDir) add(modified)
        }
        return Details(listOf(Section(s(ctx, R.string.info_section_basic), rows)))
    }

    /** Listing metadata first; no file reads or directory listings before the card appears. */
    fun initial(ctx: Context, file: XFile): Details = Details(buildList {
        add(basic(ctx, file, includeContents = false))
        if (!file.isDir && file.isReadable && (OpenFiles.isVideo(file) || OpenFiles.isAudio(file)))
            add(Section(s(ctx, R.string.info_section_media), emptyList(), loading = true))
        if (supportsUnix(file)) add(unixSection(ctx, file, null).copy(loading = true))
    })

    fun load(ctx: Context, file: XFile): Details {
        val sections = ArrayList<Section>()
        // Prefer the source's own media details (Jellyfin/Emby) when available: those data
        // already come in the listing response, whereas the default path requires
        // MediaMetadataRetriever to **actually read the file** — on remote sources that takes
        // seconds to tens of seconds, and the properties card would stay blank and spinning.
        val remote = if (file.isDir) {
            null
        } else {
            runCatching { (FsRegistry.of(file) as? MediaInfoSource)?.detailsOf(file) }.getOrNull()
        }
        val inspected = if (file.isSymbolicLink && file.scheme == "file") {
            file.copy(linkTarget = (FsRegistry.of(file) as? com.twig.fs.local.LocalFileSystem)?.linkTarget(file))
        } else file
        val unix = runCatching {
            if (file.scheme == "trash" && file.path != "/") {
                val fs = FsRegistry.of(file) as TrashFileSystem
                val item = fs.item(file)
                val path = fs.store.payload(item.entry, item.relative).path
                UnixFiles.stat(path)?.let { it.copy(selinuxContext = UnixFiles.context(path)) }
            } else (FsRegistry.of(file) as? UnixMetadataSource)?.unixMetadata(file)
        }.getOrNull()
        sections += basic(ctx, inspected, remote, unix = unix)
        if (!file.isDir && file.isReadable) {
            when {
                remote != null -> remoteMedia(ctx, remote)?.let { sections += it }
                OpenFiles.isImage(file) -> exif(ctx, file)?.let { sections += it }
                OpenFiles.isVideo(file) || OpenFiles.isAudio(file) ->
                    sections += media(ctx, file) ?: Section(s(ctx, R.string.info_section_media), emptyList())
                // Entries in the "Apps" tree: ask PackageManager directly, no need to touch files
                file.scheme == AppsFileSystem.SCHEME ->
                    installedApp(ctx, file)?.let { sections += it }
                // Remote apks need to be downloaded entirely to parse, skip (skip any property requiring a full read)
                OpenFiles.isApk(file) && file.scheme == "file" ->
                    apk(ctx, file)?.let { sections += it }
            }
        }
        if (supportsUnix(file)) sections += unixSection(ctx, file, unix)
        return Details(sections)
    }

    // ---- Basic ----

    private fun basic(ctx: Context, file: XFile, remote: MediaDetails? = null, includeContents: Boolean = true, unix: UnixMetadata? = null): Section {
        val rows = ArrayList<Pair<String, String>>()
        rows += s(ctx, R.string.common_name) to file.name
        val trash = if (file.scheme == "trash" && file.path != "/") (FsRegistry.of(file) as TrashFileSystem).let { fs ->
            val item = fs.item(file)
            val payload = fs.store.payload(item.entry, item.relative)
            val st = android.system.Os.lstat(payload.path)
            rows += s(ctx, R.string.info_source) to s(ctx, R.string.trash_title)
            rows += s(ctx, R.string.trash_original_path) to (item.entry.original?.let {
                if (item.relative.isEmpty()) it else java.io.File(it, item.relative).path
            } ?: s(ctx, R.string.trash_invalid, item.entry.directory.path))
            rows += s(ctx, R.string.info_path) to payload.path
            rows += s(ctx, R.string.trash_storage) to item.entry.volume.path
            if (item.entry.deletedAt > 0)
                rows += s(ctx, R.string.trash_deleted_at) to Format.time(item.entry.deletedAt, ctx)
            st
        } else null
        if (trash == null) {
            // Media servers may provide a real path instead of their opaque id.
            rows += s(ctx, R.string.info_path) to remote?.realPath?.ifEmpty { null }.orEmpty().ifEmpty { file.path }
            if (file.scheme != "file") rows += s(ctx, R.string.info_source) to Format.schemeLabel(file.scheme)
        }
        val symbolicLink = file.isSymbolicLink || (trash != null && android.system.OsConstants.S_ISLNK(trash.st_mode))
        val linkTarget = file.linkTarget ?: if (symbolicLink && trash != null && includeContents)
            runCatching { android.system.Os.readlink((FsRegistry.of(file) as TrashFileSystem).let { fs ->
                val item = fs.item(file)
                fs.store.payload(item.entry, item.relative).path
            }) }.getOrNull() else null
        if (symbolicLink) {
            rows += s(ctx, R.string.info_type) to s(ctx, R.string.info_symbolic_link)
            rows += s(ctx, R.string.info_link_target) to (linkTarget ?: s(ctx, R.string.info_unavailable))
        }
        if (file.isDir) {
            if (!symbolicLink) rows += s(ctx, R.string.info_type) to s(ctx, R.string.info_folder)
            if (includeContents) runCatching { FsRegistry.of(file).list(file) }.getOrNull()?.let { kids ->
                val dirs = kids.count { it.isDir }
                rows += s(ctx, R.string.info_contains) to
                    s(ctx, R.string.info_contains_value, dirs, kids.size - dirs)
            }
        } else {
            if (!symbolicLink) rows += s(ctx, R.string.info_type) to OpenFiles.mimeOf(file.name)
            // XFile.size in the listing may be 0 (media servers don't expose photo byte counts),
            // but the properties card only deals with one entry and the source will fetch it
            // specifically — use the real value when available
            val bytes = remote?.size?.takeIf { it > 0 } ?: file.size
            if (bytes > 0 || Format.sizeOrNull(file) != null) {
                rows += s(ctx, R.string.common_size) to
                    s(ctx, R.string.info_size_value, Format.size(bytes), "%,d".format(bytes))
            }
        }
        val modified = unix?.modified ?: trash?.st_mtime?.times(1000) ?: file.lastModified
        if (modified > 0) rows += s(ctx, R.string.info_modified) to Format.time(modified, ctx)
        if (trash == null) rows += s(ctx, R.string.info_writable) to
            s(ctx, if (file.isWritable) R.string.info_yes else R.string.info_no)
        return Section(s(ctx, R.string.info_section_basic), rows)
    }

    private fun supportsUnix(file: XFile): Boolean = file.unixMode != null || file.scheme == "file" ||
        (file.scheme == "trash" && file.path != "/") ||
        runCatching { FsRegistry.of(file) is UnixMetadataSource }.getOrDefault(false)

    internal fun unixSection(ctx: Context, file: XFile, attributes: UnixMetadata?): Section {
        val rows = buildList {
            val mode = attributes?.mode ?: file.unixMode
            add(s(ctx, R.string.info_permissions) to if (mode != null)
                "${UnixPermissions.symbolic(mode)} (${UnixPermissions.octal(mode)})"
                else s(ctx, R.string.info_unavailable))
            if (attributes != null) {
                add(s(ctx, R.string.info_uid) to attributes.uid.toString())
                add(s(ctx, R.string.info_gid) to attributes.gid.toString())
                if (attributes.accessed > 0) add(s(ctx, R.string.info_accessed) to Format.time(attributes.accessed, ctx))
                attributes.changed?.takeIf { it > 0 }?.let { add(s(ctx, R.string.info_changed) to Format.time(it, ctx)) }
                attributes.selinuxContext?.let { add(s(ctx, R.string.info_selinux_context) to it) }
            }
        }
        return Section(s(ctx, R.string.info_section_unix), rows,
            unixEdits = attributes?.let { unixEdits(file, it) }.orEmpty())
    }

    internal fun unixEdits(file: XFile, attributes: UnixMetadata): Map<UnixField, Long> {
        val type = attributes.mode and 0xF000
        if (file.isSymbolicLink || (type != 0x8000 && type != 0x4000)) return emptyMap()
        val fs = FsRegistry.of(file)
        val local = fs as? LocalFileSystem
        val sftp = fs is SftpFileSystem
        val permissions = sftp || local?.supportsPermissionEdit(file, attributes.uid == android.os.Process.myUid().toLong()) == true
        val ownership = sftp || local?.supportsOwnershipEdit(file) == true
        if (!permissions && !ownership) return emptyMap()
        if (local != null && UnixFiles.isReadOnlyMount(file.path)) return emptyMap()
        return buildMap {
            if (permissions) {
                put(UnixField.PERMISSIONS, attributes.mode.toLong())
            }
            if (ownership) {
                put(UnixField.UID, attributes.uid)
                put(UnixField.GID, attributes.gid)
            }
        }
    }

    /**
     * Recursive stats rows for a directory (appended at the end of the "Basic" section):
     * total file / directory count + total size.
     * Data is fed incrementally by `PaneViewModel`'s background scan
     * ([com.twig.app.ui.DirStat]), so we don't compute it here in [load] — that runs once,
     * whereas these two rows must update live with scan progress.
     */
    fun dirStatRows(ctx: Context, stat: com.twig.app.ui.DirStat): List<Pair<String, String>> = if (stat.failed)
        listOf("" to s(ctx, R.string.index_read_failed)) else listOf(
        s(ctx, R.string.info_contains_all) to
            s(ctx, R.string.info_contains_value, stat.dirs, stat.files),
        s(ctx, if (stat.incomplete) R.string.index_known_bytes else R.string.info_total_size) to
            s(ctx, R.string.info_size_value, Format.size(stat.bytes), "%,d".format(stat.bytes)),
    )

    // ---- Image EXIF ----

    /**
     * Read the file head (at most [IMAGE_HEAD_CAP]; for files smaller than that, the whole file).
     *
     * ★ EXIF **must** be parsed from in-memory bytes; the network stream cannot be passed
     * straight to [ExifInterface]: when it decodes the APP1 segment, it does
     * `if (in.read(bytes) != length) throw IOException("Invalid exif")` — a single read.
     * And `BufferedInputStream.read(b,off,len)`'s fill loop returns early when
     * `in.available() <= 0`: a local `FileInputStream` fills in one go, but SMB/SFTP/WebDAV
     * socket streams return a partial read → length mismatches → the exception is swallowed
     * inside `loadAttributes` → properties are empty. The symptom is "no EXIF on server-side
     * images". `ByteArrayInputStream.available()` always equals the remaining bytes, so it
     * always fills.
     * Width / height decoding reuses those same bytes. The head is normally enough for the
     * SOF, but MIUI camera photos pack ~0.7 MB of APP4 segments ahead of it — for those the
     * read grows on the same stream ([jpegNeedsMore]), up to [IMAGE_HEAD_MAX].
     */
    private fun imageHead(file: XFile): ByteArray {
        val cap = if (file.size in 1 until IMAGE_HEAD_CAP.toLong()) file.size.toInt() else IMAGE_HEAD_CAP
        return FsRegistry.of(file).openInput(file).use { ins ->
            var buf = readFully(ins, ByteArray(cap), 0)
            // MIUI camera photos carry ~0.7 MB of APP4 segments before the SOF, so the 256 KB
            // head never reaches the dimensions. Extend the read on the **same stream** only
            // when the marker scan proves the SOF is still ahead — ordinary images never
            // trigger the second read.
            if (isJpeg(buf) && jpegNeedsMore(buf) && file.size > buf.size) {
                val max = minOf(file.size.toInt(), IMAGE_HEAD_MAX)
                val grown = ByteArray(max)
                System.arraycopy(buf, 0, grown, 0, buf.size) // keep the head already read
                buf = readFully(ins, grown, buf.size)
            }
            buf
        }
    }

    private fun isJpeg(buf: ByteArray): Boolean =
        buf.size > 1 && buf[0] == 0xFF.toByte() && buf[1] == 0xD8.toByte()

    /**
     * True when a JPEG's marker scan ran past the buffer without reaching a SOF or the SOS:
     * the segments simply continue, so more head bytes would find the dimensions.
     */
    private fun jpegNeedsMore(buf: ByteArray): Boolean {
        var i = 2
        while (i + 4 <= buf.size) {
            if (buf[i] != 0xFF.toByte()) return false // broken stream, more data would not help
            val marker = buf[i + 1].toInt() and 0xFF
            if (marker == 0xFF) { i++; continue } // fill bytes
            if (marker == 0xD8 || marker == 0x01 || marker in 0xD0..0xD7) { i += 2; continue }
            val len = ((buf[i + 2].toInt() and 0xFF) shl 8) or (buf[i + 3].toInt() and 0xFF)
            if (len < 2) return false
            if (marker == 0xC0 || marker == 0xC1 || marker == 0xC2) return false // SOF reached
            if (marker == 0xDA) return false // SOS: scan data begins, nothing useful ahead
            if (i + 2 + len > buf.size) return true // segment runs past the buffer
            i += 2 + len
        }
        return true
    }

    /** Fills [buf] sequentially from [from]; short reads (EOF) trim the result. */
    private fun readFully(ins: java.io.InputStream, buf: ByteArray, from: Int): ByteArray {
        var off = from
        while (off < buf.size) {
            val n = ins.read(buf, off, buf.size - off)
            if (n < 0) break
            off += n
        }
        return if (off == buf.size) buf else buf.copyOf(off)
    }

    /** EXIF (APP1 single-segment limit 64KB) + JPEG SOF all fit within this; for files smaller than the cap, the read returns the whole file. */
    private const val IMAGE_HEAD_CAP = 256 * 1024

    /** MIUI-style heads pack hundreds of KB of APP segments ahead of the SOF; extend up to this. */
    private const val IMAGE_HEAD_MAX = 2 * 1024 * 1024

    private const val EXIF_LOG_TAG = "TwigExif"

    private fun exif(ctx: Context, file: XFile): Section? {
        val head = runCatching { imageHead(file) }.getOrNull() ?: return null
        val rows = ArrayList<Pair<String, String>>()
        // The photo-inspector field set: everything the file carries is shown, the rest "-" —
        // a fixed grid beats rows that appear and disappear shot to shot.
        fun add(label: String, value: String?) {
            rows += label to (value ?: "-")
        }
        var imgW = 0
        var imgH = 0
        runCatching {
            val opt = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(head, 0, head.size, opt)
            imgW = opt.outWidth
            imgH = opt.outHeight
        }.onFailure {
            android.util.Log.w(EXIF_LOG_TAG, "exif ${file.name}: bounds decode failed", it)
        }
        runCatching {
            val ex = ExifInterface(ByteArrayInputStream(head))
            fun tag(t: String) = ex.getAttribute(t)?.takeIf { it.isNotBlank() }
            fun rational(t: String): Double? =
                ex.getAttributeDouble(t, Double.NaN).takeUnless { it.isNaN() }
            tag(TAG_DATETIME)?.let { add(s(ctx, R.string.info_modified), exifTime(it)) }
            val (dpiX, dpiY, depth, parserW, parserH) = imageResolution(head)
            // BitmapFactory doesn't know every format we parse ourselves (HEIC/AVIF on some
            // builds); the head parser saw the SOF/IHDR dimensions too, use them as fallback.
            if (imgW <= 0 && parserW > 0) {
                imgW = parserW
                imgH = parserH
            }
            if (imgW > 0) rows += s(ctx, R.string.info_dimensions) to "$imgW × $imgH"
            android.util.Log.d(EXIF_LOG_TAG,
                "exif ${file.name}: bitmap ${imgW}x$imgH parser ${parserW}x$parserH bytes=${head.size}")
            add(s(ctx, R.string.info_dpi_x), dpiX?.let { decimal(it) })
            add(s(ctx, R.string.info_dpi_y), dpiY?.let { decimal(it) })
            add(s(ctx, R.string.info_bit_depth), depth?.toString())
            (tag(TAG_DATETIME_ORIGINAL) ?: tag(TAG_DATETIME))
                ?.let { add(s(ctx, R.string.info_taken_at), exifTime(it)) }
            add(s(ctx, R.string.info_make), tag(TAG_MAKE))
            add(s(ctx, R.string.info_model), tag(TAG_MODEL))
            add(s(ctx, R.string.info_lens), tag(TAG_LENS_MODEL))
            add(s(ctx, R.string.info_focal), tag(TAG_FOCAL_LENGTH)?.toDoubleOrNull()?.let { "%.1f mm".format(it) })
            add(s(ctx, R.string.info_aperture), tag(TAG_F_NUMBER)?.let { "f/$it" })
            add(s(ctx, R.string.info_max_aperture), rational(TAG_MAX_APERTURE_VALUE)?.let { "f/%.1f".format(it) })
            add(s(ctx, R.string.info_shutter), tag(TAG_EXPOSURE_TIME)?.toDoubleOrNull()?.let { t ->
                if (t >= 1) "${t}s" else "1/${Math.round(1 / t)}s"
            })
            add(s(ctx, R.string.info_exposure_bias), rational(TAG_EXPOSURE_BIAS_VALUE)?.let { "%+.1f EV".format(it) })
            add(s(ctx, R.string.info_iso), tag(TAG_ISO_SPEED_RATINGS))
            add(s(ctx, R.string.info_35mm), tag(TAG_FOCAL_LENGTH_IN_35MM_FILM)?.let { "${it}mm" })
            add(s(ctx, R.string.info_white_balance), when (ex.getAttributeInt(TAG_WHITE_BALANCE, -1)) {
                0 -> ctx.getString(R.string.info_wb_auto)
                1 -> ctx.getString(R.string.info_wb_manual)
                else -> null
            })
            add(s(ctx, R.string.info_flash), when {
                ex.getAttributeInt(TAG_FLASH, -1) < 0 -> null
                ex.getAttributeInt(TAG_FLASH, -1) and 0x1 != 0 -> ctx.getString(R.string.info_flash_fired)
                else -> ctx.getString(R.string.info_flash_off)
            })
            add(s(ctx, R.string.info_exposure_mode), when (ex.getAttributeInt(TAG_EXPOSURE_MODE, -1)) {
                0 -> ctx.getString(R.string.info_wb_auto)
                1 -> ctx.getString(R.string.info_wb_manual)
                2 -> ctx.getString(R.string.info_bracket)
                else -> null
            })
            add(s(ctx, R.string.info_color_space), when (ex.getAttributeInt(TAG_COLOR_SPACE, -1)) {
                1 -> "sRGB"
                0xFFFF -> ctx.getString(R.string.info_uncalibrated)
                else -> null
            })
            // EXIF orientation 5–8 (rotate 90/270, with or without mirror) store the pixels
            // sideways: the displayed picture is portrait and the ratio swaps.
            val orientation = ex.getAttributeInt(TAG_ORIENTATION, 0)
            val portrait = orientation in 5..8
            android.util.Log.d(EXIF_LOG_TAG, "exif ${file.name}: orientation=$orientation portrait=$portrait")
            add(s(ctx, R.string.info_image_aspect),
                if (imgW > 0 && imgH > 0) aspect(if (portrait) imgH else imgW, if (portrait) imgW else imgH) else null)
            add(s(ctx, R.string.info_rotation), when {
                portrait -> ctx.getString(R.string.info_orientation_portrait)
                orientation != 0 -> ctx.getString(R.string.info_orientation_landscape)
                else -> null
            })
            add(s(ctx, R.string.info_digital_zoom), rational(TAG_DIGITAL_ZOOM_RATIO)?.takeIf { it > 0 }?.let { "%.1fx".format(it) })
            val ll = FloatArray(2)
            if (ex.getLatLong(ll)) {
                add(s(ctx, R.string.info_lat), "%.6f".format(ll[0]))
                add(s(ctx, R.string.info_lon), "%.6f".format(ll[1]))
            } else {
                add(s(ctx, R.string.info_lat), null)
                add(s(ctx, R.string.info_lon), null)
            }
            val altitude = rational(TAG_GPS_ALTITUDE)
            val belowSea = tag(TAG_GPS_ALTITUDE_REF) == "1"
            add(s(ctx, R.string.info_altitude), altitude?.let { "%.1f m".format(if (belowSea) -it else it) })
            val gpsDate = tag(TAG_GPS_DATESTAMP)
            if (gpsDate != null) {
                add(s(ctx, R.string.info_gps_date), exifTime(gpsDate) +
                    (tag(TAG_GPS_TIMESTAMP)?.take(8)?.let { " $it" } ?: ""))
            } else {
                add(s(ctx, R.string.info_gps_date), null)
            }
        }.onFailure {
            android.util.Log.w(EXIF_LOG_TAG, "exif ${file.name}: EXIF parse failed", it)
        }
        return if (rows.isEmpty()) null else Section(s(ctx, R.string.info_section_image), rows)
    }

    /** EXIF datetimes read "2026:11:19 17:47:00"; the date part is shown with dashes. */
    private fun exifTime(v: String): String =
        if (v.length >= 10) v.substring(0, 10).replace(':', '-') + v.substring(10) else v

    /**
     * Display aspect ratio: a small integer pair when it reduces cleanly ("16:9"), a decimal
     * when it doesn't ("1.78:1" — 1366×768 reduces to 683:384, which is unreadable).
     */
    private fun aspect(w: Int, h: Int): String {
        if (w <= 0 || h <= 0) return "-"
        var a = w
        var b = h
        while (b != 0) {
            val t = a % b
            a = b
            b = t
        }
        val g = if (a == 0) 1 else a
        val x = w / g
        val y = h / g
        return if (x <= 64 && y <= 64) "$x:$y" else "%.2f:1".format(w.toDouble() / h)
    }

    /** Integers without a decimal point, the rest one decimal ("72", "299.9"). */
    private fun decimal(v: Double): String =
        if (v == Math.floor(v) && !v.isInfinite()) v.toLong().toString() else "%.1f".format(v)

    /** JPEG SOF0/1/2 carry the dimensions; DHT/JPG/DAC markers share the 0xC0..0xCF range without being SOF. */
    private val JPEG_SOF_MARKERS = setOf(0xC0, 0xC1, 0xC2, 0xC3, 0xC5, 0xC6, 0xC7, 0xC9, 0xCA, 0xCB, 0xCD, 0xCE, 0xCF)

    private data class HeadResolution(
        val dpiX: Double?,
        val dpiY: Double?,
        val depth: Int?,
        val width: Int,
        val height: Int,
    )

    /**
     * DPI (JPEG APP0 JFIF density / PNG pHYs), the PNG bit depth and the pixel dimensions —
     * the platform's bitmap APIs don't expose them all, but the head [imageHead] already
     * holds the JFIF header, the SOF and the IHDR/pHYs chunks.
     */
    private fun imageResolution(head: ByteArray): HeadResolution {
        if (head.size > 1 && head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte()) {
            // JPEG: JFIF APP0 carries the density; the depth is always 8 (baseline/progressive).
            var dpiX: Double? = null
            var dpiY: Double? = null
            var width = 0
            var height = 0
            var i = 2
            while (i + 4 <= head.size) {
                if (head[i] != 0xFF.toByte()) break
                val marker = head[i + 1].toInt() and 0xFF
                if (marker == 0xFF) { i++; continue } // fill bytes
                if (marker == 0xD8 || marker == 0x01 || marker in 0xD0..0xD7) { i += 2; continue }
                val len = ((head[i + 2].toInt() and 0xFF) shl 8) or (head[i + 3].toInt() and 0xFF)
                if (len < 2 || i + 2 + len > head.size) break
                if (marker == 0xDA) break // start of scan; nothing useful ahead
                if (marker == 0xE0 && dpiX == null && i + 16 <= head.size &&
                    head[i + 4] == 'J'.code.toByte() && head[i + 5] == 'F'.code.toByte() &&
                    head[i + 6] == 'I'.code.toByte() && head[i + 7] == 'F'.code.toByte() &&
                    head[i + 8] == 0.toByte()) {
                    val units = head[i + 11].toInt() and 0xFF
                    val x = ((head[i + 12].toInt() and 0xFF) shl 8) or (head[i + 13].toInt() and 0xFF)
                    val y = ((head[i + 14].toInt() and 0xFF) shl 8) or (head[i + 15].toInt() and 0xFF)
                    if (x > 0 && y > 0) when (units) {
                        1 -> { dpiX = x.toDouble(); dpiY = y.toDouble() }
                        2 -> { dpiX = x * 2.54; dpiY = y * 2.54 } // dots per cm
                    } // units 0 = aspect ratio only, no physical density
                }
                if (marker in JPEG_SOF_MARKERS && width == 0 && i + 9 <= head.size) {
                    // SOF: precision(1) height(2) width(2)
                    height = ((head[i + 5].toInt() and 0xFF) shl 8) or (head[i + 6].toInt() and 0xFF)
                    width = ((head[i + 7].toInt() and 0xFF) shl 8) or (head[i + 8].toInt() and 0xFF)
                }
                if (dpiX != null && width > 0) break
                i += 2 + len
            }
            return HeadResolution(dpiX, dpiY, 8, width, height)
        }
        if (head.size > 7 && head[0] == 0x89.toByte() && head[1] == 'P'.code.toByte() &&
            head[2] == 'N'.code.toByte() && head[3] == 'G'.code.toByte()) {
            var bitDepth: Int? = null
            var width = 0
            var height = 0
            var dpiX: Double? = null
            var dpiY: Double? = null
            var p = 8
            while (p + 8 <= head.size) {
                val len = ((head[p].toInt() and 0xFF) shl 24) or ((head[p + 1].toInt() and 0xFF) shl 16) or
                    ((head[p + 2].toInt() and 0xFF) shl 8) or (head[p + 3].toInt() and 0xFF)
                if (len < 0 || p + 12 + len > head.size) break
                when (String(head, p + 4, 4, Charsets.US_ASCII)) {
                    "IHDR" -> if (p + 21 <= head.size) {
                        // IHDR data: width(4) height(4) bit depth(1)
                        width = u32(head, p + 8)
                        height = u32(head, p + 12)
                        bitDepth = head[p + 16].toInt() and 0xFF
                    }
                    "pHYs" -> if (p + 17 <= head.size) {
                        val x = pixelsPerMeter(head, p + 8)
                        val y = pixelsPerMeter(head, p + 12)
                        if ((head[p + 16].toInt() and 0xFF) == 1 && x > 0 && y > 0) {
                            dpiX = x * 0.0254
                            dpiY = y * 0.0254
                        }
                    }
                    "IDAT", "IEND" -> break
                }
                p += 12 + len
            }
            return HeadResolution(dpiX, dpiY, bitDepth, width, height)
        }
        return HeadResolution(null, null, null, 0, 0)
    }

    private fun u32(head: ByteArray, at: Int): Int =
        (((head[at].toInt() and 0xFF) shl 24) or ((head[at + 1].toInt() and 0xFF) shl 16) or
            ((head[at + 2].toInt() and 0xFF) shl 8) or (head[at + 3].toInt() and 0xFF)).let { if (it < 0) -it else it }

    private fun pixelsPerMeter(head: ByteArray, at: Int): Int {
        if (at + 4 > head.size) return 0
        val v = ((head[at].toInt() and 0xFF) shl 24) or ((head[at + 1].toInt() and 0xFF) shl 16) or
            ((head[at + 2].toInt() and 0xFF) shl 8) or (head[at + 3].toInt() and 0xFF)
        return if (v < 0) -v else v
    }

    // ---- Audio & Video ----

    private fun media(ctx: Context, file: XFile): Section? {
        val rows = java.util.concurrent.CopyOnWriteArrayList<Pair<String, String>>()
        val probe = MediaProbe()
        probe.run { readMedia(ctx, file, probe, rows) }
        return if (rows.isEmpty()) null else Section(s(ctx, R.string.info_section_media), rows.toList())
    }

    private fun readMedia(ctx: Context, file: XFile, probe: MediaProbe, rows: MutableList<Pair<String, String>>) {
        // Track details (codec / audio track / subtitle) enumerated via the ExoPlayer parser
        // already in the app — much fuller than MediaMetadataRetriever (MKV subtitle tracks,
        // DTS/TrueHD and other system-unknown tracks are also listed)
        val tracks = mediaTracks(ctx, file, probe)
        rows += tracks
        var summaryEnd = tracks.count { it.first == s(ctx, R.string.info_duration) }
        fun summary(id: Int, value: String) {
            val key = s(ctx, id)
            if (rows.none { it.first == key }) rows.add(summaryEnd++, key to value)
        }
        val mmr = MediaMetadataRetriever()
        try {
            // Avoid StreamProvider: its proxy FD has no per-probe read limit and may materialize a whole archive entry.
            probe.open(file).use { source ->
                val data = object : MediaDataSource() {
                    override fun getSize() = source.length()
                    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int) =
                        source.readAt(position, buffer, offset, size)
                    override fun close() = Unit // owned by use{}
                }
                mmr.setDataSource(data)
                fun k(key: Int) = mmr.extractMetadata(key)?.takeIf { it.isNotBlank() }
                k(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                    ?.let { summary(R.string.info_duration, duration(it)) }
                k(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull()?.let { bps ->
                    summary(R.string.info_bitrate, if (bps >= 1_000_000) {
                        "%.1f Mbps".format(bps / 1_000_000.0)
                    } else "${bps / 1000} kbps")
                }
                k(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)?.let { summary(R.string.info_container, it) }
                // Video geometry: the aspect ratio always; orientation as words — 90/270 means
                // the pixels are stored rotated and the picture is portrait.
                val w = k(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
                val h = k(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
                val rotation = k(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                val portrait = rotation == 90 || rotation == 270
                if (w != null && h != null && w > 0 && h > 0) {
                    summary(R.string.info_aspect, aspect(if (portrait) h else w, if (portrait) w else h))
                }
                if (tracks.none { it.first != s(ctx, R.string.info_duration) }) { // fall back when track enumeration fails
                    if (w != null && h != null) summary(R.string.info_resolution, "$w × $h")
                    if (Build.VERSION.SDK_INT >= 31) {
                        k(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)
                            ?.let { summary(R.string.info_samplerate, "$it Hz") }
                    }
                }
                k(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                    ?.let {
                        summary(R.string.info_rotation, ctx.getString(
                            if (portrait) R.string.info_orientation_portrait else R.string.info_orientation_landscape))
                    }
                k(MediaMetadataRetriever.METADATA_KEY_TITLE)?.let { rows += s(ctx, R.string.info_title) to it }
                k(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.let { rows += s(ctx, R.string.info_artist) to it }
                k(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.let { rows += s(ctx, R.string.info_album) to it }
                trackNumber(
                    com.twig.app.ui.MusicTrackSort.tagNumber(k(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER)),
                    com.twig.app.ui.MusicTrackSort.tagNumber(k(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)),
                )?.let { rows += s(ctx, R.string.info_track_number) to it }
            }
        } catch (e: Exception) {
            // Keep tracks for containers the system can't parse (e.g. some MKV).
        } finally {
            runCatching { mmr.release() }
        }
    }

    /**
     * Media details returned directly by the source ([MediaInfoSource]); the row layout
     * matches [media] — the user shouldn't be able to infer "this used a different path"
     * just from the properties card looking different.
     *
     * No network request is made (the data is already in the listing response), so the
     * properties card for remote files opens **instantly**; the `MediaMetadataRetriever`
     * path actually has to read the file bytes.
     */
    private fun remoteMedia(ctx: Context, d: MediaDetails): Section? {
        val rows = ArrayList<Pair<String, String>>()
        if (d.durationMs > 0) rows += s(ctx, R.string.info_duration) to duration(d.durationMs)
        if (d.bitrate > 0) rows += s(ctx, R.string.info_bitrate) to bitrate(d.bitrate)
        if (d.container.isNotEmpty()) rows += s(ctx, R.string.info_container) to d.container
        // Photos have no video stream, dimensions are at the top level; MediaDetails provides both uniformly
        if (d.width > 0 && d.height > 0) {
            rows += s(ctx, R.string.info_resolution) to "${d.width} × ${d.height}"
        }
        fun describe(st: MediaStream): String = buildList {
            // The server-assembled phrase (e.g. "1080p H264", "English DTS-HD MA 5.1") is most
            // complete; prefer it
            st.title.takeIf { it.isNotBlank() }?.let { add(it) }
                ?: st.codec.takeIf { it.isNotBlank() }?.let { add(it.uppercase()) }
            st.language.takeIf { it.isNotBlank() && it != "und" && st.title.isBlank() }?.let { add("[$it]") }
            if (st.kind == MediaStream.Kind.VIDEO && st.frameRate > 0) add("%.3g fps".format(st.frameRate))
            if (st.kind == MediaStream.Kind.AUDIO && st.channels > 0) add(channels(ctx, st.channels))
            if (st.bitrate > 0) add(bitrate(st.bitrate))
        }.joinToString(" ")
        fun put(nameRes: Int, kind: MediaStream.Kind) {
            val list = d.streams.filter { it.kind == kind }
            list.forEachIndexed { i, st ->
                val name = s(ctx, nameRes).let { if (list.size > 1) "$it ${i + 1}" else it }
                rows += name to describe(st)
            }
        }
        put(R.string.info_track_video, MediaStream.Kind.VIDEO)
        put(R.string.info_track_audio, MediaStream.Kind.AUDIO)
        put(R.string.info_track_subtitle, MediaStream.Kind.SUBTITLE)
        trackNumber(d.discNumber, d.trackNumber)?.let { rows += s(ctx, R.string.info_track_number) to it }
        return if (rows.isEmpty()) null else Section(s(ctx, R.string.info_section_media), rows)
    }

    private fun trackNumber(disc: Int, track: Int): String? = when {
        track <= 0 -> null
        disc > 0 -> "$disc - $track"
        else -> track.toString()
    }

    private fun bitrate(bps: Long): String =
        if (bps >= 1_000_000) "%.1f Mbps".format(bps / 1_000_000.0) else "${bps / 1000} kbps"

    /** Enumerate video/audio/subtitle tracks using ExoPlayer's MetadataRetriever (zero new dependencies). */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun mediaTracks(ctx: Context, file: XFile, probe: MediaProbe): List<Pair<String, String>> = runCatching {
        val factory = androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(
            androidx.media3.datasource.DataSource.Factory { com.twig.app.ui.LazyRandomDataSource { probe.open(file) } },
            // Properties only need headers, not the seek index (which may be missing or damaged).
            androidx.media3.extractor.DefaultExtractorsFactory().setMatroskaExtractorFlags(
                androidx.media3.extractor.mkv.MatroskaExtractor.FLAG_DISABLE_SEEK_FOR_CUES),
        )
        val retriever = androidx.media3.exoplayer.MetadataRetriever.Builder(ctx,
            androidx.media3.common.MediaItem.fromUri("twig:///media.${OpenFiles.typeExt(file)}"))
            .setMediaSourceFactory(factory).build()
        try {
            val tracksFuture = retriever.retrieveTrackGroups()
            val durationFuture = retriever.retrieveDurationUs()
            val tga = tracksFuture.get(probe.remainingMs(), java.util.concurrent.TimeUnit.MILLISECONDS)
            val video = ArrayList<String>()
            val audio = ArrayList<String>()
            val subs = ArrayList<String>()
            for (i in 0 until tga.length) {
                val f = tga.get(i).getFormat(0)
                val mime = f.sampleMimeType ?: continue
                val lang = f.language?.takeIf { it.isNotBlank() && it != "und" }?.let { "[$it]" }
                val label = f.label?.takeIf { it.isNotBlank() }
                when {
                    mime.startsWith("video/") -> video += buildList {
                        add(codecName(mime))
                        f.codecs?.let { add("($it)") }
                        if (f.width > 0 && f.height > 0) add("${f.width}×${f.height}")
                        if (f.frameRate > 0) add("%.4g fps".format(f.frameRate))
                    }.joinToString(" ")
                    mime.startsWith("audio/") -> audio += buildList {
                        add(codecName(mime))
                        if (f.channelCount > 0) add(channels(ctx, f.channelCount))
                        if (f.sampleRate > 0) add("${f.sampleRate} Hz")
                        lang?.let { add(it) }
                        label?.let { add(it) }
                    }.joinToString(" ")
                    SUB_MIME.containsKey(mime) || mime.startsWith("text/") -> subs += buildList {
                        add(codecName(mime))
                        lang?.let { add(it) }
                        label?.let { add(it) }
                    }.joinToString(" ")
                    // Other application/* (id3/emsg etc. container metadata tracks) are not displayed
                }
            }
            val rows = ArrayList<Pair<String, String>>()
            runCatching { durationFuture.get(probe.remainingMs(), java.util.concurrent.TimeUnit.MILLISECONDS) }
                .getOrNull()?.takeIf { it > 0 }?.let { rows += s(ctx, R.string.info_duration) to duration(it / 1000) }
            fun put(name: String, list: List<String>) = list.forEachIndexed { i, v ->
                rows += (if (list.size > 1) "$name ${i + 1}" else name) to v
            }
            put(s(ctx, R.string.info_track_video), video)
            put(s(ctx, R.string.info_track_audio), audio)
            put(s(ctx, R.string.info_track_subtitle), subs)
            rows
        } finally {
            retriever.close() // also cancels preparation on failure/timeout
        }
    }.getOrDefault(emptyList())

    private val SUB_MIME = mapOf(
        "application/x-subrip" to "SRT",
        "text/x-ssa" to "ASS/SSA",
        "text/vtt" to "WebVTT",
        "application/ttml+xml" to "TTML",
        "application/pgs" to "PGS",
        "application/vobsub" to "VobSub",
        "application/dvbsubs" to "DVB",
        "application/cea-608" to "CEA-608",
        "application/cea-708" to "CEA-708",
    )

    private val CODEC_NAME = mapOf(
        "video/avc" to "H.264",
        "video/hevc" to "H.265",
        "video/x-vnd.on2.vp8" to "VP8",
        "video/x-vnd.on2.vp9" to "VP9",
        "video/av01" to "AV1",
        "video/mpeg2" to "MPEG-2",
        "video/mp4v-es" to "MPEG-4",
        "video/3gpp" to "H.263",
        "video/dolby-vision" to "Dolby Vision",
        "audio/mp4a-latm" to "AAC",
        "audio/mpeg" to "MP3",
        "audio/mpeg-L2" to "MP2",
        "audio/ac3" to "AC-3",
        "audio/eac3" to "E-AC-3",
        "audio/eac3-joc" to "E-AC-3 JOC",
        "audio/ac4" to "AC-4",
        "audio/vnd.dts" to "DTS",
        "audio/vnd.dts.hd" to "DTS-HD",
        "audio/vnd.dts.hd;profile=lbr" to "DTS Express",
        "audio/true-hd" to "TrueHD",
        "audio/opus" to "Opus",
        "audio/vorbis" to "Vorbis",
        "audio/flac" to "FLAC",
        "audio/raw" to "PCM",
        "audio/g711-alaw" to "G.711 A-law",
        "audio/g711-mlaw" to "G.711 μ-law",
        "audio/3gpp" to "AMR-NB",
        "audio/amr-wb" to "AMR-WB",
    )

    /** Codec short name, e.g. "audio/vnd.dts" → "DTS" — the player's audio track menu uses the same map to stay consistent. */
    fun codecName(mime: String): String =
        CODEC_NAME[mime] ?: SUB_MIME[mime] ?: mime.substringAfter('/').uppercase()

    /** Channel count short form, e.g. 6 → "5.1". */
    fun channels(ctx: Context, n: Int): String = when (n) {
        1 -> s(ctx, R.string.info_channel_mono)
        2 -> s(ctx, R.string.info_channel_stereo)
        6 -> "5.1"
        7 -> "6.1"
        8 -> "7.1"
        else -> s(ctx, R.string.info_channel_n, n)
    }

    private fun duration(ms: Long): String {
        val t = ms / 1000
        val h = t / 3600; val m = (t % 3600) / 60; val s = t % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }

    // ---- Hashes (full file read, computed on demand) ----

    fun hashes(file: XFile): List<Pair<String, String>> {
        val md5 = java.security.MessageDigest.getInstance("MD5")
        val sha1 = java.security.MessageDigest.getInstance("SHA-1")
        val sha256 = java.security.MessageDigest.getInstance("SHA-256")
        val crc = java.util.zip.CRC32()
        FsRegistry.of(file).openInput(file).use { ins ->
            val buf = ByteArray(256 * 1024)
            while (true) {
                val n = ins.read(buf)
                if (n < 0) break
                md5.update(buf, 0, n)
                sha1.update(buf, 0, n)
                sha256.update(buf, 0, n)
                crc.update(buf, 0, n)
            }
        }
        fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
        return listOf(
            "CRC32" to "%08x".format(crc.value),
            "MD5" to hex(md5.digest()),
            "SHA-1" to hex(sha1.digest()),
            "SHA-256" to hex(sha256.digest()),
        )
    }

    // ---- APK (local only: read path directly, no need to materialise the whole archive) ----

    private fun apk(ctx: Context, file: XFile): Section? = runCatching {
        val path = file.path
        val pm = ctx.packageManager
        val pi = pm.getPackageArchiveInfo(path, AppDetails.packageFlags()) ?: return null
        val ai = pi.applicationInfo ?: return null
        ai.sourceDir = path
        ai.publicSourceDir = path
        val rows = ArrayList<Pair<String, String>>()
        rows += s(ctx, R.string.info_app_name) to pm.getApplicationLabel(ai).toString()
        rows += s(ctx, R.string.info_package) to pi.packageName
        @Suppress("DEPRECATION")
        val vc = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()
        rows += s(ctx, R.string.info_version) to "${pi.versionName ?: "?"}($vc)"
        rows += "SDK" to "min ${ai.minSdkVersion} / target ${ai.targetSdkVersion}"
        rows += s(ctx, R.string.info_installed) to (
            runCatching { pm.getPackageInfo(pi.packageName, 0) }.getOrNull()
                ?.let { s(ctx, R.string.info_installed_yes, it.versionName ?: "?") }
                ?: s(ctx, R.string.info_no)
            )
        Section(s(ctx, R.string.info_section_app), rows, appGroups(ctx, pi, installed = false))
    }.getOrNull()

    /**
     * Info for an installed app (used only by "Apps" tree entries). Unlike [apk], the app here
     * **is already installed**, so all fields come from PackageManager's metadata without
     * reading a single byte of the apk — split apps also get the split count and total size
     * for free (they are exactly the files that get bundled into XAPK when copying out).
     */
    private fun installedApp(ctx: Context, file: XFile): Section? = runCatching {
        val fs = runCatching { FsRegistry.of(file) }.getOrNull() as? AppsFileSystem ?: return null
        val pkg = fs.packageOf(file) ?: return null
        val pm = ctx.packageManager
        val pi = pm.getPackageInfo(pkg, AppDetails.packageFlags())
        val ai = pi.applicationInfo ?: return null
        val rows = ArrayList<Pair<String, String>>()
        rows += s(ctx, R.string.info_app_name) to pm.getApplicationLabel(ai).toString()
        rows += s(ctx, R.string.info_package) to pkg
        @Suppress("DEPRECATION")
        val vc = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()
        rows += s(ctx, R.string.info_version) to "${pi.versionName ?: "?"}($vc)"
        rows += "SDK" to "min ${ai.minSdkVersion} / target ${ai.targetSdkVersion}"
        rows += s(ctx, R.string.info_type) to s(
            ctx,
            if (ai.flags and ApplicationInfo.FLAG_SYSTEM != 0) R.string.info_app_system
            else R.string.info_app_user,
        )
        rows += s(ctx, R.string.info_install_time) to Format.time(pi.firstInstallTime, ctx)
        if (pi.lastUpdateTime != pi.firstInstallTime) {
            rows += s(ctx, R.string.info_update_time) to Format.time(pi.lastUpdateTime, ctx)
        }
        val splits = ai.splitSourceDirs?.size ?: 0
        if (splits > 0) rows += s(ctx, R.string.info_splits) to s(ctx, R.string.info_splits_value, splits)
        rows += s(ctx, R.string.info_apk_path) to (ai.sourceDir ?: "?")
        rows += s(ctx, R.string.info_data_dir) to (ai.dataDir ?: "?")
        Section(s(ctx, R.string.info_section_app), rows, appGroups(ctx, pi, installed = true))
    }.getOrNull()

    private fun appGroups(ctx: Context, info: android.content.pm.PackageInfo, installed: Boolean) =
        runCatching { AppDetails.load(ctx, info, installed) }.getOrElse {
            listOf(AppDetails.Group(AppDetails.Kind.SIGNATURE, emptyList(), s(ctx, R.string.info_app_details_unavailable)))
        }

}
