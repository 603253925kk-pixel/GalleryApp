package com.cjy.gallery.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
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
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items as lazyItems
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.collectAsState
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Swipe
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Slideshow
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import coil.compose.LocalImageLoader
import coil.request.ImageRequest
import com.cjy.gallery.data.GalleryPrefs
import com.cjy.gallery.data.GroupMode
import com.cjy.gallery.data.MediaItem
import com.cjy.gallery.data.MediaOps
import com.cjy.gallery.data.MediaRepository
import com.cjy.gallery.data.dedupedForDisplay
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

private enum class Tab { PHOTOS, ALBUMS, ORGANIZE, ENHANCE, CLOUD, TRASH }

private enum class TypeFilter {
    ALL, PHOTOS, VIDEOS, GIF, SCREENSHOTS, FAVORITES
}

private enum class CollectionKind { FAVORITES, SCREENSHOTS, DOWNLOADS, VIDEOS, GIF, LARGE }

private enum class OrganizeFilter { ALL, SCREENSHOTS, VIDEOS, PHOTOS }

// H5: savers so key UI state survives fold/unfold recreation and process death.
private fun <T : Enum<T>> enumSaver(values: Array<T>): Saver<T, String> = Saver(
    save = { it.name },
    restore = { name -> values.firstOrNull { it.name == name } ?: values.first() }
)

private fun <T : Enum<T>> nullableEnumSaver(values: Array<T>): Saver<T?, String> = Saver(
    save = { it?.name ?: "" },
    restore = { name -> values.firstOrNull { it.name == name } }
)

private val longSetSaver: Saver<Set<Long>, Any> = listSaver(
    save = { it.toList() },
    restore = { it.toSet() }
)

private val longListSaver: Saver<List<Long>, Any> = listSaver(
    save = { it },
    restore = { it }
)

// L15: shared formatters (main-thread use only) instead of one per item.
private val searchDateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
private val monthFmt = SimpleDateFormat("yyyy年M月", Locale.CHINA)

/** H18: image/video/partial media access, tracked separately. */
private data class MediaAccess(
    val images: Boolean,
    val videos: Boolean,
    val partial: Boolean
) {
    val any: Boolean get() = images || videos || partial
    val full: Boolean get() = images && videos
}

private fun checkMediaAccess(context: android.content.Context): MediaAccess {
    fun granted(p: String) = ContextCompat.checkSelfPermission(
        context, p
    ) == PackageManager.PERMISSION_GRANTED
    val partial = Build.VERSION.SDK_INT >= 34 &&
        granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    return MediaAccess(
        images = granted(Manifest.permission.READ_MEDIA_IMAGES),
        videos = granted(Manifest.permission.READ_MEDIA_VIDEO),
        partial = partial
    )
}

