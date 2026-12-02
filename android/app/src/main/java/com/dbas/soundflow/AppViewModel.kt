package com.dbas.soundflow

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dbas.soundflow.data.Api
import com.dbas.soundflow.data.AccountApi
import com.dbas.soundflow.data.AccountJob
import com.dbas.soundflow.data.AccountPlatform
import com.dbas.soundflow.data.AccountQr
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
import kotlinx.coroutines.delay

class AppViewModel(app: Application) : AndroidViewModel(app) {

    val player = PlayerController(app)
    val store = PlaylistStore(app)
    private val accountApi = AccountApi(app)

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

    data class AccountUiState(
        val loaded: Boolean = false,
        val loading: Boolean = false,
        val platforms: List<AccountPlatform> = emptyList(),
        val selectedPlatform: String = "qq",
        val qrPlatform: String = "",
        val qr: AccountQr? = null,
        val selectedPlaylistIds: Set<String> = emptySet(),
        val message: String? = null,
        val syncing: Boolean = false,
        val job: AccountJob? = null
    )

    private val _accountUi = MutableStateFlow(AccountUiState())
    val accountUi: StateFlow<AccountUiState> = _accountUi
    private var accountLoginJob: Job? = null
    private var accountSyncJob: Job? = null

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

    fun loadPlatformAccounts(force: Boolean = false) {
        if (_accountUi.value.loading || (_accountUi.value.loaded && !force)) return
        viewModelScope.launch {
            _accountUi.value = _accountUi.value.copy(loading = true, message = null)
            try {
                val overview = accountApi.overview()
                val previous = _accountUi.value
                val selected = previous.selectedPlatform.takeIf { id -> overview.platforms.any { it.id == id } }
                    ?: overview.platforms.firstOrNull()?.id.orEmpty()
                val selectedAccount = overview.platforms.firstOrNull { it.id == selected }
                val availableIds = selectedAccount?.catalog?.map { it.id }?.toSet().orEmpty()
                val selectedIds = if (previous.loaded && previous.selectedPlatform == selected) {
                    previous.selectedPlaylistIds intersect availableIds
                } else {
                    availableIds
                }
                _accountUi.value = _accountUi.value.copy(
                    loaded = true, loading = false, platforms = overview.platforms,
                    selectedPlatform = selected, selectedPlaylistIds = selectedIds, job = overview.job,
                    syncing = overview.job?.status == "running", message = null
                )
                if (overview.job?.status == "running") {
                    accountSyncJob?.cancel()
                    accountSyncJob = viewModelScope.launch { watchAccountJob(overview.job) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _accountUi.value = _accountUi.value.copy(loading = false, message = e.message ?: "平台账号暂时无法连接")
            }
        }
    }

    fun selectAccountPlatform(platform: String) {
        val selected = _accountUi.value.platforms.firstOrNull { it.id == platform } ?: return
        val oldQrPlatform = _accountUi.value.qrPlatform
        val oldQr = _accountUi.value.qr
        if (oldQrPlatform.isNotBlank() && oldQrPlatform != platform && oldQr != null) {
            accountLoginJob?.cancel()
            accountLoginJob = null
            viewModelScope.launch { runCatching { accountApi.cancel(oldQrPlatform, oldQr.id) } }
        }
        _accountUi.value = _accountUi.value.copy(
            selectedPlatform = platform,
            qr = if (oldQrPlatform != platform) null else _accountUi.value.qr,
            qrPlatform = if (oldQrPlatform != platform) "" else oldQrPlatform,
            selectedPlaylistIds = selected.catalog.map { it.id }.toSet(),
            message = null
        )
    }

    fun connectPlatformAccount(platform: String) {
        if (!_accountUi.value.loaded || _accountUi.value.loading || _accountUi.value.syncing) return
        accountLoginJob?.cancel()
        accountLoginJob = viewModelScope.launch {
            val previousPlatform = _accountUi.value.qrPlatform
            val previousQr = _accountUi.value.qr
            if (previousPlatform.isNotBlank() && previousQr != null) {
                runCatching { accountApi.cancel(previousPlatform, previousQr.id) }
            }
            _accountUi.value = _accountUi.value.copy(qr = null, qrPlatform = "", message = "正在申请登录二维码…")
            try {
                val qr = accountApi.start(platform)
                _accountUi.value = _accountUi.value.copy(qr = qr, qrPlatform = platform, selectedPlatform = platform, message = qr.hint)
                while (System.currentTimeMillis() < qr.expiresAt) {
                    delay(2500)
                    val result = try {
                        accountApi.poll(platform, qr.id)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        _accountUi.value = _accountUi.value.copy(message = e.message ?: "正在重试登录状态…")
                        continue
                    }
                    when (result.status) {
                        "connected" -> {
                            val catalog = accountApi.playlists(platform).playlists
                            val profile = result.profile
                            _accountUi.value = _accountUi.value.copy(
                                platforms = _accountUi.value.platforms.map { item ->
                                    if (item.id == platform) item.copy(profile = profile, catalog = catalog) else item
                                },
                                selectedPlatform = platform,
                                selectedPlaylistIds = catalog.map { it.id }.toSet(),
                                qr = null, qrPlatform = "",
                                message = "已连接" + (profile?.name?.let { "：$it" } ?: "") + "，读取到 "+ catalog.size + " 张歌单"
                            )
                            return@launch
                        }
                        "expired" -> {
                            _accountUi.value = _accountUi.value.copy(qr = null, qrPlatform = "", message = "二维码已失效，请重新发起登录")
                            return@launch
                        }
                        "scanned" -> _accountUi.value = _accountUi.value.copy(message = "已扫码，请在平台 App 中确认登录")
                        else -> Unit
                    }
                }
                runCatching { accountApi.cancel(platform, qr.id) }
                _accountUi.value = _accountUi.value.copy(qr = null, qrPlatform = "", message = "二维码已过期，请重新发起登录")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _accountUi.value = _accountUi.value.copy(qr = null, qrPlatform = "", message = e.message ?: "平台登录失败，请重试")
            }
        }
    }

    fun cancelPlatformLogin() {
        val platform = _accountUi.value.qrPlatform
        val qr = _accountUi.value.qr
        accountLoginJob?.cancel()
        accountLoginJob = null
        _accountUi.value = _accountUi.value.copy(qr = null, qrPlatform = "", message = "已取消登录")
        if (platform.isNotBlank() && qr != null) viewModelScope.launch {
            runCatching { accountApi.cancel(platform, qr.id) }
        }
    }

    fun refreshPlatformCatalog(platform: String) {
        if (_accountUi.value.syncing) return
        viewModelScope.launch {
            _accountUi.value = _accountUi.value.copy(loading = true, message = "正在读取平台歌单…")
            try {
                val catalog = accountApi.playlists(platform).playlists
                _accountUi.value = _accountUi.value.copy(
                    platforms = _accountUi.value.platforms.map { if (it.id == platform) it.copy(catalog = catalog) else it },
                    loading = false, selectedPlaylistIds = catalog.map { it.id }.toSet(), message = "已读取 "+catalog.size+" 张歌单"
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _accountUi.value = _accountUi.value.copy(loading = false, message = e.message ?: "读取歌单失败")
            }
        }
    }

    fun toggleAccountPlaylist(id: String, checked: Boolean) {
        val selected = _accountUi.value.selectedPlaylistIds.toMutableSet()
        if (checked) selected.add(id) else selected.remove(id)
        _accountUi.value = _accountUi.value.copy(selectedPlaylistIds = selected)
    }

    fun selectAllAccountPlaylists(checked: Boolean) {
        val platform = _accountUi.value.platforms.firstOrNull { it.id == _accountUi.value.selectedPlatform } ?: return
        _accountUi.value = _accountUi.value.copy(
            selectedPlaylistIds = if (checked) platform.catalog.map { it.id }.toSet() else emptySet()
        )
    }

    fun logoutPlatformAccount(platform: String) {
        viewModelScope.launch {
            try {
                accountApi.logout(platform)
                _accountUi.value = _accountUi.value.copy(
                    platforms = _accountUi.value.platforms.map { if (it.id == platform) it.copy(profile = null, catalog = emptyList()) else it },
                    selectedPlaylistIds = if (platform == _accountUi.value.selectedPlatform) emptySet() else _accountUi.value.selectedPlaylistIds,
                    message = "已退出平台账号，已保存的本地歌单不受影响"
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _accountUi.value = _accountUi.value.copy(message = e.message ?: "退出平台账号失败")
            }
        }
    }

    fun syncAccountPlaylists(platform: String) {
        val ids = _accountUi.value.selectedPlaylistIds.toList()
        if (ids.isEmpty() || _accountUi.value.syncing) return
        accountSyncJob?.cancel()
        accountSyncJob = viewModelScope.launch {
            _accountUi.value = _accountUi.value.copy(syncing = true, message = "正在启动歌单同步…")
            try {
                watchAccountJob(accountApi.sync(platform, ids).job)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _accountUi.value = _accountUi.value.copy(syncing = false, message = e.message ?: "歌单同步失败")
            }
        }
    }

    fun cancelAccountSync() {
        if (!_accountUi.value.syncing) return
        viewModelScope.launch {
            runCatching { accountApi.cancelJob() }
            _accountUi.value = _accountUi.value.copy(message = "正在取消同步…")
        }
    }

    private suspend fun watchAccountJob(initial: AccountJob?) {
        var job = initial
        while (job?.status == "running") {
            _accountUi.value = _accountUi.value.copy(job = job, syncing = true,
                message = "同步中 " + job.completed + "/" + job.total + " · " + job.current.ifBlank { "正在读取歌单" })
            delay(1500)
            job = accountApi.job().job
        }
        val result = accountApi.jobResult()
        val imported = if (result.playlists.isNotEmpty()) withContext(Dispatchers.IO) {
            _playlists.value = store.upsertAll(result.playlists)
            result.playlists.size
        } else 0
        val finished = result.job ?: job
        val message = when (finished?.status) {
            "completed" -> "同步完成，已更新 " + imported + " 张歌单"
            "partial" -> "部分歌单同步失败，已更新 " + imported + " 张；" + (finished.errors.firstOrNull()?.error ?: "请检查失败详情")
            "cancelled" -> "同步已取消，已保存已完成的歌单"
            "interrupted" -> finished.error.ifBlank { "服务重启中断了同步，已完成的歌单已保留" }
            "failed" -> finished.error.ifBlank { "同步失败，旧歌单内容已保留" }
            else -> if (imported > 0) "已更新 " + imported + " 张歌单" else "没有可保存的同步结果"
        }
        _accountUi.value = _accountUi.value.copy(job = finished, syncing = false, message = message)
    }

    fun deletePlaylist(key: String) {
        viewModelScope.launch {
            try {
                _playlists.value = withContext(Dispatchers.IO) { store.delete(key) }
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
