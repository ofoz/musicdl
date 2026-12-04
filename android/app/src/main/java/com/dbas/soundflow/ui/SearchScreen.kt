package com.dbas.soundflow.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
    if (sourceDialog) AlertDialog(onDismissRequest = { sourceDialog = false },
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
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("SoundFlow", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            SoftButton(onClick = { sourceDialog = true }) { Text("音源 ${vm.selectedSources.size}") }
            ThemeButton(vm)
        }
        // 搜索框
        TextField(
            value = keyword,
            onValueChange = { keyword = it; if (it.isBlank()) vm.search("") },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            placeholder = { Text("搜索歌曲、歌手…") },
            leadingIcon = { Icon(Icons.Rounded.Search, null, tint = MaterialTheme.colorScheme.primary) },
            trailingIcon = {
                if (state == AppViewModel.SearchState.Searching) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                if (state != AppViewModel.SearchState.Searching) {
                    SoftIconButton(onClick = { vm.search(keyword) }) {
                        Icon(Icons.Rounded.Search, "搜索", tint = MaterialTheme.colorScheme.primary)
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                imeAction = androidx.compose.ui.text.input.ImeAction.Search
            ),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                onSearch = { vm.search(keyword) }
            ),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent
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
        Text(
            statusText,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
        )

        // 结果列表
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = 12.dp, end = 12.dp, bottom = 120.dp
            ),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            itemsIndexed(results, key = { i, t -> "${t.token}_$i" }) { index, track ->
                TrackRow(track = track, onClick = { vm.playFromSearch(index) }, trailing = { FavoriteActions(vm, track) })
            }
        }
    }
}

@Composable
fun TrackRow(track: Track, onClick: () -> Unit, trailing: (@Composable () -> Unit)? = null) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize()
            .clickable(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            // 封面
            Box(
                Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer)
            ) {
                AsyncImage(
                    model = Api.absolute(track.coverUrl),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    track.songName,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    listOf(track.singers, track.sourceLabel).filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(8.dp))
            if (track.lossless) {
                QualityBadge(text = track.qualityLabel.ifEmpty { "无损" })
                Spacer(Modifier.width(8.dp))
            }
            Text(
                track.duration,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (trailing != null) {
                Spacer(Modifier.width(4.dp))
                trailing()
            }
        }
    }
}

@Composable
fun QualityBadge(text: String) {
    Box(
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.primaryContainer)
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer
        )
    }
}
