package com.cjy.gallery.ui

import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Landscape
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cjy.gallery.data.MediaItem
import com.cjy.gallery.data.MediaOps
import com.cjy.gallery.data.PeoplePlaces
import com.cjy.gallery.data.PeoplePlacesWorker
import com.cjy.gallery.data.ThumbLoader
import kotlinx.coroutines.launch

/**
 * 人物 / 地点 / 场景 host screen, opened from the Albums tab.
 * Lists render instantly from the persisted snapshot while
 * [PeoplePlacesWorker] refreshes results in the background.
 * Detail grids reuse the standard viewer via [onOpenItem].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PeoplePlacesHost(
    items: List<MediaItem>,
    initialRoute: String,
    onOpenItem: (List<Long>, MediaItem) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var route by remember(initialRoute) { mutableStateOf(initialRoute) }
    var snapshot by remember { mutableStateOf<PeoplePlaces.Snapshot?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    val ppState by PeoplePlaces.state.collectAsState()

    LaunchedEffect(items, refresh) {
        snapshot = PeoplePlaces.loadSnapshot(context, items)
    }
    // Reload once a background pass finishes so new groups appear.
    LaunchedEffect(ppState.running) {
        if (!ppState.running) refresh++
    }

    val isDetail = route.startsWith("person:") ||
        route.startsWith("place:") || route.startsWith("scene:")
    BackHandler {
        route = when {
            route.startsWith("person:") -> "people"
            route.startsWith("place:") -> "places"
            route.startsWith("scene:") -> "scenes"
            else -> {
                onClose()
                route
            }
        }
    }

    val title = when {
        route == "people" -> "人物"
        route == "places" -> "地点"
        route == "scenes" -> "场景"
        route.startsWith("person:") -> snapshot?.persons
            ?.firstOrNull { it.id == route.removePrefix("person:").toIntOrNull() }
            ?.displayName ?: "人物"
        route.startsWith("place:") -> snapshot?.places
            ?.firstOrNull { it.id == route.removePrefix("place:") }
            ?.name ?: "地点"
        route.startsWith("scene:") -> snapshot?.scenes
            ?.firstOrNull { it.key == route.removePrefix("scene:") }
            ?.name ?: "场景"
        else -> "人物与地点"
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = {
                        if (isDetail) {
                            route = when {
                                route.startsWith("person:") -> "people"
                                route.startsWith("place:") -> "places"
                                else -> "scenes"
                            }
                        } else onClose()
                    }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding)
                .background(MaterialTheme.colorScheme.background)
        ) {
            if (!isDetail) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = route == "people",
                        onClick = { route = "people" },
                        label = { Text("人物") }
                    )
                    FilterChip(
                        selected = route == "places",
                        onClick = { route = "places" },
                        label = { Text("地点") }
                    )
                    FilterChip(
                        selected = route == "scenes",
                        onClick = { route = "scenes" },
                        label = { Text("场景") }
                    )
                }
            }
            if (ppState.running) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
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
            val snap = snapshot
            if (snap == null) {
                Box(
                    Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
                return@Column
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                route == "people" -> PeopleList(
                    persons = snap.persons,
                    suggestions = snap.mergeSuggestions,
                    peopleEnabled = PeoplePlaces.peopleEnabled(context),
                    onOpen = { route = "person:${it.id}" },
                    onRename = { person, name ->
                        scope.launch {
                            PeoplePlaces.renamePerson(context, person.id, name)
                            refresh++
                        }
                    },
                    onMerge = { from, into ->
                        scope.launch {
                            PeoplePlaces.mergePersons(context, from.id, into.id)
                            refresh++
                            Toast.makeText(
                                context,
                                "已合并到「${into.displayName}」",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    onAcceptSuggestion = { a, b ->
                        // Merge the smaller group into the larger one;
                        // viaSuggestion pins bridge anchors (learning).
                        val into = if (a.items.size >= b.items.size) a else b
                        val from = if (into === a) b else a
                        scope.launch {
                            PeoplePlaces.mergePersons(
                                context, from.id, into.id, viaSuggestion = true
                            )
                            refresh++
                            Toast.makeText(
                                context,
                                "已合并到「${into.displayName}」，以后会认得更准",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    onDismissSuggestion = { a, b ->
                        scope.launch {
                            PeoplePlaces.dismissMergeSuggestion(context, a.id, b.id)
                            refresh++
                        }
                    },
                    onRunNow = { PeoplePlacesWorker.runNow(context) }
                )
                route.startsWith("person:") -> {
                    val pid = route.removePrefix("person:").toIntOrNull()
                    val person = snap.persons.firstOrNull { it.id == pid }
                    if (person == null) {
                        EmptyState(
                            icon = Icons.Filled.Face,
                            title = "这个人物已经不在了",
                            description = "可能刚被合并或移除，返回列表看看",
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        PersonDetail(
                            person = person,
                            allPersons = snap.persons,
                            onOpenItem = { item ->
                                onOpenItem(person.items.map { it.id }, item)
                            },
                            onRename = { name ->
                                scope.launch {
                                    PeoplePlaces.renamePerson(context, person.id, name)
                                    refresh++
                                }
                            },
                            onMergeInto = { into ->
                                scope.launch {
                                    PeoplePlaces.mergePersons(context, person.id, into.id)
                                    refresh++
                                    route = "person:${into.id}"
                                    Toast.makeText(
                                        context,
                                        "已合并到「${into.displayName}」",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            },
                            onRemovePhoto = { item ->
                                scope.launch {
                                    PeoplePlaces.removePhotoFromPerson(
                                        context, person.id, item.cacheKey
                                    )
                                    refresh++
                                    Toast.makeText(
                                        context, "已从该人物移除", Toast.LENGTH_SHORT
                                    ).show()
                                }
                            },
                            onReassignPhoto = { item, target ->
                                scope.launch {
                                    val result = PeoplePlaces.reassignPhotoFace(
                                        context, person.id, item.cacheKey, target?.id
                                    )
                                    refresh++
                                    Toast.makeText(
                                        context,
                                        if (target != null) {
                                            "已移到「${target.displayName}」"
                                        } else {
                                            "已移到新人物"
                                        },
                                        Toast.LENGTH_SHORT
                                    ).show()
                                    // Source emptied out: follow the
                                    // photo to its new person.
                                    if (!result.sourceStillExists &&
                                        result.targetId >= 0
                                    ) {
                                        route = "person:${result.targetId}"
                                    }
                                }
                            }
                        )
                    }
                }
                route == "places" -> PlacesList(
                    places = snap.places,
                    onOpen = { route = "place:${it.id}" },
                    onRunNow = { PeoplePlacesWorker.runNow(context) }
                )
                route.startsWith("place:") -> {
                    val place = snap.places.firstOrNull {
                        it.id == route.removePrefix("place:")
                    }
                    if (place == null) {
                        EmptyState(
                            icon = Icons.Filled.Place,
                            title = "这个地点已经不在了",
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        GroupPhotoGrid(
                            items = place.items,
                            onOpenItem = { item ->
                                onOpenItem(place.items.map { it.id }, item)
                            }
                        )
                    }
                }
                route == "scenes" -> ScenesList(
                    scenes = snap.scenes,
                    onOpen = { route = "scene:${it.key}" },
                    onRunNow = { PeoplePlacesWorker.runNow(context) }
                )
                route.startsWith("scene:") -> {
                    val scene = snap.scenes.firstOrNull {
                        it.key == route.removePrefix("scene:")
                    }
                    if (scene == null) {
                        EmptyState(
                            icon = Icons.Filled.Landscape,
                            title = "这个场景已经不在了",
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        GroupPhotoGrid(
                            items = scene.items,
                            onOpenItem = { item ->
                                onOpenItem(scene.items.map { it.id }, item)
                            }
                        )
                    }
                }
            }
            }
        }
    }
}

// ---- People ----

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PeopleList(
    persons: List<PeoplePlaces.PersonGroup>,
    suggestions: List<PeoplePlaces.MergeSuggestion>,
    peopleEnabled: Boolean,
    onOpen: (PeoplePlaces.PersonGroup) -> Unit,
    onRename: (PeoplePlaces.PersonGroup, String) -> Unit,
    onMerge: (PeoplePlaces.PersonGroup, PeoplePlaces.PersonGroup) -> Unit,
    onAcceptSuggestion: (PeoplePlaces.PersonGroup, PeoplePlaces.PersonGroup) -> Unit,
    onDismissSuggestion: (PeoplePlaces.PersonGroup, PeoplePlaces.PersonGroup) -> Unit,
    onRunNow: () -> Unit
) {
    if (persons.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            EmptyState(
                icon = Icons.Filled.Face,
                title = if (peopleEnabled) "还没有识别出人物" else "人物识别已关闭",
                description = if (peopleEnabled) {
                    "后台整理完成后，照片里的人会出现在这里"
                } else {
                    "去设置 → 人物与地点 里开启人物识别"
                },
                actionLabel = if (peopleEnabled) "立即整理" else null,
                onAction = if (peopleEnabled) onRunNow else null
            )
        }
        return
    }
    var menuTarget by remember { mutableStateOf<PeoplePlaces.PersonGroup?>(null) }
    var renameTarget by remember { mutableStateOf<PeoplePlaces.PersonGroup?>(null) }
    var mergeTarget by remember { mutableStateOf<PeoplePlaces.PersonGroup?>(null) }
    var othersExpanded by remember { mutableStateOf(false) }

    // Frequent faces up front; one-photo passers-by fold away so
    // they do not flood the list (persons arrive sorted by count).
    val frequent = persons.filter { it.items.size >= 3 }
    val others = persons.filter { it.items.size < 3 }
    val showOthers = othersExpanded || frequent.isEmpty()
    val byId = persons.associateBy { it.id }
    val visibleSuggestions = suggestions.mapNotNull { s ->
        val a = byId[s.aId]
        val b = byId[s.bId]
        if (a != null && b != null) Triple(a, b, s.similarity) else null
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        if (visibleSuggestions.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "merge-suggestions") {
                MergeSuggestionCard(
                    suggestions = visibleSuggestions,
                    onAccept = onAcceptSuggestion,
                    onDismiss = onDismissSuggestion
                )
            }
        }
        if (frequent.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "header-frequent") {
                SectionHeader("经常出现")
            }
            items(frequent, key = { it.id }) { person ->
                PersonCell(
                    person = person,
                    onClick = { onOpen(person) },
                    onLongClick = { menuTarget = person }
                )
            }
        }
        if (others.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "header-others") {
                Row(
                    Modifier.fillMaxWidth()
                        .combinedClickable(
                            onClick = { othersExpanded = !othersExpanded },
                            onLongClick = {}
                        )
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "其他人物（${others.size}）",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        if (showOthers) Icons.Filled.ExpandLess
                        else Icons.Filled.ExpandMore,
                        contentDescription = if (showOthers) "收起" else "展开",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (showOthers) {
                items(others, key = { it.id }) { person ->
                    PersonCell(
                        person = person,
                        onClick = { onOpen(person) },
                        onLongClick = { menuTarget = person }
                    )
                }
            }
        }
    }

    menuTarget?.let { person ->
        AlertDialog(
            onDismissRequest = { menuTarget = null },
            title = { Text(person.displayName) },
            text = {
                Column {
                    TextButton(onClick = {
                        menuTarget = null
                        onOpen(person)
                    }) { Text("打开") }
                    TextButton(onClick = {
                        menuTarget = null
                        renameTarget = person
                    }) { Text("重命名") }
                    TextButton(onClick = {
                        menuTarget = null
                        mergeTarget = person
                    }) { Text("合并到其他人物") }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { menuTarget = null }) { Text("关闭") }
            }
        )
    }
    renameTarget?.let { person ->
        RenamePersonDialog(
            person = person,
            onDismiss = { renameTarget = null },
            onConfirm = { name ->
                renameTarget = null
                onRename(person, name)
            }
        )
    }
    mergeTarget?.let { person ->
        MergePersonDialog(
            from = person,
            candidates = persons.filter { it.id != person.id },
            onDismiss = { mergeTarget = null },
            onPick = { into ->
                mergeTarget = null
                onMerge(person, into)
            }
        )
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PersonCell(
    person: PeoplePlaces.PersonGroup,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.combinedClickable(
            onClick = onClick,
            onLongClick = onLongClick
        )
    ) {
        PersonAvatar(person = person, size = 76)
        Spacer(Modifier.height(6.dp))
        Text(
            person.displayName,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
        Text(
            "${person.items.size} 张",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** 「可能是同一个人」 suggestions: one-tap merge or dismiss. */
