package com.dbas.soundflow.ui

import androidx.activity.compose.BackHandler
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import org.json.JSONObject
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddLink
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.Tab
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.asImageBitmap
import com.dbas.soundflow.AppViewModel
import com.dbas.soundflow.data.*
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Download
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.horizontalScroll

@Composable
fun PlaylistScreen(vm: AppViewModel) {
    val playlists by vm.playlists.collectAsState()
    var link by remember { mutableStateOf("") }
    var expanded by remember { mutableStateOf(setOf<String>()) }
    var management by rememberSaveable { mutableStateOf(false) }

    var editing by remember { mutableStateOf<Playlist?>(null) }
    var create by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<Playlist?>(null) }
    var clearAll by remember { mutableStateOf(false) }
    if (editing != null || create) AdaptiveAlertDialog(onDismissRequest = { editing = null; create = false },
        title = { Text(if (create) "新建歌单" else "重命名歌单") },
        text = { OutlinedTextField(name, { name = it.take(40) }, colors = webInputColors(), singleLine = true, label = { Text("歌单名称") }) },
        confirmButton = { SoftButton(onClick = {
            if (create) vm.createPlaylist(name) else editing?.let { vm.renamePlaylist(it.stableKey, name) }
            editing = null; create = false
        }, enabled = name.isNotBlank() && playlists.none { it.sourceKey.isBlank() && it.name == name.trim() && it.stableKey != editing?.stableKey }) { Text("保存") } },
        dismissButton = { SoftButton(onClick = { editing = null; create = false }) { Text("取消") } })
    if (clearAll || deleteTarget != null) AdaptiveAlertDialog(onDismissRequest = { clearAll = false; deleteTarget = null },
        title = { Text(if (clearAll) "清空本机全部歌单？" else "删除《${deleteTarget?.name}》？") },
        text = { Text("仅移除本机歌单，保留平台登录和服务端快照。建议先导出备份。") },
        confirmButton = { SoftButton(onClick = {
            if (clearAll) vm.clearPlaylists() else deleteTarget?.let { vm.deletePlaylist(it.stableKey) }
            clearAll = false; deleteTarget = null
        }) { Text("确认删除") } }, dismissButton = { SoftButton(onClick = { clearAll = false; deleteTarget = null }) { Text("取消") } })

    if (management) {
        BackHandler { management = false }
        PlaylistManagement(vm, link, { link = it }, { management = false })
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { SectionTitle("我的歌单（${playlists.size}）") }
                DownloadsButton(vm)
                ThemeButton(vm)
            }
            var sortMenu by remember { mutableStateOf(false) }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SoftButton(onClick = { management = true }) { Text("导入与管理") }
                if (playlists.isNotEmpty()) {
                    SoftButton(onClick = { name = ""; create = true }) { Text("新建歌单") }
                    Box {
                        SoftButton(onClick = { sortMenu = true }) { Text(vm.playlistSort.label) }
                        AdaptiveDropdownMenu(sortMenu, { sortMenu = false }) {
                            PlaylistSort.entries.forEach { mode -> DropdownMenuItem(text = { Text(mode.label) }, onClick = { vm.setSort(mode); sortMenu = false }) }
                        }
                    }
                    SoftButton(onClick = { clearAll = true }, enabled = playlists.isNotEmpty()) { Text("清空全部") }
                    BatchDownloadButton(vm, "我的全部歌单", playlists.flatMap { it.tracks })
                }
            }
        }
        if (playlists.isEmpty()) {
            item {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            "还没有歌单，请打开上方的导入与管理添加歌单",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
        items(sortedPlaylists(playlists, vm.playlistSort), key = { it.stableKey }) { playlist ->
            PlaylistCard(
                playlist = playlist,
                expanded = expanded.contains(playlist.stableKey),
                onToggle = {
                    expanded = if (expanded.contains(playlist.stableKey)) expanded - playlist.stableKey
                    else expanded + playlist.stableKey
                },
                onPlay = { vm.playFromPlaylist(playlist, 0) },
                onPlayIndex = { vm.playFromPlaylist(playlist, it) },
                onDelete = { deleteTarget = playlist },
                onRename = { editing = playlist; name = playlist.name },
                onFavorite = { vm.favoriteTarget = it },
                onRetry = { vm.retryPlaylistImport(playlist) },
                downloadEnabled = vm.allowDownloads,
                onDownload = { vm.requestPlaylistDownload(playlist) },
                onDownloadTrack = { vm.requestDownload(it.songName, listOf(it)) }
            )
        }
    }
}

