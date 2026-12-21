package com.cjy.gallery.data

import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext

/**
 * Broad file discovery: download dirs + SAF folders + format sniffing.
 * MediaStore misses many Thunder/Baidu downloads; this scanner finds them.
 */
object FormatSupport {
    val videoExts = setOf(
        "mp4", "mkv", "avi", "mov", "webm", "ts", "m2ts", "flv", "wmv",
        "rmvb", "3gp", "mpg", "mpeg", "vob", "asf", "f4v", "m4v", "m3u8",
        "ogv", "mts", "divx", "3g2", "mxf", "m2v", "m1v", "rm", "tod",
        "mod", "wtv", "evo", "ogx", "mpd"
    )
    val imageExts = setOf(
        "jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "avif",
        "bmp", "tiff", "tif", "dng",
        "jxl", "heics", "heifs", "cr2", "nef", "arw", "orf", "rw2",
        "svg", "ico", "hdr"
    )
    /** Camera RAW formats: preview comes from the embedded JPEG. */
    val rawImageExts = setOf("dng", "cr2", "nef", "arw", "orf", "rw2")
    /**
     * Image formats BitmapFactory can bounds-decode. A file with one
     * of these extensions that fails bounds decode is corrupt or a
     * placeholder (other apps' cache stubs) — never index it, or it
     * becomes an eternal gray tile (2026-12-17 field report: 50-byte
     * ".jpg" stubs in Pictures/.gs topped the timeline).
     */
    val bitmapFactoryExts = setOf(
        "jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif",
        "avif", "heics", "heifs"
    )
    /** Extensions that are definitely not media — skip without sniffing. */
    val knownNonMediaExts = setOf(
        "apk", "zip", "rar", "7z", "tar", "gz", "bz2", "xz", "pdf", "doc",
        "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md", "json", "xml",
        "html", "htm", "css", "js", "ts", "db", "sqlite", "log", "tmp",
        "part", "crdownload", "download", "torrent", "exe", "dll", "so",
        "dex", "odex", "oat", "vdex", "art", "bin", "dat", "cache", "bak",
        "mp3", "aac", "ogg", "flac", "wav", "m4a", "opus", "amr", "mid",
        "srt", "ass", "ssa", "vtt", "lrc", "ttf", "otf", "woff", "woff2",
        // Game/engine resource files. An unpacked game data dir
        // (e.g. KingdomRush .plist/.atlas/.skel) flooded organize
        // mode with unrenderable tiles (2026-12-21 field report:
        // 2,256 such files; XML-based .plist/.fnt sniffed as svg).
        // No image/video format uses these extensions, so skipping
        // them cannot hurt real media.
        "plist", "atlas", "skel", "pvr", "ccz", "fnt", "tmx", "tsx",
        "unity3d", "assetbundle", "bundle", "pak", "obb", "wad", "bsp",
        "res"
    )
    /** Containers ExoPlayer (Media3) has extractors for. */
    val exoPlayableVideoExts = setOf(
        "mp4", "mkv", "mov", "webm", "ts", "m2ts", "3gp", "m4v", "f4v", "m3u8", "flv", "mpd"
    )
    /**
     * Containers/codecs routed to the libmpv fallback engine: no Media3
     * extractor (AVI, ASF/WMV, RM/RMVB, MPEG-PS/VOB, Ogg, MXF, WTV) or
     * legacy codecs ExoPlayer cannot decode. Everything recognized is
     * playable now — ExoPlayer first, mpv for these.
     */
    val mpvVideoExts = setOf(
        "avi", "wmv", "asf", "rmvb", "rm", "vob", "mpg", "mpeg", "m2v",
        "m1v", "ogv", "ogx", "mts", "divx", "3g2", "mxf", "tod", "mod",
        "wtv", "evo"
    )
    /** Kept for compatibility: everything recognized plays (Exo or mpv). */
    val playableVideoExts = exoPlayableVideoExts + mpvVideoExts
    /** Formerly list-only; now playable via the mpv fallback engine. */
    val listOnlyVideoExts = emptySet<String>()

