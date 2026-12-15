package com.cjy.gallery.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cjy.gallery.data.DlnaCast
import com.cjy.gallery.data.MediaItem
import com.cjy.gallery.data.MediaOps
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

/**
 * 投屏底部面板：搜索 DLNA 电视/盒子，选一个开始投屏，带暂停/继续/停止
 * 和进度条。本地文件通过 [DlnaCast.LocalFileServer] 在局域网里供电视
 * 拉流；关闭面板或点停止都会停掉服务器并通知电视停止。
 *
 * Integration: show when the user taps 投屏 on a video/photo; [onClose]
 * should remove the sheet from composition. Items whose uri is http(s)
 * are cast by URL directly; local items need a readable [MediaItem.filePath]
 * (MediaStore items on this app carry one) — otherwise the sheet reports
 * 该文件暂不支持投屏.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CastSheet(item: MediaItem, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState()

    var discovering by remember { mutableStateOf(true) }
    var renderers by remember { mutableStateOf<List<DlnaCast.Renderer>>(emptyList()) }
    var casting by remember { mutableStateOf<DlnaCast.Renderer?>(null) }
    var paused by remember { mutableStateOf(false) }
    var starting by remember { mutableStateOf(false) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var server by remember { mutableStateOf<DlnaCast.LocalFileServer?>(null) }
    var scrubbing by remember { mutableStateOf(false) }
    var scrubValue by remember { mutableFloatStateOf(0f) }

    fun stopServer() {
        server?.stop()
        server = null
    }

    fun stopCasting() {
        val renderer = casting
        casting = null
        paused = false
        positionMs = 0
        stopServer()
        if (renderer != null) {
            // Fire-and-forget on IO: the composition scope may already be
            // gone when this runs from a dismiss.
            CoroutineScope(Dispatchers.IO).launch { DlnaCast.stop(renderer) }
        }
    }

    // Safety net: never leave the file server running after disposal.
    DisposableEffect(Unit) {
        onDispose { stopServer() }
    }

    suspend fun discover() {
        discovering = true
        renderers = DlnaCast.discover()
        discovering = false
    }

    LaunchedEffect(Unit) { discover() }

    LaunchedEffect(casting) {
        val renderer = casting ?: return@LaunchedEffect
        while (true) {
            val pos = DlnaCast.positionMs(renderer)
            if (pos >= 0 && !scrubbing) positionMs = pos
            delay(2000)
        }
    }

    fun concreteMime(): String {
        val mime = MediaOps.mimeOf(item)
        return if (mime.contains("/") && !mime.endsWith("/*")) mime
        else if (item.isVideo) "video/mp4" else "image/jpeg"
    }

    fun startCast(renderer: DlnaCast.Renderer) {
        scope.launch {
            starting = true
            val scheme = item.uri.scheme
            val url: String = if (scheme == "http" || scheme == "https") {
                item.uri.toString()
            } else {
                val file = item.filePath?.let { File(it) }?.takeIf { it.exists() }
                if (file == null) {
                    Toast.makeText(context, "该文件暂不支持投屏", Toast.LENGTH_SHORT).show()
                    starting = false
                    return@launch
                }
                val localServer = DlnaCast.LocalFileServer(file, concreteMime())
                server = localServer
                try {
                    localServer.start()
                } catch (e: Exception) {
                    Toast.makeText(
                        context, "投屏失败：${e.message}", Toast.LENGTH_LONG
                    ).show()
                    stopServer()
                    starting = false
                    return@launch
                }
            }
            DlnaCast.play(renderer, url, item.name, concreteMime()).fold(
                onSuccess = {
                    casting = renderer
                    paused = false
                    positionMs = 0
                },
                onFailure = {
                    Toast.makeText(
                        context, "投屏失败：${it.message}", Toast.LENGTH_LONG
                    ).show()
                    stopServer()
                }
            )
            starting = false
        }
    }

    ModalBottomSheet(
        onDismissRequest = {
            stopCasting()
            onClose()
        },
        sheetState = sheetState
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("投屏到电视", fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text(
                item.name,
                color = Color.Gray, fontSize = 12.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Text(
                "投屏需要电视/盒子与手机在同一 WiFi",
                color = Color.Gray, fontSize = 12.sp
            )

            val active = casting
            if (active == null) {
                when {
                    discovering -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(Modifier.size(22.dp))
                        Text("正在搜索电视/盒子…", fontSize = 14.sp)
                    }
                    renderers.isEmpty() -> {
                        Text(
                            "没找到可投屏的设备，请确认电视已开机、支持 DLNA 投屏，并与手机连在同一个 WiFi。",
                            fontSize = 13.sp
                        )
                        OutlinedButton(onClick = { scope.launch { discover() } }) {
                            Icon(Icons.Filled.Refresh, contentDescription = null)
                            Spacer(Modifier.size(6.dp))
                            Text("重新搜索")
                        }
                    }
                    else -> {
                        renderers.forEach { renderer ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(Icons.Filled.Tv, contentDescription = null)
                                Text(
                                    renderer.name,
                                    Modifier.weight(1f),
                                    fontSize = 15.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Button(
                                    onClick = { startCast(renderer) },
                                    enabled = !starting
                                ) { Text(if (starting) "连接中…" else "投屏") }
                            }
                        }
                        OutlinedButton(
                            onClick = { scope.launch { discover() } },
                            enabled = !starting
                        ) {
                            Icon(Icons.Filled.Refresh, contentDescription = null)
                            Spacer(Modifier.size(6.dp))
                            Text("重新搜索")
                        }
                    }
                }
            } else {
                Text("正在投屏到：${active.name}", fontSize = 15.sp)
                Text(
                    "${formatCastTime(positionMs)} / ${formatCastTime(item.durationMs)}",
                    color = Color.Gray, fontSize = 13.sp
                )
                if (item.durationMs > 0) {
                    val fraction = (positionMs.toFloat() / item.durationMs)
                        .coerceIn(0f, 1f)
                    Slider(
                        value = if (scrubbing) scrubValue else fraction,
                        onValueChange = {
                            scrubbing = true
                            scrubValue = it
                        },
                        onValueChangeFinished = {
                            val target = (scrubValue * item.durationMs).toLong()
                            positionMs = target
                            scrubbing = false
                            scope.launch { DlnaCast.seekMs(active, target) }
                        }
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        scope.launch {
                            if (paused) {
                                DlnaCast.resume(active).onSuccess { paused = false }
                            } else {
                                DlnaCast.pause(active).onSuccess { paused = true }
                            }
                        }
                    }) {
                        Icon(
                            if (paused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                            contentDescription = null
                        )
                        Spacer(Modifier.size(6.dp))
                        Text(if (paused) "继续" else "暂停")
                    }
                    OutlinedButton(onClick = { stopCasting() }) {
                        Icon(Icons.Filled.Stop, contentDescription = null)
                        Spacer(Modifier.size(6.dp))
                        Text("停止")
                    }
                }
            }
        }
    }
}

private fun formatCastTime(ms: Long): String {
    if (ms <= 0) return "0:00"
    val totalSec = ms / 1000
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
