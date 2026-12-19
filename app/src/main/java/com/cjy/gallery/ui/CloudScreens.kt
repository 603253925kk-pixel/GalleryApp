package com.cjy.gallery.ui

import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.cjy.gallery.data.BaiduClient
import com.cjy.gallery.data.CloudItem
import com.cjy.gallery.data.CloudProvider
import com.cjy.gallery.data.CloudStore
import com.cjy.gallery.data.DriveAuth
import com.cjy.gallery.data.DriveBackup
import com.cjy.gallery.data.DriveClient
import com.google.android.gms.auth.api.identity.Identity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CloudTab() {
    val context = LocalContext.current
    var baiduConnected by remember { mutableStateOf(CloudStore.baiduConnected(context)) }
    var driveConnected by remember { mutableStateOf(CloudStore.driveConnected(context)) }
    var browsing by remember { mutableStateOf<CloudProvider?>(null) }
    var showPhotos by remember { mutableStateOf(false) }

    if (browsing != null) {
        androidx.activity.compose.BackHandler { browsing = null }
        CloudBrowser(
            provider = browsing!!,
            onExit = { browsing = null }
        )
        return
    }

    // Build-39 crash fix: PhotosScreen owns a fillMaxSize verticalScroll
    // column, so it must be hosted OUTSIDE this tab's scroll column.
    // Composing it inside the scrollable column measured its inner
    // scrollable with infinite height and crashed on open
    // ("Vertically scrollable component was measured with an infinity
    // maximum height constraints", 2026-12-15).
    if (showPhotos) {
        androidx.activity.compose.BackHandler { showPhotos = false }
        PhotosScreen(
            onClose = { showPhotos = false },
            onImported = { /* grid reloads on next scan */ }
        )
        return
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("云盘", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground)
        Text(
            "连接后可以浏览云盘里的照片视频，也可以把手机里的照片备份上去。不连接也不影响本地相册。",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall
        )

        // Drive first: its connect button must be visible immediately,
        // not buried under Baidu's setup form.
        DriveConnectCard(
            connected = driveConnected,
            onConnectedChange = { driveConnected = it },
            onBrowse = { browsing = CloudProvider.DRIVE }
        )
        BaiduConnectCard(
            connected = baiduConnected,
            onConnectedChange = { baiduConnected = it },
            onBrowse = { browsing = CloudProvider.BAIDU }
        )
        PhotosConnectCard(onOpen = { showPhotos = true })
    }
}

@Composable
private fun BaiduConnectCard(
    connected: Boolean,
    onConnectedChange: (Boolean) -> Unit,
    onBrowse: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var clientId by remember { mutableStateOf(CloudStore.baiduClientId(context)) }
    var clientSecret by remember { mutableStateOf(CloudStore.baiduClientSecret(context)) }
    var authCode by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    // Collapsed by default: the setup form only expands on tap so it
    // never pushes other providers' connect buttons off-screen.
    var expanded by remember { mutableStateOf(false) }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(24.dp)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Cloud, contentDescription = null, tint = Color(0xFF4FC3F7))
                Spacer(Modifier.size(8.dp))
                Text("百度网盘", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier.size(8.dp).clip(CircleShape).background(
                        if (connected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                )
                Spacer(Modifier.size(6.dp))
                Text(
                    if (connected) "已连接" else "未连接",
                    color = if (connected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            if (connected) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onBrowse) { Text("浏览云盘") }
                    OutlinedButton(onClick = {
                        CloudStore.clearBaiduTokens(context)
                        onConnectedChange(false)
                    }) { Text("断开") }
                }
            } else if (!expanded) {
                Text(
                    "连接需要先在百度开放平台免费注册一个应用，拿到 Client ID 和 Secret 后填进来。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium
                )
                Button(onClick = { expanded = true }) { Text("连接百度网盘") }
            } else {
                Text(
                    "第一次用需要先去百度开放平台注册一个应用（免费）：打开 openapi.baidu.com → " +
                        "登录 → 创建应用（类型选「移动应用」或「网站应用」）→ 拿到 API Key（Client ID）" +
                        "和 Secret Key，粘到下面两个框里。然后点「打开百度登录」，在百度页面登录后会显示一串授权码，粘回来点「连接」。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium
                )
                OutlinedTextField(
                    value = clientId, onValueChange = { clientId = it },
                    label = { Text("Client ID (API Key)") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = clientSecret, onValueChange = { clientSecret = it },
                    label = { Text("Client Secret (Secret Key)") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            CloudStore.saveBaiduApp(context, clientId, clientSecret)
                            val url = BaiduClient.authorizeUrl(clientId)
                            runCatching {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                )
                            }
                        },
                        enabled = clientId.isNotBlank()
                    ) { Text("打开百度登录") }
                    OutlinedButton(onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(
                                    Intent.ACTION_VIEW,
                                    Uri.parse("https://openapi.baidu.com")
                                )
                            )
                        }
                    }) { Text("注册应用") }
                }
                OutlinedTextField(
                    value = authCode, onValueChange = { authCode = it },
                    label = { Text("百度页面显示的授权码") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        CloudStore.saveBaiduApp(context, clientId, clientSecret)
                        busy = true
                        scope.launch {
                            val result = BaiduClient.exchangeCode(context, authCode)
                            busy = false
                            if (result.isSuccess) {
                                onConnectedChange(true)
                                Toast.makeText(context, "百度网盘已连接", Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(
                                    context,
                                    "连接失败：${com.cjy.gallery.data.GoogleApiErrors.friendly(result.exceptionOrNull())}",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    },
                    enabled = !busy && authCode.isNotBlank() && clientId.isNotBlank()
                ) { Text(if (busy) "连接中…" else "连接") }
                TextButton(onClick = { expanded = false }) { Text("收起") }
            }
        }
    }
}

