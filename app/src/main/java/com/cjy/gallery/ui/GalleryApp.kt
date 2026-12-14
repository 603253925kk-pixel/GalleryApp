package com.cjy.gallery.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import android.util.Size
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items as rowItems
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Slideshow
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.cjy.gallery.data.GalleryPrefs
import com.cjy.gallery.data.GroupMode
import com.cjy.gallery.data.MediaItem
import com.cjy.gallery.data.MediaOps
import com.cjy.gallery.data.MediaRepository
import com.cjy.gallery.data.SortMode
import com.cjy.gallery.data.ThemeMode
import com.cjy.gallery.data.ThumbLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToInt

private enum class Tab { PHOTOS, ALBUMS, ORGANIZE, CLOUD, TRASH }

private enum class TypeFilter { ALL, PHOTOS, VIDEOS, GIF, SCREENSHOTS, FAVORITES }

private enum class CollectionKind { FAVORITES, SCREENSHOTS, DOWNLOADS, VIDEOS, GIF, LARGE }

private enum class OrganizeFilter { ALL, SCREENSHOTS, VIDEOS, PHOTOS }

@OptIn(
    ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
    ExperimentalSharedTransitionApi::class
)
@Composable
fun GalleryApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var hasPermission by remember { mutableStateOf(checkMediaPermission(context)) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        hasPermission = result.values.any { it } || checkMediaPermission(context)
    }

    var items by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var trashed by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var scanning by remember { mutableStateOf(false) }
    var scannedCount by remember { mutableIntStateOf(0) }
    var showSettings by remember { mutableStateOf(false) }
    var showDuplicates by remember { mutableStateOf(false) }
    var showHidden by remember { mutableStateOf(false) }
    var networkItem by remember { mutableStateOf<MediaItem?>(null) }
    var tab by remember { mutableStateOf(Tab.PHOTOS) }
    var viewerIndex by remember { mutableIntStateOf(-1) }
    var viewerItems by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var albumFilter by remember { mutableStateOf<Long?>(null) }
    var albumPathFilter by remember { mutableStateOf<String?>(null) }
    var collectionFilter by remember { mutableStateOf<CollectionKind?>(null) }
    // Grid / search / selection
    var gridColumns by remember { mutableIntStateOf(GalleryPrefs.gridColumns(context)) }
    var sortMode by remember { mutableStateOf(GalleryPrefs.sortMode(context)) }
    var groupMode by remember { mutableStateOf(GalleryPrefs.groupMode(context)) }
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var typeFilter by remember { mutableStateOf(TypeFilter.ALL) }
    var selection by remember { mutableStateOf<Set<Long>>(emptySet()) }
    val selectionMode = selection.isNotEmpty()
    var themeMode by remember { mutableStateOf(GalleryPrefs.themeMode(context)) }
    var dynamicColor by remember { mutableStateOf(GalleryPrefs.dynamicColor(context)) }
    var showCreateAlbum by remember { mutableStateOf(false) }
    var sortMenuOpen by remember { mutableStateOf(false) }
    var albumMenuTarget by remember { mutableStateOf<com.cjy.gallery.data.Album?>(null) }
    var organizeFilter by remember { mutableStateOf(OrganizeFilter.ALL) }
    var organizeAlbum by remember { mutableStateOf<Long?>(null) }
    var organizeMonth by remember { mutableStateOf<String?>(null) }
    var showManageMediaTip by remember { mutableStateOf(false) }

    // PendingIntent (consent) launcher for trash/favorite/delete/write requests
    var afterConsent by remember { mutableStateOf<(() -> Unit)?>(null) }
    val consentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            MediaRepository.retryPendingMove(context)
            afterConsent?.invoke()
        }
        afterConsent = null
        scope.launch { reloadAll(context, { items = it }, { trashed = it }) }
    }

    fun launchConsent(pending: android.app.PendingIntent?, after: (() -> Unit)? = null) {
        if (pending == null) {
            after?.invoke()
            scope.launch { reloadAll(context, { items = it }, { trashed = it }) }
        } else {
            afterConsent = after
            consentLauncher.launch(
                IntentSenderRequest.Builder(pending.intentSender).build()
            )
        }
    }

    fun runFolderScan() {
        scope.launch {
            scanning = true
            scannedCount = 0
            try {
                val index = com.cjy.gallery.data.IndexDb(context)
                val collected = mutableListOf<com.cjy.gallery.data.ScannedFile>()
                suspend fun absorb(batch: List<com.cjy.gallery.data.ScannedFile>) {
                    collected += batch
                    scannedCount = collected.size
                    items = MediaRepository.mergeScanned(items, collected)
                }
                if (GallerySettings.scanDownloads(context)) {
                    com.cjy.gallery.data.FileScanner.scanFileDirs(
                        com.cjy.gallery.data.FileScanner.downloadDirs(), index
                    ) { batch -> absorb(batch) }
                }
                GallerySettings.safTrees(context).forEach { tree ->
                    com.cjy.gallery.data.FileScanner.scanSafTree(
                        context, android.net.Uri.parse(tree)
                    ) { batch -> absorb(batch) }
                }
            } catch (e: Exception) {
                // scan is best-effort; MediaStore library remains usable
            }
            scanning = false
        }
    }

    LaunchedEffect(hasPermission) {
        if (hasPermission) {
            loading = true
            reloadAll(context, { items = it }, { trashed = it })
            loading = false
            // Purge app file-trash older than retention; warm thumbnail cache
            withContext(Dispatchers.IO) {
                val retentionMs = GalleryPrefs.trashRetentionDays(context) * 86_400_000L
                val trashDir = java.io.File(context.getExternalFilesDir(null), "trash")
                trashDir.listFiles()?.forEach { f ->
                    if (System.currentTimeMillis() - f.lastModified() > retentionMs) f.delete()
                }
            }
            ThumbLoader.prefetch(context, items)
            if (!MediaRepository.canManageMedia(context)) showManageMediaTip = true
            if (GallerySettings.autoScan(context)) runFolderScan()
        }
    }

    // Material 3 Expressive: theme from settings (system/light/dark + dynamic color)
    val darkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= 31 && darkTheme ->
            androidx.compose.material3.dynamicDarkColorScheme(context)
        dynamicColor && Build.VERSION.SDK_INT >= 31 ->
            androidx.compose.material3.dynamicLightColorScheme(context)
        darkTheme -> androidx.compose.material3.darkColorScheme()
        else -> androidx.compose.material3.lightColorScheme()
    }
    MaterialTheme(colorScheme = colorScheme) {
        if (!hasPermission) {
            PermissionScreen(onRequest = {
                permissionLauncher.launch(
                    arrayOf(
                        Manifest.permission.READ_MEDIA_IMAGES,
                        Manifest.permission.READ_MEDIA_VIDEO
                    )
                )
            })
            return@MaterialTheme
        }

        if (showSettings) {
            BackHandler { showSettings = false }
            SettingsScreen(
                onClose = { showSettings = false },
                onThemeChanged = {
                    themeMode = GalleryPrefs.themeMode(context)
                    dynamicColor = GalleryPrefs.dynamicColor(context)
                    gridColumns = GalleryPrefs.gridColumns(context)
                },
                onRescan = {
                    showSettings = false
                    scope.launch {
                        reloadAll(context, { items = it }, { trashed = it })
                        runFolderScan()
                    }
                },
                onOpenDuplicates = {
                    showSettings = false
                    showDuplicates = true
                },
                onOpenNetworkVideo = { url ->
                    showSettings = false
                    networkItem = networkVideoItem(url)
                }
            )
            return@MaterialTheme
        }

        if (showDuplicates) {
            BackHandler { showDuplicates = false }
            DuplicatesScreen(
                items = items,
                onClose = { showDuplicates = false },
                onTrashItems = { toTrash ->
                    val mediaStoreUris = toTrash
                        .filter { it.uri.scheme == "content" }
                        .map { it.uri }
                    if (mediaStoreUris.isNotEmpty()) {
                        launchConsent(
                            MediaRepository.trashRequest(context, mediaStoreUris, true)
                        )
                    }
                    // File-based items: move into app trash dir (recoverable by file)
                    scope.launch(Dispatchers.IO) {
                        val trashDir = java.io.File(
                            context.getExternalFilesDir(null), "trash"
                        ).apply { mkdirs() }
                        toTrash.filter { it.filePath != null && it.uri.scheme != "content" }
                            .forEach { item ->
                                runCatching {
                                    val src = java.io.File(item.filePath!!)
                                    src.renameTo(
                                        java.io.File(
                                            trashDir,
                                            "${System.currentTimeMillis()}_${src.name}"
                                        )
                                    )
                                }
                            }
                        reloadAll(context, { items = it }, { trashed = it })
                    }
                }
            )
            return@MaterialTheme
        }

        if (showHidden) {
            BackHandler { showHidden = false }
            HiddenAlbumScreen(
                onClose = { showHidden = false },
                onRestored = {
                    scope.launch { reloadAll(context, { items = it }, { trashed = it }) }
                }
            )
            return@MaterialTheme
        }

        // Back from a non-home tab returns to Photos instead of exiting
        BackHandler(enabled = tab != Tab.PHOTOS && viewerIndex < 0 && networkItem == null) {
            tab = Tab.PHOTOS
            albumFilter = null
            albumPathFilter = null
            collectionFilter = null
        }
        BackHandler(enabled = selectionMode) { selection = emptySet() }

        SharedTransitionLayout {
            val viewerOpen = viewerIndex >= 0 || networkItem != null
            AnimatedContent(
                targetState = viewerOpen,
                transitionSpec = {
                    fadeIn(tween(240)) togetherWith fadeOut(tween(240))
                },
                label = "viewerTransition"
            ) { open ->
                if (open) {
                    val vItems = networkItem?.let { listOf(it) } ?: viewerItems
                    val vStart = if (networkItem != null) 0 else viewerIndex
                    ViewerScreen(
                        items = vItems,
                        startIndex = vStart,
                        sharedScope = this@SharedTransitionLayout,
                        animatedScope = this@AnimatedContent,
                        onClose = {
                            viewerIndex = -1
                            networkItem = null
                        },
                        onTrash = { item ->
                            if (item.uri.scheme == "content") {
                                launchConsent(
                                    MediaRepository.trashRequest(context, listOf(item.uri), true)
                                )
                            } else if (item.filePath != null) {
                                scope.launch(Dispatchers.IO) {
                                    val trashDir = java.io.File(
                                        context.getExternalFilesDir(null), "trash"
                                    ).apply { mkdirs() }
                                    val src = java.io.File(item.filePath)
                                    if (src.exists()) {
                                        runCatching {
                                            src.renameTo(java.io.File(trashDir, src.name))
                                        }
                                    }
                                    withContext(Dispatchers.Main) {
                                        reloadAll(context, { items = it }, { trashed = it })
                                    }
                                }
                            }
                        },
                        onRestore = { item ->
                            if (item.uri.scheme == "content") {
                                launchConsent(
                                    MediaRepository.trashRequest(context, listOf(item.uri), false)
                                )
                            } else if (item.filePath != null) {
                                scope.launch(Dispatchers.IO) {
                                    val trashDir = java.io.File(
                                        context.getExternalFilesDir(null), "trash"
                                    )
                                    val src = java.io.File(
                                        trashDir, java.io.File(item.filePath).name
                                    )
                                    val dst = java.io.File(item.filePath)
                                    if (src.exists()) {
                                        runCatching { src.renameTo(dst) }
                                    }
                                    withContext(Dispatchers.Main) {
                                        reloadAll(context, { items = it }, { trashed = it })
                                    }
                                }
                            }
                        },
                        onFavorite = { item ->
                            launchConsent(
                                MediaRepository.favoriteRequest(
                                    context, listOf(item.uri), !item.isFavorite
                                )
                            )
                        },
                        onMove = { item, path ->
                            launchConsent(
                                MediaRepository.moveToAlbum(context, listOf(item.uri), path)
                            )
                        },
                        onHide = { item ->
                            scope.launch {
                                if (com.cjy.gallery.data.HiddenStore.hide(context, item)) {
                                    launchConsent(
                                        MediaRepository.deleteRequest(context, listOf(item.uri))
                                    )
                                    viewerIndex = -1
                                    Toast.makeText(context, "已移入隐藏相册", Toast.LENGTH_SHORT).show()
                                } else {
                                    Toast.makeText(context, "隐藏失败", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        onSaved = {
                            scope.launch { reloadAll(context, { items = it }, { trashed = it }) }
                        },
                        albums = MediaRepository.albumsOf(items).map { it.name to it.relativePath } +
                            GalleryPrefs.customAlbums(context).map { it.name to it.relativePath }
                    )
                } else {
        Scaffold(
            topBar = {
                Column {
                    if (selectionMode) {
                        TopAppBar(
                            title = { Text("已选 ${selection.size} 项") },
                            navigationIcon = {
                                IconButton(onClick = { selection = emptySet() }) {
                                    Icon(Icons.Filled.Close, contentDescription = "取消选择")
                                }
                            },
                            actions = {
                                val selectedItems = items.filter { it.id in selection }
                                TextButton(onClick = {
                                    selection = items.map { it.id }.toSet()
                                }) { Text("全选") }
                                IconButton(onClick = {
                                    context.startActivity(
                                        MediaOps.shareIntent(context, selectedItems)
                                    )
                                }) {
                                    Icon(Icons.Filled.Share, contentDescription = "分享")
                                }
                                IconButton(onClick = {
                                    launchConsent(
                                        MediaRepository.favoriteRequest(
                                            context, selectedItems.map { it.uri }, true
                                        )
                                    )
                                    selection = emptySet()
                                }) {
                                    Icon(Icons.Filled.Favorite, contentDescription = "收藏")
                                }
                                IconButton(onClick = {
                                    launchConsent(
                                        MediaRepository.trashRequest(
                                            context, selectedItems.map { it.uri }, true
                                        )
                                    )
                                    selection = emptySet()
                                }) {
                                    Icon(Icons.Filled.Delete, contentDescription = "删除")
                                }
                            }
                        )
                    } else {
                        TopAppBar(
                            title = {
                                Text(
                                    when {
                                        collectionFilter != null -> collectionLabel(collectionFilter!!)
                                        albumPathFilter != null ->
                                            GalleryPrefs.customAlbums(context)
                                                .firstOrNull { it.relativePath == albumPathFilter }?.name
                                                ?: "相册"
                                        albumFilter != null ->
                                            MediaRepository.albumsOf(items)
                                                .firstOrNull { it.bucketId == albumFilter }?.name ?: "相册"
                                        else -> when (tab) {
                                            Tab.PHOTOS -> "照片"
                                            Tab.ALBUMS -> "相册"
                                            Tab.ORGANIZE -> "整理"
                                            Tab.CLOUD -> "云盘"
                                            Tab.TRASH -> "回收站"
                                        }
                                    }
                                )
                            },
                            navigationIcon = {
                                if (albumFilter != null || albumPathFilter != null ||
                                    collectionFilter != null
                                ) {
                                    IconButton(onClick = {
                                        albumFilter = null
                                        albumPathFilter = null
                                        collectionFilter = null
                                        tab = Tab.ALBUMS
                                    }) {
                                        Icon(Icons.Filled.ArrowBack, contentDescription = "返回")
                                    }
                                }
                            },
                            actions = {
                                if (scanning) {
                                    Text("正在扫描… $scannedCount", fontSize = 12.sp)
                                }
                                if (tab == Tab.PHOTOS) {
                                    IconButton(onClick = { searchOpen = !searchOpen }) {
                                        Icon(Icons.Filled.Search, contentDescription = "搜索")
                                    }
                                    Box {
                                        IconButton(onClick = { sortMenuOpen = true }) {
                                            Icon(Icons.Filled.Sort, contentDescription = "排序")
                                        }
                                        DropdownMenu(
                                            expanded = sortMenuOpen,
                                            onDismissRequest = { sortMenuOpen = false }
                                        ) {
                                            listOf(
                                                SortMode.DATE_NEW to "日期（新到旧）",
                                                SortMode.DATE_OLD to "日期（旧到新）",
                                                SortMode.NAME to "名称",
                                                SortMode.SIZE to "大小"
                                            ).forEach { (m, label) ->
                                                DropdownMenuItem(
                                                    text = {
                                                        Text(if (sortMode == m) "✓ $label" else label)
                                                    },
                                                    onClick = {
                                                        sortMode = m
                                                        GalleryPrefs.setSortMode(context, m)
                                                        sortMenuOpen = false
                                                    }
                                                )
                                            }
                                            androidx.compose.material3.HorizontalDivider()
                                            listOf(
                                                GroupMode.DAY to "按天分组",
                                                GroupMode.MONTH to "按月分组",
                                                GroupMode.NONE to "不分组"
                                            ).forEach { (g, label) ->
                                                DropdownMenuItem(
                                                    text = {
                                                        Text(if (groupMode == g) "✓ $label" else label)
                                                    },
                                                    onClick = {
                                                        groupMode = g
                                                        GalleryPrefs.setGroupMode(context, g)
                                                        sortMenuOpen = false
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                                if (tab == Tab.ALBUMS) {
                                    IconButton(onClick = { showCreateAlbum = true }) {
                                        Icon(Icons.Filled.Add, contentDescription = "新建相册")
                                    }
                                }
                                IconButton(onClick = { showDuplicates = true }) {
                                    Icon(Icons.Filled.ContentCopy, contentDescription = "重复项")
                                }
                                IconButton(onClick = { showSettings = true }) {
                                    Icon(Icons.Filled.Settings, contentDescription = "设置")
                                }
                            }
                        )
                    }
                    AnimatedVisibility(visible = searchOpen && tab == Tab.PHOTOS) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                placeholder = { Text("搜索文件名…") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(6.dp))
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                rowItems(
                                    listOf(
                                        TypeFilter.ALL to "全部",
                                        TypeFilter.PHOTOS to "照片",
                                        TypeFilter.VIDEOS to "视频",
                                        TypeFilter.GIF to "GIF",
                                        TypeFilter.SCREENSHOTS to "截图",
                                        TypeFilter.FAVORITES to "收藏"
                                    )
                                ) { (f, label) ->
                                    FilterChip(
                                        selected = typeFilter == f,
                                        onClick = { typeFilter = f },
                                        label = { Text(label) }
                                    )
                                }
                            }
                        }
                    }
                }
            },
            bottomBar = {
                NavigationBar {
                    NavigationBarItem(
                        selected = tab == Tab.PHOTOS,
                        onClick = {
                            tab = Tab.PHOTOS; albumFilter = null
                            albumPathFilter = null; collectionFilter = null
                        },
                        icon = { Icon(Icons.Filled.PhotoLibrary, contentDescription = "照片") },
                        label = { Text("照片") }
                    )
                    NavigationBarItem(
                        selected = tab == Tab.ALBUMS,
                        onClick = { tab = Tab.ALBUMS },
                        icon = { Icon(Icons.Filled.PhotoLibrary, contentDescription = "相册") },
                        label = { Text("相册") }
                    )
                    NavigationBarItem(
                        selected = tab == Tab.ORGANIZE,
                        onClick = { tab = Tab.ORGANIZE },
                        icon = { Icon(Icons.Filled.CleaningServices, contentDescription = "整理") },
                        label = { Text("整理") }
                    )
                    NavigationBarItem(
                        selected = tab == Tab.CLOUD,
                        onClick = { tab = Tab.CLOUD },
                        icon = {
                            Icon(
                                androidx.compose.material.icons.Icons.Filled.Cloud,
                                contentDescription = "云盘"
                            )
                        },
                        label = { Text("云盘") }
                    )
                    NavigationBarItem(
                        selected = tab == Tab.TRASH,
                        onClick = { tab = Tab.TRASH },
                        icon = { Icon(Icons.Filled.Delete, contentDescription = "回收站") },
                        label = { Text("回收站") }
                    )
                }
            },
            containerColor = MaterialTheme.colorScheme.background
        ) { padding ->
            Box(Modifier.padding(padding).fillMaxSize()) {
                if (loading) {
                    androidx.compose.material3.LoadingIndicator(
                        Modifier.align(Alignment.Center)
                    )
                } else when (tab) {
                    Tab.PHOTOS -> {
                        val shown = remember(
                            items, albumFilter, albumPathFilter, collectionFilter,
                            searchQuery, typeFilter, sortMode
                        ) {
                            applyFilters(
                                items, albumFilter, albumPathFilter, collectionFilter,
                                searchQuery, typeFilter, sortMode
                            )
                        }
                        androidx.compose.material3.pulltorefresh.PullToRefreshBox(
                            isRefreshing = scanning,
                            onRefresh = {
                                scope.launch {
                                    reloadAll(context, { items = it }, { trashed = it })
                                    runFolderScan()
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        ) {
                            PhotoGrid(
                                items = shown,
                                columns = gridColumns,
                                groupMode = groupMode,
                                selection = selection,
                                sharedScope = this@SharedTransitionLayout,
                                animatedScope = this@AnimatedContent,
                                onColumnsChange = { c ->
                                    gridColumns = c
                                    GalleryPrefs.setGridColumns(context, c)
                                },
                                onOpen = { item ->
                                    if (selectionMode) {
                                        selection = toggleSelection(selection, item.id)
                                    } else {
                                        viewerItems = shown
                                        viewerIndex = shown.indexOfFirst { it.id == item.id }
                                    }
                                },
                                onLongPress = { item ->
                                    selection = toggleSelection(selection, item.id)
                                }
                            )
                        }
                    }
                    Tab.ALBUMS -> AlbumList(
                        items = items,
                        onOpenAlbum = { bucketId ->
                            albumFilter = bucketId
                            albumPathFilter = null
                            collectionFilter = null
                            tab = Tab.PHOTOS
                        },
                        onOpenPath = { path ->
                            albumPathFilter = path
                            albumFilter = null
                            collectionFilter = null
                            tab = Tab.PHOTOS
                        },
                        onOpenCollection = { kind ->
                            collectionFilter = kind
                            albumFilter = null
                            albumPathFilter = null
                            tab = Tab.PHOTOS
                        },
                        onOpenHidden = { showHidden = true },
                        onAlbumMenu = { album -> albumMenuTarget = album }
                    )
                    Tab.ORGANIZE -> {
                        val filtered = filterForOrganize(
                            items, organizeFilter, organizeAlbum, organizeMonth
                        )
                        Column(Modifier.fillMaxSize()) {
                            OrganizeFilterBar(
                                filter = organizeFilter,
                                onFilter = { organizeFilter = it },
                                albums = MediaRepository.albumsOf(items),
                                selectedAlbum = organizeAlbum,
                                onAlbum = { organizeAlbum = it },
                                months = monthsOf(items),
                                selectedMonth = organizeMonth,
                                onMonth = { organizeMonth = it }
                            )
                            OrganizeMode(
                                items = filtered,
                                albumPaths = MediaRepository.albumsOf(items)
                                    .map { it.name to it.relativePath },
                                onTrash = { item ->
                                    launchConsent(
                                        MediaRepository.trashRequest(
                                            context, listOf(item.uri), true
                                        )
                                    )
                                },
                                onFavorite = { item ->
                                    launchConsent(
                                        MediaRepository.favoriteRequest(
                                            context, listOf(item.uri), true
                                        )
                                    )
                                },
                                onMove = { item, path ->
                                    launchConsent(
                                        MediaRepository.moveToAlbum(
                                            context, listOf(item.uri), path
                                        )
                                    )
                                },
                                onBackup = { item ->
                                    val baidu =
                                        com.cjy.gallery.data.CloudStore.baiduConnected(context)
                                    val drive =
                                        com.cjy.gallery.data.CloudStore.driveConnected(context)
                                    if (!baidu && !drive) {
                                        Toast.makeText(
                                            context,
                                            "先去「云盘」页连接云盘",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    } else {
                                        scope.launch {
                                            val err = backupToCloud(
                                                context,
                                                if (baidu) {
                                                    com.cjy.gallery.data.CloudProvider.BAIDU
                                                } else {
                                                    com.cjy.gallery.data.CloudProvider.DRIVE
                                                },
                                                item
                                            )
                                            Toast.makeText(
                                                context,
                                                if (err == null) "已备份到云盘"
                                                else "备份失败：$err",
                                                Toast.LENGTH_LONG
                                            ).show()
                                        }
                                    }
                                },
                                onUndo = { last ->
                                    when (last.action) {
                                        OrganizeAction.TRASH -> launchConsent(
                                            MediaRepository.trashRequest(
                                                context, listOf(last.item.uri), false
                                            )
                                        )
                                        OrganizeAction.FAVORITE -> launchConsent(
                                            MediaRepository.favoriteRequest(
                                                context, listOf(last.item.uri), false
                                            )
                                        )
                                        OrganizeAction.MOVE -> launchConsent(
                                            MediaRepository.moveToAlbum(
                                                context, listOf(last.item.uri), last.fromPath
                                            )
                                        )
                                        OrganizeAction.KEEP -> {}
                                    }
                                },
                                onExit = { tab = Tab.PHOTOS }
                            )
                        }
                    }
                    Tab.CLOUD -> CloudTab()
                    Tab.TRASH -> TrashList(
                        items = trashed,
                        onRestore = { item ->
                            launchConsent(
                                MediaRepository.trashRequest(context, listOf(item.uri), false)
                            )
                        },
                        onDeleteForever = { item ->
                            launchConsent(
                                MediaRepository.deleteRequest(context, listOf(item.uri))
                            )
                        }
                    )
                }
            }
        }
        if (showCreateAlbum) {
            var albumName by remember { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { showCreateAlbum = false },
                title = { Text("新建相册") },
                text = {
                    OutlinedTextField(
                        value = albumName,
                        onValueChange = { albumName = it },
                        label = { Text("相册名称") },
                        singleLine = true
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        if (albumName.isNotBlank()) {
                            GalleryPrefs.addCustomAlbum(context, albumName)
                            showCreateAlbum = false
                            Toast.makeText(context, "相册已创建，把照片移进来即可", Toast.LENGTH_SHORT).show()
                        }
                    }) { Text("创建") }
                },
                dismissButton = {
                    TextButton(onClick = { showCreateAlbum = false }) { Text("取消") }
                }
            )
        }

        albumMenuTarget?.let { album ->
            var renameText by remember(album.bucketId) { mutableStateOf(album.name) }
            var showRename by remember { mutableStateOf(false) }
            var showDelete by remember { mutableStateOf(false) }
            AlertDialog(
                onDismissRequest = { albumMenuTarget = null },
                title = { Text(album.name) },
                text = {
                    Column {
                        TextButton(onClick = { showRename = true }) { Text("重命名相册") }
                        TextButton(onClick = {
                            // Cover = newest item of the album
                            items.filter { it.bucketId == album.bucketId }
                                .maxByOrNull { it.displayDateMs }?.let {
                                    GalleryPrefs.setAlbumCoverId(context, album.bucketId, it.id)
                                }
                            albumMenuTarget = null
                            Toast.makeText(context, "封面已更新", Toast.LENGTH_SHORT).show()
                        }) { Text("用最新一张做封面") }
                        TextButton(onClick = { showDelete = true }) {
                            Text("删除相册（照片保留）", color = Color(0xFFFF5252))
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = { albumMenuTarget = null }) { Text("关闭") }
                }
            )
            if (showRename) {
                AlertDialog(
                    onDismissRequest = { showRename = false },
                    title = { Text("重命名相册") },
                    text = {
                        OutlinedTextField(
                            value = renameText,
                            onValueChange = { renameText = it },
                            singleLine = true
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            val newPath = "Pictures/${renameText.trim()}/"
                            val albumItems = items.filter { it.bucketId == album.bucketId }
                            if (albumItems.isNotEmpty()) {
                                launchConsent(
                                    MediaRepository.moveToAlbum(
                                        context, albumItems.map { it.uri }, newPath
                                    )
                                )
                            }
                            GalleryPrefs.renameCustomAlbum(context, album.relativePath, renameText)
                            showRename = false
                            albumMenuTarget = null
                        }) { Text("确定") }
                    },
                    dismissButton = {
                        TextButton(onClick = { showRename = false }) { Text("取消") }
                    }
                )
            }
            if (showDelete) {
                AlertDialog(
                    onDismissRequest = { showDelete = false },
                    title = { Text("删除相册？") },
                    text = { Text("相册里的照片会移到「Pictures」根目录，不会被删除。") },
                    confirmButton = {
                        TextButton(onClick = {
                            val albumItems = items.filter { it.bucketId == album.bucketId }
                            if (albumItems.isNotEmpty()) {
                                launchConsent(
                                    MediaRepository.moveToAlbum(
                                        context, albumItems.map { it.uri }, "Pictures/"
                                    )
                                )
                            }
                            GalleryPrefs.removeCustomAlbum(context, album.relativePath)
                            showDelete = false
                            albumMenuTarget = null
                        }) { Text("删除相册") }
                    },
                    dismissButton = {
                        TextButton(onClick = { showDelete = false }) { Text("取消") }
                    }
                )
            }
        }
                } // else (Scaffold)
            } // AnimatedContent
        } // SharedTransitionLayout

        if (showManageMediaTip) {
            AlertDialog(
                onDismissRequest = { showManageMediaTip = false },
                title = { Text("开启无弹窗整理") },
                text = {
                    Text(
                        "开启「媒体管理」权限后，删除/收藏/移动照片时不用每张都点确认，" +
                            "整理模式会顺滑很多。要去开启吗？"
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        showManageMediaTip = false
                        if (Build.VERSION.SDK_INT >= 31) {
                            runCatching {
                                context.startActivity(
                                    Intent(Settings.ACTION_REQUEST_MANAGE_MEDIA)
                                )
                            }
                        }
                    }) { Text("去开启") }
                },
                dismissButton = {
                    TextButton(onClick = { showManageMediaTip = false }) { Text("以后再说") }
                }
            )
        }
    }
}

private suspend fun reloadAll(
    context: android.content.Context,
    setItems: (List<MediaItem>) -> Unit,
    setTrashed: (List<MediaItem>) -> Unit
) {
    setItems(MediaRepository.loadMedia(context, trashedOnly = false))
    setTrashed(MediaRepository.loadMedia(context, trashedOnly = true))
}

private fun checkMediaPermission(context: android.content.Context): Boolean {
    val img = ContextCompat.checkSelfPermission(
        context, Manifest.permission.READ_MEDIA_IMAGES
    ) == PackageManager.PERMISSION_GRANTED
    val vid = ContextCompat.checkSelfPermission(
        context, Manifest.permission.READ_MEDIA_VIDEO
    ) == PackageManager.PERMISSION_GRANTED
    return img || vid
}

@Composable
private fun PermissionScreen(onRequest: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("拉画相册需要读取照片和视频", color = Color.White, fontSize = 18.sp)
            Spacer(Modifier.height(16.dp))
            Button(onClick = onRequest) { Text("授权") }
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class, ExperimentalFoundationApi::class)
@Composable
private fun PhotoGrid(
    items: List<MediaItem>,
    columns: Int,
    groupMode: GroupMode,
    selection: Set<Long>,
    sharedScope: SharedTransitionScope,
    animatedScope: androidx.compose.animation.AnimatedVisibilityScope,
    onColumnsChange: (Int) -> Unit,
    onOpen: (MediaItem) -> Unit,
    onLongPress: (MediaItem) -> Unit
) {
    if (items.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("没有照片", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    val grouped = remember(items, groupMode) {
        when (groupMode) {
            GroupMode.DAY -> groupByDate(items)
            GroupMode.MONTH -> items.groupBy { monthLabel(it.displayDateMs) }
                .entries.map { it.key to it.value }
            GroupMode.NONE -> listOf("" to items)
        }
    }
    var pinchAccum by remember { mutableFloatStateOf(1f) }
    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        state = rememberLazyGridState(),
        modifier = Modifier.fillMaxSize()
            .pointerInput(columns) {
                detectTransformGestures { _, _, zoom, _ ->
                    pinchAccum *= zoom
                    if (pinchAccum > 1.25f && columns > 2) {
                        onColumnsChange(columns - 1)
                        pinchAccum = 1f
                    } else if (pinchAccum < 0.8f && columns < 6) {
                        onColumnsChange(columns + 1)
                        pinchAccum = 1f
                    }
                }
            },
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        grouped.forEach { (label, group) ->
            if (label.isNotEmpty()) {
                item(span = { GridItemSpan(columns) }, key = "h_$label") {
                    Text(
                        label,
                        color = MaterialTheme.colorScheme.onBackground,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    )
                }
            }
            items(group, key = { it.id }) { item ->
                GridThumb(
                    item = item,
                    selected = item.id in selection,
                    sharedScope = sharedScope,
                    animatedScope = animatedScope,
                    onClick = { onOpen(item) },
                    onLongClick = { onLongPress(item) },
                    modifier = Modifier.animateItem(
                        placementSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow
                        )
                    )
                )
            }
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class, ExperimentalFoundationApi::class)
@Composable
private fun GridThumb(
    item: MediaItem,
    selected: Boolean,
    sharedScope: SharedTransitionScope,
    animatedScope: androidx.compose.animation.AnimatedVisibilityScope,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var bmp by remember(item.id) { mutableStateOf(ThumbLoader.peek(item)) }
    LaunchedEffect(item.id) {
        if (bmp == null) bmp = ThumbLoader.load(context, item)
    }
    val placeholder = MaterialTheme.colorScheme.surfaceVariant
    Box(
        modifier
            .aspectRatio(1f)
            .background(placeholder)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Crossfade(targetState = bmp, animationSpec = tween(220), label = "thumb") { b ->
            if (b != null) {
                with(sharedScope) {
                    Image(
                        bitmap = b.asImageBitmap(),
                        contentDescription = item.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                            .sharedElement(
                                rememberSharedContentState(key = "media_${item.id}"),
                                animatedVisibilityScope = animatedScope
                            )
                    )
                }
            } else {
                Box(Modifier.fillMaxSize().background(placeholder))
            }
        }
        if (item.isVideo) {
            Row(
                Modifier.align(Alignment.BottomEnd).padding(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Filled.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(16.dp)
                )
                Text(formatTime(item.durationMs), color = Color.White, fontSize = 11.sp)
            }
        }
        if (item.isFavorite) {
            Icon(
                Icons.Filled.Favorite,
                contentDescription = "收藏",
                tint = Color(0xFFFF4081),
                modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(16.dp)
            )
        }
        item.badge?.let { badge ->
            Text(
                badge,
                color = Color.White,
                fontSize = 10.sp,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(4.dp)
                    .background(Color(0xCCB71C1C))
                    .padding(horizontal = 4.dp, vertical = 1.dp)
            )
        }
        AnimatedVisibility(
            visible = selected,
            enter = scaleIn(spring(Spring.DampingRatioMediumBouncy)) + fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopStart).padding(4.dp)
        ) {
            Icon(
                Icons.Filled.CheckCircle,
                contentDescription = "已选",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp)
                    .background(Color.White, CircleShape)
            )
        }
        if (selected) {
            Box(
                Modifier.fillMaxSize()
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.18f))
            )
        }
    }
}

private fun networkVideoItem(url: String): MediaItem {
    val name = url.substringAfterLast("/").substringBefore("?")
        .ifEmpty { "网络视频" }
    return MediaItem(
        id = -(url.hashCode().toLong() and 0x7fffffffL) - 100,
        uri = android.net.Uri.parse(url),
        name = name,
        isVideo = true,
        dateTakenMs = System.currentTimeMillis(),
        dateAddedSec = System.currentTimeMillis() / 1000,
        bucketId = -999,
        bucketName = "网络视频",
        relativePath = "",
        durationMs = 0,
        sizeBytes = 0,
        isFavorite = false,
        isTrashed = false,
        badge = if (url.contains(".m3u8", true)) "网络HLS" else "网络视频",
        playable = true
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AlbumList(
    items: List<MediaItem>,
    onOpenAlbum: (Long) -> Unit,
    onOpenPath: (String) -> Unit,
    onOpenCollection: (CollectionKind) -> Unit,
    onOpenHidden: () -> Unit,
    onAlbumMenu: (com.cjy.gallery.data.Album) -> Unit
) {
    val context = LocalContext.current
    val albums = remember(items) { MediaRepository.albumsOf(items) }
    val custom = remember { GalleryPrefs.customAlbums(context) }
    val collections = listOf(
        CollectionKind.FAVORITES to items.count { it.isFavorite },
        CollectionKind.SCREENSHOTS to items.count { isScreenshot(it) },
        CollectionKind.DOWNLOADS to items.count { isDownload(it) },
        CollectionKind.VIDEOS to items.count { it.isVideo },
        CollectionKind.GIF to items.count { isGif(it) },
        CollectionKind.LARGE to minOf(100, items.size)
    )
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item(span = { GridItemSpan(2) }) {
            Text(
                "智能相册",
                fontWeight = FontWeight.Bold, fontSize = 16.sp,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }
        items(collections, key = { it.first.name }) { (kind, count) ->
            val cover = when (kind) {
                CollectionKind.FAVORITES -> items.firstOrNull { it.isFavorite }
                CollectionKind.SCREENSHOTS -> items.firstOrNull { isScreenshot(it) }
                CollectionKind.DOWNLOADS -> items.firstOrNull { isDownload(it) }
                CollectionKind.VIDEOS -> items.firstOrNull { it.isVideo }
                CollectionKind.GIF -> items.firstOrNull { isGif(it) }
                CollectionKind.LARGE -> items.maxByOrNull { it.sizeBytes }
            }
            AlbumCard(
                name = collectionLabel(kind),
                subtitle = "$count 项",
                coverItem = cover,
                onClick = { onOpenCollection(kind) },
                onLongClick = {}
            )
        }
        item(key = "hidden") {
            AlbumCard(
                name = "隐藏相册",
                subtitle = "需要验证",
                coverItem = null,
                lockIcon = true,
                onClick = onOpenHidden,
                onLongClick = {}
            )
        }
        item(span = { GridItemSpan(2) }) {
            Text(
                "我的相册",
                fontWeight = FontWeight.Bold, fontSize = 16.sp,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }
        items(custom, key = { "c_" + it.relativePath }) { c ->
            val albumItems = items.filter {
                it.relativePath.startsWith(c.relativePath, ignoreCase = true)
            }
            if (albumItems.isEmpty()) {
                AlbumCard(
                    name = c.name,
                    subtitle = "0 项 · 把照片移进来",
                    coverItem = null,
                    onClick = { onOpenPath(c.relativePath) },
                    onLongClick = {}
                )
            }
        }
        items(albums, key = { it.bucketId }) { album ->
            val albumItems = items.filter { it.bucketId == album.bucketId }
            val coverId = GalleryPrefs.albumCoverId(context, album.bucketId)
            val cover = albumItems.firstOrNull { it.id == coverId } ?: albumItems.firstOrNull()
            AlbumCard(
                name = album.name,
                subtitle = "${album.count} 项 · ${formatBytes(albumItems.sumOf { it.sizeBytes })}",
                coverItem = cover,
                onClick = { onOpenAlbum(album.bucketId) },
                onLongClick = { onAlbumMenu(album) }
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AlbumCard(
    name: String,
    subtitle: String,
    coverItem: MediaItem?,
    lockIcon: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    Column(
        Modifier
            .padding(4.dp)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            if (lockIcon) {
                Icon(
                    Icons.Filled.Lock,
                    contentDescription = name,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(40.dp)
                )
            } else if (coverItem != null) {
                AsyncImage(
                    model = coverItem.uri,
                    contentDescription = name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(name, color = MaterialTheme.colorScheme.onBackground, fontSize = 15.sp)
        Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
    }
}

@OptIn(
    ExperimentalFoundationApi::class,
    ExperimentalSharedTransitionApi::class,
)
@Composable
private fun ViewerScreen(
    items: List<MediaItem>,
    startIndex: Int,
    sharedScope: SharedTransitionScope,
    animatedScope: androidx.compose.animation.AnimatedVisibilityScope,
    onClose: () -> Unit,
    onTrash: (MediaItem) -> Unit,
    onRestore: (MediaItem) -> Unit,
    onFavorite: (MediaItem) -> Unit,
    onMove: (MediaItem, String) -> Unit,
    onHide: (MediaItem) -> Unit,
    onSaved: () -> Unit,
    albums: List<Pair<String, String>>
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(initialPage = startIndex) { items.size }
    val current = items.getOrNull(pagerState.currentPage)
    var isFullscreen by remember { mutableStateOf(false) }
    var chromeVisible by remember { mutableStateOf(true) }
    var showDetails by remember { mutableStateOf(false) }
    var showOcr by remember { mutableStateOf(false) }
    var showEditor by remember { mutableStateOf(false) }
    var showOverflow by remember { mutableStateOf(false) }
    var showRename by remember { mutableStateOf(false) }
    var showWallpaper by remember { mutableStateOf(false) }
    var moveMode by remember { mutableStateOf<String?>(null) } // "move" | "copy"
    var slideshow by remember { mutableStateOf(false) }
    var dragY by remember { mutableFloatStateOf(0f) }
    var backProgress by remember { mutableFloatStateOf(0f) }
    var showMediaStrip by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    // Screen adaptation: cover (compact portrait), inner (expanded),
    // landscape and split-screen all derive from the current window size.
    val config = LocalConfiguration.current
    val landscape = config.screenWidthDp > config.screenHeightDp
    val showLabels = LocalDensity.current.fontScale <= 1.3f && !landscape

    fun deleteWithUndo(item: MediaItem) {
        if (item.filePath == null && item.uri.scheme != "content") {
            Toast.makeText(context, "网络视频不能删除", Toast.LENGTH_SHORT).show()
            return
        }
        onTrash(item)
        scope.launch {
            val result = snackbarHostState.showSnackbar(
                message = "已移到回收站",
                actionLabel = "撤销",
                duration = androidx.compose.material3.SnackbarDuration.Long
            )
            if (result == SnackbarResult.ActionPerformed) onRestore(item)
        }
    }

    // After a delete the list shrinks: keep the pager in range, close when
    // nothing is left.
    LaunchedEffect(items.size) {
        if (items.isEmpty()) {
            onClose()
        } else if (pagerState.currentPage >= items.size) {
            pagerState.scrollToPage(items.size - 1)
        }
    }

    // Predictive back: shrink toward the grid while swiping; cancel restores.
    PredictiveBackHandler { progress ->
        try {
            progress.collect { event -> backProgress = event.progress }
            onClose()
        } catch (e: kotlinx.coroutines.CancellationException) {
            backProgress = 0f
            throw e
        }
    }

    LaunchedEffect(isFullscreen) {
        val activity = context as? Activity ?: return@LaunchedEffect
        activity.requestedOrientation = if (isFullscreen) {
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    // Slideshow
    LaunchedEffect(slideshow, pagerState.currentPage) {
        if (slideshow && items.size > 1) {
            delay(GalleryPrefs.slideshowIntervalSec(context) * 1000L)
            if (slideshow) {
                val next = (pagerState.currentPage + 1) % items.size
                pagerState.animateScrollToPage(next)
            }
        }
    }

    if (showEditor && current != null && !current.isVideo) {
        BackHandler { showEditor = false }
        PhotoEditor(
            item = current,
            onClose = { showEditor = false },
            onSaved = onSaved
        )
        return
    }

    val dismissScale = 1f - 0.18f * backProgress
    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .graphicsLayer {
                scaleX = dismissScale
                scaleY = dismissScale
                alpha = 1f - 0.35f * backProgress
                translationY = dragY
            }
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragEnd = {
                        if (dragY > 220f) onClose()
                        dragY = 0f
                    },
                    onDragCancel = { dragY = 0f }
                ) { change, dragAmount ->
                    if (dragAmount > 0) {
                        change.consume()
                        dragY += dragAmount
                    }
                }
            }
    ) {
        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
            val item = items[page]
            with(sharedScope) {
                Box(
                    Modifier.fillMaxSize().sharedElement(
                        rememberSharedContentState(key = "media_${item.id}"),
                        animatedVisibilityScope = animatedScope
                    )
                ) {
                    if (item.isVideo) {
                        VideoPlayer(
                            uri = item.uri,
                            modifier = Modifier.fillMaxSize(),
                            autoPlay = page == pagerState.currentPage && !slideshow,
                            onFullscreen = { isFullscreen = !isFullscreen },
                            cacheKey = item.cacheKey,
                            filePath = item.filePath,
                            displayName = item.name,
                            chromeVisible = chromeVisible,
                            onToggleChrome = { chromeVisible = !chromeVisible },
                            mediaItem = item,
                            onMediaSaved = onSaved,
                            isFavorite = item.isFavorite,
                            onFavorite = { onFavorite(item) },
                            onShare = {
                                context.startActivity(
                                    MediaOps.shareIntent(context, listOf(item))
                                )
                            },
                            onDelete = { deleteWithUndo(item) },
                            onOpenMediaStrip = { showMediaStrip = true },
                            onShowDetails = { showDetails = true }
                        )
                    } else {
                        ZoomablePhoto(item, onTap = { chromeVisible = !chromeVisible })
                    }
                }
            }
        }

        // Top chrome
        AnimatedVisibility(
            visible = chromeVisible,
            enter = slideInVertically(
                spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)
            ) { -it } + fadeIn(),
            exit = slideOutVertically(
                spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)
            ) { -it } + fadeOut()
        ) {
            Box(
                Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.45f))
                    .windowInsetsPadding(WindowInsets.statusBars)
            ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onClose) {
                    Icon(Icons.Filled.ArrowBack, contentDescription = "返回", tint = Color.White)
                }
                Text(
                    current?.name ?: "",
                    color = Color.White,
                    fontSize = 14.sp,
                    maxLines = 1,
                    modifier = Modifier.weight(1f)
                )
                if (current != null) {
                    if (current.isVideo && items.size > 1) {
                        IconButton(onClick = { showMediaStrip = true }) {
                            Icon(
                                Icons.Filled.GridView,
                                contentDescription = "选图",
                                tint = Color.White
                            )
                        }
                    }
                    IconButton(onClick = { showDetails = true }) {
                        Icon(Icons.Filled.Info, contentDescription = "详情", tint = Color.White)
                    }
                    BackupButton(current)
                    Box {
                        IconButton(onClick = { showOverflow = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "更多", tint = Color.White)
                        }
                        DropdownMenu(
                            expanded = showOverflow,
                            onDismissRequest = { showOverflow = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("详情") },
                                onClick = { showOverflow = false; showDetails = true }
                            )
                            if (!current.isVideo) {
                                DropdownMenuItem(
                                    text = { Text("设为壁纸") },
                                    onClick = { showOverflow = false; showWallpaper = true }
                                )
                                DropdownMenuItem(
                                    text = { Text("提取文字") },
                                    onClick = { showOverflow = false; showOcr = true }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("重命名") },
                                onClick = { showOverflow = false; showRename = true }
                            )
                            DropdownMenuItem(
                                text = { Text("移到相册") },
                                onClick = { showOverflow = false; moveMode = "move" }
                            )
                            DropdownMenuItem(
                                text = { Text("复制到相册") },
                                onClick = { showOverflow = false; moveMode = "copy" }
                            )
                            DropdownMenuItem(
                                text = { Text("设为相册封面") },
                                onClick = {
                                    showOverflow = false
                                    GalleryPrefs.setAlbumCoverId(context, current.bucketId, current.id)
                                    Toast.makeText(context, "已设为封面", Toast.LENGTH_SHORT).show()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(if (slideshow) "停止幻灯片" else "幻灯片播放") },
                                onClick = { showOverflow = false; slideshow = !slideshow }
                            )
                            DropdownMenuItem(
                                text = { Text("用其他应用打开") },
                                onClick = {
                                    showOverflow = false
                                    runCatching { context.startActivity(MediaOps.openWithIntent(current)) }
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("隐藏") },
                                onClick = { showOverflow = false; onHide(current) }
                            )
                        }
                    }
                }
            }
            }
        }

        // Bottom chrome: ONE system, content depends on media type.
        // Photo mode: media filmstrip + action bar. Video mode: the
        // VideoPlayer owns the bottom bar (time pill + frame scrubber +
        // actions); stacking the photo chrome on top of it was the
        // build-19 overlap bug. Adjacent media in video mode is reached
        // by swiping the video or via the "选图" overlay sheet below.
        val isVideo = current?.isVideo == true
        AnimatedVisibility(
            visible = chromeVisible && !isVideo,
            enter = slideInVertically(
                spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)
            ) { it } + fadeIn(),
            exit = slideOutVertically(
                spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)
            ) { it } + fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Box(
                Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.55f))
                    .windowInsetsPadding(WindowInsets.navigationBars),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    Modifier.widthIn(max = 720.dp).fillMaxWidth()
                        .padding(top = 6.dp, bottom = 8.dp)
                ) {
                    if (items.size > 1) {
                        Filmstrip(
                            items = items,
                            currentIndex = pagerState.currentPage,
                            onJump = { idx ->
                                scope.launch { pagerState.animateScrollToPage(idx) }
                            }
                        )
                    }
                    if (current != null) {
                        Row(
                            Modifier.fillMaxWidth().height(64.dp)
                                .padding(horizontal = 8.dp),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ViewerAction(
                                icon = if (current.isFavorite) Icons.Filled.Favorite
                                else Icons.Filled.FavoriteBorder,
                                label = "收藏",
                                tint = if (current.isFavorite) Color(0xFFFF4081) else Color.White,
                                showLabel = showLabels
                            ) { onFavorite(current) }
                            ViewerAction(
                                Icons.Filled.AutoAwesome, "增强", showLabel = showLabels
                            ) { showEditor = true }
                            ViewerAction(
                                Icons.Filled.Edit, "编辑", showLabel = showLabels
                            ) { showEditor = true }
                            ViewerAction(
                                Icons.Filled.Share, "分享", showLabel = showLabels
                            ) {
                                context.startActivity(
                                    MediaOps.shareIntent(context, listOf(current))
                                )
                            }
                            ViewerAction(
                                Icons.Filled.Delete, "删除", showLabel = showLabels
                            ) { deleteWithUndo(current) }
                        }
                    }
                }
            }
        }

        // Media-strip overlay sheet (video mode "选图"): temporary, sits
        // above everything and never stacks with the scrubber.
        if (showMediaStrip) {
            BackHandler { showMediaStrip = false }
        }
        AnimatedVisibility(
            visible = showMediaStrip,
            enter = slideInVertically(
                spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)
            ) { it } + fadeIn(),
            exit = slideOutVertically(
                spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)
            ) { it } + fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Box(
                Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.9f))
                    .windowInsetsPadding(WindowInsets.navigationBars),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    Modifier.widthIn(max = 720.dp).fillMaxWidth()
                        .padding(bottom = 8.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "全部媒体",
                            color = Color.White,
                            fontSize = 13.sp,
                            modifier = Modifier.weight(1f).padding(start = 8.dp)
                        )
                        IconButton(onClick = { showMediaStrip = false }) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = "关闭",
                                tint = Color.White
                            )
                        }
                    }
                    Filmstrip(
                        items = items,
                        currentIndex = pagerState.currentPage,
                        onJump = { idx ->
                            scope.launch { pagerState.animateScrollToPage(idx) }
                            showMediaStrip = false
                        },
                        heightDp = 76.dp,
                        selectedSize = 64,
                        normalSize = 54
                    )
                }
            }
        }

        // Delete-undo snackbar, parked above whichever chrome is showing.
        val navBottom = WindowInsets.navigationBars.asPaddingValues()
            .calculateBottomPadding()
        val snackBottom by animateDpAsState(
            targetValue = navBottom + when {
                !chromeVisible -> 16.dp
                isVideo -> 212.dp
                else -> 140.dp
            },
            animationSpec = spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow),
            label = "snackBottom"
        )
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter)
                .padding(bottom = snackBottom, start = 16.dp, end = 16.dp)
        )

        if (slideshow) {
            Text(
                "幻灯片播放中 · 点按任意处停止",
                color = Color.White, fontSize = 12.sp,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 64.dp)
                    .background(Color.Black.copy(alpha = 0.5f))
                    .padding(horizontal = 10.dp, vertical = 4.dp)
                    .clickable { slideshow = false }
            )
        }
    }

    if (showDetails && current != null) {
        DetailsSheet(item = current, onDismiss = { showDetails = false })
    }
    if (showOcr && current != null) {
        OcrDialog(item = current, onDismiss = { showOcr = false })
    }
    if (showRename && current != null) {
        var newName by remember(current.id) {
            mutableStateOf(current.name.substringBeforeLast('.'))
        }
        AlertDialog(
            onDismissRequest = { showRename = false },
            title = { Text("重命名") },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showRename = false
                    val pending = MediaOps.renameRequest(context, current, newName)
                    if (pending != null) {
                        Toast.makeText(context, "需要系统确认后生效", Toast.LENGTH_SHORT).show()
                    }
                    onSaved()
                }) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { showRename = false }) { Text("取消") }
            }
        )
    }
    if (showWallpaper && current != null) {
        AlertDialog(
            onDismissRequest = { showWallpaper = false },
            title = { Text("设为壁纸") },
            text = {
                Column {
                    listOf(
                        android.app.WallpaperManager.FLAG_SYSTEM to "主屏幕",
                        android.app.WallpaperManager.FLAG_LOCK to "锁屏",
                        (android.app.WallpaperManager.FLAG_SYSTEM or
                            android.app.WallpaperManager.FLAG_LOCK) to "主屏幕和锁屏"
                    ).forEach { (flag, label) ->
                        TextButton(onClick = {
                            showWallpaper = false
                            scope.launch {
                                val ok = MediaOps.setWallpaper(context, current, flag)
                                Toast.makeText(
                                    context,
                                    if (ok) "壁纸已设置" else "设置失败",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }) { Text(label) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showWallpaper = false }) { Text("取消") }
            }
        )
    }
    moveMode?.let { mode ->
        if (current != null) {
            AlbumPickerSheet(
                albums = albums,
                title = if (mode == "move") "移到相册" else "复制到相册",
                onDismiss = { moveMode = null },
                onPick = { path ->
                    moveMode = null
                    if (mode == "move") {
                        onMove(current, path)
                    } else {
                        scope.launch {
                            val ok = MediaOps.copyToAlbum(context, current, path)
                            Toast.makeText(
                                context,
                                if (ok) "已复制" else "复制失败",
                                Toast.LENGTH_SHORT
                            ).show()
                            if (ok) onSaved()
                        }
                    }
                }
            )
        }
    }
}

@Composable
private fun ViewerAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color = Color.White,
    showLabel: Boolean = true,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable { onClick() }
            .padding(horizontal = 6.dp, vertical = 4.dp)
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(24.dp))
        if (showLabel) {
            Text(label, color = Color.White, fontSize = 11.sp, maxLines = 1)
        }
    }
}

