package com.dbas.soundflow.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.dbas.soundflow.AppViewModel
import com.dbas.soundflow.data.*

@Composable
fun FavoriteActions(vm: AppViewModel, track: Track, showManage: Boolean = false) {
    val playlists by vm.playlists.collectAsState()
    val favorite = playlists.isFavorite(track)
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        TrackDownloadButton(vm, track)
        SoftIconButton(onClick = { vm.toggleFavorite(track) }, modifier = Modifier.size(40.dp), borderless = true) {
            Icon(if (favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, if (favorite) "取消收藏" else "收藏到我的私藏", Modifier.size(18.dp))
        }
        if (showManage) SoftIconButton(onClick = { vm.favoriteTarget = track }) { Icon(Icons.Rounded.PlaylistAdd, "选择收藏歌单", Modifier.size(18.dp)) }
    }
}

@Composable
fun FavoriteDialog(vm: AppViewModel, track: Track) {
    val playlists by vm.playlists.collectAsState()
    var name by remember { mutableStateOf("") }
    AdaptiveAlertDialog(onDismissRequest = { vm.favoriteTarget = null }, title = { Text("收藏到歌单") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(track.songName, Modifier.weight(1f), maxLines = 2, style = MaterialTheme.typography.titleSmall)
                    TrackDownloadButton(vm, track)
                }
                LazyColumn(Modifier.heightIn(max = 280.dp)) {
                    items(playlists.filter { it.sourceKey.isBlank() }, key = { it.stableKey }) { playlist ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(playlist.tracks.any { it.favoriteKey() == track.favoriteKey() }, onCheckedChange = { vm.toggleInPlaylist(playlist.stableKey, track) })
                            Text(playlist.name, Modifier.weight(1f))
                            BatchDownloadButton(vm, playlist.name, playlist.tracks)
                        }
                    }
                }
                OutlinedTextField(name, { name = it.take(40) }, colors = webInputColors(), label = { Text("新建歌单并收藏") }, singleLine = true)
                SoftButton(onClick = { vm.createPlaylist(name, track); name = "" }, enabled = name.isNotBlank()) { Text("创建并收藏") }
            }
        }, confirmButton = { SoftButton(onClick = { vm.favoriteTarget = null }) { Text("完成") } })
}