    fun extOf(name: String): String =
        name.substringAfterLast('.', "").lowercase()

    /**
     * Directory names that only ever hold other apps' caches
     * (system thumbnail stores, downloader caches, recycle bins).
     * Files under them are never user media: indexing them puts
     * hundreds of stale cache tiles into the library (2026-12-17
     * field report: 510 ".thumbnails" items, all gray cards in
     * organize mode — the system rotates those files, so rows
     * outlive their bytes). Excluded unconditionally, even when
     * the user enables hidden-folder scanning: "hidden" means
     * user-hidden albums, not machine caches.
     */
    val excludedDirNames = setOf(
        ".thumbnails", ".gs", ".droidkitcache", ".cache", ".trash",
        ".recycle", ".recyclebin", ".thumbdata", ".thumbs",
        ".preview", ".mediacache", ".video_cache", ".imagecache",
        ".image_cache", ".piccache", ".qq_pic", ".thumb_cache",
        ".thumbnail", ".thumbnails2", ".media_cache", ".vthumb",
        ".video_thumb", ".cover_cache", ".album_cache"
    )

    fun isExcludedDirName(name: String): Boolean =
        name.lowercase() in excludedDirNames

    /**
     * True when [path] (absolute file path or MediaStore
     * RELATIVE_PATH) lives under an excluded cache directory:
     * any path segment matches [excludedDirNames], or the path
     * is an app-private cache dir (Android/data/<pkg>/cache/...).
     */
    fun isExcludedPath(path: String?): Boolean {
        if (path.isNullOrEmpty()) return false
        val segments = path.split('/').filter { it.isNotEmpty() }
        if (segments.any { isExcludedDirName(it) }) return true
        val androidIdx = segments.indexOfFirst { it.equals("Android", true) }
        if (androidIdx >= 0 && segments.getOrNull(androidIdx + 1)
                ?.equals("data", true) == true
        ) {
            return segments.drop(androidIdx + 2)
                .any { it.equals("cache", true) }
        }
        return false
    }

    fun isVideoName(name: String): Boolean = extOf(name) in videoExts
    fun isImageName(name: String): Boolean = extOf(name) in imageExts

    fun isPlayableVideo(name: String): Boolean = extOf(name) in playableVideoExts

    /** True when the file should open with the libmpv fallback engine. */
    fun needsMpvFallback(name: String): Boolean = extOf(name) in mpvVideoExts