@Composable
private fun Filmstrip(
    items: List<MediaItem>,
    currentIndex: Int,
    onJump: (Int) -> Unit,
    heightDp: androidx.compose.ui.unit.Dp = 58.dp,
    selectedSize: Int = 52,
    normalSize: Int = 42
) {
    val context = LocalContext.current
    val listState = rememberLazyListState()
    LaunchedEffect(currentIndex) {
        if (items.isNotEmpty()) {
            listState.animateScrollToItem(
                index = currentIndex.coerceIn(0, items.size - 1),
                scrollOffset = -160
            )
        }
    }
    LazyRow(
        state = listState,
        modifier = Modifier.fillMaxWidth().height(heightDp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        rowItems(items.indices.toList(), key = { items[it].id }) { idx ->
            val item = items[idx]
            var bmp by remember(item.id) { mutableStateOf(ThumbLoader.peek(item)) }
            LaunchedEffect(item.id) {
                if (bmp == null) bmp = ThumbLoader.load(context, item)
            }
            val selected = idx == currentIndex
            val size by animateFloatAsState(
                targetValue = if (selected) selectedSize.toFloat() else normalSize.toFloat(),
                animationSpec = spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium),
                label = "filmstripSize"
            )
            Box(
                Modifier.size(size.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.DarkGray)
                    .clickable { onJump(idx) }
            ) {
                bmp?.let {
                    Image(
                        bitmap = it.asImageBitmap(),
                        contentDescription = item.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                if (selected) {
                    Box(
                        Modifier.fillMaxSize()
                            .background(Color.White.copy(alpha = 0.12f))
                    )
                }
            }
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun BackupButton(item: MediaItem) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showPicker by remember { mutableStateOf(false) }
    var uploading by remember { mutableStateOf(false) }

    IconButton(
        onClick = {
            val baidu = com.cjy.gallery.data.CloudStore.baiduConnected(context)
            val drive = com.cjy.gallery.data.CloudStore.driveConnected(context)
            when {
                !baidu && !drive -> Toast.makeText(
                    context, "先去「云盘」页连接百度网盘或 Google Drive", Toast.LENGTH_LONG
                ).show()
                baidu && drive -> showPicker = true
                else -> {
                    uploading = true
                    scope.launch {
                        val err = backupToCloud(
                            context,
                            if (baidu) com.cjy.gallery.data.CloudProvider.BAIDU
                            else com.cjy.gallery.data.CloudProvider.DRIVE,
                            item
                        )
                        uploading = false
                        Toast.makeText(
                            context,
                            if (err == null) "已备份到云盘" else "备份失败：$err",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        },
        enabled = !uploading
    ) {
        if (uploading) {
            androidx.compose.material3.LoadingIndicator(Modifier.size(22.dp))
        } else {
            Icon(
                androidx.compose.material.icons.Icons.Filled.CloudUpload,
                contentDescription = "备份到云盘",
                tint = Color.White
            )
        }
    }

    if (showPicker) {
        AlertDialog(
            onDismissRequest = { showPicker = false },
            title = { Text("备份到哪个云盘？") },
            text = {
                Column {
                    TextButton(onClick = {
                        showPicker = false
                        uploading = true
                        scope.launch {
                            val err = backupToCloud(
                                context, com.cjy.gallery.data.CloudProvider.BAIDU, item
                            )
                            uploading = false
                            Toast.makeText(
                                context,
                                if (err == null) "已备份到百度网盘" else "备份失败：$err",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }) { Text("百度网盘") }
                    TextButton(onClick = {
                        showPicker = false
                        uploading = true
                        scope.launch {
                            val err = backupToCloud(
                                context, com.cjy.gallery.data.CloudProvider.DRIVE, item
                            )
                            uploading = false
                            Toast.makeText(
                                context,
                                if (err == null) "已备份到 Google Drive" else "备份失败：$err",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }) { Text("Google Drive") }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showPicker = false }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun ZoomablePhoto(item: MediaItem, onTap: () -> Unit = {}) {
    val context = LocalContext.current
    var scale by remember(item.id) { mutableFloatStateOf(1f) }
    var offset by remember(item.id) { mutableStateOf(Offset.Zero) }
    val animatedScale by animateFloatAsState(
        targetValue = scale,
        animationSpec = spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow),
        label = "photoZoom"
    )
    // Motion photo (Samsung/Google): embedded MP4, plays on long-press
    var motionFile by remember(item.id) { mutableStateOf<java.io.File?>(null) }
    var motionPlaying by remember(item.id) { mutableStateOf(false) }
    LaunchedEffect(item.id) {
        motionFile = MediaOps.extractMotionVideo(context, item)
    }
    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(item.id) {
                detectTransformGestures { _, pan, zoom, _ ->
                    scale = (scale * zoom).coerceIn(1f, 5f)
                    offset = if (scale <= 1f) Offset.Zero else offset + pan
                }
            }
            .pointerInput(item.id) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = { tapOffset ->
                        if (scale > 1f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            scale = 2.5f
                            offset = Offset(
                                (size.width / 2f - tapOffset.x) * 1.5f,
                                (size.height / 2f - tapOffset.y) * 1.5f
                            )
                        }
                    },
                    onLongPress = {
                        if (motionFile != null) motionPlaying = true
                    },
                    onPress = {
                        tryAwaitRelease()
                        motionPlaying = false
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        AsyncImage(
            model = item.uri,
            contentDescription = item.name,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = animatedScale
                    scaleY = animatedScale
                    translationX = offset.x
                    translationY = offset.y
                }
        )
        if (motionPlaying && motionFile != null) {
            VideoPlayer(
                uri = android.net.Uri.fromFile(motionFile!!),
                modifier = Modifier.fillMaxSize(),
                autoPlay = true,
                chromeVisible = false,
                cacheKey = "motion_${item.id}"
            )
        }
        if (motionFile != null && !motionPlaying) {
            Text(
                "动态照片 · 长按播放",
                color = Color.White, fontSize = 12.sp,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 120.dp)
                    .background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun TrashThumb(item: MediaItem) {
    val context = LocalContext.current
    var bmp by remember(item.id) { mutableStateOf(ThumbLoader.peek(item)) }
    LaunchedEffect(item.id) {
        if (bmp == null) bmp = ThumbLoader.load(context, item)
    }
    Box(
        Modifier.fillMaxWidth().aspectRatio(1f)
            .background(MaterialTheme.colorScheme.surfaceVariant)
    ) {
        bmp?.let {
            Image(
                bitmap = it.asImageBitmap(),
                contentDescription = item.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
private fun TrashList(
    items: List<MediaItem>,
    onRestore: (MediaItem) -> Unit,
    onDeleteForever: (MediaItem) -> Unit
) {
    if (items.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("回收站是空的", color = Color.Gray)
        }
        return
    }
    Column(Modifier.fillMaxSize()) {
        Text(
            "回收站保留 ${GalleryPrefs.trashRetentionDays(LocalContext.current)} 天，过期自动清理（系统回收站由安卓管理）",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
        )
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
        items(items, key = { it.id }) { item ->
            Column {
                TrashThumb(item)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    IconButton(onClick = { onRestore(item) }) {
                        Icon(
                            Icons.Filled.RestoreFromTrash,
                            contentDescription = "恢复",
                            tint = Color.White
                        )
                    }
                    IconButton(onClick = { onDeleteForever(item) }) {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = "彻底删除",
                            tint = Color(0xFFFF5252)
                        )
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun OrganizeFilterBar(
    filter: OrganizeFilter,
    onFilter: (OrganizeFilter) -> Unit,
    albums: List<com.cjy.gallery.data.Album>,
    selectedAlbum: Long?,
    onAlbum: (Long?) -> Unit,
    months: List<String>,
    selectedMonth: String?,
    onMonth: (String?) -> Unit
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            rowItems(
                listOf(
                    OrganizeFilter.ALL to "全部",
                    OrganizeFilter.SCREENSHOTS to "截图",
                    OrganizeFilter.VIDEOS to "视频",
                    OrganizeFilter.PHOTOS to "照片"
                )
            ) { (f, label) ->
                FilterChip(
                    selected = filter == f,
                    onClick = { onFilter(f) },
                    label = { Text(label) }
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                FilterChip(
                    selected = selectedAlbum == null,
                    onClick = { onAlbum(null) },
                    label = { Text("所有相册") }
                )
            }
            rowItems(albums) { album ->
                FilterChip(
                    selected = selectedAlbum == album.bucketId,
                    onClick = { onAlbum(album.bucketId) },
                    label = { Text(album.name) }
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                FilterChip(
                    selected = selectedMonth == null,
                    onClick = { onMonth(null) },
                    label = { Text("所有月份") }
                )
            }
            rowItems(months) { month ->
                FilterChip(
                    selected = selectedMonth == month,
                    onClick = { onMonth(month) },
                    label = { Text(month) }
                )
            }
        }
    }
}

private fun toggleSelection(current: Set<Long>, id: Long): Set<Long> =
    if (id in current) current - id else current + id

private fun isScreenshot(item: MediaItem): Boolean =
    item.bucketName.contains("Screenshot", ignoreCase = true) ||
        item.bucketName.contains("截图") ||
        item.relativePath.contains("Screenshots", ignoreCase = true)

private fun isGif(item: MediaItem): Boolean =
    item.name.endsWith(".gif", ignoreCase = true)

private fun isDownload(item: MediaItem): Boolean =
    item.relativePath.contains("Download", ignoreCase = true) ||
        item.bucketName.contains("Download", ignoreCase = true) ||
        (item.filePath?.contains("Download", ignoreCase = true) == true)

private fun collectionLabel(kind: CollectionKind): String = when (kind) {
    CollectionKind.FAVORITES -> "收藏"
    CollectionKind.SCREENSHOTS -> "截图"
    CollectionKind.DOWNLOADS -> "下载"
    CollectionKind.VIDEOS -> "视频"
    CollectionKind.GIF -> "GIF 动图"
    CollectionKind.LARGE -> "大文件"
}

private fun applyFilters(
    items: List<MediaItem>,
    albumFilter: Long?,
    albumPathFilter: String?,
    collection: CollectionKind?,
    query: String,
    type: TypeFilter,
    sort: SortMode
): List<MediaItem> {
    var result = items
    if (albumFilter != null) result = result.filter { it.bucketId == albumFilter }
    if (albumPathFilter != null) {
        result = result.filter {
            it.relativePath.equals(albumPathFilter, ignoreCase = true) ||
                it.relativePath.startsWith(albumPathFilter, ignoreCase = true)
        }
    }
    result = when (collection) {
        null -> result
        CollectionKind.FAVORITES -> result.filter { it.isFavorite }
        CollectionKind.SCREENSHOTS -> result.filter { isScreenshot(it) }
        CollectionKind.DOWNLOADS -> result.filter { isDownload(it) }
        CollectionKind.VIDEOS -> result.filter { it.isVideo }
        CollectionKind.GIF -> result.filter { isGif(it) }
        CollectionKind.LARGE -> result.sortedByDescending { it.sizeBytes }.take(100)
    }
    result = when (type) {
        TypeFilter.ALL -> result
        TypeFilter.PHOTOS -> result.filter { !it.isVideo }
        TypeFilter.VIDEOS -> result.filter { it.isVideo }
        TypeFilter.GIF -> result.filter { isGif(it) }
        TypeFilter.SCREENSHOTS -> result.filter { isScreenshot(it) }
        TypeFilter.FAVORITES -> result.filter { it.isFavorite }
    }
    if (query.isNotBlank()) {
        val q = query.trim().lowercase()
        result = result.filter {
            it.name.lowercase().contains(q) ||
                it.bucketName.lowercase().contains(q) ||
                SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
                    .format(java.util.Date(it.displayDateMs)).contains(q)
        }
    }
    result = when (sort) {
        SortMode.DATE_NEW -> result.sortedByDescending { it.displayDateMs }
        SortMode.DATE_OLD -> result.sortedBy { it.displayDateMs }
        SortMode.NAME -> result.sortedBy { it.name.lowercase() }
        SortMode.SIZE -> result.sortedByDescending { it.sizeBytes }
    }
    return result
}

private fun filterForOrganize(
    items: List<MediaItem>,
    filter: OrganizeFilter,
    album: Long?,
    month: String?
): List<MediaItem> {
    var result = items
    result = when (filter) {
        OrganizeFilter.ALL -> result
        OrganizeFilter.SCREENSHOTS -> result.filter {
            it.bucketName.contains("Screenshot", ignoreCase = true) ||
                it.bucketName.contains("截图") ||
                it.relativePath.contains("Screenshots", ignoreCase = true)
        }
        OrganizeFilter.VIDEOS -> result.filter { it.isVideo }
        OrganizeFilter.PHOTOS -> result.filter { !it.isVideo }
    }
    if (album != null) result = result.filter { it.bucketId == album }
    if (month != null) result = result.filter { monthLabel(it.displayDateMs) == month }
    return result
}

private fun monthsOf(items: List<MediaItem>): List<String> =
    items.map { monthLabel(it.displayDateMs) }.distinct()

private fun monthLabel(ms: Long): String =
    SimpleDateFormat("yyyy年M月", Locale.CHINA).format(ms)

private fun groupByDate(items: List<MediaItem>): List<Pair<String, List<MediaItem>>> {
    val fmt = SimpleDateFormat("yyyy年M月d日", Locale.CHINA)
    val today = Calendar.getInstance()
    val yesterday = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
    fun label(ms: Long): String {
        val cal = Calendar.getInstance().apply { timeInMillis = ms }
        return when {
            sameDay(cal, today) -> "今天"
            sameDay(cal, yesterday) -> "昨天"
            else -> fmt.format(ms)
        }
    }
    return items.groupBy { label(it.displayDateMs) }.entries.map { it.key to it.value }
}

private fun sameDay(a: Calendar, b: Calendar): Boolean =
    a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
        a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
