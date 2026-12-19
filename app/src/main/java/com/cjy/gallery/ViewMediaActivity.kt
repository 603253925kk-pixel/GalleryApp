package com.cjy.gallery

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.fragment.app.FragmentActivity
import coil.compose.LocalImageLoader
import com.cjy.gallery.data.GalleryPrefs
import com.cjy.gallery.data.HiddenStore
import com.cjy.gallery.data.MediaItem
import com.cjy.gallery.data.MediaOps
import com.cjy.gallery.data.MediaRepository
import com.cjy.gallery.data.ThemeMode
import com.cjy.gallery.ui.LocalFoldState
import com.cjy.gallery.ui.LocalLayoutMode
import com.cjy.gallery.ui.ViewerScreen
import com.cjy.gallery.ui.externalViewItem
import com.cjy.gallery.ui.layoutModeForWidth
import com.cjy.gallery.ui.rememberFoldState
import com.cjy.gallery.ui.GalleryTypography
import kotlinx.coroutines.launch
import java.io.File

/**
 * External VIEW/EDIT entry point on its own throwaway task.
 *
 * Samsung's screenshot starter (SmartCapture GalleryStarterActivity)
 * fires an implicit ACTION_VIEW for the captured image. When that
 * landed on MainActivity it dragged the whole gallery task to the
 * foreground — the "相册自己弹出来" bug. This activity absorbs those
 * intents instead: it shows just the one item (or the editor for
 * EDIT), finishes on close, and never touches the main task.
 */
class ViewMediaActivity : FragmentActivity() {
    private var viewUri by mutableStateOf<Uri?>(null)
    private var viewType by mutableStateOf<String?>(null)
    private var startInEditor by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.cjy.gallery.data.CrashLog.install(this)
        enableEdgeToEdge()
        applyIntent(intent)
        setContent {
            ExternalViewerHost(
                uri = viewUri,
                type = viewType,
                startInEditor = startInEditor,
                onClose = { finish() }
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyIntent(intent)
    }

    private fun applyIntent(intent: Intent?) {
        viewUri = intent?.data
        viewType = intent?.type
        startInEditor = intent?.action == Intent.ACTION_EDIT
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@androidx.compose.runtime.Composable
private fun ExternalViewerHost(
    uri: Uri?,
    type: String?,
    startInEditor: Boolean,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val themeMode = remember { GalleryPrefs.themeMode(context) }
    val dynamicColor = remember { GalleryPrefs.dynamicColor(context) }
    val darkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= 31 && darkTheme ->
            dynamicDarkColorScheme(context)
        dynamicColor && Build.VERSION.SDK_INT >= 31 ->
            dynamicLightColorScheme(context)
        darkTheme -> darkColorScheme()
        else -> lightColorScheme()
    }
    // Shared Coil loader from GalleryApplication (single 12%
    // memory cache for the whole process).
    val imageLoader = remember(context) { coil.Coil.imageLoader(context) }
    val foldState = rememberFoldState()
    val layoutMode = layoutModeForWidth(LocalConfiguration.current.screenWidthDp)

    // Consent (PendingIntent) flow, mirroring GalleryApp: approval
    // must retry the staged write, cancellation clears it.
    var afterConsent by remember { mutableStateOf<(() -> Unit)?>(null) }
    var afterConsentCancelled by remember { mutableStateOf<(() -> Unit)?>(null) }
    var consentMoveId by remember { mutableLongStateOf(-1L) }
    var consentMoveOutcome by remember {
        mutableStateOf<MediaRepository.MoveOutcome?>(null)
    }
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
        }
    }