    /** Sniff container by header when extension is missing/wrong. Returns ext or null. */
    fun sniffExt(file: File): String? {
        return try {
            // 512 bytes: SVG prolog search and MPEG-TS sync-byte
            // checks need more than the first 16 bytes.
            val head = ByteArray(512)
            var n = 0
            file.inputStream().use { input ->
                while (n < head.size) {
                    val r = input.read(head, n, head.size - n)
                    if (r < 0) break
                    n += r
                }
            }
            if (n < 2) return null
            val h = head
            fun ascii(from: Int, len: Int) = String(h, from, len, Charsets.US_ASCII)
            val headText = String(h, 0, n, Charsets.US_ASCII)
            when {
                // ISO-BMFF brands: stills (HEIF/AVIF/JXL) vs video.
                ascii(4, 4) == "ftyp" -> when (ascii(8, 4)) {
                    "heic", "heix", "hevc", "hevx", "mif1", "mif2", "msf1",
                    "heim", "heis", "hevm", "hevs" -> "heic"
                    "avif", "avis" -> "avif"
                    "jxl " -> "jxl"
                    "qt  " -> "mov"
                    else -> "mp4"
                }
                // JPEG XL codestream signature FF 0A
                h[0] == 0xFF.toByte() && h[1] == 0x0A.toByte() -> "jxl"
                // TIFF / camera RAW (CR2/NEF/ARW/ORF/RW2/DNG are TIFF-based)
                (h[0] == 'I'.code.toByte() && h[1] == 'I'.code.toByte() &&
                    h[2] == 0x2A.toByte() && h[3] == 0.toByte()) ||
                    (h[0] == 'M'.code.toByte() && h[1] == 'M'.code.toByte() &&
                        h[2] == 0.toByte() && h[3] == 0x2A.toByte()) -> "tiff"
                // ICO 00 00 01 00
                h[0] == 0.toByte() && h[1] == 0.toByte() &&
                    h[2] == 1.toByte() && h[3] == 0.toByte() -> "ico"
                ascii(0, 2) == "BM" -> "bmp"
                // An XML prolog alone is not an SVG: game .plist/.fnt
                // files start with <?xml and were sniffed as svg,
                // flooding the library (2026-12-21 report). Require
                // an actual <svg tag near the top.
                ascii(0, 4) == "<svg" ||
                    (ascii(0, 5) == "<?xml" &&
                        headText.contains("<svg", ignoreCase = true)) -> "svg"
                ascii(0, 10) == "#?RADIANCE" || ascii(0, 6) == "#?RGBE" -> "hdr"
                h[0] == 0x1A.toByte() && h[1] == 0x45.toByte() &&
                    h[2] == 0xDF.toByte() && h[3] == 0xA3.toByte() -> "mkv"
                ascii(0, 4) == "RIFF" && ascii(8, 4) == "AVI " -> "avi"
                ascii(0, 3) == "FLV" -> "flv"
                // ASF header GUID 3026B275-8E66-11CF-A6D9-00AA0062CE6C
                h[0] == 0x30.toByte() && h[1] == 0x26.toByte() &&
                    h[2] == 0xB2.toByte() && h[3] == 0x75.toByte() -> "asf"
                ascii(0, 4) == ".RMF" -> "rmvb"
                // MPEG program stream pack header 00 00 01 BA
                h[0] == 0.toByte() && h[1] == 0.toByte() &&
                    h[2] == 1.toByte() && h[3] == 0xBA.toByte() -> "vob"
                ascii(0, 4) == "OggS" -> "ogv"
                // MXF run-in / partition pack key starts 06 0E 2B 34
                h[0] == 0x06.toByte() && h[1] == 0x0E.toByte() &&
                    h[2] == 0x2B.toByte() && h[3] == 0x34.toByte() -> "mxf"
                // MPEG-TS: sync byte 0x47 every 188 bytes. A lone
                // leading 0x47 ('G') is not evidence of TS.
                h[0] == 0x47.toByte() && n >= 189 &&
                    h[188] == 0x47.toByte() &&
                    (n < 377 || h[376] == 0x47.toByte()) -> "ts"
                ascii(0, 7) == "#EXTM3U" -> "m3u8"
                h[0] == 0xFF.toByte() && h[1] == 0xD8.toByte() -> "jpg"
                h[0] == 0x89.toByte() && ascii(1, 3) == "PNG" -> "png"
                ascii(0, 4) == "RIFF" && ascii(8, 4) == "WEBP" -> "webp"
                ascii(0, 3) == "GIF" -> "gif"
                else -> null
            }
        } catch (e: Exception) {
            null
        }
    }
}

data class ScannedFile(
    val file: File?,
    val uri: Uri,
    val name: String,
    val size: Long,
    val mtime: Long,
    val isVideo: Boolean,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val playable: Boolean,
    val badge: String?
)

object FileScanner {

    /** M16: raw download-dir walking only works with all-files access. */
    fun hasAllFilesAccess(): Boolean =
        android.os.Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager()

    fun downloadDirs(): List<File> {
        val root = Environment.getExternalStorageDirectory()
        val candidates = listOf(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            File(root, "Download"),
            File(root, "Xunlei"),
            File(root, "Thunder"),
            File(root, "迅雷下载"),
            File(root, "BaiduNetdisk"),
            File(root, "百度网盘"),
            File(root, "Android/data/com.xunlei.downloadprovider/files/Download"),
            File(root, "Android/data/com.baidu.netdisk/files"),
            File(root, "Android/data/com.baidu.netdisk/files/Download")
        )
        return candidates.filter { it.exists() && it.isDirectory }
    }

