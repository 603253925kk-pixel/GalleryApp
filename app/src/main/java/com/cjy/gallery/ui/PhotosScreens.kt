package com.cjy.gallery.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.IBinder
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import com.cjy.gallery.data.GoogleApiErrors
import com.cjy.gallery.data.PhotosBackup
import com.cjy.gallery.data.PhotosClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/**
 * 谷歌相册页：连接账号、通过官方选择器导入照片、把本地照片备份上传。
 *
 * Integration: host this as a full screen (it draws its own TopAppBar).
 * [onImported] fires after a successful import batch so the caller can
 * refresh its media list. The picker opens in a Custom Tab when a
 * supporting browser is present (via the EXTRA_SESSION intent extra, so
 * no androidx.browser dependency is needed), otherwise the default
 * browser. Polling runs in the composition scope every 2s; it survives
 * the app being backgrounded while the user picks, as long as the
 * process is not killed — if the process dies mid-pick, the import is
 * simply restarted from this screen (the session itself stays valid on
 * Google's side for a day, but we do not persist it).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotosScreen(onClose: () -> Unit, onImported: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var connected by remember {
        mutableStateOf(PhotosClient.connected(context) && !PhotosClient.authExpired(context))
    }
    var email by remember { mutableStateOf(PhotosClient.accountEmail(context)) }
    var connecting by remember { mutableStateOf(false) }
    // Account switch in flight: success toasts the new account.
    var switching by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var progressText by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }

    fun toast(msg: String) {
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    }

    val authLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        connecting = false
        if (PhotosClient.handleAuthorizeResult(context, result.data)) {
            connected = true
            email = PhotosClient.accountEmail(context)
            if (switching) {
                switching = false
                toast(
                    if (email.isNotEmpty()) "已切换到 $email" else "已切换账号"
                )
                // Email refresh is async in PhotosClient.saveToken;
                // re-read shortly so the card shows the new account.
                scope.launch {
                    delay(1500)
                    email = PhotosClient.accountEmail(context)
                }
            } else {
                toast("谷歌相册已连接")
            }
        } else {
            switching = false
            toast("没有拿到授权")
        }
    }

    fun startConnect(selectAccount: Boolean = false) {
        connecting = true
        scope.launch {
            val pending = PhotosClient.authorizeIntent(context, selectAccount)
            if (pending != null) {
                authLauncher.launch(
                    IntentSenderRequest.Builder(pending.intentSender).build()
                )
            } else {
                connecting = false
                connected = PhotosClient.connected(context) &&
                    !PhotosClient.authExpired(context)
                email = PhotosClient.accountEmail(context)
                if (switching) {
                    switching = false
                    if (connected) {
                        toast(
                            if (email.isNotEmpty()) "已切换到 $email"
                            else "已切换账号"
                        )
                    }
                }
                if (!connected) toast("连接失败，请重试")
            }
        }
    }

    /**
     * Account switch (mirrors Drive): revoke the GMS grant + local
     * state, then authorize with Prompt.SELECT_ACCOUNT so the chooser
     * always appears instead of GMS pre-selecting the old account.
     */
    fun switchAccount() {
        connecting = true
        switching = true
        scope.launch {
            PhotosClient.revokeAccess(context)
            connected = false
            email = ""
            progressText = ""
            startConnect(selectAccount = true)
        }
    }

    // Silent reconnect check on entry (refreshes an expiring token).
    LaunchedEffect(Unit) {
        connected = PhotosClient.accessToken(context) != null
        if (connected) email = PhotosClient.accountEmail(context)
    }

    fun startImport() {
        job = scope.launch {
            busy = true
            progress = 0f
            progressText = "正在创建选择会话…"
            var sessionId: String? = null
            try {
                val session = PhotosClient.createPickSession(context).getOrElse {
                    progressText = "创建会话失败：${GoogleApiErrors.friendly(it)}"
                    return@launch
                }
                sessionId = session.id
                openPicker(context, session.pickerUri)
                progressText = "已打开谷歌相册，请在里面选照片，选完点「完成」"
                val deadline = System.currentTimeMillis() + 15 * 60 * 1000L
                var picked = false
                while (System.currentTimeMillis() < deadline) {
                    if (PhotosClient.pollSession(context, session.id)) {
                        picked = true
                        break
                    }
                    delay(2000)
                }
                if (!picked) {
                    progressText = "等待超时：还没有选完照片，可以再点一次「导入照片」"
                    return@launch
                }
                progressText = "正在读取选中的照片…"
                val items = PhotosClient.listPickedItems(context, session.id)
                if (items.isEmpty()) {
                    progressText = "没有选到照片"
                    return@launch
                }
                var ok = 0
                var fail = 0
                items.forEachIndexed { idx, item ->
                    progressText = "正在导入 ${idx + 1}/${items.size}：${item.filename}"
                    progress = idx.toFloat() / items.size
                    PhotosClient.downloadPicked(context, item).fold(
                        onSuccess = { ok++ },
                        onFailure = { fail++ }
                    )
                }
                progress = 1f
                progressText = "导入完成：成功 $ok 张" +
                    if (fail > 0) "，失败 $fail 张" else ""
                if (ok > 0) {
                    toast("已导入 $ok 张照片")
                    onImported()
                }
            } catch (e: CancellationException) {
                progressText = "已取消"
                throw e
            } catch (e: Exception) {
                progressText = "导入失败：${GoogleApiErrors.friendly(e)}"
            } finally {
                busy = false
                sessionId?.let { id ->
                    scope.launch { PhotosClient.closePickSession(context, id) }
                }
            }
        }
    }

    // Build-40: backup is a full incremental background queue
    // (PhotosBackup), not a 50-item one-shot. Progress comes from
    // its state flow: 已备份 N / 共 M.
    val backupState by PhotosBackup.state.collectAsState()
    val backupBusy = backupState.running || backupState.queued

    fun startBackup() {
        PhotosBackup.enqueueManualBackup(context)
        toast("备份已开始（后台进行，关掉页面也会继续）")
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("谷歌相册") },
            navigationIcon = {
                IconButton(onClick = onClose) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                }
            }
        )
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // ---- 连接卡 ----
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer
                ),
                shape = RoundedCornerShape(20.dp)
            ) {
                Column(
                    Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Filled.PhotoLibrary,
                            contentDescription = null,
                            tint = Color(0xFFFFD54F)
                        )
                        Spacer(Modifier.size(8.dp))
                        Text("谷歌相册", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.weight(1f))
                        Text(
                            if (connected) "已连接" else "未连接",
                            color = if (connected) StatusColors.SuccessGreen else Color.Gray,
                            fontSize = 13.sp
                        )
                    }
                    if (connected && email.isNotEmpty()) {
                        Text("账号：$email", color = Color.Gray, fontSize = 12.sp)
                    }
                    if (connected) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    PhotosClient.disconnect(context)
                                    connected = false
                                    email = ""
                                    progressText = ""
                                    toast("已断开谷歌相册")
                                },
                                enabled = !busy
                            ) { Text("断开") }
                            OutlinedButton(
                                onClick = { startConnect() },
                                enabled = !connecting && !busy
                            ) { Text("重新连接") }
                            OutlinedButton(
                                onClick = { switchAccount() },
                                enabled = !connecting && !busy
                            ) { Text("切换账号") }
                        }
                    } else {
                        if (PhotosClient.authExpired(context)) {
                            Text(
                                "登录已过期：可以重新连接，或切换到其他账号。",
                                color = MaterialTheme.colorScheme.error,
                                fontSize = 12.sp
                            )
                        }
                        Text(
                            "连接后可以把谷歌相册里的照片挑进来，也可以把手机照片备份上去。",
                            color = Color.Gray, fontSize = 12.sp
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { startConnect() },
                                enabled = !connecting && !busy
                            ) { Text(if (connecting) "正在连接…" else "连接谷歌相册") }
                            OutlinedButton(
                                onClick = { switchAccount() },
                                enabled = !connecting && !busy
                            ) { Text("切换账号") }
                        }
                    }
                }
            }

            // ---- 说明卡 ----
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer
                ),
                shape = RoundedCornerShape(20.dp)
            ) {
                Column(
                    Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("先说清楚", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "谷歌不允许第三方应用同步整个相册库，只能通过谷歌官方选择器挑照片导入；备份上传可以。",
                        fontSize = 13.sp
                    )
                    Text(
                        "所以这里没有「同步整个谷歌相册」的开关：导入时要在谷歌的页面里自己挑（可以多选，一次最多 100 张），" +
                            "挑好的会下载到本机「拉画相册/谷歌相册导入」相册；备份则把手机照片传到谷歌相册的「拉画相册备份」相册。",
                        color = Color.Gray, fontSize = 12.sp
                    )
                }
            }

            // ---- 导入卡 ----
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer
                ),
                shape = RoundedCornerShape(20.dp)
            ) {
                Column(
                    Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("从谷歌相册导入", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "点下面按钮会打开谷歌官方选择器，挑好照片后会自动下载到本机。已经导入过的不会重复下载。",
                        color = Color.Gray, fontSize = 12.sp
                    )
                    Button(
                        onClick = { startImport() },
                        enabled = connected && !busy && !backupBusy
                    ) {
                        Icon(Icons.Filled.Download, contentDescription = null)
                        Spacer(Modifier.size(6.dp))
                        Text("导入照片")
                    }
                    if (!connected) {
                        Text("先连接谷歌相册才能导入", color = Color.Gray, fontSize = 12.sp)
                    }
                }
            }

            // ---- 备份卡 ----
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer
                ),
                shape = RoundedCornerShape(20.dp)
            ) {
                Column(
                    Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("备份到谷歌相册", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "把所有还没备份过的照片视频上传到谷歌相册的「拉画相册备份」相册。后台进行，关掉页面也会继续；已经备份过的不重复传，失败的下次会自动重试。",
                        color = Color.Gray, fontSize = 12.sp
                    )
                    Button(
                        onClick = { startBackup() },
                        enabled = connected && !busy && !backupBusy
                    ) {
                        Icon(Icons.Filled.CloudUpload, contentDescription = null)
                        Spacer(Modifier.size(6.dp))
                        Text("立即备份全部")
                    }
                    if (backupState.total > 0) {
                        Text(
                            "已备份 ${backupState.backed} / 共 ${backupState.total}",
                            color = Color.Gray, fontSize = 12.sp
                        )
                    }
                    if (!connected) {
                        Text("先连接谷歌相册才能备份", color = Color.Gray, fontSize = 12.sp)
                    }
                }
            }

            // ---- 进度区 ----
            if (busy || progressText.isNotEmpty() || backupBusy ||
                backupState.message != null || backupState.error != null
            ) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer
                    ),
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Column(
                        Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (busy) {
                            LinearProgressIndicator(
                                progress = { progress.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(progressText, fontSize = 13.sp)
                            OutlinedButton(onClick = { job?.cancel() }) {
                                Text("取消")
                            }
                        } else if (progressText.isNotEmpty()) {
                            Text(progressText, fontSize = 13.sp)
                        }
                        if (backupBusy) {
                            LinearProgressIndicator(
                                progress = {
                                    if (backupState.total > 0) {
                                        (backupState.backed.toFloat() /
                                            backupState.total).coerceIn(0f, 1f)
                                    } else 0f
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(
                                "已备份 ${backupState.backed} / 共 ${backupState.total}" +
                                    if (backupState.currentName.isNotEmpty()) {
                                        " · 正在备份：${backupState.currentName}"
                                    } else "",
                                fontSize = 13.sp
                            )
                            OutlinedButton(
                                onClick = { PhotosBackup.cancelBackup(context) }
                            ) {
                                Text("取消备份")
                            }
                        }
                        backupState.message?.let {
                            if (!backupBusy) Text(it, fontSize = 13.sp)
                        }
                        backupState.error?.let {
                            Text(it, color = Color(0xFFFF8A80), fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Opens the picker page. Appends "/autoclose" (Google's recommended
 * suffix) so the tab closes itself after picking. Tries a Custom Tab
 * first — the EXTRA_SESSION extra is what turns an ACTION_VIEW into a
 * Custom Tab, no androidx.browser needed — then falls back to a plain
 * browser intent.
 */
private fun openPicker(context: Context, pickerUri: String) {
    val url = if (pickerUri.endsWith("/autoclose")) pickerUri
    else pickerUri.trimEnd('/') + "/autoclose"
    val uri = Uri.parse(url)
    val customTab = Intent(Intent.ACTION_VIEW, uri).apply {
        addCategory(Intent.CATEGORY_BROWSABLE)
        putExtra("android.support.customtabs.extra.TITLE_VISIBILITY", 1)
        if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    try {
        context.startActivity(customTab)
        return
    } catch (e: Exception) {
        // No Custom-Tab-capable browser; fall through to plain VIEW.
    }
    try {
        val plain = Intent(Intent.ACTION_VIEW, uri).apply {
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(plain)
    } catch (e: Exception) {
        Toast.makeText(context, "打不开浏览器：${e.message}", Toast.LENGTH_LONG).show()
    }
}
