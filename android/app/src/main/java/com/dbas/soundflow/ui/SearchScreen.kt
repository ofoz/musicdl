package com.dbas.soundflow.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Checkbox
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.dbas.soundflow.AppViewModel
import com.dbas.soundflow.data.Api
import com.dbas.soundflow.data.Track

@Composable
fun SearchScreen(vm: AppViewModel) {
    val results by vm.searchResults.collectAsState()
    val state by vm.searchState.collectAsState()
    var keyword by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var sourceDialog by remember { mutableStateOf(false) }
    if (sourceDialog) AdaptiveAlertDialog(onDismissRequest = { sourceDialog = false },
        title = { Text("选择搜索音源") }, text = {
            Column(Modifier.height(320.dp).verticalScroll(rememberScrollState())) {
                vm.sources.forEach { source ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(source.id in vm.selectedSources, onCheckedChange = { checked ->
                            vm.selectSources(if (checked) vm.selectedSources + source.id else vm.selectedSources - source.id)
                        })
                        Text(source.label)
                    }
                }
                if (vm.sources.isEmpty()) Text("音源暂未加载，请检查网络")
                SoftButton(onClick = vm::loadSources) { Text("重新加载音源") }
            }
        }, confirmButton = { SoftButton(onClick = { sourceDialog = false }) { Text("完成") } },
        dismissButton = { SoftButton(onClick = { vm.selectSources(vm.sources.filter { it.isDefault }.map { it.id }.toSet()) }) { Text("恢复默认") } })

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("SoundFlow", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = LocalWebColors.current.brandText)
            DownloadsButton(vm)
            SoftButton(onClick = { sourceDialog = true }) { Text("音源 ${vm.selectedSources.size}") }
            ThemeButton(vm)
        }
        // 搜索框
        val palette = LocalWebColors.current
        BasicTextField(
            value = keyword,
            onValueChange = { keyword = it; if (it.isBlank()) vm.search("") },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp).height(44.dp)
                .clip(RoundedCornerShape(12.dp)).background(palette.input),
            textStyle = TextStyle(color = palette.text, fontSize = 14.sp, lineHeight = 20.sp),
            cursorBrush = SolidColor(palette.brandText),
            decorationBox = { field ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    SoftIconButton(onClick = { vm.search(keyword) }, borderless = true,
                        enabled = state != AppViewModel.SearchState.Searching) {
                        Icon(Icons.Rounded.Search, "搜索", Modifier.size(18.dp), tint = palette.muted)
                    }
                    Box(Modifier.weight(1f)) {
                        if (keyword.isEmpty()) Text("搜索歌曲、歌手…", color = palette.muted, fontSize = 14.sp)
                        field()
                    }
                    if (state == AppViewModel.SearchState.Searching) {
                        CircularProgressIndicator(Modifier.padding(end = 12.dp).size(18.dp), strokeWidth = 2.dp)
                    }
                }
            },
            singleLine = true,
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                imeAction = androidx.compose.ui.text.input.ImeAction.Search
            ),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                onSearch = { vm.search(keyword) }
            )
        )

        if (state == AppViewModel.SearchState.Idle) {
            ChartsHome(vm)
            return@Column
        }

        SoftButton(onClick = { keyword = ""; vm.search("") }, modifier = Modifier.padding(horizontal = 8.dp)) {
            Text("返回音乐榜单")
        }

        if (state == AppViewModel.SearchState.Searching) SoftButton(onClick = vm::stopSearch, modifier = Modifier.padding(horizontal = 16.dp)) { Text("停止搜索") }

        // 状态行
        val statusText = when (val s = state) {
            AppViewModel.SearchState.Idle -> "输入关键词开始搜索"
            AppViewModel.SearchState.Searching -> if (results.isEmpty()) "正在搜索…" else "已找到 ${results.size} 首…"
            AppViewModel.SearchState.Empty -> "未找到相关曲目，换个关键词试试"
            is AppViewModel.SearchState.Finished -> "共找到 ${s.count} 首"
            is AppViewModel.SearchState.Error -> "搜索出错：${s.message}"
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            statusText,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).padding(horizontal = 20.dp, vertical = 4.dp)
        )
        BatchDownloadButton(vm, "搜索结果", results)
        }

        // 结果列表
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 12.dp, end = 12.dp, bottom = 16.dp)
        ) {
            itemsIndexed(results, key = { i, t -> "${t.token}_$i" }) { index, track ->
                TrackRow(track = track, onClick = { vm.playFromSearch(index) }, trailing = { FavoriteActions(vm, track) })
            }
        }
    }
}

@Composable
fun TrackRow(track: Track, onClick: () -> Unit, trailing: (@Composable () -> Unit)? = null, rank: Int? = null,
             showSource: Boolean = true, showDuration: Boolean = true) {
    val palette = LocalWebColors.current
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp)
            .clickable(onClick = onClick).padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            if (rank != null) Text("$rank", Modifier.width(22.dp), fontSize = 11.sp, color = palette.muted)
            // 封面
            Box(
                Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer)
            ) {
                AsyncImage(
                    model = Api.absolute(track.coverUrl),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(track.songName, fontSize = 15.sp, fontWeight = FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(listOf(track.singers, if (showSource) track.sourceShort.ifBlank { track.sourceLabel } else "",
                        if (showDuration) track.duration else "").filter { it.isNotBlank() }.joinToString(" · "),
                        Modifier.weight(1f, fill = false), fontSize = 12.sp, color = palette.muted,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (track.lossless) QualityBadge(track.qualityLabel.ifEmpty { "无损" })
                }
            }
            if (trailing != null) {
                trailing()
            }
        }
        androidx.compose.material3.HorizontalDivider(color = palette.border.copy(alpha = .28f), thickness = .5.dp)
    }
}

@Composable
fun QualityBadge(text: String) {
    Box(
        Modifier
            .clip(RoundedCornerShape(3.dp))
            .background(LocalWebColors.current.input)
            .padding(horizontal = 3.dp),
    ) {
        Text(
            text,
            fontSize = 10.sp,
            color = MaterialTheme.colorScheme.onPrimaryContainer
        )
    }
}