    /**
     * Every storage root to walk: primary external storage plus
     * secondary volumes (SD/USB) derived from the app's external dirs.
     */
    fun storageRoots(context: android.content.Context): List<File> {
        val roots = LinkedHashSet<File>()
        runCatching { roots.add(Environment.getExternalStorageDirectory()) }
        runCatching {
            context.getExternalFilesDirs(null).forEach { dir ->
                if (dir != null) {
                    // /storage/<volume>/Android/data/<pkg>/files -> /storage/<volume>
                    var f: File? = dir
                    repeat(4) { f = f?.parentFile }
                    if (f != null) roots.add(f)
                }
            }
        }
        return roots.filter { it.exists() && it.isDirectory }
    }

    /** Stats from the most recent walk (scan report). */
    @Volatile
    var lastWalkDirs: Int = 0
        private set

    @Volatile
    var lastSkippedByExt: Map<String, Int> = emptyMap()
        private set

    suspend fun scanFileDirs(
        context: Context,
        dirs: List<File>,
        index: IndexDb,
        includeHidden: Boolean = true,
        onProgress: ((dirsScanned: Int, filesFound: Int, currentDir: String) -> Unit)? = null,
        onFound: suspend (List<ScannedFile>) -> Unit
    ) = withContext(Dispatchers.IO) {
        // M16: without all-files access listFiles() silently returns
        // nothing; bail out so the UI can guide the user to grant it.
        if (!hasAllFilesAccess()) return@withContext
        // One-time-per-walk purge of cache-dir index rows written
        // before the exclusion existed.
        runCatching { index.purgeExcluded() }
        val batch = mutableListOf<ScannedFile>()
        // L7: the same file can be reached via several candidate dirs
        // (Download vs Download/ subpaths) — emit it once. Canonical
        // paths also dedupe symlinked aliases.
        val seenPaths = HashSet<String>()
        val visitedDirs = HashSet<String>()
        val skipped = HashMap<String, Int>()
        var dirsScanned = 0
        var filesFound = 0
        // M15: IndexDb writes are collected and flushed in one short
        // transaction per batch instead of one transaction per file.
        val pendingPuts = mutableListOf<IndexDb.Entry>()
        fun flushPuts() {
            if (pendingPuts.isEmpty()) return
            val db = index.writableDatabase
            db.beginTransaction()
            try {
                pendingPuts.forEach { index.put(it) }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
                pendingPuts.clear()
            }
        }
        for (dir in dirs) {
            walk(context, dir, index, batch, seenPaths, visitedDirs, pendingPuts, includeHidden, skipped,
                onDir = { d ->
                    dirsScanned++
                    onProgress?.invoke(dirsScanned, filesFound, d.absolutePath)
                },
                onFileFound = { filesFound++ }
            ) {
                if (batch.size >= 50) {
                    flushPuts()
                    val copy = batch.toList()
                    batch.clear()
                    onFound(copy)
                }
            }
        }
        flushPuts()
        if (batch.isNotEmpty()) onFound(batch.toList())
        lastWalkDirs = dirsScanned
        lastSkippedByExt = skipped
        onProgress?.invoke(dirsScanned, filesFound, "")
    }

