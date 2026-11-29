package com.dbas.soundflow

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dbas.soundflow.data.Api
import com.dbas.soundflow.data.SyncContent
import com.dbas.soundflow.data.Playlist
import com.dbas.soundflow.data.PlaylistParseResult
import com.dbas.soundflow.data.PlaylistStore
import com.dbas.soundflow.data.Track
import com.dbas.soundflow.data.MusicChart
import com.dbas.soundflow.data.ChartDetail
import com.dbas.soundflow.data.Lyrics
import com.dbas.soundflow.data.LyricParser
import com.dbas.soundflow.data.lyricKey
import com.dbas.soundflow.playback.PlayerController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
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

    private val _syncLoading = MutableStateFlow(false)
    val syncLoading: StateFlow<Boolean> = _syncLoading
    private val _syncStatus = MutableStateFlow<SyncStatus?>(null)
    val syncStatus: StateFlow<SyncStatus?> = _syncStatus
    data class SyncStatus(val message: String, val success: Boolean)

    // 榜单与个人歌单分别保存；浏览榜单不会向本地歌单写入任何内容。
    private val chartPreferences = app.getSharedPreferences("soundflow_charts", 0)
    private val _chartPlatform = MutableStateFlow(chartPreferences.getString("platform", "qq") ?: "qq")
    val chartPlatform: StateFlow<String> = _chartPlatform
    private val _charts = MutableStateFlow<List<MusicChart>>(emptyList())
    val charts: StateFlow<List<MusicChart>> = _charts
    data class ChartState(
        val chart: MusicChart? = null,
        val detail: ChartDetail? = null,
        val loading: Boolean = true,
        val error: String? = null
    )
    private val _chartState = MutableStateFlow(ChartState())
    val chartState: StateFlow<ChartState> = _chartState
    private var chartJob: Job? = null
    private var chartRequest = 0
    private val chartCache = mutableMapOf<String, Pair<Long, ChartDetail>>()

    data class LyricState(
        val document: Lyrics? = null,
        val loading: Boolean = false,
        val error: String? = null
    )
    private val _lyricState = MutableStateFlow(LyricState())
    val lyricState: StateFlow<LyricState> = _lyricState
    private var lyricJob: Job? = null
    private var lyricRequest = 0
    private val lyricCache = linkedMapOf<String, Lyrics>()

    // ---- UI ----
    var showFullPlayer by mutableStateOf(false)
        private set

    private var searchJob: Job? = null
    private var searchId = 0

    init {
        _playlists.value = store.load()
        loadCharts()
        viewModelScope.launch {
            player.state.map { it.currentTrack }.distinctUntilChanged().collect { track ->
                loadLyrics(track)
            }
        }
    }

    fun retryLyrics() = loadLyrics(player.state.value.currentTrack, refresh = true)

    private fun loadLyrics(track: Track?, refresh: Boolean = false) {
        lyricJob?.cancel()
        val request = ++lyricRequest
        if (track == null) {
            _lyricState.value = LyricState()
            return
        }
        val key = track.lyricKey()
        val cached = lyricCache[key] ?: LyricParser.parse(track.lyric).takeIf { it.lines.isNotEmpty() }
        _lyricState.value = LyricState(document = cached, loading = cached == null || refresh)
        if (cached != null && !refresh) return
        lyricJob = viewModelScope.launch {
            try {
                val document = LyricParser.parse(Api.lyrics(track))
                // 旧请求即使较晚完成，也不能把上一首歌词写回当前播放器。
                if (request != lyricRequest || player.state.value.currentTrack?.lyricKey() != key) return@launch
                if (document.lines.isNotEmpty()) {
                    lyricCache[key] = document
                    if (lyricCache.size > 32) lyricCache.remove(lyricCache.keys.first())
                }
                _lyricState.value = LyricState(document = document)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (request == lyricRequest) {
                    _lyricState.value = LyricState(cached, error = "歌词加载失败，请检查网络后重试")
                }
            }
        }
    }

    fun loadCharts() {
        chartJob?.cancel()
        val request = ++chartRequest
        _chartState.value = ChartState()
        chartJob = viewModelScope.launch {
            try {
                val list = Api.charts()
                check(list.isNotEmpty()) { "暂时没有可用榜单，请稍后重试" }
                if (request != chartRequest) return@launch
                _charts.value = list
                selectChartPlatform(_chartPlatform.value)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (request == chartRequest) _chartState.value = ChartState(loading = false, error = e.message)
            }
        }
    }

    fun selectChartPlatform(platform: String) {
        val chart = _charts.value.firstOrNull { it.platform == platform }
            ?: _charts.value.firstOrNull { it.platform == "qq" }
            ?: _charts.value.firstOrNull() ?: return
        _chartPlatform.value = chart.platform
        chartPreferences.edit().putString("platform", chart.platform).apply()
        selectChart(chart)
    }

    fun selectChart(chart: MusicChart, refresh: Boolean = false) {
        chartJob?.cancel()
        val request = ++chartRequest
        val cached = chartCache[chart.id]?.takeIf {
            android.os.SystemClock.elapsedRealtime() - it.first < 600_000
        }?.second
        _chartState.value = ChartState(chart = chart, detail = cached, loading = cached == null || refresh)
        if (cached != null && !refresh) return
        chartJob = viewModelScope.launch {
            try {
                val detail = Api.chart(chart.id)
                check(detail.tracks.isNotEmpty()) { "该榜单暂未返回曲目，请稍后重试" }
                if (request != chartRequest) return@launch
                chartCache[chart.id] = android.os.SystemClock.elapsedRealtime() to detail
                _chartState.value = ChartState(chart, detail, loading = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (request == chartRequest) _chartState.value = ChartState(chart, cached, false, e.message)
            }
        }
    }

    fun playFromChart(index: Int) {
        val tracks = _chartState.value.detail?.tracks.orEmpty()
        if (index !in tracks.indices) return
        player.playQueue(tracks, index)
        showFullPlayer = true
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
            try {
                _playlists.value = withContext(Dispatchers.IO) {
                    store.upsert(Playlist(name = result.title.ifEmpty { "未命名歌单" }, tracks = result.tracks))
                }
            } catch (_: Exception) {
                _syncMessage.value = "歌单保存失败，请重试"
                return@launch
            }
            _parseResult.value = null
            _syncMessage.value = "已保存「${result.title}」（${result.tracks.size} 首）"
        }
    }

    fun clearParseResult() { _parseResult.value = null }

    /** 兼容网页的在线同步链接、离线 SF1 码及 JSON 歌单备份。 */
    fun importSync(raw: String) {
        if (_syncLoading.value) return
        _syncLoading.value = true
        _syncStatus.value = null
        viewModelScope.launch {
            try {
                val playlists = when (val content = SyncContent.parse(raw)) {
                    is SyncContent.Backup -> content.payload.playlists
                    is SyncContent.Remote -> {
                        val response = Api.syncGet(content.token, content.baseUrl)
                        check(response.success) { response.error ?: "同步码已过期，请重新生成" }
                        response.data?.playlists.orEmpty()
                    }
                }
                require(playlists.isNotEmpty()) { "同步数据中没有可导入的歌单" }
                _playlists.value = withContext(Dispatchers.IO) { store.upsertAll(playlists) }
                val message = "已导入 ${playlists.size} 个歌单（共 ${playlists.sumOf { it.tracks.size }} 首）"
                _syncStatus.value = SyncStatus(message, true)
                _syncMessage.value = message
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = e.message ?: "导入失败，请重试"
                _syncStatus.value = SyncStatus(message, false)
                _syncMessage.value = message
            } finally {
                _syncLoading.value = false
            }
        }
    }

    fun consumeSyncMessage() { _syncMessage.value = null }

    fun deletePlaylist(name: String) {
        viewModelScope.launch {
            try {
                _playlists.value = withContext(Dispatchers.IO) { store.delete(name) }
            } catch (_: Exception) {
                _syncMessage.value = "删除歌单失败，请重试"
            }
        }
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
