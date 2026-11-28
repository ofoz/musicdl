package com.dbas.soundflow

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Search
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
import androidx.lifecycle.viewmodel.compose.viewModel
import com.dbas.soundflow.ui.FullPlayerScreen
import com.dbas.soundflow.ui.MiniPlayerBar
import com.dbas.soundflow.ui.PlaylistScreen
import com.dbas.soundflow.ui.QrScanScreen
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
            SoundFlowTheme {
                SoundFlowApp()
            }
        }
    }
}

private object Tabs {
    const val SEARCH = 0
    const val PLAYLIST = 1
}

@Composable
fun SoundFlowApp() {
    val vm: AppViewModel = viewModel()
    var tab by remember { mutableIntStateOf(Tabs.SEARCH) }
    var scanning by remember { mutableStateOf(false) }

    if (scanning) {
        QrScanScreen(
            onResult = {
                scanning = false
                vm.importFromQr(it)
            },
            onClose = { scanning = false }
        )
        return
    }

    Scaffold(
        bottomBar = {
            if (!vm.showFullPlayer) {
                Column {
                    MiniPlayerBar(vm)
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                        NavigationBarItem(
                            selected = tab == Tabs.SEARCH,
                            onClick = { tab = Tabs.SEARCH },
                            icon = {
                                Icon(
                                    if (tab == Tabs.SEARCH) Icons.Filled.Search else Icons.Outlined.Search,
                                    "搜索"
                                )
                            },
                            label = { Text("搜索") }
                        )
                        NavigationBarItem(
                            selected = tab == Tabs.PLAYLIST,
                            onClick = { tab = Tabs.PLAYLIST },
                            icon = {
                                Icon(
                                    if (tab == Tabs.PLAYLIST) Icons.Filled.LibraryMusic else Icons.Outlined.LibraryMusic,
                                    "歌单"
                                )
                            },
                            label = { Text("歌单") }
                        )
                    }
                }
            }
        }
    ) { padding ->
        Box(Modifier.padding(padding)) {
            when (tab) {
                Tabs.SEARCH -> SearchScreen(vm)
                Tabs.PLAYLIST -> PlaylistScreen(vm, onScanQr = { scanning = true })
            }
        }
    }

    if (vm.showFullPlayer) {
        FullPlayerScreen(vm)
    }
}