@OptIn(
    ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
    androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi::class,
    ExperimentalSharedTransitionApi::class,
    ExperimentalFoundationApi::class
)
@Composable
fun GalleryApp(intentTick: Int = 0) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // H18: partial ("select photos") access is a usable state, not a dead end.
    var mediaAccess by remember { mutableStateOf(checkMediaAccess(context)) }
    val hasPermission = mediaAccess.any
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        mediaAccess = checkMediaAccess(context)
    }
    fun requestMediaPermissions() {
        val perms = mutableListOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO
        )
        if (Build.VERSION.SDK_INT >= 34) {
            perms += Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
        }
        permissionLauncher.launch(perms.toTypedArray())
    }

    var items by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var trashed by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var scanning by remember { mutableStateOf(false) }
    var scannedCount by remember { mutableIntStateOf(0) }
    var hasAllFiles by remember {
        mutableStateOf(com.cjy.gallery.data.FileScanner.hasAllFilesAccess())
    }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showDuplicates by rememberSaveable { mutableStateOf(false) }
    var showPeoplePlaces by rememberSaveable { mutableStateOf(false) }
    var peoplePlacesRoute by rememberSaveable { mutableStateOf("people") }
    var showHidden by rememberSaveable { mutableStateOf(false) }
    var networkItem by remember { mutableStateOf<MediaItem?>(null) }
    var externalItem by remember { mutableStateOf<MediaItem?>(null) }
    var tab by rememberSaveable(stateSaver = enumSaver(Tab.values())) {
        mutableStateOf(Tab.PHOTOS)
    }
    // H5+H7: the viewer stores ids (saveable) and resolves items live, so
    // deletions shrink the visible pager immediately.
    var viewerIds by rememberSaveable(stateSaver = longListSaver) {
        mutableStateOf<List<Long>>(emptyList())
    }
    var viewerStartId by rememberSaveable { mutableStateOf(Long.MIN_VALUE) }
    var viewerStartMs by rememberSaveable { mutableLongStateOf(0L) }
    var showSmartSearch by rememberSaveable { mutableStateOf(false) }
    var showCleanup by rememberSaveable { mutableStateOf(false) }
    var showDefaultPage by rememberSaveable { mutableStateOf(false) }
    var pickMode by remember { mutableStateOf(false) }
    var pickMultiple by remember { mutableStateOf(false) }
    var externalItems by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var startInEditor by remember { mutableStateOf(false) }
    var albumFilter by rememberSaveable { mutableStateOf<Long?>(null) }
    var albumPathFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var collectionFilter by rememberSaveable(
        stateSaver = nullableEnumSaver(CollectionKind.values())
    ) { mutableStateOf<CollectionKind?>(null) }
    // Grid / search / selection
    var gridColumns by remember { mutableIntStateOf(GalleryPrefs.gridColumns(context)) }
    var sortMode by remember { mutableStateOf(GalleryPrefs.sortMode(context)) }
    var groupMode by remember { mutableStateOf(GalleryPrefs.groupMode(context)) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var typeFilter by rememberSaveable(stateSaver = enumSaver(TypeFilter.values())) {
        mutableStateOf(TypeFilter.ALL)
    }
    var selection by rememberSaveable(stateSaver = longSetSaver) {
        mutableStateOf<Set<Long>>(emptySet())
    }
    val selectionMode = selection.isNotEmpty()
    var showMovePicker by remember { mutableStateOf(false) }
    // M19: grid scroll states live in the shell (saveable), so overlays and
    // tab switches never reset scroll position.
    val photosGridState = rememberLazyGridState()
    val albumsGridState = rememberLazyGridState()
    val trashGridState = rememberLazyGridState()
    var themeMode by remember { mutableStateOf(GalleryPrefs.themeMode(context)) }
    var dynamicColor by remember { mutableStateOf(GalleryPrefs.dynamicColor(context)) }
    var showCreateAlbum by remember { mutableStateOf(false) }
    // 自动添加规则编辑目标 + 成员集合缓存（path -> cacheKeys）。
    var ruleEditorTarget by remember {
        mutableStateOf<com.cjy.gallery.data.CustomAlbum?>(null)
    }
    var autoRefresh by remember { mutableIntStateOf(0) }
    var sortMenuOpen by remember { mutableStateOf(false) }
    var albumMenuTarget by remember { mutableStateOf<com.cjy.gallery.data.Album?>(null) }
    // Batch subtitle sheet: preselect key like "bucket:123" /
    // "path:Pictures/X/" / "col:VIDEOS" / "all"; null = no preselect.
    var showBatchSubtitles by remember { mutableStateOf(false) }
    var batchPreselect by remember { mutableStateOf<String?>(null) }
    var organizeFilter by rememberSaveable(
        stateSaver = enumSaver(OrganizeFilter.values())
    ) { mutableStateOf(OrganizeFilter.ALL) }
    var organizeAlbum by rememberSaveable { mutableStateOf<Long?>(null) }
    var organizeMonth by rememberSaveable { mutableStateOf<String?>(null) }
    // Build-40: organize session hoisted here so opening the viewer
    // from a card (which swaps the shell composition) preserves the
    // queue snapshot, position and undo state. A new session is
    // captured only when the filter key changes while the organize
    // tab is active and the library has loaded.
    var organizeSession by remember { mutableStateOf<OrganizeSessionState?>(null) }
    var organizeSessionKey by remember { mutableStateOf<List<Any?>?>(null) }
    LaunchedEffect(tab, organizeFilter, organizeAlbum, organizeMonth, loading) {
        val key = listOf(organizeFilter, organizeAlbum, organizeMonth)
        if (tab == Tab.ORGANIZE && !loading && organizeSessionKey != key) {
            val organized = GalleryPrefs.organizedKeys(context)
            val protectedDirs =
                com.cjy.gallery.data.ProtectedFolders.paths(context)
            organizeSession = OrganizeSessionState(
                filterForOrganize(items, organizeFilter, organizeAlbum, organizeMonth)
                    .filter {
                        GalleryPrefs.organizeKey(it.id, it.sizeBytes, it.dateAddedSec) !in organized
                    }
                    // Collection protection （合集保护）: protected
                    // files never enter the organize queue — an
                    // organize move is a real file move and would
                    // tear the collection apart.
                    .filter {
                        !it.isProtected &&
                            com.cjy.gallery.data.ProtectedFolders
                                .folderOfIn(protectedDirs, it.filePath) == null
                    }
                    // One card per content: physical copies （按人+按玩法）
                    // count once in the queue and its progress total.
                    .dedupedForDisplay()
            )
            organizeSessionKey = key
        }
    }
    var showManageMediaTip by remember { mutableStateOf(false) }

    // Move exit animation: ids currently shrinking out of the grid
    // after a successful move. reload() defers while this is
    // non-empty so the tiles finish animating before the list
    // refreshes (2026-12-19: moves gave no visible feedback).
    var exitingIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    // Consent-approved move retry result, read by the move's
    // after-consent callback to report final counts.
    var consentMoveOutcome by remember {
        mutableStateOf<MediaRepository.MoveOutcome?>(null)
    }
    // Pull-to-refresh spinner reflects only user pulls; the
    // background folder scan has its own pill + progress bar and
    // must not spin the PTR indicator for minutes.
    var pullRefreshing by remember { mutableStateOf(false) }

    // M15: guarded reload with error state; trash loads lazily.
    var reloading by remember { mutableStateOf(false) }
    // A reload requested while one is already running (or while a
    // move exit animation plays) must not be dropped: the running
    // cycle's MediaStore snapshot may predate the change that
    // prompted the request, so dropping it leaves the grid stale
    // until a manual refresh (2026-12-20: moved photos stayed in
    // the source album until pull-to-refresh). Queued requests
    // rerun once the current cycle finishes.
    var reloadQueued by remember { mutableStateOf(false) }
    // Completed reload cycles; lets reloadFresh tell whether a
    // fresh cycle actually ran or the request only queued.
    var reloadGen by remember { mutableLongStateOf(0L) }
    var trashStale by remember { mutableStateOf(true) }
    suspend fun reloadTrash() {
        // Build-44: trash tab shows MediaStore trash AND app-trash
        // items (the latter were invisible before, looking deleted).
        val mediaStoreTrashed = MediaRepository.loadMediaResult(context, trashedOnly = true)
            .getOrDefault(emptyList())
        val appTrashed = withContext(Dispatchers.IO) {
            com.cjy.gallery.data.AppTrash.loadItems(context)
        }
        trashed = (mediaStoreTrashed + appTrashed)
            .sortedByDescending { it.displayDateMs }
        trashStale = false
    }
    /** One load cycle. Returns true when the id-set changed. */
    suspend fun reloadOnce(): Boolean {
        var changed = false
        run {
            MediaRepository.loadMediaResult(context, trashedOnly = false)
                .onSuccess { loaded ->
                    // Merge math (several O(n) passes + File.exists
                    // stats over thousands of items) runs on
                    // Default, not the main thread: it used to
                    // execute inside onSuccess on the UI thread and
                    // stall frames after every reload/delete
                    // (2026-12-21 perf pass). Only the final state
                    // assignment happens here.
                    val prevItems = items
                    val prevSelection = selection
                    val mergedResult = withContext(Dispatchers.Default) {
                        // Keep scanned-only items (files MediaStore
                        // does not know) across reloads: replacing
                        // the list wholesale made them vanish on
                        // every reopen and forced a full rescan.
                        val loadedPaths = loaded.mapNotNull { it.filePath }.toHashSet()
                        val loadedIds = loaded.mapTo(HashSet()) { it.id }
                        val scannedOnly = prevItems.filter { item ->
                            // Scanned (unindexed) items carry
                            // file:// uris; secondary-volume
                            // MediaStore items have negative ids
                            // too, so id sign cannot tell them
                            // apart. A scanned copy whose path is
                            // now indexed must drop out — keeping
                            // it duplicates the photo and pins
                            // stale state.
                            val scanned = item.uri.scheme == "file"
                            scanned && item.id !in loadedIds &&
                                item.filePath !in loadedPaths &&
                                (item.filePath == null ||
                                    java.io.File(item.filePath).exists())
                        }
                        val merged = if (scannedOnly.isEmpty()) loaded
                        else (loaded + scannedOnly)
                            .sortedByDescending { it.displayDateMs }
                        // App-local favorites overlay for
                        // unindexed files.
                        val localFavs = GalleryPrefs.localFavoritePaths(context)
                        val newItems = merged.map { item ->
                            if (item.uri.scheme == "file" && item.filePath != null) {
                                item.copy(isFavorite = item.filePath in localFavs)
                            } else item
                        }
                        val ids = merged.mapTo(HashSet()) { it.id }
                        val changedNow =
                            ids != prevItems.mapTo(HashSet()) { it.id }
                        Triple(merged, newItems, changedNow) to ids
                    }
                    val (merged, newItems, changedNow) = mergedResult.first
                    val ids = mergedResult.second
                    changed = changedNow
                    items = newItems
                    loadError = null
                    // Persist for instant next cold start — only
                    // when something actually changed; rewriting a
                    // multi-thousand-item JSON on every MediaStore
                    // blip is pure IO churn.
                    if (changed) {
                        scope.launch(Dispatchers.IO) {
                            com.cjy.gallery.data.LibrarySnapshot.save(context, merged)
                        }
                    }
                    // H9: prune selection to ids that still exist.
                    selection = prevSelection intersect ids
                }
                .onFailure { loadError = it.message ?: "加载失败" }
            trashStale = true
            if (tab == Tab.TRASH) reloadTrash()
        }
        return changed
    }

    /** Returns true when the library id-set actually changed. */
    suspend fun reload(): Boolean {
        // Busy (or mid exit-animation): queue a rerun instead of
        // dropping the request — see reloadQueued above.
        if (reloading || exitingIds.isNotEmpty()) {
            reloadQueued = true
            return false
        }
        reloading = true
        var changed = false
        try {
            do {
                reloadQueued = false
                changed = reloadOnce()
                reloadGen++
                // A move animation may have started mid-cycle;
                // keep the queued rerun for finishMove's reload
                // instead of refreshing under the animation.
            } while (reloadQueued && exitingIds.isEmpty())
        } finally {
            reloading = false
            loading = false
        }
        return changed
    }

    /**
     * Reload that guarantees a cycle whose MediaStore query starts
     * after this call: waits out any in-flight cycle (its snapshot
     * may predate the caller's change) before running. Used after
     * moves so the source grid drops moved tiles without the user
     * pull-refreshing. Bounded wait; on timeout the queued rerun
     * still lands the refresh moments later.
     */
    /** Returns (id-set changed, a fresh cycle actually ran). */
    suspend fun reloadFresh(): Pair<Boolean, Boolean> {
        var waited = 0
        while (reloading && waited < 200) {
            delay(50)
            waited++
        }
        val before = reloadGen
        val changed = reload()
        return changed to (reloadGen > before)
    }

    // PendingIntent (consent) launcher for trash/favorite/delete/write requests.
    // L8/L9: callbacks are tied to the specific request that staged them;
    // a cancelled consent runs the cancel path (rollback, clear staged ops)
    // instead of silently firing on the next unrelated grant.
    var afterConsent by remember { mutableStateOf<(() -> Unit)?>(null) }
    var afterConsentCancelled by remember { mutableStateOf<(() -> Unit)?>(null) }
    var consentMoveId by remember { mutableLongStateOf(-1L) }
    var consentRenameId by remember { mutableLongStateOf(-1L) }
    var consentTrashId by remember { mutableLongStateOf(-1L) }
    var consentDeleteId by remember { mutableLongStateOf(-1L) }
    var consentFavoriteId by remember { mutableLongStateOf(-1L) }
    var chainedConsent by remember { mutableStateOf<android.app.PendingIntent?>(null) }
    val consentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val moveId = consentMoveId
        val renameId = consentRenameId
        val trashId = consentTrashId
        val deleteId = consentDeleteId
        val favoriteId = consentFavoriteId
        consentMoveId = -1L
        consentRenameId = -1L
        consentTrashId = -1L
        consentDeleteId = -1L
        consentFavoriteId = -1L
        if (result.resultCode == Activity.RESULT_OK) {
            scope.launch {
                if (moveId >= 0) {
                    consentMoveOutcome =
                        MediaRepository.retryPendingMove(context, moveId)
                }
                if (renameId >= 0) MediaOps.retryPendingRename(context, renameId)
                if (trashId >= 0) {
                    // Build-44: approval must RETRY the trash write
                    // (the old chain launched consent and never
                    // retried, so nothing was ever trashed).
                    val outcome = MediaRepository.retryPendingTrash(context, trashId)
                    if (outcome.failedNames.isNotEmpty()) {
                        Toast.makeText(
                            context,
                            "有 ${outcome.failedNames.size} 项没能移到回收站",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
                if (deleteId >= 0) {
                    // Build-45: same for permanent delete — approval
                    // only grants access, the delete must run again
                    // (this missing retry is why the first trash
                    // item could never be deleted). A further consent
                    // round is chained via state because the local
                    // launchConsent function is declared below.
                    val outcome = MediaRepository.retryPendingDelete(context, deleteId)
                    if (outcome.consent != null) {
                        chainedConsent = outcome.consent
                        return@launch
                    }
                    if (outcome.failedNames.isNotEmpty()) {
                        Toast.makeText(
                            context,
                            "有 ${outcome.failedNames.size} 项没能彻底删除",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
                if (favoriteId >= 0) MediaRepository.retryPendingFavorite(context, favoriteId)
                afterConsent?.invoke()
                afterConsent = null
                afterConsentCancelled = null
                reload()
                reloadTrash()
            }
        } else {
            if (moveId >= 0) MediaRepository.clearPendingMove(moveId)
            if (renameId >= 0) MediaOps.clearPendingRename(renameId)
            if (trashId >= 0) MediaRepository.clearPendingTrash(trashId)
            if (deleteId >= 0) MediaRepository.clearPendingDelete(deleteId)
            if (favoriteId >= 0) MediaRepository.clearPendingFavorite(favoriteId)
            afterConsentCancelled?.invoke()
            afterConsent = null
            afterConsentCancelled = null
            scope.launch { reload() }
        }
    }

    fun launchConsent(
        pending: android.app.PendingIntent?,
        after: (() -> Unit)? = null,
        onCancelled: (() -> Unit)? = null
    ) {
        if (pending == null) {
            after?.invoke()
            scope.launch { reload() }
        } else {
            afterConsent = after
            afterConsentCancelled = onCancelled
            consentMoveId = MediaRepository.pendingMove?.requestId ?: -1L
            consentRenameId = MediaOps.pendingRename?.requestId ?: -1L
            consentTrashId = MediaRepository.pendingTrash?.requestId ?: -1L
            consentDeleteId = MediaRepository.pendingDelete?.requestId ?: -1L
            consentFavoriteId = MediaRepository.pendingFavorite?.requestId ?: -1L
            consentLauncher.launch(
                IntentSenderRequest.Builder(pending.intentSender).build()
            )
        }
    }

    /**
     * Move completion: shrink the moved tiles out of the grid,
     * then refresh and confirm with a toast. Failures are always
     * reported — a silent no-op move is what the 2026-12-19
     * recording showed.
     */
    fun finishMove(
        moving: List<MediaItem>,
        targetName: String,
        outcome: MediaRepository.MoveOutcome,
        sourcePath: String?,
        targetPath: String,
        animateExit: Boolean,
        successToast: Boolean
    ) {
        if (outcome.movedCount <= 0) {
            Toast.makeText(
                context,
                if (moving.size == 1) "没能移动这张照片"
                else "没能移动这 ${moving.size} 张照片",
                Toast.LENGTH_LONG
            ).show()
            scope.launch { reload() }
            return
        }
        // Full success only: per-item attribution is unknown on a
        // partial batch, so exclusions/animation apply to the
        // whole batch only when every item landed.
        val fullSuccess = outcome.failedCount == 0
        if (fullSuccess) {
            // Auto-rule albums keep virtual members: a photo moved
            // OUT must stay out, a photo moved IN must not stay
            // excluded.
            val keys = moving.map {
                com.cjy.gallery.data.AutoAlbums.exclusionKey(it)
            }
            if (sourcePath != null) {
                GalleryPrefs.addAutoExclusions(context, sourcePath, keys)
            }
            GalleryPrefs.removeAutoExclusions(context, targetPath, keys)
            autoRefresh++
        }
        val myExiting = if (animateExit && fullSuccess) {
            moving.mapTo(HashSet()) { it.id }
        } else {
            emptySet()
        }
        if (myExiting.isNotEmpty()) exitingIds = myExiting
        scope.launch {
            if (myExiting.isNotEmpty()) delay(340)
            // A newer move may have replaced the exiting set;
            // only clear our own.
            if (exitingIds == myExiting) exitingIds = emptySet()
            // Drop the moved tiles from local state right away:
            // the MediaStore re-read below can take seconds on a
            // big library, and until it lands the source grid
            // would keep showing photos that already left
            // (2026-12-20: "移走其实移走了 但就是要刷新一下").
            // Full success only — a partial batch cannot attribute
            // which items landed. bucketId stays stale until the
            // reload lands; path-filtered album views (custom
            // albums) update instantly, bucket views a moment
            // later via reloadFresh.
            if (fullSuccess) {
                val movedIds = moving.mapTo(HashSet()) { it.id }
                items = items.map {
                    if (it.id in movedIds) it.copy(
                        relativePath = targetPath,
                        bucketName = targetName
                    ) else it
                }
            }
            // A reload cycle whose query starts after the move:
            // a plain reload() could be dropped behind an
            // in-flight cycle whose snapshot predates the move.
            val (changed, freshRan) = reloadFresh()
            if (changed) {
                com.cjy.gallery.data.AnalysisWorker
                    .enqueueIncremental(context)
            }
            if (successToast || !fullSuccess) {
                // When a fresh cycle ran, report what the
                // refreshed library actually shows: items still
                // sitting in the source path count as not moved
                // out, never as success. If the refresh only
                // queued behind a long cycle, fall back to the
                // move's own MediaStore-verified counts (the
                // queued cycle lands the grid update right after).
                fun norm(p: String) = p.trimEnd('/').lowercase()
                val movedIds = moving.mapTo(HashSet()) { it.id }
                val notOut = when {
                    !freshRan -> outcome.failedCount
                    sourcePath != null -> items.count {
                        it.id in movedIds &&
                            norm(it.relativePath) == norm(sourcePath)
                    }
                    else -> {
                        val landed = items.count {
                            it.id in movedIds &&
                                norm(it.relativePath) == norm(targetPath)
                        }
                        (outcome.movedCount - landed).coerceAtLeast(0) +
                            outcome.failedCount
                    }
                }
                val verifiedMoved =
                    (moving.size - notOut).coerceAtLeast(0)
                Toast.makeText(
                    context,
                    when {
                        notOut == 0 ->
                            "已移动 $verifiedMoved 张到「$targetName」"
                        verifiedMoved > 0 ->
                            "已移动 $verifiedMoved 张到「$targetName」，" +
                                "$notOut 张还没移出原相册"
                        else ->
                            "没能把这 ${moving.size} 张移出原相册"
                    },
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    // Collection-protection confirmation （合集保护）: staged
    // message + deferred action when a move/delete touches
    // protected files. Returns true when the action was deferred
    // behind the dialog.
    var protectedConfirm by remember {
        mutableStateOf<Pair<String, () -> Unit>?>(null)
    }

    fun guardProtected(
        targets: List<MediaItem>,
        verb: String,
        action: () -> Unit
    ): Boolean {
        val n = targets.count { it.isProtected }
        if (n == 0) return false
        protectedConfirm =
            "其中 $n 个文件在受保护合集里，${verb}后会离开合集，确定继续吗？" to action
        return true
    }

    fun moveWithFeedbackUnchecked(
        moving: List<MediaItem>,
        path: String,
        targetName: String,
        animateExit: Boolean = true,
        successToast: Boolean = true,
        recordRecent: Boolean = true
    ) {
        if (moving.isEmpty()) return
        // albums list is derived later in composition; derive the
        // source bucket path from items directly.
        val sourcePath = albumPathFilter
            ?: items.firstOrNull { it.bucketId == albumFilter }?.relativePath
        scope.launch {
            val outcome = MediaRepository.moveToAlbum(
                context, moving.map { it.uri }, path,
                recordRecent = recordRecent
            )
            launchConsent(
                outcome.consent,
                after = {
                    val retry = consentMoveOutcome
                    consentMoveOutcome = null
                    val finalOutcome = if (retry == null) outcome
                    else MediaRepository.MoveOutcome(
                        null,
                        outcome.movedCount + retry.movedCount,
                        outcome.failedCount + retry.failedCount
                    )
                    finishMove(
                        moving, targetName, finalOutcome,
                        sourcePath, path, animateExit, successToast
                    )
                },
                onCancelled = {
                    consentMoveOutcome = null
                    Toast.makeText(
                        context, "移动已取消", Toast.LENGTH_SHORT
                    ).show()
                }
            )
        }
    }


    /**
     * Single move entry point for every UI path (picker, recent
     * row, viewer, rail drop, organize): runs the move, chains
     * consent when needed, then finishes with animation + toast
     * via [finishMove]. Keeping one path guarantees the recent-row
     * shortcut behaves exactly like the main picker.
     */
    fun moveWithFeedback(
        moving: List<MediaItem>,
        path: String,
        targetName: String,
        animateExit: Boolean = true,
        successToast: Boolean = true,
        recordRecent: Boolean = true
    ) {
        if (moving.isEmpty()) return
        // Collection protection: moving a protected file out of
        // its collection needs one explicit confirmation.
        if (guardProtected(moving, "移动") {
                moveWithFeedbackUnchecked(
                    moving, path, targetName, animateExit, successToast,
                    recordRecent
                )
            }
        ) return
        moveWithFeedbackUnchecked(
            moving, path, targetName, animateExit, successToast,
            recordRecent
        )
    }

    // Build-45: launch a chained consent round staged by the
    // permanent-delete retry (next row needing approval).
    LaunchedEffect(chainedConsent) {
        val next = chainedConsent ?: return@LaunchedEffect
        chainedConsent = null
        launchConsent(next)
    }

    fun doTrashWithFeedback(toTrash: List<MediaItem>, trash: Boolean = true) {
        if (toTrash.isEmpty()) return
        scope.launch {
            val outcome = MediaRepository.trashItems(context, toTrash, trash)
            if (outcome.consent != null) {
                launchConsent(outcome.consent)
            } else {
                if (outcome.failedNames.isNotEmpty()) {
                    Toast.makeText(
                        context,
                        if (trash) "有 ${outcome.failedNames.size} 项没能移到回收站"
                        else "有 ${outcome.failedNames.size} 项恢复失败",
                        Toast.LENGTH_LONG
                    ).show()
                }
                // Optimistic local update: the verified engine
                // already confirmed these ids changed state, so
                // drop them from the visible list NOW instead of
                // making the user wait for two full MediaStore
                // re-queries (reload + reloadTrash) before the
                // tile disappears — that wait was the delete lag
                // (2026-12-21 perf pass). The background reload
                // reconciles anything the optimistic pass missed.
                val doneIds = outcome.doneIds.toHashSet()
                if (doneIds.isNotEmpty()) {
                    if (trash) {
                        items = items.filterNot { it.id in doneIds }
                        selection = selection - doneIds
                    } else {
                        trashed = trashed.filterNot { it.id in doneIds }
                    }
                }
                trashStale = true
                reload()
                if (tab == Tab.TRASH) reloadTrash()
            }
        }
    }

    // Orphan game residue: trash the whole folder as one entry
    // (media + engine files together, restorable from the trash
    // tab). The organize queue skips the vanished cards itself.
    fun trashGameFolder(item: MediaItem) {
        val root = item.gameResidueRoot ?: return
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                com.cjy.gallery.data.AppTrash.trashFolder(context, root)
            }
            if (ok) {
                withContext(Dispatchers.IO) {
                    com.cjy.gallery.data.GameDataDetector
                        .forgetOrphan(context, root)
                }
                items = items.filterNot { it.gameResidueRoot == root }
                Toast.makeText(
                    context,
                    "「${item.gameResidueDir ?: root}」已移入回收站",
                    Toast.LENGTH_SHORT
                ).show()
                trashStale = true
                reload()
            } else {
                Toast.makeText(
                    context, "文件夹没能移到回收站，请重试", Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    // Build-45: permanent delete goes through the verified engine
    // (direct delete + verify, consent staging with retry after
    // approval, orphan cleanup). Used for single trash deletes and
    // empty-trash batches alike; failures toast instead of leaving
    // items silently undeletable.
    fun deleteForeverWithFeedback(toDelete: List<MediaItem>) {
        if (toDelete.isEmpty()) return
        scope.launch {
            val outcome = MediaRepository.deleteForeverItems(context, toDelete)
            if (outcome.consent != null) {
                launchConsent(outcome.consent)
            } else {
                if (outcome.failedNames.isNotEmpty()) {
                    Toast.makeText(
                        context,
                        "有 ${outcome.failedNames.size} 项没能彻底删除",
                        Toast.LENGTH_LONG
                    ).show()
                }
                // Optimistic removal (see trashWithFeedback).
                val doneIds = outcome.doneIds.toHashSet()
                if (doneIds.isNotEmpty()) {
                    trashed = trashed.filterNot { it.id in doneIds }
                }
                reloadTrash()
            }
        }
    }

    fun runFolderScan() {
        if (scanning) return // M15 re-entrancy guard
        scope.launch {
            scanning = true
            scannedCount = 0
            // Stamp walk start so a cancelled walk (Activity
            // recreation on fold/unfold) cannot leave
            // shouldWalk permanently true.
            com.cjy.gallery.data.LibrarySnapshot.markWalkStarted(context)
            com.cjy.gallery.data.ScanReport.setProgress(true, 0, 0)
            val index = com.cjy.gallery.data.IndexDb(context)
            var walkFound = 0
            var safFound = 0
            try {
                // Throttled merge: batches accumulate and flush to
                // the grid at most every 300ms, so tiles never
                // churn/overlap while the walk streams results.
                val pending = mutableListOf<com.cjy.gallery.data.ScannedFile>()
                var lastFlushMs = 0L
                suspend fun absorb(
                    batch: List<com.cjy.gallery.data.ScannedFile>,
                    fromSaf: Boolean,
                    force: Boolean = false
                ) {
                    if (fromSaf) safFound += batch.size else walkFound += batch.size
                    scannedCount = walkFound + safFound
                    pending.addAll(batch)
                    val now = System.currentTimeMillis()
                    if (force || now - lastFlushMs >= 300) {
                        lastFlushMs = now
                        val toMerge = pending.toList()
                        pending.clear()
                        if (toMerge.isNotEmpty()) {
                            // Merge off the main thread: dedupe sets
                            // over the whole library + favorite
                            // remap ran on Main every 300ms flush
                            // and dropped scroll frames while the
                            // walk streamed (2026-12-23 perf round).
                            // Re-merge if items changed meanwhile
                            // (move/trash during scan); dedupe makes
                            // the retry safe.
                            val localFavs = GalleryPrefs.localFavoritePaths(context)
                            var attempts = 0
                            while (attempts < 5) {
                                attempts++
                                val base = items
                                val merged = withContext(Dispatchers.Default) {
                                    val m = MediaRepository
                                        .mergeScannedBatch(base, toMerge)
                                    if (m === base) m else m.map { item ->
                                        if (item.uri.scheme == "file" &&
                                            item.filePath != null
                                        ) {
                                            item.copy(
                                                isFavorite =
                                                    item.filePath in localFavs
                                            )
                                        } else item
                                    }
                                }
                                if (items === base) {
                                    if (merged !== base) items = merged
                                    break
                                }
                            }
                        }
                    }
                }
                if (GallerySettings.scanDownloads(context)) {
                    // Full-storage walk (all volumes), not just the
                    // download dirs: unindexed files anywhere are found.
                    com.cjy.gallery.data.FileScanner.scanFileDirs(
                        context,
                        com.cjy.gallery.data.FileScanner.storageRoots(context),
                        index,
                        includeHidden = GallerySettings.includeHidden(context),
                        onProgress = { dirs, found, dir ->
                            com.cjy.gallery.data.ScanReport.setProgress(
                                true, dirs, found, dir
                            )
                        }
                    ) { batch -> absorb(batch, fromSaf = false) }
                }
                GallerySettings.safTrees(context).forEach { tree ->
                    com.cjy.gallery.data.FileScanner.scanSafTree(
                        context, android.net.Uri.parse(tree)
                    ) { batch -> absorb(batch, fromSaf = true) }
                }
                absorb(emptyList(), fromSaf = false, force = true)
                // Game-data recognition over the merged library
                // (scanned items included): hide installed games'
                // media, tag orphan residue. Fresh stats — the
                // walk just touched these dirs anyway.
                val gameResult = withContext(Dispatchers.IO) {
                    runCatching {
                        com.cjy.gallery.data.GameDataDetector.classify(
                            context, items, forceFreshStats = true
                        )
                    }.getOrNull()
                }
                if (gameResult != null) items = gameResult.items
                // Collection-protection tagging over the merged
                // library (scanned items included).
                items = withContext(Dispatchers.IO) {
                    runCatching {
                        com.cjy.gallery.data.ProtectedFolders.applyTo(
                            context, items
                        )
                    }.getOrDefault(items)
                }
                com.cjy.gallery.data.LibrarySnapshot.markWalked(context, items)
                // Persist the merged library (incl. scanned items) so
                // the next cold start shows them immediately.
                withContext(Dispatchers.IO) {
                    com.cjy.gallery.data.LibrarySnapshot.save(context, items)
                }
                // Warm duplicate/cleanup results in the background.
                com.cjy.gallery.data.AnalysisWorker.enqueueIncremental(context)
                // Scan report: per-source counts + skipped reasons so
                // the user can verify nothing is missing.
                com.cjy.gallery.data.ScanReport.save(
                    context,
                    com.cjy.gallery.data.ScanReport.Report(
                        mediaStoreCount = MediaRepository.lastMediaStoreCount,
                        noneRecovered = MediaRepository.lastNoneRecovered,
                        typeRejected = MediaRepository.lastTypeRejected,
                        gameHidden = gameResult?.hiddenCount ?: 0,
                        gameResidueDirs = gameResult?.orphanDirs?.size ?: 0,
                        gameResidueBytes = gameResult?.orphanDirs
                            ?.sumOf { it.totalBytes } ?: 0L,
                        protectionSkipped = items.count { it.isProtected },
                        protectionDirs = items
                            .mapNotNull {
                                com.cjy.gallery.data.ProtectedFolders
                                    .folderOf(context, it.filePath)
                            }.distinct().size,
                        walkCount = walkFound,
                        safCount = safFound,
                        total = items.size,
                        dirsScanned = com.cjy.gallery.data.FileScanner.lastWalkDirs,
                        skippedByExt = com.cjy.gallery.data.FileScanner.lastSkippedByExt,
                        lastScanMs = System.currentTimeMillis()
                    )
                )
            } catch (e: Exception) {
                // scan is best-effort; MediaStore library remains usable
            } finally {
                runCatching { index.close() }
                scanning = false
                com.cjy.gallery.data.ScanReport.setProgress(false, 0, scannedCount)
            }
        }
    }


    // Build-44: every trash/restore action goes through the
    // verified engine; failures toast instead of vanishing silently.
    fun trashWithFeedback(toTrash: List<MediaItem>, trash: Boolean = true) {
        if (toTrash.isEmpty()) return
        // Deleting a protected file out of its collection needs
        // one explicit confirmation (restoring never does).
        if (trash && guardProtected(toTrash, "删除") {
                doTrashWithFeedback(toTrash, trash)
            }
        ) return
        doTrashWithFeedback(toTrash, trash)
    }

    // Incremental refresh: MediaStore changes (new downloads, other
    // apps saving media) reload the library without a manual rescan.
    DisposableEffect(context) {
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        var pending: Runnable? = null
        val observer = object : android.database.ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                pending?.let { handler.removeCallbacks(it) }
                val r = Runnable {
                    scope.launch {
                        // MediaStore fires onChange for all kinds of
                        // noise (its own metadata updates, other
                        // apps' writes). Only when the library
                        // id-set truly changed is there anything
                        // new to analyze or walk for — otherwise
                        // this observer made the gallery look like
                        // it rescanned constantly.
                        val changed = reload()
                        if (changed) {
                            com.cjy.gallery.data.AnalysisWorker
                                .enqueueIncremental(context)
                            if (GallerySettings.autoScan(context) &&
                                com.cjy.gallery.data.LibrarySnapshot
                                    .shouldWalk(context, items)
                            ) runFolderScan()
                        }
                    }
                }
                pending = r
                handler.postDelayed(r, 4_000)
            }
        }
        val uris = listOf(
            android.provider.MediaStore.Files.getContentUri(
                android.provider.MediaStore.VOLUME_EXTERNAL
            ),
            android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        )
        uris.forEach { uri ->
            runCatching {
                context.contentResolver.registerContentObserver(uri, true, observer)
            }
        }
        onDispose {
            pending?.let { handler.removeCallbacks(it) }
            runCatching { context.contentResolver.unregisterContentObserver(observer) }
        }
    }

    // H9: changing tab/filter/search clears the selection so a stale
    // selection can never act on photos the user is not looking at. The
    // first run is skipped so a saveable-restored selection survives.
    var selectionClearPrimed by remember { mutableStateOf(false) }
    LaunchedEffect(
        tab, albumFilter, albumPathFilter, collectionFilter, typeFilter, searchQuery
    ) {
        if (!selectionClearPrimed) {
            selectionClearPrimed = true
            return@LaunchedEffect
        }
        selection = emptySet()
    }

    // M15: trash list loads on first entry to the trash tab, not at startup.
    LaunchedEffect(tab) {
        if (tab == Tab.TRASH && trashStale && hasPermission) reloadTrash()
    }

    // M16/H18: refresh permission + all-files state when returning from
    // system settings screens.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                mediaAccess = checkMediaAccess(context)
                hasAllFiles = com.cjy.gallery.data.FileScanner.hasAllFilesAccess()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // External intents: PICK/GET_CONTENT enter pick mode, SEND opens
    // the shared items, shortcuts jump to pages. VIEW/EDIT moved to
    // ViewMediaActivity (its own task) so Samsung's screenshot
    // starter can never hijack this task. Re-runs on every
    // onNewIntent (intentTick) since MainActivity is singleTask.
    LaunchedEffect(intentTick) {
        val activity = context as? Activity ?: return@LaunchedEffect
        val intent = activity.intent ?: return@LaunchedEffect
        when (intent.action) {
            Intent.ACTION_PICK, Intent.ACTION_GET_CONTENT -> {
                pickMode = true
                pickMultiple = intent.getBooleanExtra(
                    Intent.EXTRA_ALLOW_MULTIPLE, false
                )
            }
            Intent.ACTION_SEND -> {
                val uri = intent.getParcelableExtra<android.net.Uri>(
                    Intent.EXTRA_STREAM
                ) ?: intent.data
                if (uri != null) {
                    externalViewItem(context, uri, intent.type)?.let {
                        externalItems = listOf(it)
                    }
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val uris = intent.getParcelableArrayListExtra<android.net.Uri>(
                    Intent.EXTRA_STREAM
                ) ?: arrayListOf()
                externalItems = uris.mapNotNull {
                    externalViewItem(context, it, intent.type)
                }
            }
            Intent.ACTION_SET_WALLPAPER -> {
                Toast.makeText(
                    context, "选一张照片，打开后点「设为壁纸」", Toast.LENGTH_LONG
                ).show()
            }
            "com.cjy.gallery.ACTION_RESTORE_DEFAULTS" -> showDefaultPage = true
            "com.cjy.gallery.ACTION_SMART_SEARCH" -> showSmartSearch = true
        }
    }

    // Folder swipe for external VIEW: once the library is loaded, if
    // the external item is one of ours, open its whole bucket so the
    // user can swipe within the folder like Samsung Gallery.
    LaunchedEffect(items, externalItem) {
        val ext = externalItem ?: return@LaunchedEffect
        if (items.isEmpty()) return@LaunchedEffect
        val match = items.firstOrNull { it.uri == ext.uri } ?: return@LaunchedEffect
        viewerIds = items.filter { it.bucketId == match.bucketId }.map { it.id }
        viewerStartId = match.id
        externalItem = null
    }

    fun returnPick(picked: List<MediaItem>) {
        val activity = context as? Activity ?: return
        if (picked.isEmpty()) {
            activity.setResult(Activity.RESULT_CANCELED)
            activity.finish()
            return
        }
        val result = Intent().apply {
            data = picked.first().uri
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (picked.size > 1) {
                clipData = android.content.ClipData.newUri(
                    context.contentResolver, "picked", picked.first().uri
                ).apply {
                    picked.drop(1).forEach {
                        addItem(android.content.ClipData.Item(it.uri))
                    }
                }
            }
        }
        activity.setResult(Activity.RESULT_OK, result)
        activity.finish()
    }

    LaunchedEffect(hasPermission) {
        if (hasPermission) {
            // Stale-while-revalidate: render the persisted snapshot
            // grid immediately, then refresh from MediaStore in
            // place. Cold start to visible grid is <1s warm.
            val snapshot = withContext(Dispatchers.IO) {
                com.cjy.gallery.data.LibrarySnapshot.load(context)
            }
            if (snapshot.isNotEmpty()) {
                items = snapshot
                loading = false
            } else {
                loading = true
            }
            reload()
            // Purge app file-trash older than retention; warm thumbnail cache
            withContext(Dispatchers.IO) {
                val retentionMs = GalleryPrefs.trashRetentionDays(context) * 86_400_000L
                com.cjy.gallery.data.AppTrash.purgeExpired(context, retentionMs)
                // Legacy app-trash files without manifest entries.
                val known = com.cjy.gallery.data.AppTrash.entries(context)
                    .mapTo(HashSet()) { it.trashFileName }
                val trashDir = java.io.File(context.getExternalFilesDir(null), "trash")
                trashDir.listFiles()?.forEach { f ->
                    if (f.name !in known &&
                        System.currentTimeMillis() - f.lastModified() > retentionMs
                    ) f.delete()
                }
            }
            ThumbLoader.prefetch(context, items)
            com.cjy.gallery.data.DriveBackup.scheduleAutoBackup(context)
            com.cjy.gallery.data.AnalysisWorker.schedulePeriodic(context)
            com.cjy.gallery.data.PeoplePlacesWorker.schedulePeriodic(context)
            com.cjy.gallery.data.PeoplePlacesWorker.enqueueIncremental(context)
            // Build-47: first install / app update warms analysis
            // results with an expedited pass so 查重/智能清理
            // open instantly instead of analyzing on demand.
            run {
                val prefs = context.getSharedPreferences("analysis_warm", android.content.Context.MODE_PRIVATE)
                val lastVersion = prefs.getInt("version", -1)
                val curVersion = runCatching {
                    context.packageManager.getPackageInfo(context.packageName, 0)
                        .longVersionCode.toInt()
                }.getOrDefault(-1)
                val hasSnapshot = java.io.File(context.filesDir, "analysis-cache.json").exists()
                if (lastVersion != curVersion || !hasSnapshot) {
                    com.cjy.gallery.data.AnalysisWorker.enqueueExpeditedFirstRun(context)
                    prefs.edit().putInt("version", curVersion).apply()
                } else {
                    // Warm incremental pass on every launch: cheap
                    // now that fingerprints persist (build-47).
                    com.cjy.gallery.data.AnalysisWorker.enqueueIncremental(context)
                }
            }
            if (!MediaRepository.canManageMedia(context)) showManageMediaTip = true
            // Full walk only when the library actually changed
            // (or first launch / >6h); otherwise the cached index
            // is already warm and a walk would just churn the grid.
            if (GallerySettings.autoScan(context) &&
                com.cjy.gallery.data.LibrarySnapshot.shouldWalk(context, items)
            ) runFolderScan()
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
    // Shared Coil loader from GalleryApplication (single 12%
    // memory cache for the whole process; this used to build a
    // second 20% loader per activity).
    val imageLoader = remember(context) { coil.Coil.imageLoader(context) }
    // Foldable layout system: WindowSizeClass breakpoints + folding
    // posture, provided to every screen. Layout branches sit below all
    // state creation, so fold/unfold swaps containers without resets.
    val foldState = rememberFoldState()
    val configForLayout = LocalConfiguration.current
    val layoutMode = (context as? Activity)?.let { act ->
        when (calculateWindowSizeClass(act).widthSizeClass) {
            WindowWidthSizeClass.Expanded -> LayoutMode.EXPANDED
            WindowWidthSizeClass.Medium -> LayoutMode.MEDIUM
            else -> LayoutMode.COMPACT
        }
    } ?: layoutModeForWidth(configForLayout.screenWidthDp)
    val twoPane = layoutMode.twoPane

    MaterialTheme(colorScheme = colorScheme, typography = GalleryTypography) {
      CompositionLocalProvider(
        LocalImageLoader provides imageLoader,
        LocalFoldState provides foldState,
        LocalLayoutMode provides layoutMode
      ) {
        if (!hasPermission) {
            PermissionScreen(onRequest = { requestMediaPermissions() })
            return@CompositionLocalProvider
        }

        // M20: albums computed once per items change, reused everywhere.
        val albums = remember(items) { MediaRepository.albumsOf(items) }
        // H7: viewer items resolved live by id from the current library.
        // Trashed items are included so the trash grid can open the
        // viewer too (they are not part of `items`).
        val itemsById = remember(items, trashed) {
            items.associateBy { it.id } + trashed.associateBy { it.id }
        }
        val liveViewerItems = remember(viewerIds, itemsById) {
            viewerIds.mapNotNull { itemsById[it] }
        }
        // 自动添加成员集合：后台整理状态变化或规则改动时重算，
        // 相册详情把虚拟成员并入手动成员一起显示。
        val ppShellState by com.cjy.gallery.data.PeoplePlaces.state
            .collectAsState()
        var autoAlbumKeys by remember {
            mutableStateOf<Map<String, Set<String>>>(emptyMap())
        }
        LaunchedEffect(items, ppShellState.running, autoRefresh) {
            autoAlbumKeys =
                com.cjy.gallery.data.AutoAlbums.autoKeysByPath(context, items)
        }
        // H9: the shown (filtered) list is computed once at shell level so
        // select-all and the grid always agree on the same set.
        val shown = remember(
            items, albumFilter, albumPathFilter, collectionFilter,
            searchQuery, typeFilter, sortMode, autoAlbumKeys
        ) {
            // Display de-duplication (2026-12-21): the collection's
            // 按人+按玩法 physical copies of one file used to render
            // as several identical tiles. Collapse by content
            // fingerprint; selection/select-all share this list, so
            // they stay consistent.
            applyFilters(
                items, albumFilter, albumPathFilter, collectionFilter,
                searchQuery, typeFilter, sortMode,
                autoKeys = albumPathFilter?.let { autoAlbumKeys[it] }
                    ?: emptySet()
            ).dedupedForDisplay()
        }

        // ---- Foldable two-pane pieces (inner screen) ----
        // Drop handler: media dragged from the grid onto an album rail
        // entry moves there (multi-select drags move the whole set).
        fun onDropMedia(ids: List<Long>, path: String, name: String) {
            val idSet = ids.toSet()
            val targets = items.filter { it.id in idSet }
            if (targets.isEmpty()) return
            selection = emptySet()
            // Feedback comes from finishMove after the move is
            // verified — the old code toasted success before the
            // move even ran.
            moveWithFeedback(targets, path, name)
        }

        @Composable
        fun AlbumRailPane() {
            AlbumRail(
                items = items,
                albums = albums,
                albumFilter = albumFilter,
                albumPathFilter = albumPathFilter,
                collectionFilter = collectionFilter,
                searchQuery = searchQuery,
                typeFilter = typeFilter,
                railWidth = layoutMode.railWidth,
                onSearchChange = { searchQuery = it },
                onTypeFilter = { typeFilter = it },
                onSelectAll = {
                    albumFilter = null; albumPathFilter = null; collectionFilter = null
                },
                onOpenAlbum = { bucketId ->
                    albumFilter = bucketId; albumPathFilter = null; collectionFilter = null
                },
                onOpenPath = { path ->
                    albumPathFilter = path; albumFilter = null; collectionFilter = null
                },
                onOpenCollection = { kind ->
                    collectionFilter = kind; albumFilter = null; albumPathFilter = null
                },
                onOpenHidden = { showHidden = true },
                onAlbumMenu = { album -> albumMenuTarget = album },
                onBatchSubtitles = { key ->
                    batchPreselect = key
                    showBatchSubtitles = true
                },
                onOpenPeoplePlaces = { route ->
                    peoplePlacesRoute = route
                    showPeoplePlaces = true
                },
                onCreateAlbum = { showCreateAlbum = true },
                onDropMedia = { ids, path, name -> onDropMedia(ids, path, name) },
                autoAlbumKeys = autoAlbumKeys,
                autoRefresh = autoRefresh,
                onAutoSettings = { ruleEditorTarget = it }
            )
        }

        @Composable
        fun PhotosPane(
            sharedScope: SharedTransitionScope,
            animatedScope: androidx.compose.animation.AnimatedVisibilityScope
        ) {
            Column(Modifier.fillMaxSize()) {
                if (!mediaAccess.full) {
                    AccessBanner(
                        text = when {
                            mediaAccess.partial ->
                                "你只授权了部分照片，这里显示的是所选照片"
                            !mediaAccess.images -> "未授权照片，仅显示视频"
                            else -> "未授权视频，仅显示照片"
                        },
                        actionLabel = "管理所选照片",
                        onAction = { requestMediaPermissions() }
                    )
                }
                if (!hasAllFiles && GallerySettings.scanDownloads(context)) {
                    AccessBanner(
                        text = "下载目录（迅雷/百度等）扫描需要「所有文件访问」权限",
                        actionLabel = "去授权",
                        onAction = {
                            runCatching {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                        android.net.Uri.parse(
                                            "package:${context.packageName}"
                                        )
                                    )
                                )
                            }
                        }
                    )
                }
                // PTR spinner = user pull only. Background scans
                // (startup walk) used to spin it for minutes, which
                // read as a stuck loader; the scan pill + progress
                // bar already communicate background work.
                LaunchedEffect(scanning) {
                    if (!scanning) pullRefreshing = false
                }
                androidx.compose.material3.pulltorefresh.PullToRefreshBox(
                    isRefreshing = pullRefreshing,
                    onRefresh = {
                        pullRefreshing = true
                        scope.launch {
                            reload()
                            runFolderScan()
                            // runFolderScan flips `scanning` from
                            // its own coroutine; give it a beat,
                            // then clear if no scan actually runs
                            // (the LaunchedEffect above clears when
                            // a running scan finishes).
                            delay(300)
                            if (!scanning) pullRefreshing = false
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    PhotoGrid(
                        items = shown,
                        searchQuery = searchQuery,
                        onRescan = {
                            scope.launch {
                                reload()
                                runFolderScan()
                            }
                        },
                        gridState = photosGridState,
                        // Inner screen fits more columns; pinch still
                        // adjusts the base count.
                        columns = if (twoPane) {
                            (gridColumns + 2).coerceAtMost(8)
                        } else gridColumns,
                        groupMode = groupMode,
                        selection = selection,
                        exitingIds = exitingIds,
                        dragEnabled = twoPane,
                        // Placement springs on every tile are only
                        // needed while a move exit is playing;
                        // running them for every list change
                        // (scan merges, favorite toggles) churned
                        // frames during scroll (2026-12-23).
                        animatePlacement = !scanning && exitingIds.isNotEmpty(),
                        sharedScope = sharedScope,
                        animatedScope = animatedScope,
                        onColumnsChange = { c ->
                            gridColumns = c
                            GalleryPrefs.setGridColumns(context, c)
                        },
                        onOpen = { item ->
                            if (pickMode && !pickMultiple) {
                                returnPick(listOf(item))
                            } else if (pickMode || selectionMode) {
                                selection = toggleSelection(selection, item.id)
                            } else {
                                viewerIds = shown.map { it.id }
                                viewerStartId = item.id
                            }
                        },
                        onLongPress = { item ->
                            selection = toggleSelection(selection, item.id)
                        }
                    )
                }
            }
        }

        Box(Modifier.fillMaxSize()) {

        // Back from a non-home tab returns to Photos instead of exiting
        BackHandler(
            enabled = tab != Tab.PHOTOS && viewerIds.isEmpty() &&
                networkItem == null && externalItem == null
        ) {
            tab = Tab.PHOTOS
            albumFilter = null
            albumPathFilter = null
            collectionFilter = null
        }
        BackHandler(enabled = selectionMode) { selection = emptySet() }

        SharedTransitionLayout {
            val singleItem = externalItem ?: networkItem
            // Require resolved items so a restored viewer (process death)
            // waits for the library load instead of closing on empty.
            val viewerOpen = (viewerIds.isNotEmpty() && liveViewerItems.isNotEmpty()) ||
                singleItem != null || externalItems.isNotEmpty()
            AnimatedContent(
                targetState = viewerOpen,
                transitionSpec = {
                    fadeIn(tween(240)) togetherWith fadeOut(tween(240))
                },
                label = "viewerTransition"
            ) { open ->
                if (open) {
                    val vItems = when {
                        externalItems.isNotEmpty() -> externalItems
                        singleItem != null -> listOf(singleItem)
                        else -> liveViewerItems
                    }
                    val vStart = if (singleItem != null || externalItems.isNotEmpty()) 0 else {
                        liveViewerItems.indexOfFirst { it.id == viewerStartId }
                            .coerceAtLeast(0)
                    }
                    // Key by the open request's start id:
                    // AnimatedContent keeps saveable state per
                    // targetState, so without a key the saveable
                    // PagerState restored the PREVIOUS open's page
                    // and showed whatever item sat at that index in
                    // the new list (2026-12-21: organize card
                    // 猫猫碎冰冰 opened 桔梗). A new start id now
                    // gets a fresh pager at vStart. Keyed on
                    // viewerStartId (not the resolved item) so
                    // deleting the start item mid-session does not
                    // recreate the viewer.
                    key(singleItem?.id ?: externalItems.firstOrNull()?.id ?: viewerStartId) {
                    ViewerScreen(
                        items = vItems,
                        startIndex = vStart,
                        sharedScope = this@SharedTransitionLayout,
                        animatedScope = this@AnimatedContent,
                        startAtMs = viewerStartMs,
                        startInEditor = startInEditor,
                        onClose = {
                            viewerIds = emptyList()
                            viewerStartId = Long.MIN_VALUE
                            viewerStartMs = 0L
                            networkItem = null
                            externalItem = null
                            externalItems = emptyList()
                            startInEditor = false
                        },
                        onTrash = { item -> trashWithFeedback(listOf(item), true) },
                        onRestore = { item -> trashWithFeedback(listOf(item), false) },
                        onDeleteForever = { item ->
                            scope.launch {
                                val appTrash = withContext(Dispatchers.IO) {
                                    com.cjy.gallery.data.AppTrash.isAppTrashItem(context, item)
                                }
                                if (appTrash) {
                                    val ok = withContext(Dispatchers.IO) {
                                        com.cjy.gallery.data.AppTrash.deleteForever(context, item)
                                    }
                                    if (!ok) {
                                        Toast.makeText(
                                            context,
                                            "「${item.name}」删除失败，请重试",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                    reloadTrash()
                                } else {
                                    deleteForeverWithFeedback(listOf(item))
                                }
                            }
                        },
                        onFavorite = { item ->
                            val target = !item.isFavorite
                            items = items.map {
                                if (it.id == item.id) it.copy(isFavorite = target) else it
                            }
                            launchConsent(
                                MediaRepository.favoriteRequest(
                                    context, listOf(item.uri), target
                                )
                            )
                        },
                        onMove = { item, path ->
                            moveWithFeedback(
                                listOf(item), path,
                                path.trimEnd('/').substringAfterLast('/'),
                                animateExit = false
                            )
                        },
                        onHide = { item ->
                            scope.launch {
                                val entry = com.cjy.gallery.data.HiddenStore.hide(context, item)
                                if (entry == null) {
                                    Toast.makeText(context, "隐藏失败", Toast.LENGTH_SHORT).show()
                                    return@launch
                                }
                                // L9: only close + report success once the
                                // original is actually deleted; a cancelled
                                // consent rolls the hidden copy back.
                                val finishHide = {
                                    viewerIds = emptyList()
                                    viewerStartId = Long.MIN_VALUE
                                    Toast.makeText(
                                        context, "已移入隐藏相册", Toast.LENGTH_SHORT
                                    ).show()
                                }
                                if (item.uri.scheme == "content") {
                                    launchConsent(
                                        MediaRepository.deleteRequest(
                                            context, listOf(item.uri)
                                        ),
                                        after = finishHide,
                                        onCancelled = {
                                            scope.launch {
                                                com.cjy.gallery.data.HiddenStore
                                                    .rollbackHide(context, entry)
                                                Toast.makeText(
                                                    context, "已取消隐藏", Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                        }
                                    )
                                } else if (item.filePath != null) {
                                    withContext(Dispatchers.IO) {
                                        runCatching { java.io.File(item.filePath).delete() }
                                    }
                                    finishHide()
                                    reload()
                                } else {
                                    com.cjy.gallery.data.HiddenStore.rollbackHide(context, entry)
                                    Toast.makeText(context, "隐藏失败", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        onRename = { item, newName ->
                            scope.launch {
                                launchConsent(
                                    MediaOps.renameRequest(context, item, newName)
                                )
                            }
                        },
                        onSaved = {
                            scope.launch { reload() }
                        },
                        albums = albums.map { it.name to it.relativePath } +
                            GalleryPrefs.customAlbums(context).map { it.name to it.relativePath }
                    )
                    } // key(startItemId)
                } else {
        Scaffold(
            topBar = {
                Column {
                    // Animated mode swap: selection bar slides/fades
                    // in instead of popping over the normal bar.
                    androidx.compose.animation.AnimatedContent(
                        targetState = selectionMode,
                        transitionSpec = {
                            (androidx.compose.animation.slideInVertically { -it / 2 } +
                                androidx.compose.animation.fadeIn())
                                .togetherWith(
                                    androidx.compose.animation.slideOutVertically { -it / 2 } +
                                        androidx.compose.animation.fadeOut()
                                )
                        },
                        label = "topbarMode"
                    ) { sel ->
                    if (sel) {
                        TopAppBar(
                            title = { Text("已选 ${selection.size} 项", style = MaterialTheme.typography.titleMedium) },
                            navigationIcon = {
                                IconButton(onClick = { selection = emptySet() }) {
                                    Icon(Icons.Filled.Close, contentDescription = "取消选择")
                                }
                            },
                            actions = {
                                val selectedItems = items.filter { it.id in selection }
                                TextButton(onClick = {
                                    // H9: select-all covers only the shown list.
                                    selection = shown.map { it.id }.toSet()
                                }) { Text("全选") }
                                IconButton(onClick = {
                                    // Multi-share goes through the privacy
                                    // pipeline (EXIF stripped by default).
                                    scope.launch {
                                        val uris = selectedItems.mapNotNull { item ->
                                            com.cjy.gallery.data.SharePrivacy.prepare(
                                                context, item,
                                                com.cjy.gallery.data.SharePrivacy.Options()
                                            ).getOrNull()
                                        }
                                        if (uris.isEmpty()) {
                                            Toast.makeText(
                                                context, "分享准备失败",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        } else if (uris.size == 1) {
                                            val mime = context.contentResolver
                                                .getType(uris[0]) ?: "*/*"
                                            context.startActivity(
                                                com.cjy.gallery.data.SharePrivacy
                                                    .shareIntent(context, uris[0], mime)
                                            )
                                        } else {
                                            val intent = android.content.Intent(
                                                android.content.Intent.ACTION_SEND_MULTIPLE
                                            ).apply {
                                                type = "*/*"
                                                putParcelableArrayListExtra(
                                                    android.content.Intent.EXTRA_STREAM,
                                                    ArrayList(uris)
                                                )
                                                addFlags(
                                                    android.content.Intent
                                                        .FLAG_GRANT_READ_URI_PERMISSION
                                                )
                                                clipData = android.content.ClipData
                                                    .newUri(
                                                        context.contentResolver,
                                                        "分享", uris[0]
                                                    ).apply {
                                                        uris.drop(1).forEach {
                                                            addItem(
                                                                android.content.ClipData
                                                                    .Item(it)
                                                            )
                                                        }
                                                    }
                                            }
                                            context.startActivity(
                                                android.content.Intent.createChooser(
                                                    intent, "分享到"
                                                )
                                            )
                                        }
                                    }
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
                                    trashWithFeedback(selectedItems, true)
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
                                            albums.firstOrNull { it.bucketId == albumFilter }?.name ?: "相册"
                                        else -> when (tab) {
                                            Tab.PHOTOS -> "照片"
                                            Tab.ALBUMS -> "相册"
                                            Tab.ORGANIZE -> "整理"
                                            Tab.ENHANCE -> "AI 增强"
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
                                    // Non-blocking progress chip: the
                                    // grid stays fully usable meanwhile.
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = MaterialTheme.colorScheme.secondaryContainer
                                    ) {
                                        Text(
                                            "后台扫描中 · 已发现 $scannedCount",
                                            style = MaterialTheme.typography.labelSmall,
                                            modifier = Modifier.padding(
                                                horizontal = 10.dp, vertical = 4.dp
                                            )
                                        )
                                    }
                                    Spacer(Modifier.width(6.dp))
                                }
                                if (tab == Tab.PHOTOS) {
                                    IconButton(onClick = { showSmartSearch = true }) {
                                        Icon(Icons.Filled.Search, contentDescription = "智能搜索")
                                    }
                                    IconButton(onClick = { showCleanup = true }) {
                                        Icon(Icons.Filled.CleaningServices, contentDescription = "智能清理")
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
                                // 相册详情：自建相册的自动添加设置入口。
                                val detailCustom = albumPathFilter?.let { p ->
                                    GalleryPrefs.customAlbums(context)
                                        .firstOrNull { it.relativePath == p }
                                }
                                if (detailCustom != null) {
                                    IconButton(onClick = {
                                        ruleEditorTarget = detailCustom
                                    }) {
                                        Icon(
                                            Icons.Filled.AutoAwesome,
                                            contentDescription = "自动添加设置"
                                        )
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
                    AnimatedVisibility(visible = searchOpen && tab == Tab.PHOTOS && !twoPane) {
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
                    if (scanning) {
                        androidx.compose.material3.LinearProgressIndicator(
                            Modifier.fillMaxWidth()
                        )
                    }
                }
            },
            bottomBar = {
                // Selection action bar: slides up with safe-area
                // padding; replaces the nav bar while selecting.
                androidx.compose.animation.AnimatedVisibility(
                    visible = selectionMode,
                    enter = androidx.compose.animation.slideInVertically { it } +
                        androidx.compose.animation.fadeIn(),
                    exit = androidx.compose.animation.slideOutVertically { it } +
                        androidx.compose.animation.fadeOut()
                ) {
                    val selectedItems = items.filter { it.id in selection }
                    Surface(tonalElevation = 3.dp) {
                        Row(
                            Modifier.fillMaxWidth()
                                .navigationBarsPadding()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "已选 ${selection.size} 项 · 共 " +
                                    formatBytes(selectedItems.sumOf { it.sizeBytes }),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = {
                                scope.launch {
                                    val uris = selectedItems.mapNotNull { item ->
                                        com.cjy.gallery.data.SharePrivacy.prepare(
                                            context, item,
                                            com.cjy.gallery.data.SharePrivacy.Options()
                                        ).getOrNull()
                                    }
                                    if (uris.isEmpty()) {
                                        Toast.makeText(
                                            context, "分享准备失败", Toast.LENGTH_SHORT
                                        ).show()
                                    } else {
                                        val intent = android.content.Intent(
                                            android.content.Intent.ACTION_SEND_MULTIPLE
                                        ).apply {
                                            type = "*/*"
                                            putParcelableArrayListExtra(
                                                android.content.Intent.EXTRA_STREAM,
                                                ArrayList(uris)
                                            )
                                            addFlags(
                                                android.content.Intent
                                                    .FLAG_GRANT_READ_URI_PERMISSION
                                            )
                                        }
                                        context.startActivity(
                                            android.content.Intent.createChooser(
                                                intent, "分享到"
                                            )
                                        )
                                    }
                                }
                            }) { Text("分享") }
                            TextButton(onClick = { showMovePicker = true }) {
                                Text("移动")
                            }
                            Button(onClick = {
                                trashWithFeedback(selectedItems, true)
                                selection = emptySet()
                            }) { Text("移到回收站") }
                        }
                    }
                }
                // Inner screen: navigation moves to a left rail (below);
                // the bottom bar is cover-screen only.
                if (!twoPane && !selectionMode) NavigationBar {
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
                        icon = { Icon(Icons.Filled.Collections, contentDescription = "相册") },
                        label = { Text("相册") }
                    )
                    NavigationBarItem(
                        selected = tab == Tab.ORGANIZE,
                        onClick = { tab = Tab.ORGANIZE },
                        icon = { Icon(Icons.Filled.Swipe, contentDescription = "整理") },
                        label = { Text("整理") }
                    )
                    NavigationBarItem(
                        selected = tab == Tab.ENHANCE,
                        onClick = { tab = Tab.ENHANCE },
                        icon = {
                            Icon(
                                Icons.Filled.AutoAwesome,
                                contentDescription = "AI 增强"
                            )
                        },
                        label = { Text("增强") }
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
                        icon = { Icon(Icons.Outlined.DeleteOutline, contentDescription = "回收站") },
                        label = { Text("回收站") }
                    )
                }
            },
            containerColor = MaterialTheme.colorScheme.background
        ) { padding ->
          Row(Modifier.padding(padding).fillMaxSize()) {
            if (twoPane) {
                NavigationRail {
                    NavigationRailItem(
                        selected = tab == Tab.PHOTOS,
                        onClick = {
                            tab = Tab.PHOTOS; albumFilter = null
                            albumPathFilter = null; collectionFilter = null
                        },
                        icon = { Icon(Icons.Filled.PhotoLibrary, contentDescription = "照片") },
                        label = { Text("照片") }
                    )
                    NavigationRailItem(
                        selected = tab == Tab.ALBUMS,
                        onClick = { tab = Tab.ALBUMS },
                        icon = { Icon(Icons.Filled.Collections, contentDescription = "相册") },
                        label = { Text("相册") }
                    )
                    NavigationRailItem(
                        selected = tab == Tab.ORGANIZE,
                        onClick = { tab = Tab.ORGANIZE },
                        icon = { Icon(Icons.Filled.Swipe, contentDescription = "整理") },
                        label = { Text("整理") }
                    )
                    NavigationRailItem(
                        selected = tab == Tab.ENHANCE,
                        onClick = { tab = Tab.ENHANCE },
                        icon = {
                            Icon(
                                Icons.Filled.AutoAwesome,
                                contentDescription = "AI 增强"
                            )
                        },
                        label = { Text("增强") }
                    )
                    NavigationRailItem(
                        selected = tab == Tab.CLOUD,
                        onClick = { tab = Tab.CLOUD },
                        icon = { Icon(Icons.Filled.Cloud, contentDescription = "云盘") },
                        label = { Text("云盘") }
                    )
                    NavigationRailItem(
                        selected = tab == Tab.TRASH,
                        onClick = { tab = Tab.TRASH },
                        icon = { Icon(Icons.Outlined.DeleteOutline, contentDescription = "回收站") },
                        label = { Text("回收站") }
                    )
                }
                VerticalDivider()
            }
            Box(Modifier.weight(1f).fillMaxSize()) {
                if (loading) {
                    androidx.compose.material3.LoadingIndicator(
                        Modifier.align(Alignment.Center)
                    )
                } else if (loadError != null && items.isEmpty()) {
                    // M15: explicit error state with retry.
                    Column(
                        Modifier.align(Alignment.Center).padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            "照片加载失败",
                            style = MaterialTheme.typography.titleLarge
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            loadError ?: "",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall
                        )
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = { scope.launch { loading = true; reload() } }) {
                            Text("重试")
                        }
                    }
                } else {
                    // Capture the shell (viewer) AnimatedContent scope
                    // before nesting the tab transition, so photo-grid
                    // shared elements stay bound to the viewer
                    // transition, not the tab switch.
                    val shellAnimScope = this@AnimatedContent
                    AnimatedContent(
                        targetState = tab,
                        // Two-pane PHOTOS and ALBUMS render the same
                        // rail+grid; sharing one content slot keeps
                        // two PhotosPanes (and their shared-element
                        // keys) from ever composing at once.
                        contentKey = { t ->
                            if (twoPane && (t == Tab.PHOTOS || t == Tab.ALBUMS)) {
                                "photosPane"
                            } else {
                                t
                            }
                        },
                        transitionSpec = {
                            (fadeIn(tween(210, delayMillis = 90)) +
                                scaleIn(
                                    initialScale = 0.98f,
                                    animationSpec = tween(210, delayMillis = 90)
                                )) togetherWith fadeOut(tween(90))
                        },
                        label = "tabTransition"
                    ) { currentTab ->
                    when (currentTab) {
                    Tab.PHOTOS -> {
                        if (twoPane) {
                            Row(Modifier.fillMaxSize()) {
                                AlbumRailPane()
                                VerticalDivider()
                                Box(Modifier.weight(1f).fillMaxSize()) {
                                    PhotosPane(
                                        this@SharedTransitionLayout,
                                        shellAnimScope
                                    )
                                }
                            }
                        } else {
                            PhotosPane(
                                this@SharedTransitionLayout,
                                shellAnimScope
                            )
                        }
                    }
                    Tab.ALBUMS -> if (twoPane) {
                        // Inner screen: album rail + grid in place —
                        // picking an album updates the grid, no page push.
                        Row(Modifier.fillMaxSize()) {
                            AlbumRailPane()
                            VerticalDivider()
                            Box(Modifier.weight(1f).fillMaxSize()) {
                                PhotosPane(
                                    this@SharedTransitionLayout,
                                    shellAnimScope
                                )
                            }
                        }
                    } else AlbumList(
                        items = items,
                        albums = albums,
                        gridState = albumsGridState,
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
                        onAlbumMenu = { album -> albumMenuTarget = album },
                        onBatchSubtitles = { key ->
                            batchPreselect = key
                            showBatchSubtitles = true
                        },
                        onOpenPeoplePlaces = { route ->
                            peoplePlacesRoute = route
                            showPeoplePlaces = true
                        },
                        autoAlbumKeys = autoAlbumKeys,
                        autoRefresh = autoRefresh,
                        onAutoSettings = { ruleEditorTarget = it }
                    )
                    Tab.ORGANIZE -> {
                        Column(Modifier.fillMaxSize()) {
                            OrganizeFilterBar(
                                filter = organizeFilter,
                                onFilter = { organizeFilter = it },
                                albums = albums,
                                selectedAlbum = organizeAlbum,
                                onAlbum = { organizeAlbum = it },
                                months = monthsOf(items),
                                selectedMonth = organizeMonth,
                                onMonth = { organizeMonth = it }
                            )
                            val session = organizeSession
                            if (session == null) {
                                Box(
                                    Modifier.weight(1f).fillMaxWidth(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CircularProgressIndicator()
                                }
                            } else OrganizeMode(
                                items = items,
                                session = session,
                                expanded = twoPane,
                                onOpenItem = { item ->
                                    // Build-40: open the standard
                                    // viewer over the still-live queue
                                    // items; back returns here with the
                                    // session (position/progress) intact.
                                    val byId = items.associateBy { it.id }
                                    viewerIds = session.snapshot
                                        .filter { byId[it.id]?.isTrashed == false }
                                        .map { it.id }
                                    viewerStartId = item.id
                                },
                                albumPaths = albums.map { it.name to it.relativePath },
                                onTrash = { item -> trashWithFeedback(listOf(item), true) },
                                onTrashGameFolder = { item -> trashGameFolder(item) },
                                onFavorite = { item ->
                                    items = items.map {
                                        if (it.id == item.id) it.copy(isFavorite = true) else it
                                    }
                                    launchConsent(
                                        MediaRepository.favoriteRequest(
                                            context, listOf(item.uri), true
                                        )
                                    )
                                },
                                onMove = { item, path ->
                                    // Card already flew out; only
                                    // failures need a toast here.
                                    moveWithFeedback(
                                        listOf(item), path,
                                        path.trimEnd('/').substringAfterLast('/'),
                                        animateExit = false,
                                        successToast = false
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
                                        OrganizeAction.TRASH ->
                                            trashWithFeedback(listOf(last.item), false)
                                        OrganizeAction.FAVORITE -> launchConsent(
                                            MediaRepository.favoriteRequest(
                                                context, listOf(last.item.uri), false
                                            )
                                        )
                                        OrganizeAction.MOVE -> moveWithFeedback(
                                            listOf(last.item), last.fromPath,
                                            last.fromPath.trimEnd('/')
                                                .substringAfterLast('/'),
                                            animateExit = false,
                                            successToast = false
                                        )
                                        OrganizeAction.KEEP -> {}
                                    }
                                },
                                onExit = { tab = Tab.PHOTOS },
                                onResetProgress = {
                                    GalleryPrefs.clearOrganized(context)
                                    organizeSessionKey = null
                                    Toast.makeText(
                                        context, "整理进度已重置",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                },
                                onDeleteAlbum = { path, name ->
                                    val albumItems = items.filter { it.relativePath == path }
                                    if (albumItems.isNotEmpty()) {
                                        moveWithFeedback(
                                            albumItems, "Pictures/", "Pictures",
                                            animateExit = false,
                                            successToast = false,
                                            recordRecent = false
                                        )
                                    }
                                    GalleryPrefs.removeCustomAlbum(context, path)
                                    // Rebuild the organize session so the
                                    // deleted album leaves the picker.
                                    organizeSessionKey = null
                                    Toast.makeText(
                                        context, "相册「$name」已删除，照片保留在 Pictures",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            )
                        }
                    }
                    Tab.ENHANCE -> EnhanceTab(
                        items = items,
                        onOpenItem = { item ->
                            viewerIds = items.filter { !it.isTrashed }.map { it.id }
                            viewerStartId = item.id
                        }
                    )
                    Tab.CLOUD -> CloudTab()
                    Tab.TRASH -> TrashList(
                        items = trashed,
                        gridState = trashGridState,
                        onOpen = { item ->
                            viewerIds = trashed.map { it.id }
                            viewerStartId = item.id
                        },
                        onRestore = { item -> trashWithFeedback(listOf(item), false) },
                        onDeleteForever = { item ->
                            scope.launch {
                                val appTrash = withContext(Dispatchers.IO) {
                                    com.cjy.gallery.data.AppTrash.isAppTrashItem(context, item)
                                }
                                if (appTrash) {
                                    val ok = withContext(Dispatchers.IO) {
                                        com.cjy.gallery.data.AppTrash.deleteForever(context, item)
                                    }
                                    if (!ok) {
                                        Toast.makeText(
                                            context,
                                            "「${item.name}」删除失败，请重试",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                    reloadTrash()
                                } else {
                                    deleteForeverWithFeedback(listOf(item))
                                }
                            }
                        },
                        onEmptyTrash = {
                            scope.launch {
                                // App-trash entries: skip-and-clean
                                // orphans, never abort the batch.
                                val appFailed = withContext(Dispatchers.IO) {
                                    com.cjy.gallery.data.AppTrash.deleteForeverAll(context)
                                }
                                if (appFailed > 0) {
                                    Toast.makeText(
                                        context,
                                        "有 $appFailed 项没能彻底删除",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                                val mediaItems = withContext(Dispatchers.IO) {
                                    trashed.filter {
                                        !com.cjy.gallery.data.AppTrash.isAppTrashItem(context, it)
                                    }
                                }
                                if (mediaItems.isNotEmpty()) {
                                    deleteForeverWithFeedback(mediaItems)
                                } else {
                                    reloadTrash()
                                }
                            }
                        }
                    )
                    } // when (currentTab)
                    } // AnimatedContent (tab)
                } // else (loaded)
            }
          }
        }
        if (showMovePicker) {
            val moveTargets = albums.map { it.name to it.relativePath } +
                GalleryPrefs.customAlbums(context).map { it.name to it.relativePath }
            var moveQuery by remember { mutableStateOf("") }
            var pendingDeleteAlbum by remember { mutableStateOf<Pair<String, String>?>(null) }
            val visibleTargets = remember(moveTargets, moveQuery) {
                val deduped = moveTargets.distinctBy { it.second.trimEnd('/') }
                val q = moveQuery.trim()
                if (q.isEmpty()) deduped
                else deduped.filter { it.first.contains(q, ignoreCase = true) }
            }
            val doMove: (String) -> Unit = { path ->
                showMovePicker = false
                val moving = items.filter { it.id in selection }
                val sourcePath = albumPathFilter
                    ?: items.firstOrNull { it.bucketId == albumFilter }
                        ?.relativePath
                selection = emptySet()
                if (moving.isNotEmpty()) {
                    if (sourcePath != null &&
                        sourcePath.trimEnd('/').equals(
                            path.trimEnd('/'), ignoreCase = true
                        )
                    ) {
                        Toast.makeText(
                            context, "已经在这个相册里了", Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        val targetName = moveTargets
                            .firstOrNull {
                                it.second.trimEnd('/') == path.trimEnd('/')
                            }?.first
                            ?: path.trimEnd('/').substringAfterLast('/')
                        moveWithFeedback(moving, path, targetName)
                    }
                }
            }
            AlertDialog(
                onDismissRequest = { showMovePicker = false },
                title = { Text("移动到相册", style = MaterialTheme.typography.titleMedium) },
                text = {
                    Column {
                        OutlinedTextField(
                            value = moveQuery,
                            onValueChange = { moveQuery = it },
                            placeholder = { Text("搜索相册") },
                            leadingIcon = {
                                Icon(Icons.Filled.Search, contentDescription = "搜索相册")
                            },
                            trailingIcon = {
                                if (moveQuery.isNotEmpty()) {
                                    IconButton(onClick = { moveQuery = "" }) {
                                        Icon(Icons.Filled.Close, contentDescription = "清空搜索")
                                    }
                                }
                            },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(8.dp))
                        if (moveQuery.isEmpty()) {
                            // Pass the current album so the recent
                            // row never offers moving photos into
                            // the album they already sit in.
                            val currentAlbumPath = albumPathFilter
                                ?: items.firstOrNull {
                                    it.bucketId == albumFilter
                                }?.relativePath ?: ""
                            RecentMoveTargetsRow(
                                moveTargets, currentAlbumPath,
                                onPick = { path, _ -> doMove(path) }
                            )
                        }
                        if (visibleTargets.isEmpty()) {
                            Text(
                                "没有匹配的相册",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(vertical = 16.dp)
                            )
                        }
                        if (visibleTargets.isNotEmpty()) {
                            Text(
                                "长按相册可删除",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(bottom = 4.dp)
                            )
                        }
                        LazyColumn(Modifier.heightIn(max = 360.dp)) {
                            lazyItems(visibleTargets, key = { it.second }) { (name, path) ->
                                Row(
                                    Modifier.fillMaxWidth()
                                        .heightIn(min = 52.dp)
                                        .combinedClickable(
                                            onClick = { doMove(path) },
                                            onLongClick = { pendingDeleteAlbum = name to path }
                                        )
                                        .padding(horizontal = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Filled.PhotoLibrary,
                                        contentDescription = null,
                                        modifier = Modifier.size(24.dp)
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = { showMovePicker = false }) { Text("取消") }
                }
            )
            pendingDeleteAlbum?.let { (delName, delPath) ->
                AlertDialog(
                    onDismissRequest = { pendingDeleteAlbum = null },
                    title = { Text("删除相册？", style = MaterialTheme.typography.titleMedium) },
                    text = { Text("相册「$delName」里的照片会移到「Pictures」根目录，不会被删除。") },
                    confirmButton = {
                        TextButton(onClick = {
                            val albumItems = items.filter { it.relativePath == delPath }
                            if (albumItems.isNotEmpty()) {
                                moveWithFeedback(
                                    albumItems, "Pictures/", "Pictures",
                                    animateExit = false,
                                    successToast = false,
                                    recordRecent = false
                                )
                            }
                            GalleryPrefs.removeCustomAlbum(context, delPath)
                            pendingDeleteAlbum = null
                            Toast.makeText(
                                context, "相册「$delName」已删除，照片保留在 Pictures",
                                Toast.LENGTH_SHORT
                            ).show()
                        }) { Text("删除相册", color = MaterialTheme.colorScheme.error) }
                    },
                    dismissButton = {
                        TextButton(onClick = { pendingDeleteAlbum = null }) { Text("取消") }
                    }
                )
            }
        }

        if (showCreateAlbum) {
            var albumName by remember { mutableStateOf("") }
            var autoAfterCreate by remember { mutableStateOf(false) }
            AlertDialog(
                onDismissRequest = { showCreateAlbum = false },
                title = { Text("新建相册", style = MaterialTheme.typography.titleMedium) },
                text = {
                    Column {
                        OutlinedTextField(
                            value = albumName,
                            onValueChange = { albumName = it },
                            label = { Text("相册名称") },
                            singleLine = true
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(top = 8.dp)
                        ) {
                            Checkbox(
                                checked = autoAfterCreate,
                                onCheckedChange = { autoAfterCreate = it }
                            )
                            Text(
                                "自动添加人物/地点/场景的照片",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        if (albumName.isNotBlank()) {
                            val created =
                                GalleryPrefs.addCustomAlbum(context, albumName)
                            showCreateAlbum = false
                            autoRefresh++
                            if (autoAfterCreate) {
                                ruleEditorTarget = created
                            } else {
                                Toast.makeText(context, "相册已创建，把照片移进来即可", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }) { Text("创建") }
                },
                dismissButton = {
                    TextButton(onClick = { showCreateAlbum = false }) { Text("取消") }
                }
            )
        }

        ruleEditorTarget?.let { target ->
            AutoAlbumRuleSheet(
                album = target,
                items = items,
                onDismiss = { ruleEditorTarget = null },
                onSave = { personIds, placeIds, sceneKeys, notify ->
                    GalleryPrefs.setCustomAlbumRule(
                        context, target.relativePath,
                        personIds, placeIds, sceneKeys, notify
                    )
                    val updated = GalleryPrefs.customAlbums(context)
                        .firstOrNull { it.relativePath == target.relativePath }
                        ?: target
                    scope.launch {
                        com.cjy.gallery.data.AutoAlbums.seedSeen(context, updated)
                    }
                    autoRefresh++
                    ruleEditorTarget = null
                    Toast.makeText(
                        context,
                        if (updated.hasAutoRule) {
                            "自动添加已开启，符合的照片会自己进来"
                        } else {
                            "自动添加已关闭，相册只保留手动移入的照片"
                        },
                        Toast.LENGTH_SHORT
                    ).show()
                }
            )
        }

        albumMenuTarget?.let { album ->
            var renameText by remember(album.bucketId) { mutableStateOf(album.name) }
            var showRename by remember { mutableStateOf(false) }
            var showDelete by remember { mutableStateOf(false) }
            AlertDialog(
                onDismissRequest = { albumMenuTarget = null },
                title = { Text(album.name, style = MaterialTheme.typography.titleMedium) },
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
                        TextButton(onClick = {
                            batchPreselect = "bucket:${album.bucketId}"
                            showBatchSubtitles = true
                            albumMenuTarget = null
                        }) { Text("批量生成字幕") }
                        val matchedCustom = GalleryPrefs.customAlbums(context)
                            .firstOrNull {
                                it.relativePath.equals(
                                    album.relativePath, ignoreCase = true
                                )
                            }
                        if (matchedCustom != null) {
                            TextButton(onClick = {
                                albumMenuTarget = null
                                ruleEditorTarget = matchedCustom
                            }) { Text("自动添加设置") }
                        }
                        TextButton(onClick = { showDelete = true }) {
                            Text("删除相册（照片保留）", color = MaterialTheme.colorScheme.error)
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
                    title = { Text("重命名相册", style = MaterialTheme.typography.titleMedium) },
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
                                moveWithFeedback(
                                    albumItems, newPath, renameText.trim(),
                                    animateExit = false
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
                    title = { Text("删除相册？", style = MaterialTheme.typography.titleMedium) },
                    text = { Text("相册里的照片会移到「Pictures」根目录，不会被删除。") },
                    confirmButton = {
                        TextButton(onClick = {
                            val albumItems = items.filter { it.bucketId == album.bucketId }
                            if (albumItems.isNotEmpty()) {
                                moveWithFeedback(
                                    albumItems, "Pictures/", "Pictures",
                                    animateExit = false,
                                    successToast = false,
                                    recordRecent = false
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

        // M19: settings / duplicates / hidden render as overlays on top of
        // the shell instead of replacing it, so grid scroll state and the
        // viewer survive the round trip.
        AnimatedVisibility(
            visible = showSmartSearch,
            enter = slideInVertically(
                spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)
            ) { it / 10 } + fadeIn(tween(200)),
            exit = slideOutVertically(
                spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)
            ) { it / 10 } + fadeOut(tween(150))
        ) {
            SmartSearchScreen(
                items = items,
                onOpenItem = { item, startMs ->
                    showSmartSearch = false
                    viewerIds = items.map { it.id }
                    viewerStartId = item.id
                    viewerStartMs = startMs
                },
                onClose = { showSmartSearch = false }
            )
        }
        // Back-stack rule (build-40): every overlay below registers
        // a BackHandler that pops exactly one level; only the root
        // PHOTOS grid lets back exit the app. CleanupScreen handles
        // its own two levels internally; this host handler is the
        // safety net so back can never fall through to finish().
        BackHandler(enabled = showCleanup) { showCleanup = false }
        AnimatedVisibility(
            visible = showCleanup,
            enter = slideInVertically(
                spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)
            ) { it / 10 } + fadeIn(tween(200)),
            exit = slideOutVertically(
                spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)
            ) { it / 10 } + fadeOut(tween(150))
        ) {
            CleanupScreen(
                items = items,
                onTrash = { item -> trashWithFeedback(listOf(item), true) },
                onClose = { showCleanup = false }
            )
        }
        BackHandler(enabled = showSettings) { showSettings = false }
        AnimatedVisibility(
            visible = showSettings,
            enter = slideInVertically(
                spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)
            ) { it / 10 } + fadeIn(tween(200)),
            exit = slideOutVertically(
                spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)
            ) { it / 10 } + fadeOut(tween(150))
        ) {
            Box(
                Modifier.fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
            ) {
                SettingsScreen(
                    onClose = { showSettings = false },
                    onThemeChanged = {
                        themeMode = GalleryPrefs.themeMode(context)
                        dynamicColor = GalleryPrefs.dynamicColor(context)
                        gridColumns = GalleryPrefs.gridColumns(context)
                    },
                    onRescan = {
                        // Stay in settings so scan progress + report are visible.
                        scope.launch {
                            reload()
                            runFolderScan()
                        }
                    },
                    onOpenDuplicates = {
                        showSettings = false
                        showDuplicates = true
                    },
                    onGameResidueChanged = {
                        scope.launch { reload() }
                    },
                    albumPaths = albums.map { it.name to it.relativePath },
                    onProtectionChanged = {
                        organizeSessionKey = null
                        scope.launch { reload() }
                    },
                    onOpenNetworkVideo = { url ->
                        showSettings = false
                        networkItem = networkVideoItem(url)
                    },
                    onOpenDefaultPage = {
                        showSettings = false
                        showDefaultPage = true
                    },
                    onBatchSubtitles = {
                        batchPreselect = null
                        showBatchSubtitles = true
                    }
                )
            }
        }

        BackHandler(enabled = showDefaultPage) { showDefaultPage = false }
        AnimatedVisibility(
            visible = showDefaultPage,
            enter = slideInVertically(
                spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)
            ) { it / 10 } + fadeIn(tween(200)),
            exit = slideOutVertically(
                spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)
            ) { it / 10 } + fadeOut(tween(150))
        ) {
            Box(
                Modifier.fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
            ) {
                DefaultGalleryScreen(onClose = { showDefaultPage = false })
            }
        }

        // Batch subtitle sheet sits above the settings overlay so
        // the settings-queue entry can open it in place.
        if (showBatchSubtitles) {
            BatchSubtitleSheet(
                items = items,
                albums = albums,
                preselectKey = batchPreselect,
                onDismiss = { showBatchSubtitles = false },
                onNeedDownload = {
                    showBatchSubtitles = false
                    showSettings = true
                }
            )
        }

        if (pickMode) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                Row(
                    Modifier.fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(onClick = { returnPick(emptyList()) }) {
                        Text("取消")
                    }
                    Text(
                        if (pickMultiple) "已选 ${selection.size} 项"
                        else "点一张照片即可",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (pickMultiple) {
                        Button(
                            onClick = {
                                returnPick(items.filter { it.id in selection })
                            },
                            enabled = selection.isNotEmpty()
                        ) { Text("完成") }
                    } else {
                        Spacer(Modifier.width(64.dp))
                    }
                }
            }
        }

        BackHandler(enabled = showDuplicates) { showDuplicates = false }
        AnimatedVisibility(
            visible = showDuplicates,
            enter = slideInVertically(
                spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)
            ) { it / 10 } + fadeIn(tween(200)),
            exit = slideOutVertically(
                spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)
            ) { it / 10 } + fadeOut(tween(150))
        ) {
            Box(
                Modifier.fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
            ) {
                DuplicatesScreen(
                    items = items,
                    onClose = { showDuplicates = false },
                    onTrashItems = { toTrash -> trashWithFeedback(toTrash, true) }
                )
            }
        }

        // 人物/地点/场景 overlay. Hidden while the viewer is open
        // (viewer replaces the shell beneath); closing the viewer
        // returns to the same group page.
        BackHandler(enabled = showPeoplePlaces && viewerIds.isEmpty()) {
            showPeoplePlaces = false
        }
        AnimatedVisibility(
            visible = showPeoplePlaces && viewerIds.isEmpty(),
            enter = slideInVertically(
                spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)
            ) { it / 10 } + fadeIn(tween(200)),
            exit = slideOutVertically(
                spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)
            ) { it / 10 } + fadeOut(tween(150))
        ) {
            Box(
                Modifier.fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
            ) {
                PeoplePlacesHost(
                    items = items,
                    initialRoute = peoplePlacesRoute,
                    onOpenItem = { ids, item ->
                        viewerIds = ids
                        viewerStartId = item.id
                    },
                    onClose = { showPeoplePlaces = false }
                )
            }
        }

        BackHandler(enabled = showHidden) { showHidden = false }
        AnimatedVisibility(
            visible = showHidden,
            enter = slideInVertically(
                spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)
            ) { it / 10 } + fadeIn(tween(200)),
            exit = slideOutVertically(
                spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)
            ) { it / 10 } + fadeOut(tween(150))
        ) {
            Box(
                Modifier.fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
            ) {
                HiddenAlbumScreen(
                    onClose = { showHidden = false },
                    onRestored = {
                        scope.launch { reload() }
                    }
                )
            }
        }
        } // Box (shell + overlays)

        protectedConfirm?.let { (message, action) ->
            AlertDialog(
                onDismissRequest = { protectedConfirm = null },
                title = {
                    Text(
                        "合集保护",
                        style = MaterialTheme.typography.titleMedium
                    )
                },
                text = { Text(message) },
                confirmButton = {
                    TextButton(onClick = {
                        protectedConfirm = null
                        action()
                    }) { Text("确定") }
                },
                dismissButton = {
                    TextButton(onClick = { protectedConfirm = null }) {
                        Text("取消")
                    }
                }
            )
        }

        if (showManageMediaTip) {
            AlertDialog(
                onDismissRequest = { showManageMediaTip = false },
                title = { Text("开启无弹窗整理", style = MaterialTheme.typography.titleMedium) },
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
      } // CompositionLocalProvider
    }
}

/** H18/M16: in-grid guidance banner with a single action. */
@Composable
private fun AccessBanner(text: String, actionLabel: String, onAction: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.weight(1f)
        )
        TextButton(onClick = onAction) { Text(actionLabel) }
    }
}

/** L13: build a viewable item from an ACTION_VIEW uri. */
internal fun externalViewItem(
    context: android.content.Context,
    uri: android.net.Uri,
    intentType: String?
): MediaItem? {
    val mime = intentType ?: runCatching { context.contentResolver.getType(uri) }.getOrNull()
    val name = runCatching {
        context.contentResolver.query(
            uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null
        )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull() ?: uri.lastPathSegment ?: "外部媒体"
    val isVideo = mime?.startsWith("video/") == true ||
        com.cjy.gallery.data.FormatSupport.isVideoName(name)
    return MediaItem(
        id = -(uri.toString().hashCode().toLong() and 0x7fffffffL) - 500,
        uri = uri,
        name = name,
        isVideo = isVideo,
        dateTakenMs = System.currentTimeMillis(),
        dateAddedSec = System.currentTimeMillis() / 1000,
        bucketId = -998,
        bucketName = "外部打开",
        relativePath = "",
        durationMs = 0,
        sizeBytes = 0,
        isFavorite = false,
        isTrashed = false,
        filePath = if (uri.scheme == "file") uri.path else null
    )
}

@Composable
private fun PermissionScreen(onRequest: () -> Unit) {
    Box(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.Center
    ) {
        EmptyState(
            icon = Icons.Filled.PhotoLibrary,
            title = "需要照片权限",
            description = "拉画相册需要读取照片和视频，才能显示你的相册",
            actionLabel = "去设置授权",
            onAction = onRequest
        )
    }
}

@OptIn(ExperimentalSharedTransitionApi::class, ExperimentalFoundationApi::class)
@Composable
private fun PhotoGrid(
    items: List<MediaItem>,
    searchQuery: String = "",
    onRescan: (() -> Unit)? = null,
    gridState: androidx.compose.foundation.lazy.grid.LazyGridState,
    columns: Int,
    groupMode: GroupMode,
    selection: Set<Long>,
    /** Ids playing the move exit animation (shrink + fade). */
    exitingIds: Set<Long> = emptySet(),
    dragEnabled: Boolean = false,
    /** False during bulk scan inserts: placement springs make
     *  tiles overlap/show stale bitmaps while items stream in. */
    animatePlacement: Boolean = true,
    sharedScope: SharedTransitionScope,
    animatedScope: androidx.compose.animation.AnimatedVisibilityScope,
    onColumnsChange: (Int) -> Unit,
    onOpen: (MediaItem) -> Unit,
    onLongPress: (MediaItem) -> Unit
) {
    if (items.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (searchQuery.isNotBlank()) {
                EmptyState(
                    icon = Icons.Filled.SearchOff,
                    title = "没有找到「${searchQuery.trim()}」",
                    description = "换个关键词试试，或清空搜索看全部照片"
                )
            } else {
                EmptyState(
                    icon = Icons.Filled.PhotoLibrary,
                    title = "还没有照片",
                    description = "没有扫描到照片和视频，重新扫描一次试试",
                    actionLabel = if (onRescan != null) "重新扫描" else null,
                    onAction = onRescan
                )
            }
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
    // Hard floor/ceiling: a transient bad column count (stale
    // pref, fold transition) must never collapse the grid.
    val safeColumns = columns.coerceIn(2, 8)
    val context = LocalContext.current
    // Stable drag-selection provider: tiles read the current
    // selection only when a drag starts, so selection toggles no
    // longer recompose every visible tile.
    val selectionState = rememberUpdatedState(selection)
    val dragSelection: () -> Set<Long> = remember { { selectionState.value } }
    // Stable per-item click lambdas: a fresh `{ onOpen(item) }`
    // per recomposition defeats tile skipping even with an
    // @Immutable item, so route through updated-state holders
    // and remember one lambda per item.
    val onOpenState = rememberUpdatedState(onOpen)
    val onLongPressState = rememberUpdatedState(onLongPress)
    // Prefetch thumbnails ahead of the scroll position so tiles
    // bind with a bitmap already in memory instead of decoding
    // mid-fling (2026-12-21 perf pass).
    val flatItems = remember(grouped) { grouped.flatMap { it.second } }
    LaunchedEffect(gridState, flatItems) {
        var lastPrefetchFrom = -1
        snapshotFlow { gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .collect { lastVisible ->
                val from = (lastVisible + 1).coerceAtMost(flatItems.size)
                // Throttle: only re-prefetch once the window has
                // advanced a couple of rows.
                if (from - lastPrefetchFrom < safeColumns * 2 && lastPrefetchFrom >= 0) {
                    return@collect
                }
                lastPrefetchFrom = from
                val to = (from + 48).coerceAtMost(flatItems.size)
                if (to > from) {
                    ThumbLoader.prefetch(context, flatItems.subList(from, to))
                }
            }
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(safeColumns),
        state = gridState,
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
                item(span = { GridItemSpan(safeColumns) }, key = "h_$label") {
                    Text(
                        label,
                        color = MaterialTheme.colorScheme.onBackground,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    )
                }
            }
            // Stable identity across reloads/scan merges: id+size+
            // date+path, so a recycled tile can never show another
            // file's bitmap.
            items(group, key = { it.cacheKey }) { item ->
                // Updated-state holder so the remembered lambdas
                // always act on the freshest item (e.g. favorite
                // flag) without changing identity.
                val itemState = rememberUpdatedState(item)
                val click = remember(item.cacheKey) {
                    { onOpenState.value(itemState.value) }
                }
                val longClick = remember(item.cacheKey) {
                    { onLongPressState.value(itemState.value) }
                }
                GridThumb(
                    item = item,
                    selected = item.id in selection,
                    exiting = item.id in exitingIds,
                    dragSelection = dragSelection,
                    dragEnabled = dragEnabled,
                    sharedScope = sharedScope,
                    animatedScope = animatedScope,
                    onClick = click,
                    onLongClick = longClick,
                    modifier = Modifier.animateItem(
                        // During scan churn every spec is off:
                        // fade/placement animations restarting on
                        // each 300ms merge left tiles mid-flight
                        // (overlapping, half-faded) until scroll.
                        fadeInSpec = if (animatePlacement) tween(180) else null,
                        placementSpec = if (animatePlacement) {
                            spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMediumLow
                            )
                        } else null,
                        fadeOutSpec = if (animatePlacement) tween(250) else null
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
    /** True while this tile plays the move exit animation. */
    exiting: Boolean = false,
    /** Read at drag start only; keeps tiles skippable. */
    dragSelection: () -> Set<Long> = { emptySet() },
    dragEnabled: Boolean = false,
    sharedScope: SharedTransitionScope,
    animatedScope: androidx.compose.animation.AnimatedVisibilityScope,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var bmp by remember(item.cacheKey) { mutableStateOf(ThumbLoader.peek(item)) }
    var failed by remember(item.cacheKey) { mutableStateOf(false) }
    LaunchedEffect(item.cacheKey) {
        if (bmp == null) {
            bmp = ThumbLoader.load(context, item)
            if (bmp == null) failed = true
        }
    }
    val placeholder = MaterialTheme.colorScheme.surfaceVariant
    // Move exit: shrink + fade so the user sees the photo leave
    // (matches the organize card fly-out feel). finishMove waits
    // ~340ms before refreshing the list.
    val exitScale by animateFloatAsState(
        targetValue = if (exiting) 0.55f else 1f,
        animationSpec = tween(300),
        label = "moveExitScale"
    )
    val exitAlpha by animateFloatAsState(
        targetValue = if (exiting) 0f else 1f,
        animationSpec = tween(300),
        label = "moveExitAlpha"
    )
    Box(
        modifier
            .aspectRatio(1f)
            .graphicsLayer {
                scaleX = exitScale
                scaleY = exitScale
                alpha = exitAlpha
            }
            .background(placeholder)
            // Inner screen: long-press drag onto an album rail entry
            // moves the item (or the whole selection).
            .mediaDragSource(dragEnabled, item.id, dragSelection)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        // Direct swap, no per-tile Crossfade: during a fling dozens
        // of 220ms crossfades ran concurrently and churned the
        // frame budget; animateItem's fadeIn already softens tile
        // appearance (2026-12-21 perf pass).
        val b = bmp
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
                // Shimmer-free labeled placeholder: exotic videos
                // show their format while libmpv extracts a frame
                // (never another file's recycled bitmap). A decode
                // that already failed shows a broken-image mark
                // instead of looking like it loads forever.
                Box(
                    Modifier.fillMaxSize().background(placeholder),
                    contentAlignment = Alignment.Center
                ) {
                    if (failed && !item.isVideo) {
                        Icon(
                            Icons.Filled.BrokenImage,
                            contentDescription = "无法显示",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(28.dp)
                        )
                    } else if (item.isVideo) {
                        Text(
                            com.cjy.gallery.data.FormatSupport
                                .extOf(item.name).uppercase(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        if (item.isVideo) {
            Row(
                Modifier.align(Alignment.BottomEnd).padding(4.dp)
                    .background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 5.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Filled.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    formatTime(item.durationMs),
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }
        if (item.isFavorite) {
            Box(
                Modifier.align(Alignment.TopEnd).padding(4.dp).size(20.dp)
                    .background(Color.Black.copy(alpha = 0.35f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.Favorite,
                    contentDescription = "收藏",
                    tint = StatusColors.FavoritePink,
                    modifier = Modifier.size(13.dp)
                )
            }
        }
        item.badge?.let { badge ->
            Text(
                badge,
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(4.dp)
                    .background(Color(0xCCB71C1C), RoundedCornerShape(8.dp))
                    .padding(horizontal = 4.dp, vertical = 1.dp)
            )
        }
        if (item.isProtected) {
            // Collection-protection lock （合集保护）.
            Box(
                Modifier.align(Alignment.BottomStart).padding(4.dp)
                    .size(20.dp)
                    .background(Color.Black.copy(alpha = 0.45f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.Lock,
                    contentDescription = "合集保护",
                    tint = Color.White,
                    modifier = Modifier.size(12.dp)
                )
            }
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
        badge = when {
            url.startsWith("rtsp://", true) -> "网络RTSP"
            url.contains(".mpd", true) -> "网络DASH"
            url.contains(".m3u8", true) -> "网络HLS"
            else -> "网络视频"
        },
        playable = true
    )
}

/**
 * Inner-screen album rail (Samsung-style two-pane): search + type
 * filters + album list on the left, media grid on the right. Picking
 * an entry filters the grid in place. Album rows are drag-and-drop
 * targets: drag thumbnails from the grid onto an album to move them.
 */

/** One selectable album in the batch-subtitle sheet. */
private data class BatchAlbumOption(
    val key: String,
    val name: String,
    val coverItem: MediaItem?,
    val videoCount: Int,
    /** Videos without subtitles that can actually be generated. */
    val missing: List<MediaItem>,
    /** Videos that already have subtitles (any tier). */
    val skippedHasSubtitle: Int,
    /** Videos without subtitles that cannot be generated. */
    val unusable: Int,
    /** Total duration of all videos in the album, hours. */
    val totalHours: Double,
    /** Duration of the videos to generate, hours. */
    val missingHours: Double
)

private fun batchModelShortLabel(model: com.cjy.gallery.subtitle.AsrModel): String =
    when (model) {
        com.cjy.gallery.subtitle.AsrModel.CLOUD_LARGE -> "服务器高精度"
        com.cjy.gallery.subtitle.AsrModel.CLOUD_TURBO -> "服务器快速"
        com.cjy.gallery.subtitle.AsrModel.CLOUD_GEMINI -> "Gemini"
        com.cjy.gallery.subtitle.AsrModel.TURBO -> "高质量"
        com.cjy.gallery.subtitle.AsrModel.SENSEVOICE -> "中文优先"
        com.cjy.gallery.subtitle.AsrModel.BASE -> "省空间"
    }

/**
 * Batch subtitle generation: pick an album, a model tier and the
 * translate switch; every video without subtitles is enqueued
 * into the existing background queue. Counts are computed from
 * the real cache state (any tier hit = already has subtitles).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BatchSubtitleSheet(
    items: List<MediaItem>,
    albums: List<com.cjy.gallery.data.Album>,
    preselectKey: String?,
    onDismiss: () -> Unit,
    onNeedDownload: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var options by remember { mutableStateOf<List<BatchAlbumOption>?>(null) }
    var query by remember { mutableStateOf("") }
    var selectedKey by remember { mutableStateOf(preselectKey) }
    var model by remember {
        mutableStateOf(com.cjy.gallery.subtitle.ModelManager.selectedModel(context))
    }
    var translate by remember {
        mutableStateOf(
            com.cjy.gallery.subtitle.SubtitleTranslator.subtitleMode(context) !=
                com.cjy.gallery.subtitle.SubtitleMode.ORIGINAL
        )
    }
    var enqueuing by remember { mutableStateOf(false) }

    LaunchedEffect(items, albums) {
        options = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val videos = items.filter { it.isVideo && !it.isTrashed }
            // One cache probe per video, shared across albums.
            val hasSub = HashMap<String, Boolean>()
            videos.forEach { v ->
                hasSub[v.cacheKey] =
                    com.cjy.gallery.subtitle.Transcriber
                        .hasAnyCachedSubtitle(context, v.cacheKey)
            }
            fun option(
                key: String,
                name: String,
                vids: List<MediaItem>
            ): BatchAlbumOption? {
                if (vids.isEmpty()) return null
                val missing = mutableListOf<MediaItem>()
                var skipped = 0
                var unusable = 0
                vids.forEach { v ->
                    when {
                        hasSub[v.cacheKey] == true -> skipped++
                        !v.playable || v.durationMs <= 0 -> unusable++
                        else -> missing.add(v)
                    }
                }
                return BatchAlbumOption(
                    key = key,
                    name = name,
                    coverItem = vids.firstOrNull(),
                    videoCount = vids.size,
                    missing = missing,
                    skippedHasSubtitle = skipped,
                    unusable = unusable,
                    totalHours = vids.sumOf { it.durationMs } / 3_600_000.0,
                    missingHours = missing.sumOf { it.durationMs } / 3_600_000.0
                )
            }
            buildList {
                option("all", "全部视频", videos)?.let { add(it) }
                CollectionKind.entries.forEach { kind ->
                    val vids = when (kind) {
                        CollectionKind.FAVORITES -> videos.filter { it.isFavorite }
                        CollectionKind.SCREENSHOTS -> videos.filter { isScreenshot(it) }
                        CollectionKind.DOWNLOADS -> videos.filter { isDownload(it) }
                        CollectionKind.VIDEOS -> videos
                        CollectionKind.GIF -> videos.filter { isGif(it) }
                        CollectionKind.LARGE -> items
                            .sortedByDescending { it.sizeBytes }.take(100)
                            .filter { it.isVideo && !it.isTrashed }
                    }
                    // "视频" duplicates 全部视频; skip it.
                    if (kind != CollectionKind.VIDEOS) {
                        option("col:${kind.name}", collectionLabel(kind), vids)
                            ?.let { add(it) }
                    }
                }
                GalleryPrefs.customAlbums(context).forEach { c ->
                    option(
                        "path:${c.relativePath}", c.name,
                        videos.filter {
                            it.relativePath.startsWith(c.relativePath, ignoreCase = true)
                        }
                    )?.let { add(it) }
                }
                albums.forEach { album ->
                    option(
                        "bucket:${album.bucketId}", album.name,
                        videos.filter { it.bucketId == album.bucketId }
                    )?.let { add(it) }
                }
            }
        }
    }

    val loaded = options
    val selected = loaded?.firstOrNull {
        it.key == selectedKey && it.missing.isNotEmpty()
    } ?: loaded?.firstOrNull { it.missing.isNotEmpty() }
        ?: loaded?.firstOrNull { it.key == selectedKey }
    val modelReady = remember(model) {
        com.cjy.gallery.subtitle.ModelManager.isDownloaded(context, model)
    }
    val canStart = selected != null && selected.missing.isNotEmpty() &&
        modelReady && !enqueuing

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
        ) {
            Text("批量生成字幕", style = MaterialTheme.typography.titleMedium)
            Text(
                "选一个相册，把里面还没有字幕的视频加入后台生成队列；" +
                    "已有字幕的会自动跳过。",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(top = 4.dp, bottom = 12.dp)
            )
            if (loaded == null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(vertical = 24.dp)
                ) {
                    CircularProgressIndicator(Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(
                        "正在统计各相册的字幕情况…",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            } else {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("搜索相册") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                val shown = loaded.filter {
                    query.isBlank() || it.name.contains(query, ignoreCase = true)
                }
                if (shown.isEmpty()) {
                    Text(
                        if (query.isBlank()) "没有带视频的相册"
                        else "没有匹配的相册",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(vertical = 16.dp)
                    )
                }
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    lazyItems(shown, key = { it.key }) { opt ->
                        val selectable = opt.missing.isNotEmpty()
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .then(
                                    if (selectable) {
                                        Modifier.clickable { selectedKey = opt.key }
                                    } else {
                                        Modifier
                                    }
                                )
                                .padding(vertical = 6.dp)
                        ) {
                            BatchAlbumCover(opt.coverItem)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    opt.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (selectable) {
                                        MaterialTheme.colorScheme.onSurface
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1
                                )
                                Text(
                                    when {
                                        selectable ->
                                            "视频 ${opt.videoCount} · " +
                                                "未生成 ${opt.missing.size} · " +
                                                "共 ${"%.1f".format(opt.totalHours)} 小时"
                                        opt.unusable > 0 ->
                                            "视频 ${opt.videoCount} · " +
                                                "未生成 0 · 无法生成 ${opt.unusable} 个"
                                        else -> "都有字幕了"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            RadioButton(
                                selected = selected?.key == opt.key,
                                onClick = { if (selectable) selectedKey = opt.key },
                                enabled = selectable
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text("生成档位", style = MaterialTheme.typography.titleMedium)
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 6.dp)
                ) {
                    rowItems(
                        com.cjy.gallery.subtitle.AsrModel.entries.toList(),
                        key = { it.id }
                    ) { m ->
                        val downloaded = remember(m) {
                            com.cjy.gallery.subtitle.ModelManager.isDownloaded(context, m)
                        }
                        FilterChip(
                            selected = model == m,
                            onClick = {
                                if (downloaded) model = m else onNeedDownload()
                            },
                            label = {
                                Text(
                                    batchModelShortLabel(m) +
                                        if (downloaded) "" else " · 未下载"
                                )
                            },
                            colors = if (downloaded) {
                                androidx.compose.material3.FilterChipDefaults
                                    .filterChipColors()
                            } else {
                                androidx.compose.material3.FilterChipDefaults
                                    .filterChipColors(
                                        labelColor = MaterialTheme.colorScheme
                                            .onSurfaceVariant.copy(alpha = 0.5f)
                                    )
                            }
                        )
                    }
                }
                if (!modelReady) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(top = 6.dp)
                    ) {
                        Text(
                            "当前档位模型还没下载",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onNeedDownload) { Text("去设置下载") }
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(top = 10.dp)
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "同时翻译（中文）",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            "关掉只生成原文字幕",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = translate, onCheckedChange = { translate = it })
                }
                Spacer(Modifier.height(12.dp))
                if (selected != null) {
                    Text(
                        "将生成 ${selected.missing.size} 个 · " +
                            "跳过已有 ${selected.skippedHasSubtitle} 个 · " +
                            "待生成总时长 ${"%.1f".format(selected.missingHours)} 小时" +
                            if (selected.unusable > 0) {
                                " · 无法生成 ${selected.unusable} 个"
                            } else {
                                ""
                            },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = {
                        val target = selected ?: return@Button
                        enqueuing = true
                        scope.launch {
                            val result = kotlinx.coroutines.withContext(
                                kotlinx.coroutines.Dispatchers.IO
                            ) {
                                com.cjy.gallery.subtitle.SubtitleGenQueue
                                    .enqueueBatch(
                                        context,
                                        items = target.missing.map { v ->
                                            com.cjy.gallery.subtitle.SubtitleGenQueue
                                                .GenItem(
                                                    cacheKey = v.cacheKey,
                                                    uri = v.uri.toString(),
                                                    name = v.name,
                                                    modelId = model.id,
                                                    translate = translate,
                                                    durationMs = v.durationMs,
                                                    batchId = null
                                                )
                                        },
                                        batchName = target.name,
                                        skipped = target.skippedHasSubtitle
                                    )
                            }
                            val msg = buildString {
                                append(
                                    "已加入队列 ${result.queued + result.adopted} 个"
                                )
                                append(" · 跳过已有 ${target.skippedHasSubtitle} 个")
                                if (result.activeSkipped > 0) {
                                    append(" · 正在生成 ${result.activeSkipped} 个")
                                }
                                if (target.unusable > 0) {
                                    append(" · 无法生成 ${target.unusable} 个")
                                }
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                            onDismiss()
                        }
                    },
                    enabled = canStart,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        when {
                            enqueuing -> "正在加入队列…"
                            selected != null -> "开始生成（${selected.missing.size}）"
                            else -> "开始生成"
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun BatchAlbumCover(item: MediaItem?) {
    val context = LocalContext.current
    var bmp by remember(item?.id) { mutableStateOf(item?.let { ThumbLoader.peek(it) }) }
    LaunchedEffect(item?.id) {
        if (item != null && bmp == null) bmp = ThumbLoader.load(context, item)
    }
    Box(
        Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        bmp?.let {
            Image(
                bitmap = it.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun AlbumRail(
    items: List<MediaItem>,
    albums: List<com.cjy.gallery.data.Album>,
    albumFilter: Long?,
    albumPathFilter: String?,
    collectionFilter: CollectionKind?,
    searchQuery: String,
    typeFilter: TypeFilter,
    railWidth: androidx.compose.ui.unit.Dp,
    onSearchChange: (String) -> Unit,
    onTypeFilter: (TypeFilter) -> Unit,
    onSelectAll: () -> Unit,
    onOpenAlbum: (Long) -> Unit,
    onOpenPath: (String) -> Unit,
    onOpenCollection: (CollectionKind) -> Unit,
    onOpenHidden: () -> Unit,
    onAlbumMenu: (com.cjy.gallery.data.Album) -> Unit,
    onBatchSubtitles: (String) -> Unit = {},
    onOpenPeoplePlaces: (String) -> Unit = {},
    onCreateAlbum: () -> Unit,
    onDropMedia: (List<Long>, String, String) -> Unit,
    autoAlbumKeys: Map<String, Set<String>> = emptyMap(),
    autoRefresh: Int = 0,
    onAutoSettings: (com.cjy.gallery.data.CustomAlbum) -> Unit = {}
) {
    val context = LocalContext.current
    var collectionMenu by remember { mutableStateOf<CollectionKind?>(null) }
    var customMenu by remember {
        mutableStateOf<com.cjy.gallery.data.CustomAlbum?>(null)
    }
    // Bumped after rename/delete so the registry re-reads at once.
    var customRefresh by remember { mutableIntStateOf(0) }
    var renameCustom by remember {
        mutableStateOf<com.cjy.gallery.data.CustomAlbum?>(null)
    }
    var deleteCustom by remember {
        mutableStateOf<com.cjy.gallery.data.CustomAlbum?>(null)
    }
    val custom = remember(items, customRefresh, autoRefresh) {
        GalleryPrefs.customAlbums(context)
    }
    var dropHighlight by remember { mutableStateOf<String?>(null) }
    val allSelected = albumFilter == null && albumPathFilter == null &&
        collectionFilter == null

    @Composable
    fun RailRow(
        name: String,
        subtitle: String,
        coverItem: MediaItem?,
        selected: Boolean,
        dropPath: String?,
        lockIcon: Boolean = false,
        onClick: () -> Unit,
        onLongClick: () -> Unit = {}
    ) {
        val highlighted = dropPath != null && dropHighlight == dropPath
        Row(
            Modifier.fillMaxWidth()
                .heightIn(min = 56.dp)
                .then(
                    if (dropPath != null) {
                        Modifier.mediaDropTarget(
                            onHover = { hover ->
                                dropHighlight = if (hover) dropPath else null
                            },
                            onDrop = { ids -> onDropMedia(ids, dropPath, name) }
                        )
                    } else Modifier
                )
                .background(
                    when {
                        highlighted -> MaterialTheme.colorScheme.primaryContainer
                        selected -> MaterialTheme.colorScheme.secondaryContainer
                        else -> Color.Transparent
                    }
                )
                .then(
                    if (highlighted) {
                        Modifier.border(
                            2.dp, MaterialTheme.colorScheme.primary,
                            RoundedCornerShape(8.dp)
                        )
                    } else Modifier
                )
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                when {
                    lockIcon -> Icon(
                        Icons.Filled.Lock, contentDescription = name,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                    coverItem != null -> {
                        var bmp by remember(coverItem.id) {
                            mutableStateOf(ThumbLoader.peek(coverItem))
                        }
                        LaunchedEffect(coverItem.id) {
                            if (bmp == null) bmp = ThumbLoader.load(context, coverItem)
                        }
                        bmp?.let {
                            Image(
                                bitmap = it.asImageBitmap(),
                                contentDescription = name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                    else -> Icon(
                        Icons.Filled.Folder, contentDescription = name,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    name, style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    subtitle, style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (highlighted) {
                Text(
                    "松手移动", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }

    @Composable
    fun RailHeader(text: String) {
        Text(
            text, fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
        )
    }

    Column(
        Modifier.width(railWidth).fillMaxHeight()
            .background(MaterialTheme.colorScheme.surface)
    ) {
        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchChange,
            placeholder = { Text("搜索文件名…") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = "搜索") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(10.dp)
        )
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 10.dp)
        ) {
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
                    onClick = { onTypeFilter(f) },
                    label = { Text(label) }
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        LazyColumn(Modifier.weight(1f)) {
            lazyItems(
                listOf("all"), key = { it }
            ) {
                RailRow(
                    name = "全部照片",
                    subtitle = "${items.size} 项",
                    coverItem = items.firstOrNull(),
                    selected = allSelected,
                    dropPath = null,
                    onClick = onSelectAll
                )
            }
            lazyItems(listOf("smart-h"), key = { it }) { RailHeader("智能相册") }
            lazyItems(
                listOf(
                    CollectionKind.FAVORITES, CollectionKind.SCREENSHOTS,
                    CollectionKind.DOWNLOADS, CollectionKind.VIDEOS,
                    CollectionKind.GIF, CollectionKind.LARGE
                ),
                key = { it.name }
            ) { kind ->
                val count = when (kind) {
                    CollectionKind.FAVORITES -> items.count { it.isFavorite }
                    CollectionKind.SCREENSHOTS -> items.count { isScreenshot(it) }
                    CollectionKind.DOWNLOADS -> items.count { isDownload(it) }
                    CollectionKind.VIDEOS -> items.count { it.isVideo }
                    CollectionKind.GIF -> items.count { isGif(it) }
                    CollectionKind.LARGE -> minOf(100, items.size)
                }
                val cover = when (kind) {
                    CollectionKind.FAVORITES -> items.firstOrNull { it.isFavorite }
                    CollectionKind.SCREENSHOTS -> items.firstOrNull { isScreenshot(it) }
                    CollectionKind.DOWNLOADS -> items.firstOrNull { isDownload(it) }
                    CollectionKind.VIDEOS -> items.firstOrNull { it.isVideo }
                    CollectionKind.GIF -> items.firstOrNull { isGif(it) }
                    CollectionKind.LARGE -> items.maxByOrNull { it.sizeBytes }
                }
                RailRow(
                    name = collectionLabel(kind),
                    subtitle = "$count 项",
                    coverItem = cover,
                    selected = collectionFilter == kind,
                    dropPath = null,
                    onClick = { onOpenCollection(kind) },
                    onLongClick = { collectionMenu = kind }
                )
            }
            lazyItems(listOf("hidden"), key = { it }) {
                RailRow(
                    name = "隐藏相册",
                    subtitle = "需要验证",
                    coverItem = null,
                    selected = false,
                    dropPath = null,
                    lockIcon = true,
                    onClick = onOpenHidden
                )
            }
            lazyItems(listOf("pp-h"), key = { it }) { RailHeader("人物与地点") }
            lazyItems(
                listOf("people" to "人物", "places" to "地点", "scenes" to "场景"),
                key = { it.first }
            ) { (route, label) ->
                RailRow(
                    name = label,
                    subtitle = "后台自动整理",
                    coverItem = null,
                    selected = false,
                    dropPath = null,
                    onClick = { onOpenPeoplePlaces(route) }
                )
            }
            lazyItems(listOf("mine-h"), key = { it }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RailHeader("我的相册")
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = onCreateAlbum) {
                        Icon(Icons.Filled.Add, contentDescription = "新建相册")
                    }
                }
            }
            lazyItems(custom, key = { "c_" + it.relativePath }) { c ->
                val autoKeys = autoAlbumKeys[c.relativePath] ?: emptySet()
                val albumItems = items.filter {
                    it.relativePath.startsWith(c.relativePath, ignoreCase = true) ||
                        it.cacheKey in autoKeys
                }
                RailRow(
                    name = c.name,
                    subtitle = if (c.hasAutoRule) {
                        "${albumItems.size} 项 · 自动添加"
                    } else {
                        "${albumItems.size} 项 · 长按拖照片到这里移动"
                    },
                    coverItem = albumItems.firstOrNull(),
                    selected = albumPathFilter == c.relativePath,
                    dropPath = c.relativePath,
                    onClick = { onOpenPath(c.relativePath) },
                    onLongClick = { customMenu = c }
                )
            }
            lazyItems(albums, key = { it.bucketId }) { album ->
                val albumItems = items.filter { it.bucketId == album.bucketId }
                val coverId = GalleryPrefs.albumCoverId(context, album.bucketId)
                val cover = albumItems.firstOrNull { it.id == coverId }
                    ?: albumItems.firstOrNull()
                RailRow(
                    name = album.name,
                    subtitle = "${album.count} 项 · ${formatBytes(albumItems.sumOf { it.sizeBytes })}",
                    coverItem = cover,
                    selected = albumFilter == album.bucketId,
                    dropPath = album.relativePath,
                    onClick = { onOpenAlbum(album.bucketId) },
                    onLongClick = { onAlbumMenu(album) }
                )
            }
        }
        Text(
            "长按照片拖到相册上即可移动；多选后拖动移动整批",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
        )
    }
    collectionMenu?.let { kind ->
        AlertDialog(
            onDismissRequest = { collectionMenu = null },
            title = { Text(collectionLabel(kind), style = MaterialTheme.typography.titleMedium) },
            text = {
                Column {
                    TextButton(onClick = {
                        collectionMenu = null
                        onOpenCollection(kind)
                    }) { Text("打开") }
                    TextButton(onClick = {
                        collectionMenu = null
                        onBatchSubtitles("col:${kind.name}")
                    }) { Text("批量生成字幕") }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { collectionMenu = null }) { Text("关闭") }
            }
        )
    }
    customMenu?.let { c ->
        AlertDialog(
            onDismissRequest = { customMenu = null },
            title = { Text(c.name, style = MaterialTheme.typography.titleMedium) },
            text = {
                Column {
                    TextButton(onClick = {
                        customMenu = null
                        onOpenPath(c.relativePath)
                    }) { Text("打开") }
                    TextButton(onClick = {
                        customMenu = null
                        renameCustom = c
                    }) { Text("重命名") }
                    TextButton(onClick = {
                        customMenu = null
                        onBatchSubtitles("path:${c.relativePath}")
                    }) { Text("批量生成字幕") }
                    TextButton(onClick = {
                        customMenu = null
                        onAutoSettings(c)
                    }) { Text("自动添加设置") }
                    TextButton(onClick = {
                        customMenu = null
                        deleteCustom = c
                    }) {
                        Text(
                            "删除",
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { customMenu = null }) { Text("关闭") }
            }
        )
    }
    renameCustom?.let { c ->
        var renameText by remember(c.relativePath) { mutableStateOf(c.name) }
        AlertDialog(
            onDismissRequest = { renameCustom = null },
            title = {
                Text("重命名相册", style = MaterialTheme.typography.titleMedium)
            },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (renameText.isNotBlank()) {
                        GalleryPrefs.renameCustomAlbum(
                            context, c.relativePath, renameText
                        )
                        customRefresh++
                        Toast.makeText(
                            context, "相册已重命名", Toast.LENGTH_SHORT
                        ).show()
                    }
                    renameCustom = null
                }) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { renameCustom = null }) { Text("取消") }
            }
        )
    }
    deleteCustom?.let { c ->
        AlertDialog(
            onDismissRequest = { deleteCustom = null },
            title = {
                Text("删除相册？", style = MaterialTheme.typography.titleMedium)
            },
            text = { Text("只删除相册记录，照片文件保留。") },
            confirmButton = {
                TextButton(onClick = {
                    GalleryPrefs.removeCustomAlbum(context, c.relativePath)
                    customRefresh++
                    if (albumPathFilter == c.relativePath) onSelectAll()
                    deleteCustom = null
                    Toast.makeText(
                        context, "相册已删除，照片文件保留", Toast.LENGTH_SHORT
                    ).show()
                }) {
                    Text(
                        "删除相册",
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteCustom = null }) { Text("取消") }
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AlbumList(
    items: List<MediaItem>,
    albums: List<com.cjy.gallery.data.Album>,
    gridState: androidx.compose.foundation.lazy.grid.LazyGridState,
    onOpenAlbum: (Long) -> Unit,
    onOpenPath: (String) -> Unit,
    onOpenCollection: (CollectionKind) -> Unit,
    onOpenHidden: () -> Unit,
    onAlbumMenu: (com.cjy.gallery.data.Album) -> Unit,
    onBatchSubtitles: (String) -> Unit = {},
    onOpenPeoplePlaces: (String) -> Unit = {},
    autoAlbumKeys: Map<String, Set<String>> = emptyMap(),
    autoRefresh: Int = 0,
    onAutoSettings: (com.cjy.gallery.data.CustomAlbum) -> Unit = {}
) {
    val context = LocalContext.current
    // 人物/地点/场景 summary, refreshed when the library or the
    // background pass changes.
    var ppSummary by remember {
        mutableStateOf<com.cjy.gallery.data.PeoplePlaces.Summary?>(null)
    }
    val ppState by com.cjy.gallery.data.PeoplePlaces.state.collectAsState()
    var ppSnapshot by remember {
        mutableStateOf<com.cjy.gallery.data.PeoplePlaces.Snapshot?>(null)
    }
    LaunchedEffect(items, ppState.running) {
        ppSummary = com.cjy.gallery.data.PeoplePlaces.summary(context, items)
        ppSnapshot =
            com.cjy.gallery.data.PeoplePlaces.loadSnapshot(context, items)
    }
    // Long-press menus for smart collections / custom albums
    // (system albums use the host menu). Custom albums get
    // rename/delete here (audit item 15); smart collections keep
    // open/batch-subtitles only.
    var collectionMenu by remember { mutableStateOf<CollectionKind?>(null) }
    var customMenu by remember {
        mutableStateOf<com.cjy.gallery.data.CustomAlbum?>(null)
    }
    // Bumped after rename/delete so the registry re-reads at once.
    var customRefresh by remember { mutableIntStateOf(0) }
    var renameCustom by remember {
        mutableStateOf<com.cjy.gallery.data.CustomAlbum?>(null)
    }
    var deleteCustom by remember {
        mutableStateOf<com.cjy.gallery.data.CustomAlbum?>(null)
    }
    // Re-read custom albums whenever items change so a just-created album
    // appears without leaving the tab.
    val custom = remember(items, customRefresh, autoRefresh) {
        GalleryPrefs.customAlbums(context)
    }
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
        state = gridState,
        modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item(span = { GridItemSpan(2) }) {
            Text(
                "智能相册",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }
        items(collections, key = { it.first.name }) { (kind, count) ->
            val kindItems = when (kind) {
                CollectionKind.FAVORITES -> items.filter { it.isFavorite }
                CollectionKind.SCREENSHOTS -> items.filter { isScreenshot(it) }
                CollectionKind.DOWNLOADS -> items.filter { isDownload(it) }
                CollectionKind.VIDEOS -> items.filter { it.isVideo }
                CollectionKind.GIF -> items.filter { isGif(it) }
                CollectionKind.LARGE ->
                    items.sortedByDescending { it.sizeBytes }.take(100)
            }
            AlbumCard(
                name = collectionLabel(kind),
                subtitle = if (count == 0) {
                    "暂无"
                } else {
                    formatBytes(kindItems.sumOf { it.sizeBytes })
                },
                coverItem = kindItems.firstOrNull(),
                count = count,
                onClick = { onOpenCollection(kind) },
                onLongClick = { collectionMenu = kind }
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
        item(span = { GridItemSpan(2) }, key = "pp-h") {
            Text(
                "人物与地点",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }
        if (ppState.running) {
            item(span = { GridItemSpan(2) }, key = "pp-progress") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                    Text(
                        "正在后台整理人物与地点 ${ppState.done}/${ppState.total}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(4.dp))
                    LinearProgressIndicator(
                        progress = {
                            if (ppState.total > 0) {
                                ppState.done.toFloat() / ppState.total
                            } else 0f
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
        item(key = "pp-people") {
            AlbumCard(
                name = "人物",
                subtitle = if ((ppSummary?.peopleCount ?: 0) == 0) {
                    "整理后出现"
                } else {
                    "${ppSummary?.peopleCount} 人"
                },
                coverItem = items.firstOrNull {
                    it.cacheKey == ppSummary?.peopleCoverKey
                },
                count = ppSummary?.peopleCount,
                onClick = { onOpenPeoplePlaces("people") },
                onLongClick = {}
            )
        }
        item(key = "pp-places") {
            AlbumCard(
                name = "地点",
                subtitle = if ((ppSummary?.placeCount ?: 0) == 0) {
                    "整理后出现"
                } else {
                    "${ppSummary?.placeCount} 处"
                },
                coverItem = items.firstOrNull {
                    it.cacheKey == ppSummary?.placeCoverKey
                },
                count = ppSummary?.placeCount,
                onClick = { onOpenPeoplePlaces("places") },
                onLongClick = {}
            )
        }
        item(key = "pp-scenes") {
            AlbumCard(
                name = "场景",
                subtitle = if ((ppSummary?.sceneCount ?: 0) == 0) {
                    "整理后出现"
                } else {
                    "${ppSummary?.sceneCount} 类"
                },
                coverItem = items.firstOrNull {
                    it.cacheKey == ppSummary?.sceneCoverKey
                },
                count = ppSummary?.sceneCount,
                onClick = { onOpenPeoplePlaces("scenes") },
                onLongClick = {}
            )
        }
        item(span = { GridItemSpan(2) }) {
            Text(
                "我的相册",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }
        if (custom.isEmpty() && albums.isEmpty()) {
            item(span = { GridItemSpan(2) }, key = "albums-empty") {
                EmptyState(
                    icon = Icons.Filled.Collections,
                    title = "还没有相册",
                    description = "新建相册后会显示在这里",
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        // M20: custom albums always render, with live count/cover — they
        // used to vanish from "我的相册" as soon as photos moved in.
        items(custom, key = { "c_" + it.relativePath }) { c ->
            val autoKeys = autoAlbumKeys[c.relativePath] ?: emptySet()
            val albumItems = items.filter {
                it.relativePath.startsWith(c.relativePath, ignoreCase = true) ||
                    it.cacheKey in autoKeys
            }
            AlbumCard(
                name = c.name,
                subtitle = if (albumItems.isEmpty()) {
                    "把照片移进来"
                } else {
                    formatBytes(albumItems.sumOf { it.sizeBytes })
                },
                coverItem = albumItems.firstOrNull(),
                count = albumItems.size,
                badge = com.cjy.gallery.data.AutoAlbums.badgeLabel(
                    c, ppSnapshot
                ),
                onClick = { onOpenPath(c.relativePath) },
                onLongClick = { customMenu = c }
            )
        }
        items(albums, key = { it.bucketId }) { album ->
            val albumItems = items.filter { it.bucketId == album.bucketId }
            val coverId = GalleryPrefs.albumCoverId(context, album.bucketId)
            val cover = albumItems.firstOrNull { it.id == coverId } ?: albumItems.firstOrNull()
            AlbumCard(
                name = album.name,
                subtitle = formatBytes(albumItems.sumOf { it.sizeBytes }),
                coverItem = cover,
                count = album.count,
                onClick = { onOpenAlbum(album.bucketId) },
                onLongClick = { onAlbumMenu(album) }
            )
        }
    }
    collectionMenu?.let { kind ->
        AlertDialog(
            onDismissRequest = { collectionMenu = null },
            title = { Text(collectionLabel(kind), style = MaterialTheme.typography.titleMedium) },
            text = {
                Column {
                    TextButton(onClick = {
                        collectionMenu = null
                        onOpenCollection(kind)
                    }) { Text("打开") }
                    TextButton(onClick = {
                        collectionMenu = null
                        onBatchSubtitles("col:${kind.name}")
                    }) { Text("批量生成字幕") }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { collectionMenu = null }) { Text("关闭") }
            }
        )
    }
    customMenu?.let { c ->
        AlertDialog(
            onDismissRequest = { customMenu = null },
            title = { Text(c.name, style = MaterialTheme.typography.titleMedium) },
            text = {
                Column {
                    TextButton(onClick = {
                        customMenu = null
                        onOpenPath(c.relativePath)
                    }) { Text("打开") }
                    TextButton(onClick = {
                        customMenu = null
                        renameCustom = c
                    }) { Text("重命名") }
                    TextButton(onClick = {
                        customMenu = null
                        onBatchSubtitles("path:${c.relativePath}")
                    }) { Text("批量生成字幕") }
                    TextButton(onClick = {
                        customMenu = null
                        onAutoSettings(c)
                    }) { Text("自动添加设置") }
                    TextButton(onClick = {
                        customMenu = null
                        deleteCustom = c
                    }) {
                        Text(
                            "删除",
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { customMenu = null }) { Text("关闭") }
            }
        )
    }
    renameCustom?.let { c ->
        var renameText by remember(c.relativePath) { mutableStateOf(c.name) }
        AlertDialog(
            onDismissRequest = { renameCustom = null },
            title = {
                Text("重命名相册", style = MaterialTheme.typography.titleMedium)
            },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (renameText.isNotBlank()) {
                        GalleryPrefs.renameCustomAlbum(
                            context, c.relativePath, renameText
                        )
                        customRefresh++
                        Toast.makeText(
                            context, "相册已重命名", Toast.LENGTH_SHORT
                        ).show()
                    }
                    renameCustom = null
                }) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { renameCustom = null }) { Text("取消") }
            }
        )
    }
    deleteCustom?.let { c ->
        AlertDialog(
            onDismissRequest = { deleteCustom = null },
            title = {
                Text("删除相册？", style = MaterialTheme.typography.titleMedium)
            },
            text = { Text("只删除相册记录，照片文件保留。") },
            confirmButton = {
                TextButton(onClick = {
                    GalleryPrefs.removeCustomAlbum(context, c.relativePath)
                    customRefresh++
                    deleteCustom = null
                    Toast.makeText(
                        context, "相册已删除，照片文件保留", Toast.LENGTH_SHORT
                    ).show()
                }) {
                    Text(
                        "删除相册",
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteCustom = null }) { Text("取消") }
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AlbumCard(
    name: String,
    subtitle: String,
    coverItem: MediaItem?,
    lockIcon: Boolean = false,
    count: Int? = null,
    badge: String? = null,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    Column(
        Modifier
            .padding(4.dp)
            .clip(RoundedCornerShape(12.dp))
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
                // M17: covers go through ThumbLoader (grid-size decode,
                // video frames included) instead of full-size Coil loads.
                val coverContext = LocalContext.current
                var coverBmp by remember(coverItem.id) {
                    mutableStateOf(ThumbLoader.peek(coverItem))
                }
                var coverFailed by remember(coverItem.id) { mutableStateOf(false) }
                LaunchedEffect(coverItem.id) {
                    if (coverBmp == null) {
                        coverBmp = ThumbLoader.load(coverContext, coverItem)
                        if (coverBmp == null) coverFailed = true
                    }
                }
                coverBmp?.let { bmp ->
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                if (coverFailed && coverBmp == null) {
                    Icon(
                        Icons.Filled.BrokenImage,
                        contentDescription = "无法显示",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(36.dp)
                    )
                }
            }
            if (badge != null) {
                Text(
                    badge,
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .background(
                            MaterialTheme.colorScheme.primary
                                .copy(alpha = 0.85f),
                            RoundedCornerShape(8.dp)
                        )
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
            if (count != null && count > 0) {
                Text(
                    "$count",
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .background(
                            Color.Black.copy(alpha = 0.45f),
                            RoundedCornerShape(8.dp)
                        )
                        .padding(horizontal = 5.dp, vertical = 2.dp)
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            name,
            color = MaterialTheme.colorScheme.onBackground,
            style = MaterialTheme.typography.bodyMedium
        )
        Text(
            subtitle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelMedium
        )
    }
}

/**
 * Inner-screen viewer rail (list-detail): thumbnails on the left,
 * large preview on the right. Tapping a thumbnail moves the pager —
 * the pager stays the single source of truth, so fold/unfold keeps
 * the current item and playback position.
 */
@Composable
private fun ViewerRail(
    items: List<MediaItem>,
    currentIndex: Int,
    railWidth: androidx.compose.ui.unit.Dp,
    onJump: (Int) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val listState = rememberLazyListState()
    LaunchedEffect(currentIndex) {
        if (items.isNotEmpty()) {
            listState.animateScrollToItem(
                currentIndex.coerceIn(0, items.size - 1)
            )
        }
    }
    Column(
        Modifier.width(railWidth).fillMaxHeight()
            .background(Color(0xFF101014))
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
                "全部媒体 · ${items.size}",
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f)
            )
        }
        LazyColumn(state = listState, modifier = Modifier.weight(1f)) {
            lazyItems(items, key = { it.id }) { item ->
                val index = items.indexOf(item)
                val selected = index == currentIndex
                Row(
                    Modifier.fillMaxWidth()
                        .heightIn(min = 64.dp)
                        .background(
                            if (selected) Color.White.copy(alpha = 0.12f)
                            else Color.Transparent
                        )
                        .then(
                            if (selected) {
                                Modifier.border(
                                    2.dp, MaterialTheme.colorScheme.primary,
                                    RoundedCornerShape(8.dp)
                                )
                            } else Modifier
                        )
                        .clickable { onJump(index) }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier.size(52.dp).clip(RoundedCornerShape(8.dp))
                            .background(Color.DarkGray),
                        contentAlignment = Alignment.Center
                    ) {
                        var bmp by remember(item.id) {
                            mutableStateOf(ThumbLoader.peek(item))
                        }
                        LaunchedEffect(item.id) {
                            if (bmp == null) bmp = ThumbLoader.load(context, item)
                        }
                        bmp?.let {
                            Image(
                                bitmap = it.asImageBitmap(),
                                contentDescription = item.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        if (item.isVideo) {
                            Icon(
                                Icons.Filled.PlayArrow,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            item.name, color = Color.White,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1
                        )
                        Text(
                            if (item.isVideo) {
                                "视频 · ${formatTime(item.durationMs)}"
                            } else {
                                monthLabel(item.displayDateMs)
                            },
                            color = Color.Gray,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1
                        )
                    }
                    if (item.isFavorite) {
                        Icon(
                            Icons.Filled.Favorite, contentDescription = "收藏",
                            tint = StatusColors.FavoritePink, modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
        Text(
            "点缩略图切换 · 右侧大图可左右滑",
            color = Color.Gray,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
        )
    }
}

@OptIn(
    ExperimentalFoundationApi::class,
    ExperimentalSharedTransitionApi::class,
)
@Composable
internal fun ViewerScreen(
    items: List<MediaItem>,
    startIndex: Int,
    sharedScope: SharedTransitionScope,
    animatedScope: androidx.compose.animation.AnimatedVisibilityScope,
    onClose: () -> Unit,
    onTrash: (MediaItem) -> Unit,
    onRestore: (MediaItem) -> Unit,
    onDeleteForever: (MediaItem) -> Unit = {},
    onFavorite: (MediaItem) -> Unit,
    onMove: (MediaItem, String) -> Unit,
    onHide: (MediaItem) -> Unit,
    onRename: (MediaItem, String) -> Unit,
    onSaved: () -> Unit,
    albums: List<Pair<String, String>>,
    startAtMs: Long = 0L,
    startInEditor: Boolean = false
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // H7: never start (or stay) out of range.
    val safeStart = if (items.isEmpty()) 0 else startIndex.coerceIn(0, items.size - 1)
    val pagerState = rememberPagerState(initialPage = safeStart) { items.size }
    // Page anchoring (2026-12-21 wrong-video bug): the saveable
    // PagerState can restore a previous open's page, and in-session
    // list changes (delete/move/reload) shift indices under the
    // numeric page. Anchor to an item id instead: on open, scroll
    // to the start item; on list changes, re-scroll to the same
    // item if it still exists; user swipes move the anchor.
    // `anchored` gates the pager so a restored wrong page never
    // renders (or starts playing) for even one frame.
    val itemsState = rememberUpdatedState(items)
    var anchoredId by remember { mutableStateOf<Long?>(null) }
    var anchored by remember { mutableStateOf(false) }
    LaunchedEffect(items) {
        if (items.isEmpty()) return@LaunchedEffect
        val targetId = items.getOrNull(safeStart)?.id
        val curId = items.getOrNull(pagerState.currentPage)?.id
        when {
            anchoredId == null -> {
                anchoredId = targetId
                if (pagerState.currentPage != safeStart) {
                    pagerState.scrollToPage(safeStart)
                }
                anchored = true
            }
            curId == anchoredId -> anchored = true
            curId == null -> {
                // Page out of range after a shrink: the H7 clamp
                // below scrolls into range and the page collector
                // re-anchors to whatever lands there.
                anchored = true
            }
            else -> {
                val idx = items.indexOfFirst { it.id == anchoredId }
                if (idx >= 0) {
                    if (idx != pagerState.currentPage) {
                        pagerState.scrollToPage(idx)
                    }
                } else {
                    // Anchored item deleted: stay on the numeric
                    // page (next item slides in), re-anchor.
                    anchoredId = curId
                }
                anchored = true
            }
        }
    }
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }.collect { page ->
            if (anchored) {
                anchoredId = itemsState.value.getOrNull(page)?.id ?: anchoredId
            }
        }
    }
    // Before anchoring lands, chrome/actions target the start
    // item, never a restored stale page's item.
    val current = if (anchored) items.getOrNull(pagerState.currentPage)
    else items.getOrNull(safeStart)
    var isFullscreen by remember { mutableStateOf(false) }
    var chromeVisible by remember { mutableStateOf(true) }
    var showDetails by remember { mutableStateOf(false) }
    var showOcr by remember { mutableStateOf(false) }
    var showEditor by remember { mutableStateOf(startInEditor) }
    var showOverflow by remember { mutableStateOf(false) }
    var showRename by remember { mutableStateOf(false) }
    var showWallpaper by remember { mutableStateOf(false) }
    var showEnhance by remember { mutableStateOf(false) }
    var moveMode by remember { mutableStateOf<String?>(null) } // "move" | "copy"
    var slideshow by remember { mutableStateOf(false) }
    // Swipe-down-to-close offset. Animatable so release springs
    // back (or flies out) instead of snapping (audit item 9).
    // dragAccum is the synchronous gesture truth; the Animatable
    // mirrors it via snapTo (launching snapTo per drag event can
    // otherwise read a not-yet-applied value and lose increments).
    val dragY = remember { Animatable(0f) }
    var dragAccum by remember { mutableFloatStateOf(0f) }
    var swipeClosing by remember { mutableStateOf(false) }
    var backProgress by remember { mutableFloatStateOf(0f) }
    var showMediaStrip by remember { mutableStateOf(false) }
    var shareTarget by remember { mutableStateOf<MediaItem?>(null) }
    var pendingDeleteForever by remember { mutableStateOf<MediaItem?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    // L12: measured height of whichever bottom chrome is showing, used to
    // anchor the snackbar instead of hardcoded dp offsets.
    var bottomChromeHeightPx by remember { mutableIntStateOf(0) }

    // Screen adaptation: cover (compact portrait), inner (expanded),
    // landscape and split-screen all derive from the current window size.
    val config = LocalConfiguration.current
    val landscape = config.screenWidthDp > config.screenHeightDp
    val showLabels = LocalDensity.current.fontScale <= 1.3f && !landscape
    // Swipe-down close travel: 60% of the screen height, alpha
    // fading to 0 over the same distance (linked to dragY below).
    val screenHeightPx = config.screenHeightDp * LocalDensity.current.density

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

    // H7: the item list is live — after a delete it shrinks under the
    // pager. Keep the page in range (the next photo slides into the
    // deleted slot; deleting the last one steps back), close when empty.
    // Keyed on size + boundary ids, NOT items.map{it.id}: building a
    // fresh id list on every viewer recomposition allocated O(n)
    // per frame (2026-12-21 perf pass). Any add/remove changes size.
    LaunchedEffect(items.size, items.firstOrNull()?.id, items.lastOrNull()?.id) {
        if (items.isEmpty()) {
            onClose()
        } else if (pagerState.currentPage > items.size - 1) {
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
    // Foldable viewer layouts: inner screen = list-detail two-pane,
    // half-opened = photo on the top half + action deck below. Videos
    // in tabletop mode keep the full stage; the player renders its
    // own flex deck inside it.
    val layoutMode = LocalLayoutMode.current
    val fold = LocalFoldState.current
    val isVideoNow = current?.isVideo == true
    val viewerTwoPane = layoutMode.twoPane && !fold.isTabletop
    val flexPhoto = fold.isTabletop && !isVideoNow

    @Composable
    fun ViewerStage(stageModifier: Modifier, showBottomChrome: Boolean) {
    Box(
        stageModifier.background(Color.Black)
            .graphicsLayer {
                scaleX = dismissScale
                scaleY = dismissScale
                // Fade is linked to dragY: fully transparent once
                // the stage has travelled 60% of the screen.
                val dragFade = 1f - (dragY.value / (screenHeightPx * 0.6f))
                    .coerceIn(0f, 1f)
                alpha = (1f - 0.35f * backProgress) * dragFade
                translationY = dragY.value
            }
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragEnd = {
                        if (!swipeClosing) {
                            if (dragAccum > 220f) {
                                swipeClosing = true
                                scope.launch {
                                    dragY.snapTo(dragAccum)
                                    dragY.animateTo(
                                        screenHeightPx * 0.6f, tween(240)
                                    )
                                    onClose()
                                }
                            } else {
                                dragAccum = 0f
                                scope.launch {
                                    dragY.animateTo(
                                        0f,
                                        spring(
                                            dampingRatio = 0.8f,
                                            stiffness = 300f
                                        )
                                    )
                                }
                            }
                        }
                    },
                    onDragCancel = {
                        if (!swipeClosing) {
                            dragAccum = 0f
                            scope.launch {
                                dragY.animateTo(
                                    0f,
                                    spring(
                                        dampingRatio = 0.8f,
                                        stiffness = 300f
                                    )
                                )
                            }
                        }
                    }
                ) { change, dragAmount ->
                    // Downward-only accumulation, as before: upward
                    // movement is left to the pager/photo gestures.
                    if (dragAmount > 0 && !swipeClosing) {
                        change.consume()
                        dragAccum += dragAmount
                        val target = dragAccum
                        scope.launch { dragY.snapTo(target) }
                    }
                }
            }
    ) {
        // Until the anchor scroll lands, render black instead of
        // a restored stale page (wrong-video flash guard).
        if (!anchored) {
            Box(Modifier.fillMaxSize().background(Color.Black))
        } else HorizontalPager(
            state = pagerState,
            // Pre-compose one neighbor page so swiping to the next
            // photo/video does not pay composition + decode cost
            // mid-gesture. Video neighbors render thumbnail-only,
            // so this stays cheap (2026-12-21 perf pass).
            beyondViewportPageCount = 1,
            modifier = Modifier.fillMaxSize()
        ) { page ->
            // H7: getOrNull + safe fallback instead of items[page].
            val item = items.getOrNull(page)
            if (item == null) {
                Box(Modifier.fillMaxSize().background(Color.Black))
                return@HorizontalPager
            }
            with(sharedScope) {
                Box(
                    Modifier.fillMaxSize().sharedElement(
                        rememberSharedContentState(key = "media_${item.id}"),
                        animatedVisibilityScope = animatedScope
                    )
                ) {
                    if (item.isVideo && page != pagerState.currentPage) {
                        // Neighbor pages render a thumbnail only:
                        // instantiating ExoPlayer/libmpv for every
                        // adjacent page (esp. exotic containers
                        // during a scan) was a crash/OOM source.
                        ViewerThumbPlaceholder(item)
                    } else if (item.isVideo) {
                        // Engine host: exotic containers go straight to
                        // the libmpv fallback; ExoPlayer errors hand over
                        // to it as well.
                        var useMpv by remember(item.id) {
                            mutableStateOf(
                                com.cjy.gallery.data.FormatSupport
                                    .needsMpvFallback(item.name) &&
                                    com.cjy.gallery.player.MpvEngine.libraryLoaded
                            )
                        }
                        LaunchedEffect(item.id, useMpv) {
                            com.cjy.gallery.data.PlaybackLog.decision(
                                context, item.name,
                                if (useMpv) "libmpv" else "ExoPlayer",
                                if (useMpv) "兼容引擎格式" else "标准格式"
                            )
                        }
                        val startPos = if (page == safeStart) startAtMs else 0L
                        if (useMpv) {
                            MpvPlayer(
                                uri = item.uri,
                                modifier = Modifier.fillMaxSize(),
                                autoPlay = page == pagerState.currentPage && !slideshow,
                                filePath = item.filePath,
                                displayName = item.name,
                                chromeVisible = chromeVisible,
                                onToggleChrome = { chromeVisible = !chromeVisible },
                                onFullscreen = { isFullscreen = !isFullscreen },
                                isFavorite = item.isFavorite,
                                onFavorite = { onFavorite(item) },
                                onShare = { shareTarget = item },
                                onDelete = { deleteWithUndo(item) },
                                startPositionMs = startPos
                            )
                        } else {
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
                                onShare = { shareTarget = item },
                                onDelete = { deleteWithUndo(item) },
                                onOpenMediaStrip = { showMediaStrip = true },
                                onShowDetails = { showDetails = true },
                                startPositionMs = startPos,
                                onUseFallbackEngine = { useMpv = true }
                            )
                        }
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
                Modifier.fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
            Row(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(28.dp))
                    .background(Color.Black.copy(alpha = 0.55f))
                    .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(28.dp))
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onClose) {
                    Icon(Icons.Filled.ArrowBack, contentDescription = "返回", tint = Color.White)
                }
                Text(
                    current?.name ?: "",
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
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
                                text = { Text(if (current.isVideo) "AI 补帧/超分" else "AI 超分放大") },
                                onClick = { showOverflow = false; showEnhance = true }
                            )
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
                                    runCatching { context.startActivity(MediaOps.openWithIntent(context, current)) }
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
            visible = chromeVisible && !isVideo && showBottomChrome,
            enter = slideInVertically(
                spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)
            ) { it } + fadeIn(),
            exit = slideOutVertically(
                spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)
            ) { it } + fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Box(
                Modifier.fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .onGloballyPositioned { bottomChromeHeightPx = it.size.height },
                contentAlignment = Alignment.BottomCenter
            ) {
                Column(
                    Modifier.widthIn(max = 720.dp).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (items.size > 1) {
                        Box(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(20.dp))
                                .background(Color.Black.copy(alpha = 0.38f))
                                .padding(vertical = 4.dp)
                        ) {
                            Filmstrip(
                                items = items,
                                currentIndex = pagerState.currentPage,
                                onJump = { idx ->
                                    scope.launch { pagerState.animateScrollToPage(idx) }
                                }
                            )
                        }
                    }
                    if (current != null) {
                        Row(
                            Modifier.fillMaxWidth().height(58.dp)
                                .clip(RoundedCornerShape(29.dp))
                                .background(Color(0xFF17171C).copy(alpha = 0.88f))
                                .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(29.dp))
                                .padding(horizontal = 10.dp),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (current.isTrashed) {
                                ViewerAction(
                                    Icons.Filled.RestoreFromTrash, "恢复",
                                    showLabel = false
                                ) { onRestore(current) }
                                ViewerAction(
                                    Icons.Filled.Info, "详情", showLabel = false
                                ) { showDetails = true }
                                ViewerAction(
                                    Icons.Filled.Delete, "彻底删除",
                                    tint = MaterialTheme.colorScheme.error, showLabel = false
                                ) { pendingDeleteForever = current }
                            } else {
                                ViewerAction(
                                    icon = if (current.isFavorite) Icons.Filled.Favorite
                                    else Icons.Filled.FavoriteBorder,
                                    label = "收藏",
                                    tint = if (current.isFavorite) StatusColors.FavoritePink else Color.White,
                                    showLabel = false,
                                    pulseKey = current.isFavorite
                                ) { onFavorite(current) }
                                ViewerAction(
                                    Icons.Filled.Edit, "编辑", showLabel = false
                                ) { showEditor = true }
                                ViewerAction(
                                    Icons.Filled.AutoAwesome, "增强", showLabel = false
                                ) { showEditor = true }
                                ViewerAction(
                                    Icons.Filled.Share, "分享", showLabel = false
                                ) {
                                    shareTarget = current
                                }
                                ViewerAction(
                                    Icons.Filled.Delete, "删除", showLabel = false
                                ) { deleteWithUndo(current) }
                            }
                        }
                    }
                }
            }
        }

        // Share-privacy sheet (strip EXIF / resize / mosaic / watermark).
        shareTarget?.let { target ->
            SharePrivacySheet(item = target, onDismiss = { shareTarget = null })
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
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .onGloballyPositioned { bottomChromeHeightPx = it.size.height },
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
                            style = MaterialTheme.typography.bodySmall,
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

        // L12: delete-undo snackbar anchored to the measured bottom chrome
        // height (photo chrome / media strip). In video mode the player's
        // own bar is not measurable from here, so a floor keeps the
        // snackbar clear of it.
        val navBottom = WindowInsets.navigationBars.asPaddingValues()
            .calculateBottomPadding()
        val density = LocalDensity.current
        val measuredChrome = with(density) { bottomChromeHeightPx.toDp() }
        val snackBottom by animateDpAsState(
            targetValue = navBottom + when {
                !chromeVisible -> 16.dp
                isVideo -> maxOf(measuredChrome, 200.dp) + 8.dp
                else -> measuredChrome + 8.dp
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
                color = Color.White,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 64.dp)
                    .background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp)
                    .clickable { slideshow = false }
            )
        }
    }
    } // ViewerStage

    @Composable
    fun FlexPhotoDeck() {
        Column(
            Modifier.fillMaxSize().background(Color(0xFF101014))
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(top = 8.dp, bottom = 8.dp)
        ) {
            if (items.size > 1) {
                Filmstrip(
                    items = items,
                    currentIndex = pagerState.currentPage,
                    onJump = { idx ->
                        scope.launch { pagerState.animateScrollToPage(idx) }
                    },
                    heightDp = 76.dp,
                    selectedSize = 64,
                    normalSize = 54
                )
            }
            if (current != null) {
                Row(
                    Modifier.fillMaxWidth().height(64.dp)
                        .clip(RoundedCornerShape(29.dp))
                        .background(Color(0xFF17171C).copy(alpha = 0.88f))
                        .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(29.dp))
                        .padding(horizontal = 10.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (current.isTrashed) {
                        ViewerAction(Icons.Filled.RestoreFromTrash, "恢复") { onRestore(current) }
                        ViewerAction(Icons.Filled.Info, "详情") { showDetails = true }
                        ViewerAction(
                            Icons.Filled.Delete, "彻底删除", tint = MaterialTheme.colorScheme.error
                        ) { pendingDeleteForever = current }
                    } else {
                        ViewerAction(
                            icon = if (current.isFavorite) Icons.Filled.Favorite
                            else Icons.Filled.FavoriteBorder,
                            label = "收藏",
                            tint = if (current.isFavorite) StatusColors.FavoritePink else Color.White
                        ) { onFavorite(current) }
                        ViewerAction(Icons.Filled.Edit, "编辑") { showEditor = true }
                        ViewerAction(Icons.Filled.AutoAwesome, "增强") { showEditor = true }
                        ViewerAction(Icons.Filled.Share, "分享") { shareTarget = current }
                        ViewerAction(Icons.Filled.Delete, "删除") { deleteWithUndo(current) }
                    }
                }
                Text(
                    "半折模式：上半屏看图，下半屏操作 · 展开可切双栏",
                    color = Color.Gray,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                )
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        // Capture before nested layout scopes shadow the receiver.
        val boxMaxHeight = maxHeight
        when {
            viewerTwoPane -> Row(Modifier.fillMaxSize()) {
                ViewerRail(
                    items = items,
                    currentIndex = pagerState.currentPage,
                    railWidth = layoutMode.railWidth,
                    onJump = { idx ->
                        scope.launch { pagerState.animateScrollToPage(idx) }
                    },
                    onClose = onClose
                )
                VerticalDivider(color = Color.DarkGray)
                ViewerStage(
                    Modifier.weight(1f).fillMaxHeight(),
                    showBottomChrome = true
                )
            }
            flexPhoto -> Column(Modifier.fillMaxSize()) {
                ViewerStage(
                    Modifier.fillMaxWidth().height(fold.topPaneHeight(boxMaxHeight)),
                    showBottomChrome = false
                )
                Box(Modifier.weight(1f)) { FlexPhotoDeck() }
            }
            else -> ViewerStage(Modifier.fillMaxSize(), showBottomChrome = true)
        }
    }

    if (showDetails && current != null) {
        DetailsSheet(item = current, onDismiss = { showDetails = false })
    }
    pendingDeleteForever?.let { item ->
        AlertDialog(
            onDismissRequest = { pendingDeleteForever = null },
            title = { Text("彻底删除", style = MaterialTheme.typography.titleMedium) },
            text = { Text("「${item.name}」彻底删除后无法恢复，确定删除吗？") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDeleteForever = null
                    onDeleteForever(item)
                }) { Text("彻底删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteForever = null }) { Text("取消") }
            }
        )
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
            title = { Text("重命名", style = MaterialTheme.typography.titleMedium) },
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
                    onRename(current, newName)
                }) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { showRename = false }) { Text("取消") }
            }
        )
    }
    if (showEnhance && current != null) {
        EnhanceSheet(
            uri = current.uri,
            path = current.filePath,
            isVideo = current.isVideo,
            name = current.name,
            onDismiss = { showEnhance = false },
            onDone = {
                showEnhance = false
                Toast.makeText(context, "成品已保存到拉画增强相册", Toast.LENGTH_LONG).show()
            }
        )
    }
    if (showWallpaper && current != null) {
        AlertDialog(
            onDismissRequest = { showWallpaper = false },
            title = { Text("设为壁纸", style = MaterialTheme.typography.titleMedium) },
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
    pulseKey: Any? = null,
    onClick: () -> Unit
) {
    // Favorite heart pop: scale bounce + color crossfade whenever
    // pulseKey flips, so a tap always shows visible feedback.
    val pulse = remember { androidx.compose.animation.core.Animatable(1f) }
    var firstPulse by remember { mutableStateOf(true) }
    LaunchedEffect(pulseKey) {
        if (pulseKey == null) return@LaunchedEffect
        if (firstPulse) { firstPulse = false; return@LaunchedEffect }
        pulse.snapTo(1f)
        pulse.animateTo(1.45f, spring(dampingRatio = 0.35f, stiffness = Spring.StiffnessMedium))
        pulse.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium))
    }
    val animatedTint by androidx.compose.animation.animateColorAsState(
        tint, label = "viewerActionTint"
    )
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .pressScale()
            .clip(RoundedCornerShape(12.dp))
            .clickable { onClick() }
            .padding(horizontal = 6.dp, vertical = 4.dp)
    ) {
        Icon(
            icon, contentDescription = label, tint = animatedTint,
            modifier = Modifier.size(24.dp)
                .graphicsLayer {
                    scaleX = pulse.value; scaleY = pulse.value
                }
        )
        if (showLabel) {
            Text(
                label, color = Color.White,
                style = MaterialTheme.typography.labelSmall, maxLines = 1
            )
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
        contentPadding = PaddingValues(horizontal = 8.dp),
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
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF1B1B21))
                    .border(
                        width = if (selected) 2.dp else 1.dp,
                        color = if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            Color.White.copy(alpha = 0.08f)
                        },
                        shape = RoundedCornerShape(8.dp)
                    )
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
            title = { Text("备份到哪个云盘？", style = MaterialTheme.typography.titleMedium) },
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
    val scope = rememberCoroutineScope()
    var scale by remember(item.id) { mutableFloatStateOf(1f) }
    // Pan offset: `offset` is the synchronous gesture truth;
    // offsetAnim mirrors it so double-tap zoom can animate the
    // offset with the same spring as the scale (audit item 9),
    // while pinch/pan snapTo it and stay glued to the fingers.
    var offset by remember(item.id) { mutableStateOf(Offset.Zero) }
    val offsetAnim = remember(item.id) {
        Animatable(
            Offset.Zero,
            androidx.compose.animation.core.TwoWayConverter(
                convertToVector = {
                    androidx.compose.animation.core.AnimationVector2D(it.x, it.y)
                },
                convertFromVector = { Offset(it.v1, it.v2) }
            )
        )
    }
    var containerSize by remember(item.id) {
        mutableStateOf(androidx.compose.ui.unit.IntSize.Zero)
    }
    val animatedScale by animateFloatAsState(
        targetValue = scale,
        animationSpec = spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow),
        label = "photoZoom"
    )
    // M21: pan is clamped so the scaled photo can never be dragged off
    // screen; at scale 1 the offset is always zero.
    fun clampOffset(candidate: Offset, atScale: Float): Offset {
        if (atScale <= 1f || containerSize.width == 0) return Offset.Zero
        val maxX = containerSize.width * (atScale - 1f) / 2f
        val maxY = containerSize.height * (atScale - 1f) / 2f
        return Offset(
            candidate.x.coerceIn(-maxX, maxX),
            candidate.y.coerceIn(-maxY, maxY)
        )
    }
    // Motion photo (Samsung/Google): embedded MP4, plays on long-press.
    // M18: extraction is lazy — only a cache hit is known up front; the
    // (tail-only) extraction runs on the first long-press.
    var motionFile by remember(item.id) {
        mutableStateOf(MediaOps.motionCacheFile(context, item))
    }
    var motionPlaying by remember(item.id) { mutableStateOf(false) }
    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { containerSize = it }
            // M21: custom gesture handling — a single-finger drag at
            // scale 1 is NOT consumed, so the pager receives it and page
            // swipes stay smooth; pinch (2+ pointers) or any drag while
            // zoomed is consumed here.
            .pointerInput(item.id) {
                awaitPointerEventScope {
                    var prevCentroid: Offset? = null
                    var prevDistance = 0f
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) {
                            prevCentroid = null
                            prevDistance = 0f
                            continue
                        }
                        val consumeGesture = pressed.size >= 2 || scale > 1f
                        if (!consumeGesture) {
                            prevCentroid = null
                            prevDistance = 0f
                            continue // let the pager have single-finger drags
                        }
                        val centroid = Offset(
                            pressed.map { it.position.x }.average().toFloat(),
                            pressed.map { it.position.y }.average().toFloat()
                        )
                        val distance = if (pressed.size >= 2) {
                            val a = pressed[0].position
                            val b = pressed[1].position
                            kotlin.math.hypot(a.x - b.x, a.y - b.y)
                        } else 0f
                        val prevC = prevCentroid
                        if (prevC != null) {
                            if (pressed.size >= 2 && prevDistance > 0f && distance > 0f) {
                                scale = (scale * (distance / prevDistance)).coerceIn(1f, 5f)
                            }
                            offset = clampOffset(
                                offset + (centroid - prevC), scale
                            )
                            val target = offset
                            scope.launch { offsetAnim.snapTo(target) }
                        }
                        prevCentroid = centroid
                        prevDistance = distance
                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                    }
                }
            }
            .pointerInput(item.id) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = { tapOffset ->
                        // Offset animates with the same spring as
                        // animatedScale so the zoom centre does not
                        // jump while scaling.
                        if (scale > 1f) {
                            scale = 1f
                            offset = Offset.Zero
                            scope.launch {
                                offsetAnim.animateTo(
                                    Offset.Zero,
                                    spring(
                                        Spring.DampingRatioNoBouncy,
                                        Spring.StiffnessMediumLow
                                    )
                                )
                            }
                        } else {
                            scale = 2.5f
                            offset = clampOffset(
                                Offset(
                                    (size.width / 2f - tapOffset.x) * 1.5f,
                                    (size.height / 2f - tapOffset.y) * 1.5f
                                ),
                                2.5f
                            )
                            val target = offset
                            scope.launch {
                                offsetAnim.animateTo(
                                    target,
                                    spring(
                                        Spring.DampingRatioNoBouncy,
                                        Spring.StiffnessMediumLow
                                    )
                                )
                            }
                        }
                    },
                    onLongPress = {
                        val cached = motionFile
                        if (cached != null) {
                            motionPlaying = true
                        } else {
                            scope.launch {
                                val extracted = MediaOps.extractMotionVideo(context, item)
                                if (extracted != null) {
                                    motionFile = extracted
                                    motionPlaying = true
                                }
                            }
                        }
                    },
                    onPress = {
                        tryAwaitRelease()
                        motionPlaying = false
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        // Instant-open placeholder: the grid thumbnail is already
        // in memory, so show it immediately and let Coil swap in
        // the 2048px decode when ready — opening a photo used to
        // sit on black until the big decode landed
        // (2026-12-21 perf pass).
        val thumbBmp = remember(item.cacheKey) { ThumbLoader.peek(item) }
        val photoPainter = coil.compose.rememberAsyncImagePainter(
            model = ImageRequest.Builder(context)
                .data(item.uri)
                // M17: explicit decode size instead of full-resolution.
                .size(2048)
                .build(),
            placeholder = thumbBmp?.let {
                androidx.compose.ui.graphics.painter.BitmapPainter(it.asImageBitmap())
            }
        )
        Image(
            painter = photoPainter,
            contentDescription = item.name,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = animatedScale
                    scaleY = animatedScale
                    translationX = offsetAnim.value.x
                    translationY = offsetAnim.value.y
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
                color = Color.White,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 120.dp)
                    .background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }
    }
}

/** Thumbnail-only stand-in for non-current pager video pages. */
@Composable
private fun ViewerThumbPlaceholder(item: MediaItem) {
    val context = LocalContext.current
    var bmp by remember(item.cacheKey) { mutableStateOf(ThumbLoader.peek(item)) }
    LaunchedEffect(item.cacheKey) {
        if (bmp == null) bmp = ThumbLoader.load(context, item)
    }
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        bmp?.let {
            Image(
                bitmap = it.asImageBitmap(),
                contentDescription = item.name,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
        }
        Icon(
            Icons.Filled.PlayArrow,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.85f),
            modifier = Modifier.size(56.dp)
        )
    }
}

/** Human-readable byte size for the trash header (KB/MB/GB). */
private fun formatTrashSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return "%.1f KB".format(kb)
    val mb = kb / 1024.0
    if (mb < 1024) return "%.1f MB".format(mb)
    return "%.2f GB".format(mb / 1024.0)
}

@Composable
private fun TrashThumb(item: MediaItem, onOpen: (MediaItem) -> Unit = {}) {
    val context = LocalContext.current
    // Folder trash entries (orphan game residue trashed whole)
    // have no thumbnail: render a folder tile instead, and never
    // open the viewer for them.
    val isFolder = item.badge == "文件夹"
    var bmp by remember(item.cacheKey) {
        mutableStateOf(if (isFolder) null else ThumbLoader.peek(item))
    }
    LaunchedEffect(item.cacheKey) {
        if (!isFolder && bmp == null) bmp = ThumbLoader.load(context, item)
    }
    Box(
        Modifier.fillMaxWidth().aspectRatio(1f)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable {
                if (isFolder) {
                    Toast.makeText(
                        context,
                        "游戏残留文件夹「${item.name}」· ${formatTrashSize(item.sizeBytes)}，恢复后可在相册查看",
                        Toast.LENGTH_SHORT
                    ).show()
                } else onOpen(item)
            }
    ) {
        if (isFolder) {
            Column(
                Modifier.fillMaxSize().padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    Icons.Filled.Folder,
                    contentDescription = "文件夹",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(40.dp)
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    item.name,
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1
                )
                Text(
                    formatTrashSize(item.sizeBytes),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }
        bmp?.let {
            Image(
                bitmap = it.asImageBitmap(),
                contentDescription = item.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        if (item.isVideo) {
            Row(
                Modifier.align(Alignment.BottomEnd).padding(4.dp)
                    .background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 5.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Filled.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    formatTime(item.durationMs),
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }
    }
}

@Composable
private fun TrashList(
    items: List<MediaItem>,
    gridState: androidx.compose.foundation.lazy.grid.LazyGridState,
    onRestore: (MediaItem) -> Unit,
    onDeleteForever: (MediaItem) -> Unit,
    onEmptyTrash: () -> Unit = {},
    onOpen: (MediaItem) -> Unit = {}
) {
    // Build-40: permanent deletion always confirms first — this is
    // the only place in the app where delete is irreversible.
    var pendingDelete by remember { mutableStateOf<MediaItem?>(null) }
    var showEmptyConfirm by remember { mutableStateOf(false) }
    if (items.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            EmptyState(
                icon = Icons.Outlined.DeleteOutline,
                title = "回收站是空的",
                description = "删除的照片会在这里保留 " +
                    "${GalleryPrefs.trashRetentionDays(LocalContext.current)} 天，" +
                    "过期自动清理"
            )
        }
        return
    }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "回收站保留 ${GalleryPrefs.trashRetentionDays(LocalContext.current)} 天，过期自动清理（系统回收站由安卓管理）",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { showEmptyConfirm = true }) {
                Text("清空回收站", color = MaterialTheme.colorScheme.error)
            }
        }
        // How much is sitting in the trash: item count + space it
        // still occupies until permanently deleted.
        val folderCount = items.count { it.badge == "文件夹" }
        val photoCount = items.count { !it.isVideo && it.badge != "文件夹" }
        val videoCount = items.size - photoCount - folderCount
        val totalBytes = items.sumOf { it.sizeBytes }
        Text(
            "共 ${items.size} 项未彻底删除（照片 $photoCount · 视频 $videoCount" +
                (if (folderCount > 0) " · 文件夹 $folderCount" else "") +
                "）· 占用 ${formatTrashSize(totalBytes)}",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
        )
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            state = gridState,
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
        items(items, key = { it.id }) { item ->
            Column {
                TrashThumb(item, onOpen)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    IconButton(onClick = { onRestore(item) }) {
                        Icon(
                            Icons.Filled.RestoreFromTrash,
                            contentDescription = "恢复",
                            // L13: visible in light theme too.
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    IconButton(onClick = { pendingDelete = item }) {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = "彻底删除",
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }
    }
    }

    pendingDelete?.let { item ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("彻底删除", style = MaterialTheme.typography.titleMedium) },
            text = {
                Text(
                    if (item.badge == "文件夹") {
                        "文件夹「${item.name}」里的全部文件将彻底删除，删除后无法恢复，确定删除吗？"
                    } else {
                        "「${item.name}」彻底删除后无法恢复，确定删除吗？"
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    onDeleteForever(item)
                }) { Text("彻底删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("取消") }
            }
        )
    }
    if (showEmptyConfirm) {
        AlertDialog(
            onDismissRequest = { showEmptyConfirm = false },
            title = { Text("清空回收站", style = MaterialTheme.typography.titleMedium) },
            text = {
                Text("回收站里的 ${items.size} 个文件将全部彻底删除，删除后无法恢复，确定清空吗？")
            },
            confirmButton = {
                TextButton(onClick = {
                    showEmptyConfirm = false
                    onEmptyTrash()
                }) { Text("彻底删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showEmptyConfirm = false }) { Text("取消") }
            }
        )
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
    // Collapsed by default (audit item 16): one summary row, the
    // three chip rows expand on demand. The expanded state is
    // remembered across tab switches and process recreation.
    var expanded by rememberSaveable { mutableStateOf(false) }
    val typeText = when (filter) {
        OrganizeFilter.ALL -> "全部类型"
        OrganizeFilter.SCREENSHOTS -> "截图"
        OrganizeFilter.VIDEOS -> "视频"
        OrganizeFilter.PHOTOS -> "照片"
    }
    val albumText = selectedAlbum
        ?.let { id -> albums.firstOrNull { it.bucketId == id }?.name }
        ?: "全部相册"
    val monthText = selectedMonth ?: "全部月份"
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "$typeText · $albumText · $monthText",
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { expanded = !expanded }) {
                Text("筛选")
                Icon(
                    if (expanded) Icons.Filled.ExpandLess
                    else Icons.Filled.ExpandMore,
                    contentDescription = if (expanded) "收起筛选" else "展开筛选",
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(tween(200)) + fadeIn(tween(200)),
            exit = shrinkVertically(tween(200)) + fadeOut(tween(150))
        ) {
        Column {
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
    sort: SortMode,
    // 自动添加虚拟成员（cacheKey 集合），仅相册详情按路径打开时传入。
    autoKeys: Set<String> = emptySet()
): List<MediaItem> {
    var result = items
    if (albumFilter != null) result = result.filter { it.bucketId == albumFilter }
    if (albumPathFilter != null) {
        result = result.filter {
            it.relativePath.equals(albumPathFilter, ignoreCase = true) ||
                it.relativePath.startsWith(albumPathFilter, ignoreCase = true) ||
                it.cacheKey in autoKeys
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
                // L15: shared formatter, not one SimpleDateFormat per item.
                searchDateFmt.format(java.util.Date(it.displayDateMs)).contains(q)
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

private fun monthLabel(ms: Long): String = monthFmt.format(ms)

private fun groupByDate(items: List<MediaItem>): List<Pair<String, List<MediaItem>>> {
    // One reused Calendar + per-day label cache: the old version
    // allocated a Calendar per item (thousands per regroup on the
    // main thread). Items arrive date-sorted, so labels repeat
    // consecutively and the cache hits almost always.
    val fmt = SimpleDateFormat("yyyy年M月d日", Locale.CHINA)
    val cal = Calendar.getInstance()
    val todayKey = dayKey(cal.timeInMillis, cal)
    cal.add(Calendar.DAY_OF_YEAR, -1)
    val yesterdayKey = dayKey(cal.timeInMillis, cal)
    val labelCache = HashMap<Long, String>()
    fun label(ms: Long): String {
        val key = dayKey(ms, cal)
        return labelCache.getOrPut(key) {
            when (key) {
                todayKey -> "今天"
                yesterdayKey -> "昨天"
                else -> fmt.format(ms)
            }
        }
    }
    return items.groupBy { label(it.displayDateMs) }.entries.map { it.key to it.value }
}

/** Local calendar-day number (year * 1000 + day-of-year). */
private fun dayKey(ms: Long, cal: Calendar): Long {
    cal.timeInMillis = ms
    return cal.get(Calendar.YEAR) * 1000L + cal.get(Calendar.DAY_OF_YEAR)
}

private fun sameDay(a: Calendar, b: Calendar): Boolean =
    a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
        a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