@Composable
private fun PhotosConnectCard(onOpen: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(24.dp)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.PhotoLibrary, contentDescription = null, tint = Color(0xFF81D4FA))
                Spacer(Modifier.size(8.dp))
                Text("Google 相册", style = MaterialTheme.typography.titleMedium)
            }
            Text(
                "从 Google 相册里挑选照片视频导入到本机，也可以把本机照片备份到 Google 相册。" +
                    "Google 不允许第三方 App 直接同步整个相册库，所以是「挑选导入」的方式。",
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium
            )
            Button(onClick = onOpen) { Text("打开 Google 相册") }
        }
    }
}

@Composable
private fun DriveConnectCard(
    connected: Boolean,
    onConnectedChange: (Boolean) -> Unit,
    onBrowse: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var quota by remember { mutableStateOf<DriveClient.QuotaInfo?>(null) }
    var autoBackup by remember { mutableStateOf(CloudStore.driveAutoBackup(context)) }
    var wifiOnly by remember { mutableStateOf(CloudStore.driveBackupWifiOnly(context)) }
    var chargingOnly by remember {
        mutableStateOf(CloudStore.driveBackupChargingOnly(context))
    }
    var cacheBytes by remember { mutableLongStateOf(cloudCacheBytes(context)) }
    // H17: token present but unrefreshable — show a reconnect prompt
    // instead of a dead "已连接".
    var authExpired by remember { mutableStateOf(CloudStore.driveAuthExpired(context)) }
    var authError by remember { mutableStateOf<String?>(null) }
    // Account switch in flight: on success, toast the new account email
    // (fetched via quota) so the user can confirm the switch landed.
    var switching by remember { mutableStateOf(false) }
    val backupState by DriveBackup.state.collectAsState()

    // After a successful switch authorize, confirm with the new
    // account's email (quota also persists it via saveDriveAccount).
    fun finishSwitchToast() {
        scope.launch {
            val email = DriveClient.quota(context)
                .getOrNull()?.accountEmail?.takeIf { it.isNotEmpty() }
            switching = false
            Toast.makeText(
                context,
                if (email != null) "已切换到 $email" else "已切换账号",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    val authLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        busy = false
        if (result.resultCode != android.app.Activity.RESULT_OK) {
            switching = false
            authError = "你取消了授权（没有完成 Google 登录/同意）"
            return@rememberLauncherForActivityResult
        }
        try {
            val authResult = Identity.getAuthorizationClient(context)
                .getAuthorizationResultFromIntent(result.data)
            val token = authResult.accessToken
            if (!token.isNullOrEmpty() && DriveAuth.hasRequiredScopes(authResult)) {
                CloudStore.saveDriveToken(context, token, expiresInSec = 3300)
                authExpired = false
                onConnectedChange(true)
                DriveBackup.scheduleAutoBackup(context)
                if (switching) {
                    finishSwitchToast()
                } else {
                    Toast.makeText(context, "Google Drive 已连接", Toast.LENGTH_SHORT).show()
                }
            } else if (!token.isNullOrEmpty()) {
                // M22: granular consent granted only part of the scopes.
                authExpired = true
                authError = "授权不完整：只允许了部分权限。请重新连接，" +
                    "在 Google 页面把两个权限（查看文件、备份文件）都勾上。"
            } else {
                authError = "没有拿到授权令牌。\n" +
                    "已授权范围：${authResult.grantedScopes}\n" +
                    "请重试；如果一直这样，把这段错误复制给开发者。"
            }
        } catch (e: Exception) {
            authError = DriveAuth.describeError(e)
        }
    }

    fun startAuthorize(selectAccount: Boolean = false) {
        busy = true
        Identity.getAuthorizationClient(context)
            .authorize(DriveAuth.buildRequest(selectAccount))
            .addOnSuccessListener { authResult ->
                if (authResult.hasResolution()) {
                    val pending = authResult.pendingIntent
                    if (pending != null) {
                        authLauncher.launch(
                            IntentSenderRequest.Builder(pending.intentSender).build()
                        )
                    } else {
                        busy = false
                        authError = "Google 需要你确认授权，但没有给出确认页面。" +
                            "\n请重试；如果一直这样，把这段错误复制给开发者。"
                    }
                } else {
                    busy = false
                    val token = authResult.accessToken
                    if (!token.isNullOrEmpty() && DriveAuth.hasRequiredScopes(authResult)) {
                        CloudStore.saveDriveToken(context, token, expiresInSec = 3300)
                        authExpired = false
                        onConnectedChange(true)
                        DriveBackup.scheduleAutoBackup(context)
                        if (switching) finishSwitchToast()
                    } else if (!token.isNullOrEmpty()) {
                        authExpired = true
                        authError = "授权不完整：只允许了部分权限。请重新连接，" +
                            "在 Google 页面把两个权限（查看文件、备份文件）都勾上。"
                    } else {
                        authError = "没有拿到授权令牌。\n" +
                            "已授权范围：${authResult.grantedScopes}\n" +
                            "请重试；如果一直这样，把这段错误复制给开发者。"
                    }
                }
            }
            .addOnFailureListener { e ->
                busy = false
                switching = false
                authError = DriveAuth.describeError(e)
            }
    }

    /**
     * Shared account-switch flow for all three card states (connected /
     * expired / disconnected): revoke the GMS grant and local token,
     * then authorize with Prompt.SELECT_ACCOUNT so the chooser always
     * appears. Without the revoke, GMS pre-selects the old account on
     * the consent screen and there is no way to switch.
     */
    fun switchAccount() {
        busy = true
        switching = true
        scope.launch {
            DriveAuth.revokeAccess(context)
            authExpired = false
            onConnectedChange(false)
            startAuthorize(selectAccount = true)
        }
    }

    LaunchedEffect(connected) {
        if (connected) {
            // H17: do not swallow quota failures into a fake "connected"
            // state — an auth failure flips the card to expired.
            DriveClient.quota(context).fold(
                onSuccess = {
                    quota = it
                    authExpired = false
                },
                onFailure = {
                    authExpired = CloudStore.driveAuthExpired(context) ||
                        (it.message?.contains("登录已过期") == true)
                }
            )
        }
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(24.dp)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Cloud, contentDescription = null, tint = Color(0xFFFFD54F))
                Spacer(Modifier.size(8.dp))
                Text("Google Drive", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier.size(8.dp).clip(CircleShape).background(
                        when {
                            authExpired -> MaterialTheme.colorScheme.error
                            connected -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                )
                Spacer(Modifier.size(6.dp))
                Text(
                    when {
                        authExpired -> "登录已过期"
                        connected -> "已连接"
                        else -> "未连接"
                    },
                    color = when {
                        authExpired -> MaterialTheme.colorScheme.error
                        connected -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    style = MaterialTheme.typography.bodySmall
                )
            }
            if (authExpired && connected) {
                Text(
                    "Google 登录已过期或授权被撤销，云盘功能暂时不可用。",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.labelMedium
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { startAuthorize() }, enabled = !busy) {
                        Text("点此重新连接")
                    }
                    OutlinedButton(onClick = { switchAccount() }, enabled = !busy) {
                        Text("切换账号")
                    }
                }
            }
            if (connected) {
                val email = quota?.accountEmail?.takeIf { it.isNotEmpty() }
                    ?: CloudStore.driveAccountEmail(context)
                if (email.isNotEmpty()) {
                    Text("账号：$email", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                }
                quota?.let { q ->
                    if (q.limitBytes > 0) {
                        Text(
                            "云盘空间：已用 ${formatCloudBytes(q.usageBytes)} / " +
                                formatCloudBytes(q.limitBytes),
                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium
                        )
                        LinearProgressIndicator(
                            progress = {
                                (q.usageBytes.toFloat() / q.limitBytes).coerceIn(0f, 1f)
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onBrowse) { Text("浏览云盘") }
                    OutlinedButton(onClick = {
                        CloudStore.clearDriveToken(context)
                        onConnectedChange(false)
                        DriveBackup.scheduleAutoBackup(context)
                    }) { Text("断开") }
                    OutlinedButton(
                        onClick = { switchAccount() },
                        enabled = !busy
                    ) { Text("切换账号") }
                }

                Text("备份", style = MaterialTheme.typography.titleMedium)
                Text(
                    "把手机照片视频备份到云盘的「拉画相册备份」文件夹，已备份过的不重复传。" +
                        "大文件断了能接着传。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("自动备份", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = autoBackup,
                        onCheckedChange = {
                            autoBackup = it
                            CloudStore.setDriveAutoBackup(context, it)
                            DriveBackup.scheduleAutoBackup(context)
                        }
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("只在 WiFi 下备份", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = wifiOnly,
                        onCheckedChange = {
                            wifiOnly = it
                            CloudStore.setDriveBackupWifiOnly(context, it)
                            DriveBackup.scheduleAutoBackup(context)
                        }
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("只在充电时备份", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = chargingOnly,
                        onCheckedChange = {
                            chargingOnly = it
                            CloudStore.setDriveBackupChargingOnly(context, it)
                            DriveBackup.scheduleAutoBackup(context)
                        }
                    )
                }
                val lastBackup = CloudStore.driveLastBackupMs(context)
                if (lastBackup > 0) {
                    Text(
                        "上次备份：" + java.text.SimpleDateFormat(
                            "yyyy-MM-dd HH:mm", java.util.Locale.CHINA
                        ).format(java.util.Date(lastBackup)),
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium
                    )
                }
                if (backupState.running) {
                    Text(
                        "已备份 ${backupState.done} / 共 ${backupState.total}" +
                            if (backupState.currentName.isNotEmpty()) {
                                " · 正在备份：${backupState.currentName}"
                            } else "",
                        style = MaterialTheme.typography.labelMedium
                    )
                    LinearProgressIndicator(
                        progress = { backupState.fileProgress },
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    Button(
                        onClick = {
                            DriveBackup.enqueueManualBackup(context)
                            Toast.makeText(
                                context,
                                "备份已开始（手动备份不受 WiFi 限制）",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    ) { Text("立即备份全部照片视频") }
                    backupState.message?.let {
                        Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                    }
                    backupState.error?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "云盘缓存：${formatCloudBytes(cacheBytes)}",
                        Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    TextButton(onClick = {
                        scope.launch(Dispatchers.IO) {
                            clearCloudCache(context)
                            cacheBytes = cloudCacheBytes(context)
                        }
                    }) { Text("清理缓存") }
                }
            } else {
                Text(
                    "点下面按钮，用你的 Google 账号登录授权（在谷歌的页面上选账号、点允许，" +
                        "不需要在本应用里输入密码）。授权范围只有两个：只读你云盘里的照片视频" +
                        "（drive.readonly），和把备份传进本应用建的「拉画相册备份」文件夹" +
                        "（drive.file）。本应用改不了、删不了你云盘里的其他文件。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { startAuthorize() }, enabled = !busy) {
                        Text(if (busy) "授权中…" else "连接 Google Drive")
                    }
                    // Local token may be gone while the GMS grant still
                    // points at the old account — switch must stay
                    // reachable here too, not only when connected.
                    OutlinedButton(onClick = { switchAccount() }, enabled = !busy) {
                        Text("切换账号")
                    }
                }
            }
        }
    }

    authError?.let { err ->
        AlertDialog(
            onDismissRequest = { authError = null },
            title = { Text("连接失败") },
            text = {
                Text(
                    err,
                    modifier = Modifier
                        .heightIn(max = 300.dp)
                        .verticalScroll(rememberScrollState())
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val cm = context.getSystemService(
                        android.content.Context.CLIPBOARD_SERVICE
                    ) as android.content.ClipboardManager
                    cm.setPrimaryClip(
                        android.content.ClipData.newPlainText("drive-auth-error", err)
                    )
                    Toast.makeText(context, "错误信息已复制", Toast.LENGTH_SHORT).show()
                }) { Text("复制错误信息") }
            },
            dismissButton = {
                TextButton(onClick = { authError = null }) { Text("关闭") }
            }
        )
    }
}

private fun formatCloudBytes(bytes: Long): String = when {
    bytes >= 1_073_741_824L -> "%.1f GB".format(bytes / 1_073_741_824.0)
    bytes >= 1_048_576L -> "%.1f MB".format(bytes / 1_048_576.0)
    bytes >= 1024L -> "%.0f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}

/** Disk usage of cloud-related caches (Coil image cache + downloaded cloud videos). */
private fun cloudCacheBytes(context: android.content.Context): Long {
    fun dirSize(f: File): Long =
        if (!f.exists()) 0 else if (f.isFile) f.length()
        else f.listFiles()?.sumOf { dirSize(it) } ?: 0
    return dirSize(File(context.cacheDir, "image_cache")) +
        dirSize(File(context.cacheDir, "cloud_videos"))
}

private fun clearCloudCache(context: android.content.Context) {
    File(context.cacheDir, "image_cache").deleteRecursively()
    File(context.cacheDir, "cloud_videos").deleteRecursively()
    runCatching {
        coil.Coil.imageLoader(context).memoryCache?.clear()
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CloudBrowser(provider: CloudProvider, onExit: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Baidu: path stack; Drive: (id,name) stack
    var baiduPath by remember { mutableStateOf("/") }
    var driveStack by remember { mutableStateOf(listOf("root" to "我的云盘")) }
    var items by remember { mutableStateOf<List<CloudItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var loadingMore by remember { mutableStateOf(false) }
    // M24: first-page errors replace the screen; page-load errors only
    // show a footer retry and never wipe already-loaded items.
    var error by remember { mutableStateOf<String?>(null) }
    var pageError by remember { mutableStateOf<String?>(null) }
    // M24: generation counter — results from a stale folder/search are
    // discarded instead of being spliced into the current list.
    var loadGen by remember { mutableIntStateOf(0) }
    var viewerIndex by remember { mutableIntStateOf(-1) }
    var sort by remember { mutableStateOf(DriveClient.SortOrder.RECENT) }
    var searchQuery by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var nextPageToken by remember { mutableStateOf<String?>(null) }
    var reloadTick by remember { mutableIntStateOf(0) }

    suspend fun load(firstPage: Boolean) {
        val gen = if (firstPage) ++loadGen else loadGen
        if (firstPage) {
            loading = true
            nextPageToken = null
            error = null
            pageError = null
        } else {
            if (loadingMore) return
            loadingMore = true
            pageError = null
        }
        var pageToken = if (firstPage) null else nextPageToken
        // H11 safety net at the UI layer too: an empty page with a
        // nextPageToken keeps paging instead of showing "no media".
        var accumulated: List<CloudItem> = if (firstPage) emptyList() else items
        var pages = 0
        var failure: Throwable? = null
        do {
            val result: Result<DriveClient.FolderPage> = when (provider) {
                CloudProvider.BAIDU -> BaiduClient.listDir(context, baiduPath)
                    .map { DriveClient.FolderPage(it, null) }
                CloudProvider.DRIVE -> if (searching && searchQuery.isNotBlank()) {
                    DriveClient.search(context, searchQuery, sort, pageToken)
                } else {
                    DriveClient.listFolderPage(
                        context, driveStack.last().first, sort, pageToken
                    )
                }
            }
            if (gen != loadGen) return // stale load: discard (M24)
            result.fold(
                onSuccess = { page ->
                    accumulated = accumulated + page.items
                    pageToken = page.nextPageToken
                },
                onFailure = { failure = it }
            )
            pages++
        } while (failure == null && accumulated.isEmpty() &&
            pageToken != null && pages < 10)
        if (gen != loadGen) return
        if (failure != null) {
            if (firstPage && accumulated.isEmpty()) {
                error = failure!!.message
                items = emptyList()
                nextPageToken = null
            } else {
                pageError = failure!!.message
                items = accumulated
            }
        } else {
            items = accumulated
            nextPageToken = pageToken
        }
        loading = false
        loadingMore = false
    }

    LaunchedEffect(baiduPath, driveStack, sort, searching, reloadTick) { load(true) }

    val mediaItems = items.filter { !it.isFolder }

    if (viewerIndex >= 0) {
        androidx.activity.compose.BackHandler { viewerIndex = -1 }
        CloudViewer(
            provider = provider,
            items = mediaItems,
            startIndex = viewerIndex,
            onClose = { viewerIndex = -1 }
        )
        return
    }

    // System back: up one folder level, then exit the browser
    androidx.activity.compose.BackHandler {
        when (provider) {
            CloudProvider.BAIDU -> {
                if (baiduPath == "/") onExit()
                else baiduPath = baiduPath.trimEnd('/').substringBeforeLast('/', "")
                    .ifEmpty { "/" }
            }
            CloudProvider.DRIVE -> {
                if (searching) searching = false
                else if (driveStack.size <= 1) onExit()
                else driveStack = driveStack.dropLast(1)
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = {
                when (provider) {
                    CloudProvider.BAIDU -> {
                        if (baiduPath == "/") onExit()
                        else baiduPath = baiduPath.trimEnd('/').substringBeforeLast('/', "")
                            .ifEmpty { "/" }
                    }
                    CloudProvider.DRIVE -> {
                        if (searching) searching = false
                        else if (driveStack.size <= 1) onExit()
                        else driveStack = driveStack.dropLast(1)
                    }
                }
            }) {
                Icon(
                    Icons.Filled.ArrowBack, contentDescription = "返回",
                    tint = MaterialTheme.colorScheme.onBackground
                )
            }
            Text(
                when (provider) {
                    CloudProvider.BAIDU -> "百度网盘 $baiduPath"
                    CloudProvider.DRIVE ->
                        if (searching) "搜索结果" else driveStack.last().second
                },
                color = MaterialTheme.colorScheme.onBackground,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f)
            )
            if (provider == CloudProvider.DRIVE) {
                var sortMenuOpen by remember { mutableStateOf(false) }
                Box {
                    TextButton(onClick = { sortMenuOpen = true }) {
                        Text("排序：${sort.label}", color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.labelMedium)
                    }
                    DropdownMenu(
                        expanded = sortMenuOpen,
                        onDismissRequest = { sortMenuOpen = false }
                    ) {
                        DriveClient.SortOrder.entries.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(option.label) },
                                onClick = {
                                    sort = option
                                    sortMenuOpen = false
                                }
                            )
                        }
                    }
                }
            }
        }

        if (provider == CloudProvider.DRIVE) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    label = { Text("按名字搜索整个云盘") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = { searching = true; reloadTick++ },
                    enabled = searchQuery.isNotBlank()
                ) { Text("搜索") }
                if (searching) {
                    OutlinedButton(onClick = { searching = false }) { Text("回文件夹") }
                }
            }
        }

        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                LoadingIndicator()
            }
            error != null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        "加载失败：$error",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = { reloadTick++ }) { Text("重试") }
                }
            }
            items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (nextPageToken != null) {
                    LoadingIndicator()
                } else {
                    EmptyState(
                        icon = Icons.Filled.FolderOpen,
                        title = "文件夹是空的",
                        description = "这个文件夹里没有照片或视频，换个文件夹看看"
                    )
                }
            }
            else -> {
                val gridState = androidx.compose.foundation.lazy.grid
                    .rememberLazyGridState()
                LaunchedEffect(gridState) {
                    androidx.compose.runtime.snapshotFlow {
                        gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                    }.collect { lastVisible ->
                        if (nextPageToken != null && !loadingMore && pageError == null &&
                            lastVisible >= items.size - 12
                        ) {
                            load(false)
                        }
                    }
                }
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    state = gridState,
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    items(items, key = { it.id + it.path }) { item ->
                        CloudThumb(item) {
                            if (item.isFolder) {
                                when (provider) {
                                    CloudProvider.BAIDU -> baiduPath = item.path
                                    CloudProvider.DRIVE -> {
                                        searching = false
                                        driveStack = driveStack + (item.id to item.name)
                                    }
                                }
                            } else {
                                viewerIndex = mediaItems.indexOfFirst { it.id == item.id }
                            }
                        }
                    }
                    if (loadingMore) {
                        item {
                            Box(
                                Modifier.fillMaxWidth().padding(16.dp),
                                contentAlignment = Alignment.Center
                            ) { LoadingIndicator() }
                        }
                    }
                    // M24: page-load failure keeps the grid and offers a
                    // footer retry; a manual load-more covers lists too
                    // short to trigger the scroll threshold.
                    if (pageError != null) {
                        item {
                            Column(
                                Modifier.fillMaxWidth().padding(16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    "加载下一页失败：$pageError",
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.labelMedium
                                )
                                Spacer(Modifier.height(8.dp))
                                Button(onClick = { scope.launch { load(false) } }) {
                                    Text("重试加载")
                                }
                            }
                        }
                    } else if (nextPageToken != null && !loadingMore) {
                        item {
                            Box(
                                Modifier.fillMaxWidth().padding(16.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                OutlinedButton(onClick = { scope.launch { load(false) } }) {
                                    Text("加载更多")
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
private fun CloudThumb(item: CloudItem, onClick: () -> Unit) {
    Box(
        Modifier
            .aspectRatio(1f)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        if (item.isFolder) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    Icons.Filled.Folder, contentDescription = null,
                    tint = Color(0xFFFFD54F), modifier = Modifier.size(40.dp)
                )
                Text(item.name, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.labelSmall, maxLines = 2)
            }
        } else {
            if (item.thumbUrl != null) {
                AsyncImage(
                    model = item.thumbUrl,
                    contentDescription = item.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Text(item.name, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall, maxLines = 3)
            }
            if (item.isVideo) {
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.55f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Filled.PlayArrow, contentDescription = null,
                        tint = Color.White, modifier = Modifier.size(20.dp)
                    )
                }
            }
            // Size + date strip so cloud items are identifiable at a glance.
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .padding(horizontal = 4.dp, vertical = 2.dp)
            ) {
                Text(
                    buildString {
                        append(item.name)
                        if (item.sizeBytes > 0) append(" · ${formatCloudBytes(item.sizeBytes)}")
                    },
                    color = Color.White, style = MaterialTheme.typography.labelSmall, maxLines = 1
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CloudViewer(
    provider: CloudProvider,
    items: List<CloudItem>,
    startIndex: Int,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(initialPage = startIndex) { items.size }
    val current = items.getOrNull(pagerState.currentPage)
    var downloading by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
            val item = items[page]
            if (item.isVideo) {
                CloudVideoPage(provider, item, active = page == pagerState.currentPage)
            } else {
                CloudPhotoPage(provider, item)
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onClose) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "返回", tint = Color.White)
            }
            Text(
                buildString {
                    append(current?.name ?: "")
                    val c = current
                    if (c != null && c.sizeBytes > 0) {
                        append(" · ${formatCloudBytes(c.sizeBytes)}")
                    }
                    if (c != null && c.modifiedMs > 0) {
                        append(
                            " · " + java.text.SimpleDateFormat(
                                "yyyy-MM-dd", java.util.Locale.CHINA
                            ).format(java.util.Date(c.modifiedMs))
                        )
                    }
                },
                color = Color.White, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f)
            )
            if (current != null) {
                IconButton(
                    onClick = {
                        downloading = true
                        scope.launch {
                            val ok = downloadCloudItem(context, provider, current)
                            downloading = false
                            Toast.makeText(
                                context,
                                if (ok) "已下载到手机相册" else "下载失败",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    enabled = !downloading
                ) {
                    if (downloading) {
                        LoadingIndicator(modifier = Modifier.size(22.dp))
                    } else {
                        Icon(
                            Icons.Filled.Download, contentDescription = "下载到手机",
                            tint = Color.White
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CloudPhotoPage(provider: CloudProvider, item: CloudItem) {
    val context = LocalContext.current
    var url by remember(item.id) { mutableStateOf<String?>(item.thumbUrl) }
    var driveToken by remember(item.id) {
        mutableStateOf(CloudStore.driveAccessToken(context))
    }
    LaunchedEffect(item.id) {
        when (provider) {
            CloudProvider.BAIDU ->
                url = BaiduClient.downloadLink(context, item.id).getOrNull() ?: item.thumbUrl
            CloudProvider.DRIVE -> {
                // Full-resolution original via alt=media; Coil disk-caches it
                // (cache size/clear in the Drive card).
                val fresh = DriveAuth.ensureFreshToken(context)
                driveToken = CloudStore.driveAccessToken(context)
                if (!fresh) url = item.thumbUrl
            }
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (provider == CloudProvider.DRIVE && driveToken.isNotEmpty()) {
            AsyncImage(
                model = coil.request.ImageRequest.Builder(context)
                    .data(DriveClient.mediaUrl(item.id))
                    .addHeader("Authorization", "Bearer $driveToken")
                    .crossfade(true)
                    .build(),
                contentDescription = item.name,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
        } else if (url != null) {
            AsyncImage(
                model = url,
                contentDescription = item.name,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
private fun CloudVideoPage(provider: CloudProvider, item: CloudItem, active: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var playUrl by remember(item.id) { mutableStateOf<String?>(null) }
    var headers by remember(item.id) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var localFile by remember(item.id) { mutableStateOf<File?>(null) }
    var streamFailed by remember(item.id) { mutableStateOf(false) }
    var useMpv by remember(item.id) { mutableStateOf(false) }
    var downloading by remember(item.id) { mutableStateOf(false) }
    var downloadProgress by remember(item.id) { mutableStateOf(0f) }

    LaunchedEffect(item.id) {
        // H16: reuse a cached copy only when its size matches the cloud
        // item exactly; a truncated leftover is deleted, never played.
        val cached = File(context.cacheDir, "cloud_videos/${item.id}_${item.sizeBytes}")
        if (DriveClient.isCacheValid(cached, item.sizeBytes)) {
            localFile = cached
            return@LaunchedEffect
        }
        if (cached.exists()) cached.delete()
        when (provider) {
            CloudProvider.BAIDU -> {
                playUrl = BaiduClient.downloadLink(context, item.id).getOrNull()
                headers = mapOf("User-Agent" to "pan.baidu.com")
            }
            CloudProvider.DRIVE -> {
                // Drive alt=media supports HTTP Range, so ExoPlayer streams
                // and seeks directly; token expiry is refreshed on retry.
                if (DriveAuth.ensureFreshToken(context)) {
                    playUrl = DriveClient.mediaUrl(item.id)
                    headers = DriveClient.authHeaders(context)
                } else {
                    streamFailed = true
                }
            }
        }
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when {
            localFile != null && useMpv -> MpvPlayer(
                uri = Uri.fromFile(localFile),
                modifier = Modifier.fillMaxSize(),
                autoPlay = active,
                displayName = item.name,
                onPlaybackError = {
                    localFile?.delete()
                    localFile = null
                    streamFailed = true
                }
            )
            localFile != null -> VideoPlayer(
                uri = Uri.fromFile(localFile),
                modifier = Modifier.fillMaxSize(),
                autoPlay = active,
                cacheKey = "cloud-local-${item.id}",
                displayName = item.name,
                onUseFallbackEngine = { useMpv = true },
                onPlaybackError = {
                    // H16: a bad cache file deletes itself and falls
                    // back to streaming instead of black-screening
                    // on every open.
                    localFile?.delete()
                    localFile = null
                    streamFailed = true
                }
            )
            playUrl != null && !streamFailed && useMpv -> MpvPlayer(
                uri = Uri.parse(playUrl),
                modifier = Modifier.fillMaxSize(),
                autoPlay = active,
                headers = headers,
                displayName = item.name,
                onPlaybackError = { streamFailed = true }
            )
            playUrl != null && !streamFailed -> VideoPlayer(
                uri = Uri.parse(playUrl),
                modifier = Modifier.fillMaxSize(),
                autoPlay = active,
                headers = headers,
                cacheKey = "cloud-${item.id}-${item.sizeBytes}",
                displayName = item.name,
                // ExoPlayer can't handle it: try the mpv engine before
                // giving up to the download fallback.
                onUseFallbackEngine = { useMpv = true },
                onPlaybackError = { streamFailed = true }
            )
            streamFailed -> Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(24.dp)
            ) {
                Text(
                    "在线播放失败（网络或登录过期）。可以先把视频下载到手机缓存再播放。",
                    color = Color.White, style = MaterialTheme.typography.bodyMedium
                )
                if (downloading) {
                    LinearProgressIndicator(
                        progress = { downloadProgress },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "下载中 ${(downloadProgress * 100).toInt()}%",
                        color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelMedium
                    )
                } else {
                    Button(onClick = {
                        downloading = true
                        scope.launch {
                            val dest = File(
                                context.cacheDir,
                                "cloud_videos/${item.id}_${item.sizeBytes}"
                            )
                            val r = when (provider) {
                                CloudProvider.DRIVE -> DriveClient.downloadToFile(
                                    context, item.id, dest,
                                    expectedSize = item.sizeBytes
                                ) { downloadProgress = it }
                                CloudProvider.BAIDU -> {
                                    val link = BaiduClient.downloadLink(context, item.id)
                                        .getOrNull()
                                    if (link == null) {
                                        Result.failure(Exception("获取下载链接失败"))
                                    } else {
                                        downloadUrlToFile(link, dest, item.sizeBytes) {
                                            downloadProgress = it
                                        }
                                    }
                                }
                            }
                            downloading = false
                            r.fold(
                                onSuccess = { localFile = it },
                                onFailure = {
                                    Toast.makeText(
                                        context, "下载失败：${com.cjy.gallery.data.GoogleApiErrors.friendly(it)}",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            )
                        }
                    }) { Text("下载后播放") }
                    OutlinedButton(onClick = {
                        streamFailed = false
                        playUrl = null
                        scope.launch {
                            // L14: retry must branch by provider — Baidu
                            // items re-fetch a Baidu link, not a Drive URL.
                            when (provider) {
                                CloudProvider.BAIDU -> {
                                    playUrl = BaiduClient.downloadLink(context, item.id)
                                        .getOrNull()
                                    headers = mapOf("User-Agent" to "pan.baidu.com")
                                    if (playUrl == null) streamFailed = true
                                }
                                CloudProvider.DRIVE -> {
                                    DriveAuth.refreshToken(context)
                                    playUrl = DriveClient.mediaUrl(item.id)
                                    headers = DriveClient.authHeaders(context)
                                }
                            }
                        }
                    }) { Text("重新在线播放") }
                }
            }
            else -> Text("正在获取播放链接…", color = Color.White.copy(alpha = 0.7f))
        }
    }
}

private suspend fun downloadUrlToFile(
    url: String,
    dest: File,
    expectedSize: Long = -1,
    onProgress: (Float) -> Unit
): Result<File> = withContext(Dispatchers.IO) {
    // H16: download to .tmp, verify length, then rename.
    val tmp = File(dest.absolutePath + ".tmp")
    try {
        val http = OkHttpClient.Builder()
            .connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(300, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        http.newCall(
            Request.Builder().url(url).header("User-Agent", "pan.baidu.com").build()
        ).execute().use { resp ->
            if (!resp.isSuccessful) throw Exception("下载失败 ${resp.code}")
            val body = resp.body ?: throw Exception("返回空内容")
            val total = when {
                expectedSize > 0 -> expectedSize
                body.contentLength() > 0 -> body.contentLength()
                else -> -1L
            }
            var done = 0L
            dest.parentFile?.mkdirs()
            java.io.FileOutputStream(tmp).use { out ->
                body.byteStream().use { input ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val r = input.read(buf)
                        if (r < 0) break
                        out.write(buf, 0, r)
                        done += r
                        if (total > 0) onProgress(done.toFloat() / total)
                    }
                }
                out.fd.sync()
            }
            if (total > 0 && done != total) {
                throw Exception("下载不完整（$done/$total 字节）")
            }
        }
        if (dest.exists()) dest.delete()
        if (!tmp.renameTo(dest)) {
            tmp.copyTo(dest, overwrite = true)
            tmp.delete()
        }
        Result.success(dest)
    } catch (e: CancellationException) {
        tmp.delete()
        throw e
    } catch (e: Exception) {
        tmp.delete()
        Result.failure(e)
    }
}

/** Downloads a cloud item into the device gallery (Pictures/Movies 拉画相册）. */
suspend fun downloadCloudItem(
    context: android.content.Context,
    provider: CloudProvider,
    item: CloudItem
): Boolean = withContext(Dispatchers.IO) {
    // H15: download to a verified temp file first (Drive goes through
    // executeAuthed with 401 refresh+retry), then copy into MediaStore.
    // The pending MediaStore row is deleted on any failure so no orphan
    // rows accumulate.
    val tempDir = File(context.cacheDir, "cloud_download_tmp/${System.nanoTime()}")
    tempDir.mkdirs()
    val temp = File(tempDir, item.name.replace('/', '_').ifEmpty { "download" })
    var insertedUri: Uri? = null
    var success = false
    try {
        val downloaded = when (provider) {
            CloudProvider.BAIDU -> {
                val link = BaiduClient.downloadLink(context, item.id).getOrNull()
                    ?: return@withContext false
                downloadUrlToFile(link, temp, item.sizeBytes) {}
            }
            CloudProvider.DRIVE -> DriveClient.downloadToFile(
                context, item.id, temp, expectedSize = item.sizeBytes
            )
        }
        if (downloaded.isFailure) return@withContext false

        val mime = item.mimeType.ifEmpty {
            if (item.isVideo) "video/mp4" else "image/jpeg"
        }
        val collection = if (item.isVideo) {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, item.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            if (Build.VERSION.SDK_INT >= 29) {
                put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    if (item.isVideo) "Movies/拉画相册" else "Pictures/拉画相册"
                )
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }
        val uri = context.contentResolver.insert(collection, values)
            ?: return@withContext false
        insertedUri = uri
        val copied = context.contentResolver.openOutputStream(uri)?.use { out ->
            temp.inputStream().use { it.copyTo(out) }
        } ?: return@withContext false
        if (item.sizeBytes > 0 && copied != item.sizeBytes) {
            return@withContext false
        }
        if (Build.VERSION.SDK_INT >= 29) {
            val done = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            context.contentResolver.update(uri, done, null, null)
        }
        success = true
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    } finally {
        if (!success) {
            insertedUri?.let { runCatching { context.contentResolver.delete(it, null, null) } }
        }
        tempDir.deleteRecursively()
    }
}

/** Copies a local MediaStore item to a temp file for upload. */
fun copyToTempFile(context: android.content.Context, uri: Uri, name: String): File? {
    // M12: unique subdirectory per copy (original name preserved inside)
    // so concurrent uploads never share a temp path.
    val safeName = name.replace('/', '_').replace('\\', '_').ifEmpty { "media" }
    val dir = File(context.cacheDir, "backup_tmp/${System.nanoTime()}")
    return try {
        dir.mkdirs()
        val file = File(dir, safeName)
        context.contentResolver.openInputStream(uri)?.use { input ->
            file.outputStream().use { input.copyTo(it) }
        } ?: run {
            dir.deleteRecursively()
            return null
        }
        file
    } catch (e: CancellationException) {
        dir.deleteRecursively()
        throw e
    } catch (e: Exception) {
        dir.deleteRecursively()
        null
    }
}

private fun md5Of(file: File): String {
    val digest = java.security.MessageDigest.getInstance("MD5")
    file.inputStream().use { input ->
        val buf = ByteArray(64 * 1024)
        while (true) {
            val r = input.read(buf)
            if (r < 0) break
            digest.update(buf, 0, r)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

/** Backup a local item to the chosen cloud. Returns error message or null on success. */
suspend fun backupToCloud(
    context: android.content.Context,
    provider: CloudProvider,
    item: com.cjy.gallery.data.MediaItem,
    onProgress: (Float) -> Unit = {}
): String? = withContext(Dispatchers.IO) {
    val temp = copyToTempFile(context, item.uri, item.name)
        ?: return@withContext "读取文件失败"
    try {
        when (provider) {
            CloudProvider.BAIDU -> {
                val appDir = "/apps/拉画相册/backup"
                val r = BaiduClient.uploadFile(context, temp, appDir, onProgress)
                r.exceptionOrNull()?.message
            }
            CloudProvider.DRIVE -> {
                val folder = DriveClient.ensureBackupFolder(context)
                val folderId = folder.getOrNull()
                    ?: return@withContext folder.exceptionOrNull()?.let { com.cjy.gallery.data.GoogleApiErrors.friendly(it) } ?: "创建备份文件夹失败"
                val index = DriveClient.backupIndex(context, folderId).getOrNull()
                // H12/M12: dedupe by name+size+MD5 across all entries
                // with this name (plus legacy "backup_$name" leftovers).
                val candidates = index?.get(item.name).orEmpty() +
                    index?.get("backup_${item.name}").orEmpty()
                val sizeMatches = candidates.filter { it.sizeBytes == temp.length() }
                if (sizeMatches.isNotEmpty()) {
                    val md5 = md5Of(temp)
                    if (sizeMatches.any {
                            it.md5.isEmpty() || it.md5.equals(md5, ignoreCase = true)
                        }
                    ) {
                        return@withContext null // already backed up
                    }
                }
                val mime = android.webkit.MimeTypeMap.getSingleton()
                    .getMimeTypeFromExtension(
                        item.name.substringAfterLast('.', "").lowercase()
                    ) ?: if (item.isVideo) "video/mp4" else "image/jpeg"
                val r = DriveClient.uploadFile(
                    context, temp, folderId, mime,
                    displayName = item.name, onProgress = onProgress
                )
                r.exceptionOrNull()?.let {
                    com.cjy.gallery.data.GoogleApiErrors.friendly(it)
                }
            }
        }
    } finally {
        temp.parentFile?.deleteRecursively() ?: temp.delete()
    }
}