/** 内容页与管理页分开，已有歌单无需经过账号和导入表单。 */
@Composable
private fun PlaylistManagement(vm: AppViewModel, link: String, onLink: (String) -> Unit, onBack: () -> Unit) {
    val parseResult by vm.parseResult.collectAsState()
    val parseLoading by vm.parseLoading.collectAsState()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { SectionTitle("导入与管理") }
                SoftButton(onClick = onBack) { Text("返回我的歌单") }
            }
        }
        item { PlatformAccountCard(vm) }
        item { SyncImportCard(vm) }
        item { BackupCard(vm) }
        item { ImportCard(vm, link, onLink) }

        // 解析结果预览
        if (parseLoading) {
            item {
                Card(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.padding(20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("正在解析歌单…", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        parseResult?.let { result ->
            item {
                Card(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        if (result.error != null) {
                            Text(
                                result.error,
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        } else {
                            Text(result.title, style = MaterialTheme.typography.titleMedium)
                            Text(
                                "${result.sourceLabel} · ${result.tracks.size} 首",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(12.dp))
                            Row(Modifier.horizontalScroll(rememberScrollState())) {
                                BatchDownloadButton(vm, result.title, result.tracks)
                                SoftButton(
                                    onClick = { vm.saveParsedPlaylist() }) {
                                    Icon(Icons.Rounded.Save, null, Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("保存歌单")
                                }
                                Spacer(Modifier.width(12.dp))
                                SoftButton(onClick = { vm.clearParseResult() }) { Text("取消") }
                            }
                        }
                    }
                }
            }
        }

    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun PlatformAccountCard(vm: AppViewModel) {
    val state by vm.accountUi.collectAsState()
    val context = LocalContext.current
    LaunchedEffect(Unit) { vm.loadPlatformAccounts(force = true) }
    val selectedIndex = state.platforms.indexOfFirst { it.id == state.selectedPlatform }.coerceAtLeast(0)
    val platform = state.platforms.getOrNull(selectedIndex)
    val qr = state.qr
    val bitmap = remember(qr?.image) {
        val image = qr?.image ?: return@remember null
        runCatching {
            val encoded = image.substringAfter("base64,", image)
            val bytes = Base64.decode(encoded, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }.getOrNull()
    }

    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("平台账号同步", style = MaterialTheme.typography.titleMedium)
                    Text("登录后选择自建、收藏和喜欢的歌单同步到本机", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                SoftIconButton(onClick = { vm.loadPlatformAccounts(force = true) }, enabled = !state.loading) {
                    Icon(Icons.Rounded.Sync, contentDescription = "刷新平台状态")
                }
            }
            when {
                state.loading && !state.loaded -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp)); Text("正在连接账号服务…", style = MaterialTheme.typography.bodySmall)
                }
                !state.loaded -> Text(state.message ?: "账号服务暂时不可用", color = MaterialTheme.colorScheme.error)
                else -> {
                    ScrollableTabRow(selectedTabIndex = selectedIndex, edgePadding = 0.dp) {
                        state.platforms.forEachIndexed { index, item ->
                            Tab(selected = index == selectedIndex, onClick = { vm.selectAccountPlatform(item.id) },
                                text = { Text(platformShortName(item.id, item.label), maxLines = 1) })
                        }
                    }
                    platform?.let { current ->
                        if (current.profile == null) {
                            Text("尚未连接${current.label}账号", style = MaterialTheme.typography.bodyMedium)
                            SoftButton(onClick = { vm.connectPlatformAccount(current.id) }, enabled = !state.loading && !state.syncing,
                                modifier = Modifier.fillMaxWidth()) {
                                Text("扫码登录 ${platformShortName(current.id, current.label)}")
                            }
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("已连接：${current.profile.name}", modifier = Modifier.weight(1f), maxLines = 1,
                                    overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                SoftButton(onClick = { vm.refreshPlatformCatalog(current.id) }, enabled = !state.syncing) { Text("刷新") }
                                SoftButton(onClick = { vm.logoutPlatformAccount(current.id) }, enabled = !state.syncing) { Text("退出") }
                            }
                        }
                        if (qr != null && state.qrPlatform == current.id) {
                            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                                if (bitmap != null) Image(bitmap.asImageBitmap(), "${current.label}登录二维码", Modifier.size(220.dp))
                                else Text("二维码暂时无法显示，请重新申请", color = MaterialTheme.colorScheme.error)
                                if (bitmap != null) SaveQrButton(bitmap, vm::notify)
                                Text(qr.hint, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    nativeAuthorizationIntent(current.id, qr.appAuthorizeUrl)?.let { intent ->
                                        SoftButton(onClick = {
                                            runCatching { context.startActivity(intent) }.onFailure {
                                                android.widget.Toast.makeText(context, "无法打开平台 App，请确认已安装对应应用后重试", android.widget.Toast.LENGTH_LONG).show()
                                            }
                                        }) {
                                            Text(nativeAuthorizationLabel(current.id))
                                        }
                                    }
                                    SoftButton(onClick = { vm.cancelPlatformLogin() }) { Text("取消登录") }
                                }
                                if (current.id == "netease") Text("可保存二维码后在网易云 App 扫一扫中选图，或由另一台设备扫码。",
                                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (current.profile != null && current.catalog.isNotEmpty()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                SoftButton(onClick = { vm.selectAllAccountPlaylists(true) }, enabled = !state.syncing) { Text("全选") }
                                SoftButton(onClick = { vm.selectAllAccountPlaylists(false) }, enabled = !state.syncing) { Text("清空") }
                                Spacer(Modifier.weight(1f))
                                Text("已选 ${state.selectedPlaylistIds.size}/${current.catalog.size}", style = MaterialTheme.typography.labelSmall)
                            }
                            Column(Modifier.height(220.dp).verticalScroll(rememberScrollState())) {
                                listOf("liked" to "我喜欢", "owned" to "自建", "collected" to "收藏").forEach { (kind, label) ->
                                    val entries = current.catalog.filter { it.kind == kind }
                                    if (entries.isNotEmpty()) {
                                        Text("${label} · ${entries.size}", style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 8.dp, top = 6.dp))
                                        entries.forEach { playlist ->
                                            Row(Modifier.fillMaxWidth().clickable(enabled = !state.syncing) {
                                                vm.toggleAccountPlaylist(playlist.id, playlist.id !in state.selectedPlaylistIds)
                                            }, verticalAlignment = Alignment.CenterVertically) {
                                                Checkbox(playlist.id in state.selectedPlaylistIds,
                                                    onCheckedChange = { vm.toggleAccountPlaylist(playlist.id, it) }, enabled = !state.syncing)
                                                Text(playlist.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                                    style = MaterialTheme.typography.bodySmall)
                                                playlist.count?.let { Text("${it} 首", style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                            }
                                        }
                                    }
                                }
                            }
                            SoftButton(onClick = { vm.syncAccountPlaylists(current.id) },
                                enabled = !state.syncing && state.selectedPlaylistIds.isNotEmpty(),
                                modifier = Modifier.fillMaxWidth().height(48.dp)) {
                                if (state.syncing) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp)); Text(if (state.syncing) "正在同步…" else "同步所选歌单")
                            }
                            if (vm.allowDownloads) SoftButton(onClick = { vm.downloadAccountPlaylists(current.id) },
                                enabled = !state.syncing && state.selectedPlaylistIds.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                                Text("同步并下载所选歌单")
                            }
                        }
                    }
                    if (state.loaded && !state.syncing) {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SoftButton(onClick = { vm.refreshSyncedPlaylists(state.selectedPlatform) }, enabled = !state.loading) { Text("刷新已同步") }
                            SoftButton(onClick = vm::restoreAccountSnapshot, enabled = !state.loading) { Text("恢复服务端快照") }
                        }
                    }
                    if (state.syncing) SoftButton(onClick = { vm.cancelAccountSync() }, modifier = Modifier.align(Alignment.End)) { Text("取消同步") }
                }
            }
            state.message?.let { Text(it, style = MaterialTheme.typography.bodySmall,
                color = if (it.contains("失败") || it.contains("过期")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) }
        }
    }
}

private fun platformShortName(id: String, label: String) = when (id) {
    "netease" -> "网易云"
    "qq" -> "QQ音乐"
    "kugou" -> "酷狗"
    "qishui" -> "汽水"
    else -> label
}

private fun nativeAuthorizationLabel(platform: String) = when (platform) {
    "qq" -> "打开 QQ 音乐确认"
    "kugou" -> "打开酷狗确认"
    "qishui" -> "打开抖音确认汽水授权"
    else -> "打开平台 App"
}

private fun nativeAuthorizationIntent(platform: String, value: String?): Intent? {
    if (value.isNullOrBlank()) return null
    return runCatching {
        val uri = Uri.parse(value)
        val target = when (platform) {
            "qq" -> {
                require(uri.scheme == "https" && uri.host == "y.qq.com" && uri.path == "/m/client/qr_code_login/authorize.html")
                require(!uri.getQueryParameter("qrcode_id").isNullOrBlank() && uri.queryParameterNames == setOf("qrcode_id"))
                "qqmusic://qq.com/ui/openUrl?p=" + Uri.encode(JSONObject().put("url", value).put("_from_outside", "1").toString())
            }
            "kugou" -> {
                require(uri.scheme == "https" && uri.host == "h5.kugou.com" && uri.path == "/apps/loginQRCode/html/index.html")
                require(!uri.getQueryParameter("qrcode").isNullOrBlank() && uri.queryParameterNames == setOf("qrcode"))
                val payload = JSONObject().put("cmd", "303")
                    .put("jsonStr", JSONObject().put("url", value).put("title", "扫码结果"))
                    .put("type", 9).put("action", 0).toString()
                "kugou://start.weixin?" + Uri.encode(payload)
            }
            "qishui" -> {
                require(value.length <= 4096)
                require(uri.scheme == "aweme" && uri.encodedAuthority == "authorizedy" && uri.path.isNullOrEmpty() && uri.encodedFragment == null)
                val expected = setOf(
                    "certification_scope", "client_key", "not_skip_confirm", "openid",
                    "optional_scope_check", "optional_scope_uncheck", "qr_source_aid",
                    "scopes", "source", "token", "user_ticket"
                )
                val pairs = uri.encodedQuery.orEmpty().split('&')
                val names = pairs.map { Uri.decode(it.substringBefore('=')) }
                require(pairs.size == expected.size && names.toSet() == expected)
                require(uri.getQueryParameter("client_key") == "aw4bbxfujo741d09")
                require(uri.getQueryParameter("source") == "pc_auth")
                require(uri.getQueryParameter("not_skip_confirm") == "true" && uri.getQueryParameter("qr_source_aid") == "0")
                require(uri.getQueryParameter("scopes") == "user_info,luna.openapi.platform.interaction,luna.openapi.platform.me_tab,luna.commerce.openapi_platform.vip_info")
                val token = uri.getQueryParameter("token")
                require(!token.isNullOrBlank() && token.length <= 512 && token.none { it.isWhitespace() || it.code < 0x20 })
                require(listOf("certification_scope", "openid", "optional_scope_check", "optional_scope_uncheck", "user_ticket").all { uri.getQueryParameter(it) == "" })
                "intent://authorizedy?${uri.encodedQuery}#Intent;scheme=aweme;package=com.ss.android.ugc.aweme;end"
            }
            else -> return null
        }
        if (target.startsWith("intent://")) Intent.parseUri(target, Intent.URI_INTENT_SCHEME)
        else Intent(Intent.ACTION_VIEW, Uri.parse(target))
    }.getOrNull()
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp, start = 4.dp)
    )
}