    private suspend fun walk(
        context: Context,
        dir: File,
        index: IndexDb,
        batch: MutableList<ScannedFile>,
        seenPaths: MutableSet<String>,
        visitedDirs: MutableSet<String>,
        pendingPuts: MutableList<IndexDb.Entry>,
        includeHidden: Boolean,
        skipped: MutableMap<String, Int>,
        onDir: (File) -> Unit,
        onFileFound: () -> Unit,
        flushCheck: suspend () -> Unit
    ) {
        coroutineContext.ensureActive()
        val canonical = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
        if (!visitedDirs.add(canonical)) return
        onDir(dir)
        val children = try {
            dir.listFiles()
        } catch (e: Exception) {
            null
        } ?: return
        // .nomedia marks a folder MediaStore ignores; honor it only
        // when the user turned hidden scanning off.
        if (!includeHidden && children.any { it.name == ".nomedia" }) return
        for (child in children) {
            if (child.isDirectory) {
                // Cache dirs are never user media, even with
                // hidden scanning on (see excludedDirNames);
                // path-level check also catches
                // Android/data/<pkg>/cache subtrees.
                if (FormatSupport.isExcludedPath(child.absolutePath)) continue
                if (!includeHidden && child.name.startsWith(".")) continue
                walk(
                    context, child, index, batch, seenPaths, visitedDirs, pendingPuts,
                    includeHidden, skipped, onDir, onFileFound, flushCheck
                )
            } else {
                // Dot-named files are caches/markers (.trashed-*,
                // ".0.jpg" stubs), never user media — skip them even
                // when dot-folders are included.
                if (child.name.startsWith(".")) continue
                val key = runCatching { child.canonicalPath }
                    .getOrDefault(child.absolutePath)
                if (seenPaths.add(key)) {
                    val scanned = scanOne(context, child, index, pendingPuts)
                    if (scanned != null) {
                        batch.add(scanned)
                        onFileFound()
                    } else {
                        val ext = FormatSupport.extOf(child.name)
                        if (ext.isNotEmpty()) {
                            skipped[ext] = (skipped[ext] ?: 0) + 1
                        }
                    }
                }
                flushCheck()
            }
        }
    }

