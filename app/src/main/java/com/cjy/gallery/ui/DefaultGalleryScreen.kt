package com.cjy.gallery.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cjy.gallery.data.DefaultGallery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

/**
 * 设为默认相册 page: make 拉画相册 the default gallery, optionally
 * disable Samsung Gallery via Shizuku, and — most prominently — a
 * one-tap restore （一键还原） that undoes everything.
 */
@Composable
fun DefaultGalleryScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf(DefaultGallery.state(context)) }
    var busy by remember { mutableStateOf(false) }
    var confirmDisable by remember { mutableStateOf(false) }
    var resultText by remember { mutableStateOf<String?>(null) }

    fun refresh() {
        state = DefaultGallery.state(context)
    }

    DisposableEffect(Unit) {
        val listener = Shizuku.OnRequestPermissionResultListener { _, _ -> refresh() }
        runCatching { Shizuku.addRequestPermissionResultListener(listener) }
        onDispose {
            runCatching { Shizuku.removeRequestPermissionResultListener(listener) }
        }
    }

    fun toast(msg: String) =
        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()

    fun restoreAll() {
        busy = true
        scope.launch {
            val lines = mutableListOf<String>()
            // 1) Re-enable Samsung Gallery.
            if (state.samsungInstalled && !state.samsungEnabled) {
                if (state.shizukuRunning && state.shizukuGranted) {
                    val r = withContext(Dispatchers.IO) { DefaultGallery.enableSamsung() }
                    lines += if (r.exitCode == 0) {
                        "三星相册已恢复启用"
                    } else {
                        "三星相册自动恢复失败（${r.output}），请用下面的手动恢复"
                    }
                } else {
                    lines += "三星相册需要手动恢复：点下面「打开三星相册应用信息」→ 启用"
                }
            } else if (state.samsungInstalled) {
                lines += "三星相册本来就是启用状态"
            }
            // 2) Clear our preferred defaults so the chooser returns.
            if (state.shizukuRunning && state.shizukuGranted) {
                val r = withContext(Dispatchers.IO) {
                    DefaultGallery.clearOurDefaults(context)
                }
                lines += if (r.exitCode == 0) {
                    "已清除本应用的默认打开方式，下次打开图片会重新让你选"
                } else {
                    "自动清除默认打开方式没成功，请到系统设置里手动清（下面有入口）"
                }
            } else {
                lines += "默认打开方式请手动清：下面「打开本应用的打开方式设置」→ 清除默认值"
            }
            refresh()
            val after = DefaultGallery.state(context)
            lines += "验证：三星相册" +
                when {
                    !after.samsungInstalled -> "未安装"
                    after.samsungEnabled -> "已启用 ✓"
                    else -> "仍停用（请手动启用）"
                }
            lines += "你的照片、隐藏相册和本应用设置都没有被动过。"
            resultText = lines.joinToString("\n")
            busy = false
        }
    }

    Column(
        Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "返回")
            }
            Text("设为默认相册", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }

        // 一键还原 — always first, always reachable.
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.errorContainer
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("一键还原", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(
                    "如果替换后哪里不对，点这里：恢复三星相册、清除本应用的默认打开方式，" +
                        "回到改之前的样子。不会删除任何照片和设置。",
                    fontSize = 13.sp
                )
                Button(
                    onClick = { restoreAll() },
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (busy) "还原中…" else "一键还原") }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        runCatching { context.startActivity(DefaultGallery.samsungAppInfoIntent()) }
                    }) { Text("三星相册应用信息") }
                    OutlinedButton(onClick = {
                        runCatching { context.startActivity(DefaultGallery.ourAppInfoIntent(context)) }
                    }) { Text("本应用打开方式") }
                    OutlinedButton(onClick = {
                        runCatching { context.startActivity(DefaultGallery.defaultAppsIntent()) }
                    }) { Text("默认应用设置") }
                }
            }
        }

        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainer
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("当前状态", fontWeight = FontWeight.Bold)
                Text(
                    "三星相册：" + when {
                        !state.samsungInstalled -> "未安装"
                        state.samsungEnabled -> "启用中"
                        else -> "已停用"
                    },
                    fontSize = 13.sp
                )
                Text(
                    "图片默认用谁打开：" + when {
                        state.weArePreferred -> "拉画相册 ✓"
                        state.preferredHandler == DefaultGallery.SAMSUNG_GALLERY -> "三星相册"
                        state.preferredHandler == null -> "每次询问"
                        else -> state.preferredHandler ?: "每次询问"
                    },
                    fontSize = 13.sp
                )
                Text(
                    "Shizuku：" + when {
                        !state.shizukuInstalled -> "未安装"
                        !state.shizukuRunning -> "已安装但未启动"
                        !state.shizukuGranted -> "运行中，待授权"
                        else -> "已就绪 ✓"
                    },
                    fontSize = 13.sp
                )
                OutlinedButton(onClick = { refresh() }) { Text("刷新状态") }
            }
        }

        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainer
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("第一步：设为默认打开方式", fontWeight = FontWeight.Bold)
                Text(
                    "点下面按钮会打开一张照片，系统会问用哪个应用打开，选「拉画相册」再点「始终」。",
                    fontSize = 13.sp, color = Color.Gray
                )
                Button(
                    onClick = {
                        DefaultGallery.recordPriorStateIfNeeded(context)
                        val intent = DefaultGallery.viewChooserIntent(context)
                        if (intent == null) {
                            toast("手机里还没有照片，先拍一张再来设置")
                        } else {
                            runCatching { context.startActivity(intent) }
                                .onFailure { toast("打开失败：${it.message}") }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("设为默认打开方式") }
            }
        }

        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainer
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("第二步（可选）：停用三星相册", fontWeight = FontWeight.Bold)
                Text(
                    "停用后三星相册从桌面消失，图片视频都用拉画相册打开。" +
                        "只是停用、不是卸载，随时可以一键还原。" +
                        "注意：三星相机拍完照片左下角的预览缩略图是写死连三星相册的，" +
                        "停用后点它可能没反应（照片本身照常保存，用拉画相册看即可）。",
                    fontSize = 13.sp, color = Color.Gray
                )
                if (state.samsungInstalled && state.samsungEnabled) {
                    Button(
                        onClick = {
                            when {
                                !state.shizukuInstalled ->
                                    toast("需要先安装 Shizuku（下面有入口），或者用手动停用")
                                !state.shizukuRunning ->
                                    toast("Shizuku 还没启动，先打开 Shizuku 并启动服务")
                                !state.shizukuGranted -> {
                                    DefaultGallery.requestShizukuPermission()
                                    toast("已请求 Shizuku 授权，允许后回来再点一次")
                                }
                                else -> confirmDisable = true
                            }
                        },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("停用三星相册") }
                } else if (state.samsungInstalled) {
                    OutlinedButton(
                        onClick = {
                            busy = true
                            scope.launch {
                                val r = withContext(Dispatchers.IO) {
                                    DefaultGallery.enableSamsung()
                                }
                                busy = false
                                refresh()
                                toast(
                                    if (r.exitCode == 0) "三星相册已恢复"
                                    else "恢复失败：${r.output}"
                                )
                            }
                        },
                        enabled = !busy && state.shizukuGranted,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("恢复三星相册") }
                }

                Spacer(Modifier.height(4.dp))
                Text("Shizuku 怎么弄", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Text(
                    "1. 安装 Shizuku（下面按钮，Play 或 GitHub 都行）。\n" +
                        "2. 打开 Shizuku →「通过无线调试启动」→ 按提示在开发者选项里" +
                        "用配对码配对（手机设置 → 开发者选项 → 无线调试 → 使用配对码配对设备）。\n" +
                        "3. 配对成功后 Shizuku 服务启动，回来点「停用三星相册」，在弹出的授权里选允许。\n" +
                        "重启手机后 Shizuku 服务会停，需要重新启动一次（停用状态本身不受影响）。",
                    fontSize = 12.sp, color = Color.Gray
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        runCatching { context.startActivity(DefaultGallery.shizukuPlayIntent()) }
                            .onFailure {
                                runCatching {
                                    context.startActivity(DefaultGallery.shizukuGithubIntent())
                                }
                            }
                    }) { Text("安装 Shizuku") }
                    OutlinedButton(onClick = {
                        runCatching {
                            context.startActivity(
                                context.packageManager.getLaunchIntentForPackage(
                                    DefaultGallery.SHIZUKU_PKG
                                ) ?: DefaultGallery.shizukuGithubIntent()
                            )
                        }
                    }) { Text("打开 Shizuku") }
                }
                Spacer(Modifier.height(4.dp))
                Text("不用 Shizuku 的手动办法", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Text(
                    "手机设置 → 应用 → 三星相册（相册）→ 停用。恢复时同一个页面点「启用」。",
                    fontSize = 12.sp, color = Color.Gray
                )
                OutlinedButton(onClick = {
                    runCatching { context.startActivity(DefaultGallery.samsungAppInfoIntent()) }
                }) { Text("打开三星相册应用信息") }
            }
        }
        Spacer(Modifier.height(24.dp))
    }

    if (confirmDisable) {
        AlertDialog(
            onDismissRequest = { confirmDisable = false },
            title = { Text("停用三星相册？") },
            text = {
                Text(
                    "停用后三星相册会从桌面消失，照片视频改用拉画相册打开。\n\n" +
                        "这是停用、不是卸载：随时可以在本页顶部「一键还原」恢复，" +
                        "照片一张都不会少。\n\n" +
                        "一个提醒：三星相机拍完照片左下角的预览缩略图写死连三星相册，" +
                        "停用后点它可能没反应，照片本身照常保存。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDisable = false
                    busy = true
                    scope.launch {
                        val r = withContext(Dispatchers.IO) {
                            DefaultGallery.disableSamsung(context)
                        }
                        busy = false
                        refresh()
                        if (r.exitCode == 0) {
                            toast("三星相册已停用。再点「设为默认打开方式」选拉画相册即可")
                        } else {
                            resultText = "停用失败：${r.output}\n可以用手动办法：设置 → 应用 → 相册 → 停用"
                        }
                    }
                }) { Text("停用") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDisable = false }) { Text("取消") }
            }
        )
    }

    resultText?.let { text ->
        AlertDialog(
            onDismissRequest = { resultText = null },
            title = { Text("结果") },
            text = { Text(text) },
            confirmButton = {
                TextButton(onClick = { resultText = null }) { Text("知道了") }
            }
        )
    }
}