@Composable
private fun SyncImportCard(vm: AppViewModel) {
    var showInput by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    var code by rememberSaveable { mutableStateOf("") }
    var useLink by rememberSaveable { mutableStateOf(false) }
    var legacyLink by rememberSaveable { mutableStateOf("") }
    val loading by vm.syncLoading.collectAsState()
    val status by vm.syncStatus.collectAsState()
    val input = if (useLink) legacyLink.trim() else code
    val valid = if (useLink) input.isNotBlank() else code.matches(Regex("[0-9]{6}"))
    val submit = { if (valid && !loading) vm.importSync(input) }

    Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurface
        )
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable(
                enabled = !loading,
                role = Role.Button,
                onClickLabel = if (showInput) "收起同步码输入" else "展开同步码输入"
            ) {
                focusManager.clearFocus()
                showInput = !showInput
            }.padding(20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Rounded.Sync, null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(10.dp))
            Text("同步码导入", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Icon(Icons.Rounded.ExpandMore, null, modifier = Modifier.rotate(if (showInput) 180f else 0f))
        }
        AnimatedVisibility(visible = showInput) {
            Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("在另一台设备生成同步码，或粘贴同步链接、SF1 码和 JSON 备份。", style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(colors = webInputColors(),
                    value = if (useLink) legacyLink else code,
                    onValueChange = { value ->
                        if (useLink) legacyLink = value else code = value.filter { it in '0'..'9' }.take(6)
                    },
                    enabled = !loading,
                    label = { Text(if (useLink) "同步链接 / SF1 / JSON" else "六位数字同步码") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = !useLink,
                    shape = RoundedCornerShape(14.dp),
                    textStyle = if (useLink) MaterialTheme.typography.bodyMedium else TextStyle(
                        fontFamily = FontFamily.Monospace, fontSize = 30.sp, letterSpacing = 8.sp, textAlign = TextAlign.Center
                    ),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (useLink) KeyboardType.Uri else KeyboardType.NumberPassword,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(onDone = { submit() })
                )
                SoftButton(onClick = { submit() }, enabled = valid && !loading,
                    modifier = Modifier.fillMaxWidth().height(48.dp)) {
                    if (loading) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("正在同步…")
                    } else Text("同步到手机")
                }
                status?.let {
                    Text(it.message, style = MaterialTheme.typography.bodyMedium,
                        color = if (it.success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                }
                SoftButton(onClick = { useLink = !useLink }, enabled = !loading) {
                    Text(if (useLink) "使用六位同步码" else "使用链接或离线码")
                }
                Text("同步码 15 分钟内有效 · 导入后自动保存在本机", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ImportCard(
    vm: AppViewModel,
    link: String,
    onLinkChange: (String) -> Unit
) {
    var customName by remember { mutableStateOf("") }
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(colors = webInputColors(), value = link, onValueChange = onLinkChange, modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("粘贴歌单分享链接") }, singleLine = true)
            OutlinedTextField(colors = webInputColors(), value = customName, onValueChange = { customName = it.take(40) }, modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("歌单名称（可选）") }, singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SoftButton(onClick = { vm.enqueuePlaylist(link, customName); onLinkChange(""); customName = "" }, enabled = link.isNotBlank()) { Text("后台导入") }
                SoftButton(onClick = { vm.parseAndPreview(link) }, enabled = link.isNotBlank()) { Text("预览") }
            }
            Text("可连续添加多个链接，进度显示在我的歌单中。", style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun PlaylistCard(
    playlist: Playlist,
    expanded: Boolean,
    onToggle: () -> Unit,
    onPlay: () -> Unit,
    onPlayIndex: (Int) -> Unit,
    onDelete: () -> Unit,
    onRename: () -> Unit,
    onFavorite: (Track) -> Unit,
    onRetry: () -> Unit,
    downloadEnabled: Boolean,
    onDownload: () -> Unit,
    onDownloadTrack: (Track) -> Unit
) {
    Card(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.animateContentSize()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .fillMaxWidth()
            ) {
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.LibraryMusic, null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(playlist.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (playlist.status == "parsing") "正在后台导入…"
                        else if (playlist.status == "error") com.dbas.soundflow.data.NetworkErrors.message(playlist.errorMsg.ifBlank { "导入失败，请重试" })
                        else if (playlist.sourceKey.isBlank()) "${playlist.tracks.size} 首"
                        else "${playlist.tracks.size} 首 · ${when (playlist.platform) {
                            "netease" -> "网易云"
                            "qq" -> "QQ 音乐"
                            "kugou" -> "酷狗音乐"
                            "qishui" -> "汽水音乐"
                            else -> playlist.platform.ifBlank { "音乐平台" }
                        }} · 平台镜像",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                SoftIconButton(onClick = onPlay, enabled = playlist.status == "ready" && playlist.tracks.isNotEmpty()) {
                    Icon(
                        Icons.Rounded.PlayArrow, "播放全部",
                        tint = androidx.compose.material3.LocalContentColor.current
                    )
                }
                var menu by remember { mutableStateOf(false) }
                Box {
                    SoftIconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "歌单操作") }
                    AdaptiveDropdownMenu(menu, { menu = false }) {
                        if (downloadEnabled && playlist.tracks.isNotEmpty()) DropdownMenuItem(text = { Text("批量下载") }, onClick = { menu = false; onDownload() })
                        if (playlist.status == "error" && playlist.url.isNotBlank()) DropdownMenuItem(text = { Text("重新导入") }, onClick = { menu = false; onRetry() })
                        if (playlist.sourceKey.isBlank()) DropdownMenuItem(text = { Text("重命名") }, onClick = { menu = false; onRename() })
                        DropdownMenuItem(text = { Text("删除歌单") }, onClick = { menu = false; onDelete() })
                    }
                }
                SoftIconButton(onClick = onToggle) {
                    Icon(
                        Icons.Rounded.ExpandMore, "展开",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            AnimatedVisibility(visible = expanded) {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()).padding(bottom = 8.dp)) {
                    HorizontalDivider(color = LocalWebColors.current.border.copy(alpha = .28f), thickness = .5.dp)
                    playlist.tracks.forEachIndexed { i, track ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                        ) {
                            Text(
                                "${i + 1}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.width(24.dp)
                            )
                            Column(Modifier.weight(1f)) {
                                Text(track.songName, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    track.singers,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (downloadEnabled) SoftIconButton(onClick = { onDownloadTrack(track) }) {
                                Icon(Icons.Rounded.Download, "下载《${track.songName}》", Modifier.size(18.dp))
                            }
                            SoftButton(onClick = { onFavorite(track) }) { Text("收藏") }
                            SoftIconButton(onClick = { onPlayIndex(i) }) {
                                Icon(
                                    Icons.Rounded.PlayArrow, "播放",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