    private fun scanOne(
        context: Context,
        file: File,
        index: IndexDb,
        pendingPuts: MutableList<IndexDb.Entry>
    ): ScannedFile? {
        var ext = FormatSupport.extOf(file.name)
        var isVideo = ext in FormatSupport.videoExts
        var isImage = ext in FormatSupport.imageExts
        if (!isVideo && !isImage) {
            if (ext in FormatSupport.knownNonMediaExts) return null
            val sniffed = FormatSupport.sniffExt(file) ?: return null
            ext = sniffed
            isVideo = ext in FormatSupport.videoExts
            isImage = ext in FormatSupport.imageExts
            if (!isVideo && !isImage) return null
        }
        val size = file.length()
        val mtime = file.lastModified()
        val cached = index.get(file.absolutePath)
        // Cache-poison guard: entries written before the libmpv probe
        // existed hold duration=0 for 兼容引擎 formats (MMR cannot
        // decode them). Re-probe those once instead of trusting 0.
        // Same for images indexed before bounds validation existed:
        // width=0 rows are undecodable stubs, re-probe and drop.
        val poisoned = cached != null && (
            (cached.isVideo && cached.durationMs == 0L &&
                ext in FormatSupport.mpvVideoExts) ||
                (!cached.isVideo && cached.width <= 0 &&
                    ext in FormatSupport.bitmapFactoryExts)
            )
        if (cached != null && cached.size == size && cached.mtime == mtime && !poisoned) {
            return ScannedFile(
                file, Uri.fromFile(file), file.name, size, mtime, cached.isVideo,
                cached.durationMs, cached.width, cached.height, cached.playable,
                badgeFor(ext, cached.playable, file)
            )
        }
        var duration = 0L
        var w = 0
        var h = 0
        var playable = if (isVideo) FormatSupport.isPlayableVideo(file.name) else true
        if (isVideo) {
            if (ext == "m3u8") {
                val parsed = M3u8Parser.parseLocal(file)
                duration = parsed.durationMs
                playable = parsed.complete
            } else {
                val probed = probeVideo(file)
                duration = probed.first
                w = probed.second
                h = probed.third
                if (duration == 0L && ext in FormatSupport.mpvVideoExts) {
                    // MMR cannot decode this container; ask libmpv.
                    MpvThumb.probe(context, file.absolutePath)?.let { p ->
                        duration = p.durationMs
                        w = p.width
                        h = p.height
                    }
                }
            }
        } else {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, opts)
            w = opts.outWidth
            h = opts.outHeight
            if (w <= 0) {
                // RAW/TIFF/JXL: dimensions from the embedded preview.
                val dims = RawPreview.dimensions(file)
                if (dims != null) {
                    w = dims.first
                    h = dims.second
                } else if (ext in setOf("tiff", "tif")) {
                    playable = false
                } else if (ext in FormatSupport.bitmapFactoryExts) {
                    // Bounds decode failed for a format BitmapFactory
                    // supports: corrupt file or another app's cache
                    // stub. Indexing it yields a tile that can never
                    // render — skip it entirely.
                    return null
                }
            }
        }
        pendingPuts.add(
            IndexDb.Entry(
                file.absolutePath, size, mtime, isVideo, duration, w, h,
                // Preserve analysis caches across re-probes (put()
                // replaces the whole row).
                cached?.sha256, cached?.phash, cached?.vphash, playable,
                cached?.blur, cached?.ahash
            )
        )
        return ScannedFile(
            file, Uri.fromFile(file), file.name, size, mtime, isVideo,
            duration, w, h, playable, badgeFor(ext, playable, file)
        )
    }

    private fun badgeFor(ext: String, playable: Boolean, file: File): String? = when {
        ext == "m3u8" && !playable -> "分片不完整"
        ext in FormatSupport.mpvVideoExts -> "兼容引擎"
        !playable -> "可能无法播放"
        else -> null
    }

    fun probeVideo(file: File): Triple<Long, Int, Int> {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(file.absolutePath)
            val d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 0
            val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 0
            Triple(d, w, h)
        } catch (e: Exception) {
            Triple(0L, 0, 0)
        } finally {
            try {
                r.release()
            } catch (e: Exception) {
            }
        }
    }

    suspend fun scanSafTree(
        context: Context,
        treeUri: Uri,
        onFound: suspend (List<ScannedFile>) -> Unit
    ) = withContext(Dispatchers.IO) {
        val root = DocumentFile.fromTreeUri(context, treeUri) ?: return@withContext
        val batch = mutableListOf<ScannedFile>()
        suspend fun walkDoc(doc: DocumentFile) {
            coroutineContext.ensureActive()
            if (doc.isDirectory) {
                // Same cache-dir exclusion as the file walk.
                if (FormatSupport.isExcludedDirName(doc.name ?: "")) return
                doc.listFiles().forEach { walkDoc(it) }
            } else {
                val name = doc.name ?: return
                if (name.startsWith(".")) return
                val isVideo = FormatSupport.isVideoName(name)
                val isImage = FormatSupport.isImageName(name)
                if (!isVideo && !isImage) return
                val playable = if (isVideo) FormatSupport.isPlayableVideo(name) else true
                batch.add(
                    ScannedFile(
                        null, doc.uri, name, doc.length(), doc.lastModified(),
                        isVideo, 0, 0, 0, playable,
                        if (!playable) "格式可能不支持" else null
                    )
                )
                if (batch.size >= 50) {
                    onFound(batch.toList())
                    batch.clear()
                }
            }
        }
        walkDoc(root)
        if (batch.isNotEmpty()) onFound(batch.toList())
    }
}

object M3u8Parser {
    data class Result(val durationMs: Long, val complete: Boolean, val segmentCount: Int)

    fun parseLocal(file: File): Result {
        return try {
            val text = file.readText()
            parseText(text) { seg ->
                File(file.parentFile, seg).exists()
            }
        } catch (e: Exception) {
            Result(0, false, 0)
        }
    }

    fun parseText(text: String, segmentExists: (String) -> Boolean): Result {
        var durationSec = 0.0
        var segments = 0
        var missing = 0
        var pendingInf: Double? = null
        for (raw in text.lines()) {
            val line = raw.trim()
            when {
                line.startsWith("#EXTINF:") -> {
                    pendingInf = line.removePrefix("#EXTINF:")
                        .substringBefore(",").toDoubleOrNull()
                }
                line.isNotEmpty() && !line.startsWith("#") -> {
                    segments++
                    durationSec += pendingInf ?: 0.0
                    pendingInf = null
                    if (!line.startsWith("http") && !segmentExists(line)) missing++
                }
            }
        }
        return Result((durationSec * 1000).toLong(), missing == 0 && segments > 0, segments)
    }
}
