package com.dbas.soundflow

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dbas.soundflow.data.Api
import com.dbas.soundflow.data.BASE_URL
import com.dbas.soundflow.data.Playlist
import com.dbas.soundflow.data.PlaylistParseResult
import com.dbas.soundflow.data.PlaylistStore
import com.dbas.soundflow.data.Track
import com.dbas.soundflow.playback.PlayerController
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class AppViewModel(app: Application) : AndroidViewModel(app) {

    val player = PlayerController(app)
    val store = PlaylistStore(app)

    // ---- 搜索 ----
    private val _searchResults = MutableStateFlow<List<Track>>(emptyList())
    val searchResults: StateFlow<List<Track>> = _searchResults

    private val _searchState = MutableStateFlow<SearchState>(SearchState.Idle)
    val searchState: StateFlow<SearchState> = _searchState

    // ---- 歌单 ----
    private val _playlists = MutableStateFlow<List<Playlist>>(emptyList())
    val playlists: StateFlow<List<Playlist>> = _playlists

    private val _parseResult = MutableStateFlow<PlaylistParseResult?>(null)
    val parseResult: StateFlow<PlaylistParseResult?> = _parseResult

    private val _parseLoading = MutableStateFlow(false)
    val parseLoading: StateFlow<Boolean> = _parseLoading

    private val _syncMessage = MutableStateFlow<String?>(null)
    val syncMessage: StateFlow<String?> = _syncMessage

    // ---- UI ----
    var showFullPlayer by mutableStateOf(false)
        private set

    private var searchJob: Job? = null
    private var searchId = 0

    init {
        _playlists.value = store.load()
    }

    fun openFullPlayer() { showFullPlayer = true }
    fun closeFullPlayer() { showFullPlayer = false }

    fun search(keyword: String) {
        searchJob?.cancel()
        val id = ++searchId
        _searchResults.value = emptyList()
        if (keyword.isBlank()) {
            _searchState.value = SearchState.Idle
            return
        }
        _searchState.value = SearchState.Searching
        searchJob = viewModelScope.launch {
            var count = 0
            Api.searchStream(keyword.trim()).collect { event ->
                if (id != searchId) return@collect // 已被更新的搜索取代，丢弃过期事件
                when (event) {
                    is Api.SseEvent.Result -> {
                        count++
                        _searchResults.value = _searchResults.value + event.track
                        _searchState.value = SearchState.Searching
                    }
                    Api.SseEvent.Done -> {
                        _searchState.value =
                            if (count == 0) SearchState.Empty else SearchState.Finished(count)
                    }
                    is Api.SseEvent.Error -> {
                        _searchState.value = SearchState.Error(event.message)
                    }
                }
            }
        }
    }

    /** 播放搜索结果 */
    fun playFromSearch(index: Int) {
        player.playQueue(_searchResults.value, index)
        showFullPlayer = true
    }

    /** 播放歌单 */
    fun playFromPlaylist(playlist: Playlist, index: Int) {
        player.playQueue(playlist.tracks, index)
        showFullPlayer = true
    }

    fun parseAndPreview(url: String) {
        if (url.isBlank()) return
        viewModelScope.launch {
            _parseLoading.value = true
            _parseResult.value = null
            _parseResult.value = Api.parsePlaylist(url.trim())
            _parseLoading.value = false
        }
    }

    fun saveParsedPlaylist() {
        val result = _parseResult.value ?: return
        if (result.tracks.isEmpty()) return
        viewModelScope.launch {
            _playlists.value = store.upsert(
                Playlist(name = result.title.ifEmpty { "未命名歌单" }, tracks = result.tracks)
            )
            _parseResult.value = null
            _syncMessage.value = "已保存「${result.title}」（${result.tracks.size} 首）"
        }
    }

    fun clearParseResult() { _parseResult.value = null }

    /** 扫码/手动导入：内容可为完整同步链接（base_url/#sync=token）或裸 token */
    fun importFromQr(raw: String) {
        val text = raw.trim()
        val (baseUrl, token) = if (text.contains("#sync=")) {
            val tokenPart = text.split("#sync=").getOrNull(1)?.split("&")?.firstOrNull()?.trim() ?: ""
            val base = if (text.startsWith("http")) {
                text.split("#sync=")[0].trimEnd('/')
            } else BASE_URL
            base to tokenPart
        } else {
            BASE_URL to text
        }
        if (token.isEmpty()) {
            _syncMessage.value = "二维码或链接中未找到同步码（#sync=）"
            return
        }
        viewModelScope.launch {
            val resp = Api.syncGet(token, baseUrl)
            val playlists = resp.data?.playlists
            if (resp.success && !playlists.isNullOrEmpty()) {
                _playlists.value = store.upsertAll(playlists)
                val total = playlists.sumOf { it.tracks.size }
                _syncMessage.value = "已导入 ${playlists.size} 个歌单（共 $total 首）"
            } else {
                _syncMessage.value = resp.error ?: "同步码已过期或数据为空"
            }
        }
    }

    fun consumeSyncMessage() { _syncMessage.value = null }

    fun deletePlaylist(name: String) {
        viewModelScope.launch { _playlists.value = store.delete(name) }
    }

    override fun onCleared() {
        player.release()
        super.onCleared()
    }

    sealed class SearchState {
        object Idle : SearchState()
        object Searching : SearchState()
        object Empty : SearchState()
        data class Finished(val count: Int) : SearchState()
        data class Error(val message: String) : SearchState()
    }
}