    fun launchConsent(
        pending: android.app.PendingIntent?,
        after: (() -> Unit)? = null,
        onCancelled: (() -> Unit)? = null
    ) {
        if (pending == null) {
            after?.invoke()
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

    LaunchedEffect(chainedConsent) {
        val next = chainedConsent ?: return@LaunchedEffect
        chainedConsent = null
        launchConsent(next)
    }

    fun trashWithFeedback(toTrash: List<MediaItem>, trash: Boolean = true) {
        if (toTrash.isEmpty()) return
        scope.launch {
            val outcome = MediaRepository.trashItems(context, toTrash, trash)
            if (outcome.consent != null) {
                launchConsent(outcome.consent)
            } else if (outcome.failedNames.isNotEmpty()) {
                Toast.makeText(
                    context,
                    if (trash) "有 ${outcome.failedNames.size} 项没能移到回收站"
                    else "有 ${outcome.failedNames.size} 项恢复失败",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    var albums by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    LaunchedEffect(Unit) {
        val items = runCatching { MediaRepository.loadMedia(context) }
            .getOrDefault(emptyList())
        albums = MediaRepository.albumsOf(items).map { it.name to it.relativePath } +
            GalleryPrefs.customAlbums(context).map { it.name to it.relativePath }
    }

    var item by remember(uri, type) {
        mutableStateOf(uri?.let { externalViewItem(context, it, type) })
    }

    MaterialTheme(colorScheme = colorScheme, typography = GalleryTypography) {
        CompositionLocalProvider(
            LocalImageLoader provides imageLoader,
            LocalFoldState provides foldState,
            LocalLayoutMode provides layoutMode
        ) {
            val currentItem = item
            if (currentItem == null) {
                LaunchedEffect(Unit) { onClose() }
            } else {
                SharedTransitionLayout {
                    AnimatedContent(
                        targetState = true,
                        transitionSpec = {
                            fadeIn(tween(240)) togetherWith fadeOut(tween(240))
                        },
                        label = "externalViewer"
                    ) {
                        ViewerScreen(
                            items = listOf(currentItem),
                            startIndex = 0,
                            sharedScope = this@SharedTransitionLayout,
                            animatedScope = this@AnimatedContent,
                            startInEditor = startInEditor,
                            onClose = onClose,
                            onTrash = { trashWithFeedback(listOf(it), true) },
                            onRestore = { trashWithFeedback(listOf(it), false) },
                            onFavorite = {
                                val target = !it.isFavorite
                                val previous = it.isFavorite
                                item = item?.copy(isFavorite = target)
                                launchConsent(
                                    MediaRepository.favoriteRequest(
                                        context, listOf(it.uri), target
                                    ),
                                    onCancelled = {
                                        item = item?.copy(isFavorite = previous)
                                    }
                                )
                            },
                            onMove = { moved, path ->
                                scope.launch {
                                    val outcome = MediaRepository.moveToAlbum(
                                        context, listOf(moved.uri), path
                                    )
                                    val targetName = path.trimEnd('/')
                                        .substringAfterLast('/')
                                    launchConsent(
                                        outcome.consent,
                                        after = {
                                            val retry = consentMoveOutcome
                                            consentMoveOutcome = null
                                            val moved = outcome.movedCount +
                                                (retry?.movedCount ?: 0)
                                            Toast.makeText(
                                                context,
                                                if (moved > 0) {
                                                    "已移动到「$targetName」"
                                                } else {
                                                    "没能移动这张照片"
                                                },
                                                if (moved > 0) {
                                                    Toast.LENGTH_SHORT
                                                } else {
                                                    Toast.LENGTH_LONG
                                                }
                                            ).show()
                                        },
                                        onCancelled = {
                                            consentMoveOutcome = null
                                            Toast.makeText(
                                                context, "移动已取消",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    )
                                }
                            },
                            onHide = { hidden ->
                                scope.launch {
                                    val entry = HiddenStore.hide(context, hidden)
                                    if (entry == null) {
                                        Toast.makeText(
                                            context, "隐藏失败", Toast.LENGTH_SHORT
                                        ).show()
                                        return@launch
                                    }
                                    val finishHide = {
                                        Toast.makeText(
                                            context, "已移入隐藏相册", Toast.LENGTH_SHORT
                                        ).show()
                                        onClose()
                                    }
                                    if (hidden.uri.scheme == "content") {
                                        launchConsent(
                                            MediaRepository.deleteRequest(
                                                context, listOf(hidden.uri)
                                            ),
                                            after = finishHide,
                                            onCancelled = {
                                                scope.launch {
                                                    HiddenStore.rollbackHide(
                                                        context, entry
                                                    )
                                                    Toast.makeText(
                                                        context, "已取消隐藏",
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                }
                                            }
                                        )
                                    } else if (hidden.filePath != null) {
                                        runCatching { File(hidden.filePath).delete() }
                                        finishHide()
                                    } else {
                                        HiddenStore.rollbackHide(context, entry)
                                        Toast.makeText(
                                            context, "隐藏失败", Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            },
                            onRename = { renamed, newName ->
                                scope.launch {
                                    launchConsent(
                                        MediaOps.renameRequest(context, renamed, newName)
                                    )
                                }
                            },
                            onSaved = { },
                            albums = albums
                        )
                    }
                }
            }
        }
    }
}