@Composable
private fun MergeSuggestionCard(
    suggestions: List<Triple<PeoplePlaces.PersonGroup, PeoplePlaces.PersonGroup, Float>>,
    onAccept: (PeoplePlaces.PersonGroup, PeoplePlaces.PersonGroup) -> Unit,
    onDismiss: (PeoplePlaces.PersonGroup, PeoplePlaces.PersonGroup) -> Unit
) {
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(14.dp)
    ) {
        Text(
            "可能是同一个人",
            style = MaterialTheme.typography.titleSmall
        )
        Text(
            "合并后我会记住你的判断，以后分得更准",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        suggestions.forEach { (a, b, _) ->
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PersonAvatar(person = a, size = 44)
                Spacer(Modifier.width(6.dp))
                PersonAvatar(person = b, size = 44)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "「${a.displayName}」和「${b.displayName}」",
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "${a.items.size} 张 · ${b.items.size} 张",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(onClick = { onDismiss(a, b) }) { Text("不是") }
                TextButton(onClick = { onAccept(a, b) }) { Text("合并") }
            }
        }
    }
}

@Composable
private fun PersonDetail(
    person: PeoplePlaces.PersonGroup,
    allPersons: List<PeoplePlaces.PersonGroup>,
    onOpenItem: (MediaItem) -> Unit,
    onRename: (String) -> Unit,
    onMergeInto: (PeoplePlaces.PersonGroup) -> Unit,
    onRemovePhoto: (MediaItem) -> Unit,
    onReassignPhoto: (MediaItem, PeoplePlaces.PersonGroup?) -> Unit
) {
    var showRename by remember { mutableStateOf(false) }
    var showMerge by remember { mutableStateOf(false) }
    var actionTarget by remember { mutableStateOf<MediaItem?>(null) }
    var reassignTarget by remember { mutableStateOf<MediaItem?>(null) }
    var removeTarget by remember { mutableStateOf<MediaItem?>(null) }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PersonAvatar(person = person, size = 64)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    person.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    "${person.items.size} 张照片 · 长按照片可改派或移除误认",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (person.corrections > 0) {
                    Text(
                        "已根据你的 ${person.corrections} 次纠正优化",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            TextButton(onClick = { showRename = true }) { Text("重命名") }
            TextButton(onClick = { showMerge = true }) { Text("合并") }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            GroupPhotoGrid(
                items = person.items,
                onOpenItem = onOpenItem,
                onLongPressItem = { actionTarget = it }
            )
        }
    }

    if (showRename) {
        RenamePersonDialog(
            person = person,
            onDismiss = { showRename = false },
            onConfirm = { name ->
                showRename = false
                onRename(name)
            }
        )
    }
    if (showMerge) {
        MergePersonDialog(
            from = person,
            candidates = allPersons.filter { it.id != person.id },
            onDismiss = { showMerge = false },
            onPick = { into ->
                showMerge = false
                onMergeInto(into)
            }
        )
    }
    actionTarget?.let { item ->
        AlertDialog(
            onDismissRequest = { actionTarget = null },
            title = { Text("这张照片") },
            text = {
                Column {
                    Text(
                        "「${item.name}」里「${person.displayName}」的这张脸，" +
                            "要怎么处理？你的选择我会记住，以后分得更准。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = {
                        actionTarget = null
                        reassignTarget = item
                    }) { Text("移到其他人物") }
                    TextButton(onClick = {
                        actionTarget = null
                        onReassignPhoto(item, null)
                    }) { Text("移到新人物") }
                    TextButton(onClick = {
                        actionTarget = null
                        removeTarget = item
                    }) { Text("移除误认") }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { actionTarget = null }) { Text("取消") }
            }
        )
    }
    reassignTarget?.let { item ->
        PersonPickerDialog(
            title = "把这张脸移到",
            candidates = allPersons.filter { it.id != person.id },
            emptyText = "没有其他人物，可以选「移到新人物」",
            onDismiss = { reassignTarget = null },
            onPick = { target ->
                reassignTarget = null
                onReassignPhoto(item, target)
            }
        )
    }
    removeTarget?.let { item ->
        AlertDialog(
            onDismissRequest = { removeTarget = null },
            title = { Text("移除这张照片？") },
            text = {
                Text(
                    "「${item.name}」将从「${person.displayName}」中移除，" +
                        "照片本身不会删除，之后也不会再自动归到这个人物。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    removeTarget = null
                    onRemovePhoto(item)
                }) { Text("移除") }
            },
            dismissButton = {
                TextButton(onClick = { removeTarget = null }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun RenamePersonDialog(
    person: PeoplePlaces.PersonGroup,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var text by remember(person.id) { mutableStateOf(person.name) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("重命名人物") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                label = { Text("名字") }
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(text) }) { Text("确定") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun MergePersonDialog(
    from: PeoplePlaces.PersonGroup,
    candidates: List<PeoplePlaces.PersonGroup>,
    onDismiss: () -> Unit,
    onPick: (PeoplePlaces.PersonGroup) -> Unit
) {
    PersonPickerDialog(
        title = "把「${from.displayName}」合并到",
        candidates = candidates,
        emptyText = "没有其他人物可合并",
        onDismiss = onDismiss,
        onPick = onPick
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PersonPickerDialog(
    title: String,
    candidates: List<PeoplePlaces.PersonGroup>,
    emptyText: String,
    onDismiss: () -> Unit,
    onPick: (PeoplePlaces.PersonGroup) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            if (candidates.isEmpty()) {
                Text(emptyText)
            } else {
                Column(
                    Modifier.heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    candidates.forEach { candidate ->
                        Row(
                            Modifier.fillMaxWidth()
                                .combinedClickable(
                                    onClick = { onPick(candidate) },
                                    onLongClick = {}
                                )
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            PersonAvatar(person = candidate, size = 40)
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(
                                    candidate.displayName,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    "${candidate.items.size} 张",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

/** Circular face-crop avatar from the person's clearest face. */
@Composable
private fun PersonAvatar(person: PeoplePlaces.PersonGroup, size: Int) {
    val context = LocalContext.current
    var bmp by remember(person.id, person.coverFace?.photoKey) {
        mutableStateOf<Bitmap?>(null)
    }
    LaunchedEffect(person.id, person.coverFace?.photoKey) {
        val cover = person.coverItem
        val face = person.coverFace
        bmp = if (cover != null && face != null) {
            val full = MediaOps.loadBitmap(context, cover, maxDim = 512)
            full?.let { src ->
                val mx = (face.w * 0.25f * src.width).toInt()
                val my = (face.h * 0.25f * src.height).toInt()
                val left = ((face.x * src.width).toInt() - mx).coerceIn(0, src.width - 1)
                val top = ((face.y * src.height).toInt() - my).coerceIn(0, src.height - 1)
                val w = ((face.w * src.width).toInt() + 2 * mx)
                    .coerceAtMost(src.width - left)
                val h = ((face.h * src.height).toInt() + 2 * my)
                    .coerceAtMost(src.height - top)
                if (w > 0 && h > 0) {
                    Bitmap.createBitmap(src, left, top, w, h)
                } else src
            }
        } else if (cover != null) {
            ThumbLoader.load(context, cover)
        } else null
    }
    Box(
        Modifier.size(size.dp).clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        val b = bmp
        if (b != null) {
            Image(
                bitmap = b.asImageBitmap(),
                contentDescription = person.displayName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                Icons.Filled.Face,
                contentDescription = person.displayName,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size((size / 2).dp)
            )
        }
    }
}

// ---- Places ----

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PlacesList(
    places: List<PeoplePlaces.PlaceGroup>,
    onOpen: (PeoplePlaces.PlaceGroup) -> Unit,
    onRunNow: () -> Unit
) {
    if (places.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            EmptyState(
                icon = Icons.Filled.Place,
                title = "还没有地点",
                description = "带定位信息的照片整理后会按地点出现在这里",
                actionLabel = "立即整理",
                onAction = onRunNow
            )
        }
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(vertical = 8.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(places, key = { it.id }) { place ->
            Row(
                Modifier.fillMaxWidth()
                    .combinedClickable(
                        onClick = { onOpen(place) },
                        onLongClick = {}
                    )
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CoverThumb(item = place.items.firstOrNull(), size = 56)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        place.name,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "${place.items.size} 张照片",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    Icons.Filled.Place,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

// ---- Scenes ----

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ScenesList(
    scenes: List<PeoplePlaces.SceneGroup>,
    onOpen: (PeoplePlaces.SceneGroup) -> Unit,
    onRunNow: () -> Unit
) {
    if (scenes.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            EmptyState(
                icon = Icons.Filled.Landscape,
                title = "还没有场景相册",
                description = "后台整理后，美食、风景、宠物等照片会自动归类",
                actionLabel = "立即整理",
                onAction = onRunNow
            )
        }
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(scenes, key = { it.key }) { scene ->
            Column(
                Modifier.clip(RoundedCornerShape(12.dp))
                    .combinedClickable(
                        onClick = { onOpen(scene) },
                        onLongClick = {}
                    )
            ) {
                Box(
                    Modifier.fillMaxWidth().aspectRatio(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    CoverImage(item = scene.items.firstOrNull())
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    scene.name,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 2.dp)
                )
                Text(
                    "${scene.items.size} 张",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 2.dp)
                )
            }
        }
    }
}

// ---- Shared grid / thumbs ----

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GroupPhotoGrid(
    items: List<MediaItem>,
    onOpenItem: (MediaItem) -> Unit,
    onLongPressItem: ((MediaItem) -> Unit)? = null
) {
    if (items.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            EmptyState(
                icon = Icons.Filled.Landscape,
                title = "这里还没有照片",
                modifier = Modifier.fillMaxSize()
            )
        }
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(items, key = { it.cacheKey }) { item ->
            Box(
                Modifier.aspectRatio(1f)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .combinedClickable(
                        onClick = { onOpenItem(item) },
                        onLongClick = { onLongPressItem?.invoke(item) }
                    )
            ) {
                CoverImage(item = item)
            }
        }
    }
}

@Composable
private fun CoverThumb(item: MediaItem?, size: Int) {
    Box(
        Modifier.size(size.dp).clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        CoverImage(item = item)
    }
}

@Composable
private fun CoverImage(item: MediaItem?) {
    val context = LocalContext.current
    var bmp by remember(item?.cacheKey) {
        mutableStateOf(item?.let { ThumbLoader.peek(it) })
    }
    LaunchedEffect(item?.cacheKey) {
        if (item != null && bmp == null) {
            bmp = ThumbLoader.load(context, item)
        }
    }
    val b = bmp
    if (b != null) {
        Image(
            bitmap = b.asImageBitmap(),
            contentDescription = item?.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
    } else {
        Icon(
            Icons.Filled.Landscape,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
