package com.cjy.gallery.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipDescription
import androidx.compose.foundation.draganddrop.dragAndDropSource
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragAndDropTransferData
import androidx.compose.ui.draganddrop.mimeTypes
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowLayoutInfo

/**
 * Foldable layout system (Samsung Gallery style dual interaction):
 *
 * - Cover screen / narrow windows (<600dp): the classic phone UX.
 * - Inner screen (>=600dp): two-pane layouts (album rail + grid,
 *   list-detail viewer, player side panel).
 * - Half-opened (tabletop / flex): media on the top half, controls on
 *   the bottom half, split at the hinge.
 *
 * All layout decisions derive from [LayoutMode] + [FoldState], provided
 * once at the shell via composition locals. State holders (grid scroll,
 * pager, player, organize index) are created above the layout branch in
 * every screen, so folding/unfolding only swaps containers — nothing
 * resets.
 */
enum class LayoutMode {
    /** <600dp: cover screen, single pane + bottom navigation bar. */
    COMPACT,

    /** 600–839dp: inner screen portrait / split-screen, two-pane. */
    MEDIUM,

    /** >=840dp: inner screen landscape, roomy two-pane. */
    EXPANDED
}

fun layoutModeForWidth(widthDp: Int): LayoutMode = when {
    widthDp >= 840 -> LayoutMode.EXPANDED
    widthDp >= 600 -> LayoutMode.MEDIUM
    else -> LayoutMode.COMPACT
}

/** Two-pane interaction (rail + content) is active from MEDIUM up. */
val LayoutMode.twoPane: Boolean get() = this != LayoutMode.COMPACT

/** Album rail width: narrower on MEDIUM so the grid keeps room. */
val LayoutMode.railWidth: Dp get() = if (this == LayoutMode.EXPANDED) 300.dp else 240.dp

data class FoldState(
    val isHalfOpened: Boolean = false,
    /** Half-opened with a horizontal hinge: top/bottom split (flex). */
    val isTabletop: Boolean = false,
    /** Half-opened with a vertical hinge: left/right split (book). */
    val isBook: Boolean = false,
    /** Hinge top edge in window px (tabletop split line), null if flat. */
    val hingeTopPx: Int? = null,
    /** Hinge left edge in window px (book split line), null if flat. */
    val hingeLeftPx: Int? = null,
    val hasFoldingFeature: Boolean = false
) {
    /** Height of the top pane in tabletop mode (hinge line, else half). */
    @Composable
    fun topPaneHeight(totalHeight: Dp): Dp {
        val density = LocalDensity.current
        val hinge = hingeTopPx ?: return totalHeight / 2
        val hingeDp = with(density) { hinge.toDp() }
        // Keep both panes usable even if the hinge reports oddly.
        return hingeDp.coerceIn(totalHeight * 0.3f, totalHeight * 0.7f)
    }
}

val LocalFoldState = compositionLocalOf { FoldState() }
val LocalLayoutMode = compositionLocalOf { LayoutMode.COMPACT }

/**
 * Collects the folding posture for the current activity. The activity
 * declares screenLayout/screenSize configChanges, so folding never
 * recreates it; this flow simply emits the new posture and layouts
 * recompose around the surviving state.
 */
@Composable
fun rememberFoldState(): FoldState {
    val context = LocalContext.current
    val activity = context as? Activity
    val tracker = remember(context) { WindowInfoTracker.getOrCreate(context) }
    val layoutInfo: WindowLayoutInfo? = if (activity != null) {
        tracker.windowLayoutInfo(activity)
            .collectAsState(initial = WindowLayoutInfo(emptyList())).value
    } else {
        null
    }
    return remember(layoutInfo) {
        val feature = layoutInfo?.displayFeatures
            ?.filterIsInstance<FoldingFeature>()
            ?.firstOrNull()
            ?: return@remember FoldState()
        val half = feature.state == FoldingFeature.State.HALF_OPENED
        val horizontal = feature.orientation == FoldingFeature.Orientation.HORIZONTAL
        FoldState(
            isHalfOpened = half,
            isTabletop = half && horizontal,
            isBook = half && !horizontal,
            hingeTopPx = if (half && horizontal) feature.bounds.top else null,
            hingeLeftPx = if (half && !horizontal) feature.bounds.left else null,
            hasFoldingFeature = true
        )
    }
}

// ---------------------------------------------------------------------
// Drag & drop of media items (grid -> album rail, organize card -> rail)
// ---------------------------------------------------------------------

const val MEDIA_DRAG_MIME = "application/x-lahua-media-ids"

fun mediaDragClip(ids: Collection<Long>): ClipData =
    ClipData(
        ClipDescription("拉画相册媒体", arrayOf(MEDIA_DRAG_MIME)),
        ClipData.Item(ids.joinToString(","))
    )

fun DragAndDropEvent.mediaIds(): List<Long> {
    val clip = toAndroidDragEvent().clipData ?: return emptyList()
    if (clip.itemCount == 0) return emptyList()
    val text = clip.getItemAt(0).text?.toString() ?: return emptyList()
    return text.split(',').mapNotNull { it.trim().toLongOrNull() }
}

/**
 * Makes a media thumbnail/card a drag source (long-press drag). The
 * payload is resolved at drag start: dragging a selected item drags
 * the whole selection; dragging an unselected item drags just it
 * (plus any existing selection, so a long-press that also toggles
 * selection never loses items mid-gesture).
 */
fun Modifier.mediaDragSource(
    enabled: Boolean,
    itemId: Long,
    // Provider read at drag start, not captured at composition:
    // passing the whole selection set into every grid tile made
    // each selection toggle recompose every visible tile
    // (2026-12-21 perf pass).
    selectionProvider: () -> Set<Long>
): Modifier {
    if (!enabled) return this
    return dragAndDropSource(
        drawDragDecoration = {},
        transferData = {
            val selection = selectionProvider()
            val ids = if (itemId in selection) selection else selection + itemId
            DragAndDropTransferData(mediaDragClip(ids))
        }
    )
}

/**
 * Album drop target: accepts media drags, reports hover for highlight,
 * and hands the dropped ids to [onDrop].
 */
fun Modifier.mediaDropTarget(
    onHover: (Boolean) -> Unit,
    onDrop: (List<Long>) -> Unit
): Modifier = dragAndDropTarget(
    shouldStartDragAndDrop = { event -> MEDIA_DRAG_MIME in event.mimeTypes() },
    target = object : DragAndDropTarget {
        override fun onEntered(event: DragAndDropEvent) = onHover(true)
        override fun onExited(event: DragAndDropEvent) = onHover(false)
        override fun onEnded(event: DragAndDropEvent) = onHover(false)
        override fun onDrop(event: DragAndDropEvent): Boolean {
            onHover(false)
            val ids = event.mediaIds()
            if (ids.isEmpty()) return false
            onDrop(ids)
            return true
        }
    }
)
