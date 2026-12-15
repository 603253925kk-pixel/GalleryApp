package com.cjy.gallery.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.cjy.gallery.data.MediaItem
import com.cjy.gallery.data.SearchDb
import com.cjy.gallery.data.SmartIndexer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class SearchFilter(val label: String) {
    ALL("全部"),
    PHOTOS("照片"),
    VIDEOS("视频"),
    OCR("图片文字"),
    DIALOGUE("视频台词")
}

private data class DialogueRow(val item: MediaItem, val hit: SearchDb.DialogueHit)

/**
 * Smart search: finds photos/videos by name, OCR text and scene labels,
 * and jumps into videos at the second a line of dialogue was spoken.
 * [onOpenItem] receives the item and a start position in ms (0 for
 * plain media results, the cue's start for dialogue hits).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartSearchScreen(
    items: List<MediaItem>,
    onOpenItem: (MediaItem, Long) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val currentItems by rememberUpdatedState(items)

    val db = remember { SearchDb(context.applicationContext) }
    DisposableEffect(db) { onDispose { db.close() } }
    BackHandler { onClose() }

    val indexState by SmartIndexer.state.collectAsState()
    var includeHidden by remember { mutableStateOf(SmartIndexer.includeHiddenPref(context)) }
    var indexedCount by remember { mutableStateOf(0) }
    // Refresh the persisted count on open and whenever a run finishes.
    LaunchedEffect(indexState.running) {
        if (!indexState.running) {
            indexedCount = withContext(Dispatchers.IO) { db.indexedCount() }
        }
    }

    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(SearchFilter.ALL) }
    var debounced by remember { mutableStateOf("") }
    LaunchedEffect(query) {
        delay(300)
        debounced = query.trim()
    }

    var recents by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(query.isBlank()) {
        if (query.isBlank()) {
            recents = withContext(Dispatchers.IO) { db.recentSearches() }
        }
    }

    var mediaResults by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var dialogueResults by remember { mutableStateOf<List<DialogueRow>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var searchedQuery by remember { mutableStateOf("") }

    LaunchedEffect(debounced, filter) {
        val q = debounced
        if (q.isBlank()) {
            mediaResults = emptyList()
            dialogueResults = emptyList()
            searchedQuery = ""
            searching = false
            return@LaunchedEffect
        }
        searching = true
        val library = currentItems
        val (media, dialogue) = withContext(Dispatchers.IO) {
            val wantMedia = filter != SearchFilter.DIALOGUE
            val wantDialogue = filter == SearchFilter.ALL || filter == SearchFilter.DIALOGUE
            val mediaList = if (!wantMedia) {
                emptyList()
            } else {
                val keys = db.searchMediaKeys(q, ocrOnly = filter == SearchFilter.OCR)
                // Plain name matches keep search useful before indexing.
                val allowNameMatch = filter != SearchFilter.OCR
                library.filter { item ->
                    val matched = item.cacheKey in keys ||
                        (allowNameMatch && item.name.contains(q, ignoreCase = true))
                    matched && when (filter) {
                        SearchFilter.PHOTOS, SearchFilter.OCR -> !item.isVideo
                        SearchFilter.VIDEOS -> item.isVideo
                        else -> true
                    }
                }
            }
            val dialogueList = if (!wantDialogue) {
                emptyList()
            } else {
                val byKey = library.associateBy { it.cacheKey }
                db.searchDialogue(q).mapNotNull { hit ->
                    byKey[hit.mediaKey]?.let { DialogueRow(it, hit) }
                }
            }
            mediaList to dialogueList
        }
        mediaResults = media
        dialogueResults = dialogue
        searchedQuery = q
        searching = false
    }

    fun recordRecent(q: String) {
        if (q.isBlank()) return
        scope.launch(Dispatchers.IO) { db.addRecentSearch(q) }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = 4.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onClose) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "返回")
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("搜索照片、视频、文字、台词…") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Filled.Close, contentDescription = "清除")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(24.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        debounced = query.trim()
                        recordRecent(query.trim())
                        keyboard?.hide()
                    }
                )
            )
        }

        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SearchFilter.entries.forEach { f ->
                FilterChip(
                    selected = filter == f,
                    onClick = { filter = f },
                    label = { Text(f.label) }
                )
            }
        }

        Card(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Column(Modifier.padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "智能索引",
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        "已索引 $indexedCount 项",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 13.sp
                    )
                }
                if (indexState.running) {
                    Spacer(Modifier.height(8.dp))
                    if (indexState.total > 0) {
                        LinearProgressIndicator(
                            progress = {
                                (indexState.done.toFloat() / indexState.total).coerceIn(0f, 1f)
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        buildString {
                            append("正在索引 ${indexState.done}/${indexState.total}")
                            if (indexState.currentName.isNotEmpty()) {
                                append(" · ${indexState.currentName}")
                            }
                        },
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = { SmartIndexer.runNow(context) },
                        enabled = !indexState.running
                    ) {
                        Text(if (indexState.running) "索引中…" else "立即索引")
                    }
                    Spacer(Modifier.width(16.dp))
                    Text("包含隐藏相册", fontSize = 14.sp)
                    Spacer(Modifier.width(4.dp))
                    Switch(
                        checked = includeHidden,
                        onCheckedChange = { v ->
                            includeHidden = v
                            SmartIndexer.setIncludeHidden(context, v)
                        }
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "索引在本机生成，照片不会上传。充电闲置时会自动更新。",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Box(Modifier.weight(1f)) {
            when {
                query.isBlank() -> {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp)
                    ) {
                        if (recents.isNotEmpty()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "最近搜索",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(
                                    onClick = {
                                        recents = emptyList()
                                        scope.launch(Dispatchers.IO) {
                                            db.clearRecentSearches()
                                        }
                                    }
                                ) { Text("清除") }
                            }
                            recents.forEach { recent ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clickable { query = recent }
                                        .padding(vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Filled.History,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Text(recent, fontSize = 15.sp)
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                        }
                        Text("试试搜：", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("发票", "海边", "一句台词").forEach { hint ->
                                FilterChip(
                                    selected = false,
                                    onClick = { query = hint },
                                    label = { Text(hint) }
                                )
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "可以搜照片里的文字、场景，或视频里说过的话。",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                searching || debounced != query.trim() -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator()
                            Spacer(Modifier.height(10.dp))
                            Text(
                                "搜索中…",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 14.sp
                            )
                        }
                    }
                }

                else -> {
                    val showMedia = filter != SearchFilter.DIALOGUE
                    val showDialogue = filter == SearchFilter.ALL ||
                        filter == SearchFilter.DIALOGUE
                    val nothingFound = (!showMedia || mediaResults.isEmpty()) &&
                        (!showDialogue || dialogueResults.isEmpty())
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        contentPadding = PaddingValues(bottom = 16.dp)
                    ) {
                        if (nothingFound) {
                            item(span = { GridItemSpan(3) }, key = "empty") {
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 32.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text(
                                        "没有找到「$searchedQuery」相关的内容",
                                        fontSize = 15.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (indexedCount == 0) {
                                        Spacer(Modifier.height(8.dp))
                                        Text(
                                            "还没有建立索引，点上方「立即索引」后可按图片文字和台词搜索。",
                                            fontSize = 13.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        } else {
                            if (showMedia) {
                                if (filter == SearchFilter.ALL) {
                                    item(span = { GridItemSpan(3) }, key = "h_media") {
                                        SectionHeader("照片与视频 (${mediaResults.size})")
                                    }
                                }
                                if (mediaResults.isEmpty()) {
                                    item(span = { GridItemSpan(3) }, key = "empty_media") {
                                        EmptySectionText("没有匹配的照片与视频")
                                    }
                                } else {
                                    items(mediaResults, key = { it.id }) { item ->
                                        ResultThumb(item) {
                                            recordRecent(searchedQuery)
                                            onOpenItem(item, 0L)
                                        }
                                    }
                                }
                            }
                            if (showDialogue) {
                                if (filter == SearchFilter.ALL) {
                                    item(span = { GridItemSpan(3) }, key = "h_dialogue") {
                                        SectionHeader("台词 (${dialogueResults.size})")
                                    }
                                }
                                if (dialogueResults.isEmpty()) {
                                    item(span = { GridItemSpan(3) }, key = "empty_dialogue") {
                                        EmptySectionText("没有匹配的台词")
                                    }
                                } else {
                                    items(
                                        dialogueResults.size,
                                        key = { i ->
                                            val r = dialogueResults[i]
                                            "${r.item.id}_${r.hit.startMs}_$i"
                                        },
                                        span = { GridItemSpan(3) }
                                    ) { i ->
                                        val row = dialogueResults[i]
                                        DialogueRowView(row, searchedQuery) {
                                            recordRecent(searchedQuery)
                                            onOpenItem(row.item, row.hit.startMs)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        fontWeight = FontWeight.Bold,
        fontSize = 15.sp,
        color = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
    )
}

@Composable
private fun EmptySectionText(text: String) {
    Text(
        text,
        fontSize = 13.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
    )
}

/** Square result thumbnail; video badge mirrors GalleryApp's GridThumb. */
@Composable
private fun ResultThumb(item: MediaItem, onClick: () -> Unit) {
    Box(
        Modifier
            .aspectRatio(1f)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick)
    ) {
        AsyncImage(
            model = item.uri,
            contentDescription = item.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
        if (item.isVideo) {
            Row(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp),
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
    }
}

@Composable
private fun DialogueRowView(row: DialogueRow, query: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(64.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            AsyncImage(
                model = row.item.uri,
                contentDescription = row.item.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Icon(
                Icons.Filled.PlayArrow,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(22.dp)
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                row.item.name,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                highlightedText(
                    row.hit.text,
                    query,
                    MaterialTheme.colorScheme.primary
                ),
                fontSize = 14.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                formatTime(row.hit.startMs),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

/** Bolds and colors the first case-insensitive match of [query] in [text]. */
private fun highlightedText(text: String, query: String, color: Color): AnnotatedString {
    if (query.isBlank()) return AnnotatedString(text)
    val idx = text.indexOf(query, ignoreCase = true)
    if (idx < 0) return AnnotatedString(text)
    return buildAnnotatedString {
        append(text.substring(0, idx))
        withStyle(SpanStyle(color = color, fontWeight = FontWeight.Bold)) {
            append(text.substring(idx, idx + query.length))
        }
        append(text.substring(idx + query.length))
    }
}
