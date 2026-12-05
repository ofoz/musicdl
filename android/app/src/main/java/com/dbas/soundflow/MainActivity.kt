package com.dbas.soundflow

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import com.dbas.soundflow.ui.*
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.LocalContext
import com.dbas.soundflow.ui.FullPlayerScreen
import com.dbas.soundflow.ui.MiniPlayerBar
import com.dbas.soundflow.ui.PlaylistScreen
import com.dbas.soundflow.ui.SearchScreen
import com.dbas.soundflow.ui.SoundFlowTheme

class MainActivity : ComponentActivity() {

    private val notifPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            val vm: AppViewModel = viewModel()
            SoundFlowTheme(vm.theme, fullscreen = vm.showFullPlayer, displayMode = vm.displayMode) { SoundFlowApp(vm) }
        }
    }
}

private object Tabs {
    const val SEARCH = 0
    const val PLAYLIST = 1
}

@Composable
fun SoundFlowApp(vm: AppViewModel) {
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(vm, lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var tick = 0
            while (true) {
                vm.refreshDownloads(checkConfig = tick++ % 5 == 0)
                delay(1000)
            }
        }
    }
    val message by vm.syncMessage.collectAsState()
    val context = LocalContext.current
    LaunchedEffect(message) { message?.let {
        android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_LONG).show()
        vm.consumeSyncMessage()
    } }
    var tab by remember { mutableIntStateOf(Tabs.SEARCH) }
    Scaffold(
        modifier = Modifier.background(LocalWebColors.current.pageBrush),
        containerColor = Color.Transparent,
        contentColor = LocalWebColors.current.text,
        bottomBar = {
            if (!vm.showFullPlayer) {
                Column {
                    MiniPlayerBar(vm)
                    Row(Modifier.fillMaxWidth().background(LocalWebColors.current.page)
                        .navigationBarsPadding().height(56.dp)) {
                        listOf(Tabs.SEARCH to "发现", Tabs.PLAYLIST to "我的歌单").forEach { (destination, label) ->
                            Column(Modifier.weight(1f).fillMaxHeight()
                                .selectable(tab == destination, role = Role.Tab, onClick = { tab = destination }),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center) {
                                val color = if (tab == destination) LocalWebColors.current.brandText else LocalWebColors.current.muted
                                Icon(if (destination == Tabs.SEARCH) Icons.Outlined.Explore else Icons.Outlined.LibraryMusic,
                                    null, Modifier.size(20.dp), tint = color)
                                Text(label, fontSize = 11.sp, color = color)
                            }
                        }
                    }
                }
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (tab) {
                Tabs.SEARCH -> SearchScreen(vm)
                Tabs.PLAYLIST -> PlaylistScreen(vm)
            }
        }
    }

    if (vm.showFullPlayer) FullPlayerScreen(vm)
    if (vm.draw.open) RandomPlaylistDialog(vm)
    vm.favoriteTarget?.let { FavoriteDialog(vm, it) }
    vm.downloadSelection?.let { DownloadSelectionDialog(vm, it) }
    if (vm.showDownloads) DownloadsDialog(vm)
    if (vm.playbackLoading) androidx.compose.material3.AlertDialog(
        onDismissRequest = vm::cancelPreparingPlayback, title = { Text("正在准备播放") },
        text = { Text("正在载入歌单曲目…") }, confirmButton = { SoftButton(onClick = vm::cancelPreparingPlayback) { Text("取消") } })
    if (vm.networkFailureVisible) NetworkFailureDialog(vm::dismissNetworkFailure)
}
