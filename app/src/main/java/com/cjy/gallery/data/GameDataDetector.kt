package com.cjy.gallery.data

import android.content.Context
import android.content.pm.PackageManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Game-data recognition (2026-12-21, user request: 「在手机里的游戏
 * 不显示，不在的显示」). Media that belongs to a game still installed
 * on the phone is hidden from the gallery entirely (grid, organize,
 * search, counts) so game resources can never be deleted by mistake.
 * Media left behind by a game that is no longer installed (orphan
 * residue, e.g. an unpacked PC game under Download/解压成品） stays
 * visible, is tagged 「游戏残留」, and can be trashed folder-by-folder
 * from organize mode or the scan-report residue list.
 *
 * Two recognition routes:
 *  A. Package path: <storage>/Android/data/<pkg>/… and
 *     <storage>/Android/obb/<pkg>/… — the package name is checked
 *     against PackageManager directly. Missing → orphan residue.
 *     Installed → hide only when the dir also carries game-engine
 *     features (route B's qualification): plain app media
 *     (downloader vaults, chat images) and user-download subtrees
 *     (…/files/Download) are user content and stay visible.
 *  B. Engine features: a directory tree full of game-engine resource
 *     files is a game data dir even in a non-standard location.
 *     Feature signals (see [DirStats]):
 *       - Cocos2d: .plist sprite sheets with a same-stem .png
 *       - Spine: .atlas / .skel next to textures
 *       - Unity: .assets / .resS / global-metadata.dat / .unity3d
 *       - PC ports: .dll / .exe mixed with media
 *       - misc engine packs: .pvr .ccz .fnt .tmx .tsx .pak .wad
 *         .bsp .obb .assetbundle .bundle .res
 *     A qualifying dir is then matched against installed apps by
 *     directory name vs package name / app label. Match + installed
 *     → hide; no match → orphan residue. Hiding is deliberately
 *     conservative (name match required): a false hide would make
 *     the user's own photos vanish, while a false residue tag only
 *     adds a badge he can ignore.
 *
 * Verdicts are cached per directory (memory + filesDir/game-dirs.json)
 * keyed by a cheap signature (dir mtime + immediate child count), so
 * classification on every library reload is map lookups, not walks.
 * Full subtree stats are recomputed only when the signature changes,
 * when forced (end of a full scan), or when the residue list opens.
 */
object GameDataDetector {

    enum class Verdict { NONE, INSTALLED_HIDDEN, ORPHAN }

    data class GameDir(
        val path: String,
        val displayName: String,
        val verdict: Verdict,
        /** App label (or package) this dir matched, when matched. */
        val matchedApp: String?,
        val totalBytes: Long,
        val fileCount: Int,
        val mediaCount: Int,
        val reason: String
    )

    data class Result(
        val items: List<MediaItem>,
        val hiddenCount: Int,
        val orphanDirs: List<GameDir>,
        val hiddenDirs: List<GameDir>
    )

    private val _orphanDirs = MutableStateFlow<List<GameDir>>(emptyList())
    /** Orphan game dirs from the latest classification (UI list). */
    val orphanDirs: StateFlow<List<GameDir>> = _orphanDirs

    @Volatile
    var lastHiddenCount: Int = 0
        private set

    // -----------------------------------------------------------------
    // Installed apps
    // -----------------------------------------------------------------

    private data class InstalledApp(val pkg: String, val label: String)

    @Volatile
    private var appsCache: Pair<Long, List<InstalledApp>>? = null

    private fun installedApps(context: Context): List<InstalledApp> {
        val now = System.currentTimeMillis()
        appsCache?.let { (at, apps) -> if (now - at < 60_000) return apps }
        val pm = context.packageManager
        val apps = runCatching {
            @Suppress("DEPRECATION")
            pm.getInstalledApplications(PackageManager.GET_META_DATA)
                .map { info ->
                    InstalledApp(
                        pkg = info.packageName,
                        label = runCatching {
                            pm.getApplicationLabel(info).toString()
                        }.getOrDefault(info.packageName)
                    )
                }
        }.getOrDefault(emptyList())
        appsCache = now to apps
        return apps
    }

    // -----------------------------------------------------------------
    // Directory stats (bounded subtree walk)
    // -----------------------------------------------------------------

    private data class DirStats(
        val totalFiles: Int = 0,
        val totalBytes: Long = 0L,
        val mediaFiles: Int = 0,
        val featureFiles: Int = 0,
        val plistPngPairs: Int = 0,
        val atlasOrSkel: Int = 0,
        val pngFiles: Int = 0,
        val unityAssets: Int = 0,
        val obbFiles: Int = 0,
        val dllOrExe: Int = 0,
        val pvrCczFnt: Int = 0
    ) {
        operator fun plus(o: DirStats) = DirStats(
            totalFiles + o.totalFiles, totalBytes + o.totalBytes,
            mediaFiles + o.mediaFiles, featureFiles + o.featureFiles,
            plistPngPairs + o.plistPngPairs, atlasOrSkel + o.atlasOrSkel,
            pngFiles + o.pngFiles, unityAssets + o.unityAssets,
            obbFiles + o.obbFiles, dllOrExe + o.dllOrExe,
            pvrCczFnt + o.pvrCczFnt
        )
    }

    /** Engine-resource extensions counted as game features. */
    private val featureExts = setOf(
        "plist", "atlas", "skel", "pvr", "ccz", "fnt", "tmx", "tsx",
        "assets", "ress", "dll", "exe", "obb", "pak", "wad", "bsp",
        "unity3d", "assetbundle", "bundle", "res", "so"
    )

    private fun walkStats(root: File, maxFiles: Int = 20_000): DirStats {
        var stats = DirStats()
        val stack = ArrayDeque<Pair<File, Int>>()
        stack.add(root to 0)
        while (stack.isNotEmpty() && stats.totalFiles < maxFiles) {
            val (dir, depth) = stack.removeLast()
            val children = runCatching { dir.listFiles() }.getOrNull() ?: continue
            // Per-directory stem sets for .plist + .png pairing.
            val plistStems = HashSet<String>()
            val pngStems = HashSet<String>()
            for (child in children) {
                if (child.isDirectory) {
                    if (depth < 10 &&
                        !FormatSupport.isExcludedDirName(child.name)
                    ) {
                        stack.add(child to depth + 1)
                    }
                    continue
                }
                if (stats.totalFiles >= maxFiles) break
                val name = child.name
                val ext = FormatSupport.extOf(name)
                val stem = name.substringBeforeLast('.').lowercase()
                var s = stats.copy(
                    totalFiles = stats.totalFiles + 1,
                    totalBytes = stats.totalBytes + runCatching {
                        child.length()
                    }.getOrDefault(0L)
                )
                when {
                    ext in FormatSupport.imageExts ||
                        ext in FormatSupport.videoExts ->
                        s = s.copy(mediaFiles = s.mediaFiles + 1)
                }
                if (ext in featureExts) {
                    s = s.copy(featureFiles = s.featureFiles + 1)
                }
                when (ext) {
                    "plist" -> plistStems += stem
                    "png" -> {
                        pngStems += stem
                        s = s.copy(pngFiles = s.pngFiles + 1)
                    }
                    "atlas", "skel" ->
                        s = s.copy(atlasOrSkel = s.atlasOrSkel + 1)
                    "assets", "ress", "unity3d", "assetbundle" ->
                        s = s.copy(unityAssets = s.unityAssets + 1)
                    "obb" -> s = s.copy(obbFiles = s.obbFiles + 1)
                    "dll", "exe" -> s = s.copy(dllOrExe = s.dllOrExe + 1)
                    "pvr", "ccz", "fnt", "tmx", "tsx" ->
                        s = s.copy(pvrCczFnt = s.pvrCczFnt + 1)
                }
                if (name.equals("global-metadata.dat", true) ||
                    name.equals("libil2cpp.so", true)
                ) {
                    s = s.copy(unityAssets = s.unityAssets + 1)
                }
                stats = s
            }
            val pairs = plistStems.count { it in pngStems }
            if (pairs > 0) {
                stats = stats.copy(plistPngPairs = stats.plistPngPairs + pairs)
            }
        }
        return stats
    }

    /** Game-dir qualification from subtree stats (see class doc). */
    private fun qualifies(s: DirStats): Boolean {
        if (s.totalFiles == 0) return false
        if (s.plistPngPairs >= 3) return true
        if (s.atlasOrSkel >= 1 && s.pngFiles >= 1) return true
        if (s.unityAssets >= 1) return true
        if (s.obbFiles >= 1) return true
        if (s.dllOrExe >= 1 && s.totalFiles >= 10) return true
        if (s.pvrCczFnt >= 3) return true
        // Density: engine files are a substantial share of the tree.
        return s.featureFiles >= 15 &&
            s.featureFiles * 10 >= s.totalFiles * 3
    }

    private fun reasonOf(s: DirStats): String = when {
        s.plistPngPairs >= 3 -> "Cocos 资源（plist+贴图 ${s.plistPngPairs} 组）"
        s.atlasOrSkel >= 1 -> "Spine 资源（atlas/skel）"
        s.unityAssets >= 1 -> "Unity 资源"
        s.obbFiles >= 1 -> "obb 数据包"
        s.dllOrExe >= 1 -> "含 dll/exe 的游戏数据"
        else -> "游戏引擎文件占 ${s.featureFiles}/${s.totalFiles}"
    }

    // -----------------------------------------------------------------
    // Verdict cache (memory + persisted)
    // -----------------------------------------------------------------

    private data class CachedDir(
        val stats: DirStats,
        val dirMtime: Long,
        val childCount: Int,
        val computedAtMs: Long
    )

    private val statsCache = HashMap<String, CachedDir>()
    private var cacheLoaded = false

    private fun cacheFile(context: Context): File =
        File(context.filesDir, "game-dirs.json")

    @Synchronized
    private fun loadCache(context: Context) {
        if (cacheLoaded) return
        cacheLoaded = true
        runCatching {
            val f = cacheFile(context)
            if (!f.exists()) return
            val arr = JSONArray(f.readText())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                statsCache[o.getString("path")] = CachedDir(
                    stats = DirStats(
                        totalFiles = o.optInt("tf"),
                        totalBytes = o.optLong("tb"),
                        mediaFiles = o.optInt("mf"),
                        featureFiles = o.optInt("ff"),
                        plistPngPairs = o.optInt("pp"),
                        atlasOrSkel = o.optInt("as"),
                        pngFiles = o.optInt("png"),
                        unityAssets = o.optInt("ua"),
                        obbFiles = o.optInt("obb"),
                        dllOrExe = o.optInt("de"),
                        pvrCczFnt = o.optInt("pc")
                    ),
                    dirMtime = o.optLong("mt"),
                    childCount = o.optInt("cc"),
                    computedAtMs = o.optLong("at")
                )
            }
        }
    }

    @Synchronized
    private fun saveCache(context: Context) {
        runCatching {
            val arr = JSONArray()
            statsCache.forEach { (path, c) ->
                arr.put(
                    JSONObject()
                        .put("path", path)
                        .put("tf", c.stats.totalFiles)
                        .put("tb", c.stats.totalBytes)
                        .put("mf", c.stats.mediaFiles)
                        .put("ff", c.stats.featureFiles)
                        .put("pp", c.stats.plistPngPairs)
                        .put("as", c.stats.atlasOrSkel)
                        .put("png", c.stats.pngFiles)
                        .put("ua", c.stats.unityAssets)
                        .put("obb", c.stats.obbFiles)
                        .put("de", c.stats.dllOrExe)
                        .put("pc", c.stats.pvrCczFnt)
                        .put("mt", c.dirMtime)
                        .put("cc", c.childCount)
                        .put("at", c.computedAtMs)
                )
            }
            cacheFile(context).writeText(arr.toString())
        }
    }

    private var cacheDirty = false

    private fun statsOf(context: Context, dir: File, forceFresh: Boolean): DirStats {
        loadCache(context)
        val path = dir.absolutePath
        val mtime = runCatching { dir.lastModified() }.getOrDefault(0L)
        val childCount = runCatching { dir.list()?.size ?: -1 }.getOrDefault(-1)
        if (!forceFresh) {
            statsCache[path]?.let { c ->
                val fresh = System.currentTimeMillis() - c.computedAtMs <
                    7L * 24 * 3600 * 1000
                if (fresh && c.dirMtime == mtime && c.childCount == childCount) {
                    return c.stats
                }
            }
        }
        val stats = walkStats(dir)
        statsCache[path] = CachedDir(stats, mtime, childCount, System.currentTimeMillis())
        cacheDirty = true
        return stats
    }

    private fun flushCache(context: Context) {
        if (cacheDirty) {
            cacheDirty = false
            saveCache(context)
        }
    }

    // -----------------------------------------------------------------
    // Name matching (route B hide decision)
    // -----------------------------------------------------------------

    private val genericDirNames = setOf(
        "data", "assets", "files", "game", "games", "download",
        "res", "resources", "obb", "android", "media", "cache"
    )

    /** Lowercase, keep [a-z0-9] and CJK; drop separators/punct. */
    private fun normalize(name: String): String =
        name.lowercase().filter { ch ->
            ch in 'a'..'z' || ch in '0'..'9' || ch in '一'..'鿿'
        }

    private fun matchInstalled(
        dirName: String,
        parentName: String?,
        apps: List<InstalledApp>
    ): InstalledApp? {
        val candidates = listOfNotNull(dirName, parentName)
            .map { normalize(it) }
            .filter { it.length >= 2 && it !in genericDirNames }
        if (candidates.isEmpty()) return null
        // Containment matches require the shorter side to be at
        // least 60% of the longer: a package ending in ".king"
        // must not claim a "kingdomrush" folder. A missed match
        // only leaves a residue badge (safe); a false match
        // would hide the user's media (unsafe).
        fun strongContains(a: String, b: String): Boolean {
            if (a.length < 5 || b.length < 5) return false
            val shorter = minOf(a.length, b.length)
            val longer = maxOf(a.length, b.length)
            return shorter * 5 >= longer * 3 &&
                (a.contains(b) || b.contains(a))
        }
        for (app in apps) {
            val label = normalize(app.label)
            val pkgNorm = normalize(app.pkg)
            val lastSeg = normalize(app.pkg.substringAfterLast('.'))
            for (cand in candidates) {
                if (cand == label || cand == pkgNorm) return app
                if (lastSeg.length >= 4 && cand == lastSeg) return app
                if (strongContains(cand, label)) return app
                if (strongContains(cand, lastSeg)) return app
            }
        }
        return null
    }

    // -----------------------------------------------------------------
    // Classification
    // -----------------------------------------------------------------

    /** Depth of [path] below its storage root, or -1 when unknown. */
    private fun depthBelowRoot(path: String, roots: List<String>): Int {
        val segs = path.split('/').filter { it.isNotEmpty() }
        var best = -1
        for (root in roots) {
            val rSegs = root.split('/').filter { it.isNotEmpty() }
            if (segs.size > rSegs.size &&
                segs.subList(0, rSegs.size) == rSegs
            ) {
                best = maxOf(best, segs.size - rSegs.size)
            }
        }
        return best
    }

    /** Route A: Android/data/<pkg> or Android/obb/<pkg> root, if any. */
    private fun packageRootOf(path: String): Pair<String, String>? {
        val segs = path.split('/').filter { it.isNotEmpty() }
        for (i in 0 until segs.size - 2) {
            if (segs[i].equals("Android", true) &&
                (segs[i + 1].equals("data", true) ||
                    segs[i + 1].equals("obb", true))
            ) {
                val pkg = segs[i + 2]
                val rootPath = "/" + segs.subList(0, i + 3).joinToString("/")
                return rootPath to pkg
            }
        }
        return null
    }

    /**
     * Classify [items]: drop media of installed games, tag orphan
     * residue. Runs on the caller's IO thread. [forceFreshStats]
     * recomputes directory stats (end of a full scan).
     */
    @Synchronized
    fun classify(
        context: Context,
        items: List<MediaItem>,
        forceFreshStats: Boolean = false
    ): Result {
        if (items.isEmpty()) {
            _orphanDirs.value = emptyList()
            lastHiddenCount = 0
            return Result(items, 0, emptyList(), emptyList())
        }
        val apps = installedApps(context)
        val pkgSet = apps.mapTo(HashSet()) { it.pkg }
        val labelByPkg = apps.associate { it.pkg to it.label }
        val roots = FileScanner.storageRoots(context).map { it.absolutePath }
        val ownDataPrefix = runCatching {
            context.getExternalFilesDir(null)?.absolutePath
                ?.substringBeforeLast("/files")
        }.getOrNull()

        // path -> root GameDir (route A and B share the map)
        val rootByPath = HashMap<String, GameDir>()
        // item id -> root path
        val itemRoot = HashMap<Long, String>()

        // ---- Route A ------------------------------------------------
        val routeARoots = HashMap<String, String>() // rootPath -> pkg
        val routeAItemRoot = HashMap<Long, String>()
        for (item in items) {
            val path = item.filePath ?: continue
            if (ownDataPrefix != null && path.startsWith(ownDataPrefix)) continue
            val (rootPath, pkg) = packageRootOf(path) ?: continue
            // User-download subtrees inside a package dir （迅雷 /
            // 百度网盘 …/files/Download) are user content, not
            // game resources: never claim them, whatever the
            // package's install state.
            val belowPkg = path.removePrefix(rootPath)
                .split('/').filter { it.isNotEmpty() }
            if (belowPkg.any {
                    it.equals("download", true) ||
                        it.equals("downloads", true)
                }
            ) continue
            routeARoots[rootPath] = pkg
            routeAItemRoot[item.id] = rootPath
        }
        for ((rootPath, pkg) in routeARoots) {
            val installed = pkg in pkgSet
            val stats = statsOf(context, File(rootPath), forceFreshStats)
            // Hiding is conservative: an installed package's data
            // dir is hidden only when it actually looks like game
            // data (engine features). Plain app media (downloader
            // vaults, chat images) stays visible — hiding user
            // content would be worse than showing app junk.
            // Uninstalled packages are residue either way.
            val verdict = when {
                !installed -> Verdict.ORPHAN
                qualifies(stats) -> Verdict.INSTALLED_HIDDEN
                else -> null
            } ?: continue
            rootByPath[rootPath] = GameDir(
                path = rootPath,
                displayName = labelByPkg[pkg] ?: pkg,
                verdict = verdict,
                matchedApp = if (installed) (labelByPkg[pkg] ?: pkg) else null,
                totalBytes = stats.totalBytes,
                fileCount = stats.totalFiles,
                mediaCount = stats.mediaFiles,
                reason = if (installed) "已安装游戏的数据目录"
                else "应用已卸载，数据残留"
            )
        }
        for ((id, rootPath) in routeAItemRoot) {
            if (rootPath in rootByPath) itemRoot[id] = rootPath
        }

        // ---- Route B ------------------------------------------------
        // Candidate dirs: every ancestor (depth >= 2 below storage
        // root) of a media file not already claimed by route A.
        val candidatePaths = HashSet<String>()
        val itemCandidates = HashMap<Long, List<String>>()
        for (item in items) {
            val path = item.filePath ?: continue
            if (item.id in itemRoot) continue
            if (ownDataPrefix != null && path.startsWith(ownDataPrefix)) continue
            val parent = path.substringBeforeLast('/', "")
            if (parent.isEmpty()) continue
            val chain = mutableListOf<String>()
            var cur: String? = parent
            while (cur != null && cur.isNotEmpty()) {
                if (depthBelowRoot(cur, roots) >= 2) chain += cur
                val next = cur.substringBeforeLast('/', "")
                cur = if (next == cur || next.isEmpty()) null else next
            }
            if (chain.isNotEmpty()) {
                itemCandidates[item.id] = chain
                candidatePaths += chain
            }
        }
        if (candidatePaths.isNotEmpty()) {
            val statsByPath = HashMap<String, DirStats>()
            for (p in candidatePaths) {
                statsByPath[p] = statsOf(context, File(p), forceFreshStats)
            }
            // Immediate candidate children per dir (path-prefix tree).
            val sorted = candidatePaths.sorted()
            fun parentOf(p: String): String? {
                var cur = p.substringBeforeLast('/', "")
                while (cur.isNotEmpty()) {
                    if (cur in candidatePaths) return cur
                    val next = cur.substringBeforeLast('/', "")
                    if (next == cur) return null
                    cur = next
                }
                return null
            }
            val childrenOf = HashMap<String, MutableList<String>>()
            val topLevel = mutableListOf<String>()
            for (p in sorted) {
                val parent = parentOf(p)
                if (parent == null) topLevel += p
                else childrenOf.getOrPut(parent) { mutableListOf() } += p
            }
            // Roots: maximal qualifying dirs, splitting into
            // qualifying children when the parent is just a
            // container (its own game content outside the children
            // is thin) — e.g. 解压成品/KingdomRush roots at
            // KingdomRush, not at 解压成品.
            fun statsOfPath(p: String): DirStats =
                statsByPath[p] ?: statsOf(context, File(p), forceFreshStats)
                    .also { statsByPath[p] = it }
            fun rootsOf(dir: String): List<String> {
                val s = statsOfPath(dir)
                // Qualifying children from the candidate tree AND
                // from disk: a game subdir whose media has not
                // entered the library yet (indexing lag) is not a
                // candidate, but rooting at its container would
                // tag — and offer to delete — unrelated files.
                val diskChildren = runCatching {
                    File(dir).listFiles()
                        ?.filter {
                            it.isDirectory &&
                                !FormatSupport.isExcludedDirName(it.name)
                        }
                        ?.map { it.absolutePath }
                }.getOrNull() ?: emptyList()
                val qChildren = ((childrenOf[dir] ?: emptyList()) +
                    diskChildren).distinct()
                    .filter { qualifies(statsOfPath(it)) }
                if (qChildren.isEmpty()) {
                    return if (qualifies(s)) listOf(dir) else emptyList()
                }
                var childFeatures = 0
                var childMedia = 0
                for (c in qChildren) {
                    val cs = statsOfPath(c)
                    childFeatures += cs.featureFiles
                    childMedia += cs.mediaFiles
                }
                val ownFeatures = s.featureFiles - childFeatures
                val ownMedia = s.mediaFiles - childMedia
                val selfIsGame = qualifies(s) && ownFeatures >= 15 &&
                    ownFeatures * 10 >= s.featureFiles * 3 && ownMedia > 0
                return if (selfIsGame) listOf(dir)
                else qChildren.flatMap { rootsOf(it) }
            }
            val gameRoots = topLevel.flatMap { rootsOf(it) }
            for (rootPath in gameRoots) {
                val stats = statsByPath[rootPath] ?: continue
                val dirName = rootPath.substringAfterLast('/')
                val parentName = rootPath.substringBeforeLast('/', "")
                    .substringAfterLast('/').ifEmpty { null }
                val matched = matchInstalled(dirName, parentName, apps)
                rootByPath[rootPath] = GameDir(
                    path = rootPath,
                    displayName = matched?.label ?: dirName,
                    verdict = if (matched != null) Verdict.INSTALLED_HIDDEN
                    else Verdict.ORPHAN,
                    matchedApp = matched?.label,
                    totalBytes = stats.totalBytes,
                    fileCount = stats.totalFiles,
                    mediaCount = stats.mediaFiles,
                    reason = reasonOf(stats) +
                        if (matched != null) " · 匹配已安装应用「${matched.label}」"
                        else " · 无对应已安装应用"
                )
            }
            // Assign items to the deepest root on their chain.
            val rootSet = gameRoots.toHashSet()
            for ((id, chain) in itemCandidates) {
                val root = chain.firstOrNull { it in rootSet } ?: continue
                itemRoot[id] = root
            }
        }

        // ---- Apply ---------------------------------------------------
        var hidden = 0
        val out = ArrayList<MediaItem>(items.size)
        for (item in items) {
            val rootPath = itemRoot[item.id]
            val root = rootPath?.let { rootByPath[it] }
            when (root?.verdict) {
                Verdict.INSTALLED_HIDDEN -> hidden++
                Verdict.ORPHAN -> out += item.copy(
                    gameResidueDir = root.displayName,
                    gameResidueRoot = root.path,
                    badge = item.badge ?: "游戏残留"
                )
                else -> out += item
            }
        }
        val orphans = rootByPath.values
            .filter { it.verdict == Verdict.ORPHAN }
            .sortedByDescending { it.totalBytes }
        val hiddenDirs = rootByPath.values
            .filter { it.verdict == Verdict.INSTALLED_HIDDEN }
            .sortedByDescending { it.totalBytes }
        _orphanDirs.value = orphans
        lastHiddenCount = hidden
        flushCache(context)
        ScanReport.updateGameStats(
            context, hidden, orphans.size,
            orphans.sumOf { it.totalBytes }
        )
        return Result(out, hidden, orphans, hiddenDirs)
    }

    /**
     * Recompute orphan stats fresh (residue list open) and return
     * the updated list. Dirs that vanished drop out.
     */
    @Synchronized
    fun refreshOrphanStats(context: Context): List<GameDir> {
        val current = _orphanDirs.value
        if (current.isEmpty()) return current
        val refreshed = current.mapNotNull { dir ->
            val f = File(dir.path)
            if (!f.isDirectory) return@mapNotNull null
            val stats = statsOf(context, f, forceFresh = true)
            dir.copy(
                totalBytes = stats.totalBytes,
                fileCount = stats.totalFiles,
                mediaCount = stats.mediaFiles
            )
        }.sortedByDescending { it.totalBytes }
        _orphanDirs.value = refreshed
        flushCache(context)
        ScanReport.updateGameStats(
            context, lastHiddenCount, refreshed.size,
            refreshed.sumOf { it.totalBytes }
        )
        return refreshed
    }

    /** Drop a dir from the orphan list after it was trashed. */
    @Synchronized
    fun forgetOrphan(context: Context, path: String) {
        val next = _orphanDirs.value.filterNot { it.path == path }
        _orphanDirs.value = next
        ScanReport.updateGameStats(
            context, lastHiddenCount, next.size,
            next.sumOf { it.totalBytes }
        )
    }
}
