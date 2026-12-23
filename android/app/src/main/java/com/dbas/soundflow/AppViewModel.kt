package com.dbas.soundflow

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dbas.soundflow.data.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonObject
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
import com.dbas.soundflow.car.MediaCenterBridge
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
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope

class AppViewModel(app: Application) : AndroidViewModel(app) {

    val player = PlayerController(app)
    val store = PlaylistStore(app)
    private val accountApi = AccountApi(app)
    private val downloadQueue = DownloadQueue(app)
    var allowDownloads by mutableStateOf(false)
        private set
    data class DownloadSelection(val title: String, val tracks: List<Track>)
    var downloadSelection by mutableStateOf<DownloadSelection?>(null)
        private set
    var showDownloads by mutableStateOf(false)
    var downloadSubmitting by mutableStateOf(false)
        private set
    data class DownloadItem(val record: DownloadRecord, val progress: DownloadQueue.Status?)
    var downloadItems by mutableStateOf<List<DownloadItem>>(emptyList())
        private set

    /** 前台轮询和恢复可见时检查；请求失败时收起入口，后台工作仍会逐首校验服务端开关。 */
    suspend fun refreshDownloads(checkConfig: Boolean = true) {
        if (checkConfig) {
            val enabled = try { Api.runtimeConfig().allowDownload }
                catch (error: CancellationException) { throw error }
                catch (_: Exception) { false }
            updateDownloadAvailability(enabled)
        }
        downloadItems = withContext(Dispatchers.IO) {
            downloadQueue.records().asReversed().map { DownloadItem(it, runCatching { downloadQueue.status(it.managerId) }.getOrNull()) }
        }
    }

    internal fun updateDownloadAvailability(enabled: Boolean) {
        allowDownloads = enabled
        if (!enabled) downloadSelection = null
    }

    fun requestDownload(title: String, tracks: List<Track>) {
        if (!allowDownloads) { notify("本站已关闭下载，仅支持在线收听"); return }
        val songs = tracks.distinctBy(DownloadRules::key)
        if (songs.isEmpty()) { notify("暂无可下载曲目"); return }
        downloadSelection = DownloadSelection(title, songs)
    }

    fun requestPlaylistDownload(playlist: Playlist) {
        if (!allowDownloads) return
        if (playlist.tracks.isNotEmpty()) requestDownload(playlist.name, playlist.tracks)
        else if (playlist.id.isNotBlank()) viewModelScope.launch {
            try { requestDownload(playlist.name, Api.discoveryDetail(playlist.id).tracks) }
            catch (error: CancellationException) { throw error }
            catch (error: Exception) { notify(errorMessage(error, "无法获取歌单曲目，请重试")) }
        }
    }

    fun dismissDownloadSelection() { downloadSelection = null }
    fun needsDownloadPermission() = downloadQueue.needsStoragePermission()

    fun enqueueDownloads(tracks: List<Track>) {
        if (downloadSubmitting || tracks.isEmpty()) return
        downloadSubmitting = true
        viewModelScope.launch {
            try {
                if (!Api.runtimeConfig().allowDownload) throw DownloadDisabledException()
                val count = withContext(Dispatchers.IO) { downloadQueue.enqueue(tracks) }
                downloadSelection = null
                showDownloads = true
                refreshDownloads()
                notify(if (count > 0) "已加入 $count 首下载任务，保存到 Download/SoundFlow" else "这些歌曲已下载或已在队列中")
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) { notify(errorMessage(error, "无法添加下载任务，请重试")); refreshDownloads() }
            finally { downloadSubmitting = false }
        }
    }

    fun cancelDownload(key: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { downloadQueue.cancel(key) }
            refreshDownloads(checkConfig = false)
        }
    }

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
    var networkFailureVisible by mutableStateOf(false)
        private set

    fun dismissNetworkFailure() { networkFailureVisible = false }

    private fun displayMessage(message: String): String {
        val readable = NetworkErrors.message(message)
        if (readable == NetworkErrors.MESSAGE) networkFailureVisible = true
        return readable
    }

    private fun errorMessage(error: Throwable, fallback: String): String =
        displayMessage(NetworkErrors.message(error, fallback))

    private val preferences = app.getSharedPreferences("soundflow_preferences", 0)
    var theme by mutableStateOf(preferences.getString("theme", "system") ?: "system")
        private set
    var displayMode by mutableStateOf(DisplayMode.fromValue(preferences.getString("display_mode", "auto")))
        private set
    var drawSound by mutableStateOf(preferences.getBoolean("draw_sound", true))
        private set
    var playlistSort by mutableStateOf(runCatching { PlaylistSort.valueOf(preferences.getString("sort", "DEFAULT")!!) }.getOrDefault(PlaylistSort.DEFAULT))
        private set
    var sources by mutableStateOf<List<Source>>(emptyList())
        private set
    var selectedSources by mutableStateOf(preferences.getStringSet("sources", emptySet())!!.toSet())
        private set
    var favoriteTarget by mutableStateOf<Track?>(null)
    var playbackLoading by mutableStateOf(false)
        private set
    var exportResult by mutableStateOf<SyncCreateResponse?>(null)
        private set
    var exportLoading by mutableStateOf(false)
        private set
    var exportExpiresAt by mutableStateOf(0L)
        private set
    private val libraryMutex = Mutex()
    private var libraryEpoch = 0
    private var playbackJob: Job? = null
    private var playbackRequest = 0
    private var preservedPreferences = runCatching {
        AppJson.decodeFromString<JsonObject>(preferences.getString("backup_preferences", "{}")!!)
    }.getOrDefault(JsonObject(emptyMap()))

    var spatialLyrics by mutableStateOf(preferences.getBoolean("spatial_lyrics", true))
        private set
    fun chooseSpatialLyrics(value: Boolean) { spatialLyrics = value; preferences.edit().putBoolean("spatial_lyrics", value).apply() }

    fun chooseTheme(value: String) { theme = value; preferences.edit().putString("theme", value).apply() }
    fun chooseDisplayMode(value: DisplayMode) { displayMode = value; preferences.edit().putString("display_mode", value.value).apply() }
    fun toggleDrawSound() { drawSound = !drawSound; preferences.edit().putBoolean("draw_sound", drawSound).apply() }
    fun setSort(value: PlaylistSort) { playlistSort = value; preferences.edit().putString("sort", value.name).apply() }
    fun loadSources() {
        viewModelScope.launch {
            try {
                val loaded = Api.sources()
                if (loaded.isEmpty()) { notify("音源列表暂时无法加载，可在音源面板重试"); return@launch }
                sources = loaded
                if (!preferences.contains("sources")) selectSources(loaded.filter { it.isDefault }.map { it.id }.toSet())
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { notify(errorMessage(e, "音源列表暂时无法加载，可在音源面板重试")) }
        }
    }
    fun selectSources(value: Set<String>) { selectedSources = value; preferences.edit().putStringSet("sources", value).apply() }
    fun notify(message: String) {
        val readable = displayMessage(message)
        if (readable != NetworkErrors.MESSAGE) _syncMessage.value = readable
    }

    private suspend fun changeLibrary(epoch: Int = libraryEpoch, change: (List<Playlist>) -> List<Playlist>) {
        libraryMutex.withLock {
            if (epoch != libraryEpoch) return
            _playlists.value = withContext(Dispatchers.IO) {
                change(store.load()).also { store.save(it) }
            }
        }
    }

    private fun editLibrary(change: (List<Playlist>) -> List<Playlist>) {
        val epoch = libraryEpoch
        viewModelScope.launch {
            try { changeLibrary(epoch, change) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { notify(errorMessage(e, "歌单保存失败，请重试")) }
        }
    }

    fun createPlaylist(name: String, track: Track? = null) = editLibrary { current ->
        val clean = name.trim()
        require(clean.isNotEmpty() && clean.length <= 40) { "歌单名称需为 1～40 个字" }
        require(current.none { it.sourceKey.isBlank() && it.name == clean }) { "已有同名本地歌单" }
        listOf(Playlist(clean, tracks = listOfNotNull(track), id = "pl_" + java.util.UUID.randomUUID(), hasCustomName = true)) + current
    }
    fun renamePlaylist(key: String, name: String) = editLibrary { com.dbas.soundflow.data.renamePlaylist(it, key, name) }
    fun toggleFavorite(track: Track) = editLibrary { com.dbas.soundflow.data.toggleFavorite(it, track) }
    fun toggleInPlaylist(key: String, track: Track) = editLibrary { lists -> lists.map { playlist ->
        if (playlist.stableKey != key || playlist.sourceKey.isNotBlank()) playlist else {
            val exists = playlist.tracks.any { it.favoriteKey() == track.favoriteKey() }
            playlist.copy(tracks = if (exists) playlist.tracks.filter { it.favoriteKey() != track.favoriteKey() } else playlist.tracks + track)
        }
    } }

    fun clearPlaylists() {
        ++libraryEpoch
        parseJob?.cancel()
        parseRequest++
        _parseLoading.value = false
        _parseResult.value = null
        closeDraw()
        importJobs.values.toList().forEach { it.cancel() }
        importJobs.clear()
        accountSyncJob?.cancel()
        val oldJob = _accountUi.value.job
        val blocked = preferences.getStringSet("blocked_jobs", emptySet()).orEmpty() + listOfNotNull(oldJob?.id)
        preferences.edit().putLong("cleared_at", System.currentTimeMillis() / 1000).putStringSet("blocked_jobs", blocked).remove("started_jobs").commit()
        val wasSyncing = _accountUi.value.syncing
        _accountUi.value = _accountUi.value.copy(syncing = false, job = null, message = "本机歌单已清空，平台登录和服务端快照保留")
        editLibrary { emptyList() }
        if (wasSyncing) viewModelScope.launch { runCatching { accountApi.cancelJob() } }
    }

    fun cancelPreparingPlayback() { playbackRequest++; playbackJob?.cancel(); playbackLoading = false }

    fun compactBackup(): String = SyncContent.compact(SyncPayload(_playlists.value.map { it.forBackup() }, preservedPreferences))

    fun backupJson(): String = AppJson.encodeToString(SyncPayload(_playlists.value.map { it.forBackup() }, preservedPreferences))
    fun createSyncCode() {
        if (exportLoading) return
        exportResult = null; exportLoading = true
        viewModelScope.launch {
            try {
                exportResult = Api.syncCreate(SyncPayload(_playlists.value.map { it.forBackup() }, preservedPreferences))
                exportExpiresAt = System.currentTimeMillis() + exportResult!!.expiresIn * 1000L
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { notify(errorMessage(e, "同步码生成失败")) }
            finally { exportLoading = false }
        }
    }

    /** 备份与收藏只存元数据，播放前向服务端重新注册，避免旧令牌失效。 */
    private fun playTracks(tracks: List<Track>, index: Int, storedPlaylist: Boolean = true) {
        if (index !in tracks.indices) return
        playbackJob?.cancel()
        val request = ++playbackRequest
        playbackJob = viewModelScope.launch {
            playbackLoading = true
            try {
                val active = if (requiresActivation(tracks, storedPlaylist)) Api.activate(tracks) else tracks
                if (request != playbackRequest) return@launch
                player.playQueue(active, index)
                showFullPlayer = true
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { notify(errorMessage(e, "播放失败，请重试")) }
            finally { if (request == playbackRequest) playbackLoading = false }
        }
    }

    data class DrawState(
        val open: Boolean = false, val network: Boolean = false, val phase: String = "choose",
        val deck: List<Playlist> = emptyList(), val winner: Playlist? = null, val message: String = ""
    )
    var draw by mutableStateOf(DrawState())
        private set
    private var drawJob: Job? = null
    fun openDraw() { closeDraw(); draw = DrawState(open = true) }
    fun closeDraw() { drawJob?.cancel(); draw = DrawState() }
    fun selectDrawSource(network: Boolean) { drawJob?.cancel(); draw = DrawState(open = true, network = network) }
    fun startDraw() {
        drawJob?.cancel()
        val network = PlaylistDraw.useNetwork(draw.network, _playlists.value)
        draw = draw.copy(phase = "loading", message = if (!draw.network && network) "我的歌单为空，自动为你抽取网络歌单" else "正在准备封面…")
        drawJob = viewModelScope.launch {
            try {
                val pool = if (network) Api.discover() else PlaylistDraw.playable(_playlists.value)
                val winner = PlaylistDraw.choose(pool)
                draw = draw.copy(phase = "shuffle", deck = PlaylistDraw.deck(pool, winner), winner = winner)
                val active = supervisorScope {
                    val activeTracks = async {
                        val selected = if (network) Api.discoveryDetail(winner.id) else
                            _playlists.value.firstOrNull { it.stableKey == winner.stableKey } ?: error("这张歌单已被移除")
                        require(selected.tracks.isNotEmpty()) { "这张歌单暂无可播放曲目，请重新抽取" }
                        val activated = Api.activate(selected.tracks)
                        val firstTrack = activated.firstOrNull() ?: error("这张歌单暂无可播放曲目，请重新抽取")
                        val preparedFirst = try { Api.resolve(firstTrack) }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { firstTrack }
                        activated.toMutableList().also { it[0] = preparedFirst }
                    }
                    delay(PlaylistDraw.SHUFFLE_DURATION_MS)
                    draw = draw.copy(phase = "reveal", message = "已抽中《${winner.name}》，正在准备播放…")
                    delay(PlaylistDraw.REVEAL_DURATION_MS)
                    activeTracks.await()
                }
                player.playQueue(active, 0)
                draw = DrawState()
                showFullPlayer = true
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { draw = draw.copy(phase = "error", message = errorMessage(e, "抽取失败，请重试")) }
        }
    }

    private var searchJob: Job? = null
    private var searchId = 0
    private var parseJob: Job? = null
    private var parseRequest = 0
    private val importJobs = mutableMapOf<String, Job>()

    init {
        _playlists.value = store.load()
        loadCharts()
        loadSources()
        resumePlaylistImports()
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
        if (cached != null && !refresh) {
            if (track.lyric.isNotBlank()) MediaCenterBridge.updateLyric(track.lyric)
            return
        }
        lyricJob = viewModelScope.launch {
            try {
                val rawLyric = Api.lyrics(track)
                val document = LyricParser.parse(rawLyric)
                // 旧请求即使较晚完成，也不能把上一首歌词写回当前播放器。
                if (request != lyricRequest || player.state.value.currentTrack?.lyricKey() != key) return@launch
                MediaCenterBridge.updateLyric(rawLyric)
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
                if (request == chartRequest) _chartState.value = ChartState(loading = false, error = errorMessage(e, "榜单加载失败，请重试"))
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
                if (request == chartRequest) _chartState.value = ChartState(chart, cached, false, errorMessage(e, "榜单加载失败，请重试"))
            }
        }
    }

    fun playFromChart(index: Int) {
        val tracks = _chartState.value.detail?.tracks.orEmpty()
        if (index !in tracks.indices) return
        playTracks(tracks, index, storedPlaylist = false)
    }

    fun openFullPlayer() { showFullPlayer = true }
    fun closeFullPlayer() { showFullPlayer = false }

    fun stopSearch() { searchJob?.cancel(); searchId++; _searchState.value = SearchState.Finished(_searchResults.value.size) }

    fun search(keyword: String) {
        searchJob?.cancel()
        val id = ++searchId
        _searchResults.value = emptyList()
        if (keyword.isBlank()) {
            _searchState.value = SearchState.Idle
            return
        }
        if (selectedSources.isEmpty()) {
            _searchState.value = SearchState.Error("请至少选择一个搜索音源")
            return
        }
        _searchState.value = SearchState.Searching
        searchJob = viewModelScope.launch {
            var count = 0
            Api.searchStream(keyword.trim(), selectedSources.toList()).collect { event ->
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
                        _searchState.value = SearchState.Error(displayMessage(event.message))
                    }
                }
            }
        }
    }

    /** 播放搜索结果 */
    fun playFromSearch(index: Int) {
        playTracks(_searchResults.value, index, storedPlaylist = false)
    }

    /** 播放歌单 */
    fun playFromPlaylist(playlist: Playlist, index: Int) {
        playTracks(playlist.tracks, index)
    }

    fun enqueuePlaylist(url: String, customName: String = "") {
        if (url.isBlank()) return
        val id = "pl_" + java.util.UUID.randomUUID()
        val task = Playlist(customName.trim().ifBlank { "正在导入 ${id.takeLast(4)}" }, id = id,
            hasCustomName = customName.isNotBlank(), url = url.trim(), status = "parsing")
        val epoch = libraryEpoch
        viewModelScope.launch {
            try {
                changeLibrary(epoch) { listOf(task) + it }
                if (epoch == libraryEpoch) retryPlaylistImport(task)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { notify(errorMessage(e, "无法添加导入任务")) }
        }
    }

    private fun resumePlaylistImports() {
        _playlists.value.filter { it.status == "parsing" && it.url.isNotBlank() }.forEach(::retryPlaylistImport)
    }

    fun retryPlaylistImport(task: Playlist) {
        if (task.url.isBlank() || task.id.isBlank()) return
        importJobs.remove(task.id)?.cancel()
        val epoch = libraryEpoch
        importJobs[task.id] = viewModelScope.launch {
            try {
                changeLibrary(epoch) { lists -> lists.map { if (it.id == task.id) it.copy(status = "parsing", errorMsg = "") else it } }
                val parsed = Api.parsePlaylist(task.url)
                check(parsed.error == null && parsed.tracks.isNotEmpty()) { parsed.error ?: "这张歌单暂未返回曲目" }
                changeLibrary(epoch) { lists ->
                    finishPlaylistImport(lists, task.id, parsed)
                }
                if (epoch == libraryEpoch) notify("已导入《${parsed.title}》，共 ${parsed.tracks.size} 首")
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                val message = if (epoch == libraryEpoch) errorMessage(e, "导入失败") else NetworkErrors.message(e, "导入失败")
                try { changeLibrary(epoch) { lists -> lists.map { if (it.id == task.id) it.copy(status = "error", errorMsg = message) else it } } }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (saveError: Exception) { notify(errorMessage(saveError, "导入失败")) }
            } finally {
                if (importJobs[task.id] === kotlinx.coroutines.currentCoroutineContext()[Job]) importJobs.remove(task.id)
            }
        }
    }

    fun parseAndPreview(url: String) {
        if (url.isBlank()) return
        parseJob?.cancel()
        val request = ++parseRequest
        parseJob = viewModelScope.launch {
            _parseLoading.value = true
            _parseResult.value = null
            try {
                val parsed = Api.parsePlaylist(url.trim())
                if (request == parseRequest) _parseResult.value = parsed.copy(error = parsed.error?.let(::displayMessage))
            } finally { if (request == parseRequest) _parseLoading.value = false }
        }
    }

    fun saveParsedPlaylist() {
        val result = _parseResult.value ?: return
        if (result.tracks.isEmpty()) return
        val epoch = libraryEpoch
        viewModelScope.launch {
            try {
                changeLibrary(epoch) { mergePlaylists(it, listOf(Playlist(name = result.title.ifEmpty { "未命名歌单" },
                    tracks = result.tracks, source = result.source, sourceLabel = result.sourceLabel)), replaceLocal = true) }
            } catch (_: Exception) {
                _syncMessage.value = "歌单保存失败，请重试"
                return@launch
            }
            _parseResult.value = null
            _syncMessage.value = "已保存「${result.title}」（${result.tracks.size} 首）"
        }
    }

    fun clearParseResult() { parseRequest++; parseJob?.cancel(); _parseLoading.value = false; _parseResult.value = null }

    /** 兼容网页的在线同步链接、离线 SF1 码及 JSON 歌单备份。 */
    fun importSync(raw: String) {
        if (_syncLoading.value) return
        _syncLoading.value = true
        _syncStatus.value = null
        val epoch = libraryEpoch
        viewModelScope.launch {
            try {
                val payload = when (val content = SyncContent.parse(raw)) {
                    is SyncContent.Backup -> content.payload
                    is SyncContent.Remote -> {
                        val response = Api.syncGet(content.token, content.baseUrl)
                        check(response.success) { response.error ?: "同步码已过期，请重新生成" }
                        response.data ?: error("同步数据为空")
                    }
                }
                val playlists = payload.playlists
                check(epoch == libraryEpoch) { "歌单已清空，本次导入已取消" }
                require(playlists.isNotEmpty()) { "同步数据中没有可导入的歌单" }
                changeLibrary(epoch) { mergePlaylists(it, playlists) }
                preservedPreferences = payload.preferences
                preferences.edit().putString("backup_preferences", AppJson.encodeToString(preservedPreferences)).apply()
                val message = "已导入 ${playlists.size} 个歌单（共 ${playlists.sumOf { it.tracks.size }} 首）"
                _syncStatus.value = SyncStatus(message, true)
                _syncMessage.value = message
                resumePlaylistImports()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = errorMessage(e, "导入失败，请重试")
                _syncStatus.value = SyncStatus(message, false)
                notify(message)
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
                    syncing = overview.job?.status == "running" && canAcceptJob(overview.job), message = null
                )
                if (overview.job?.status == "running" && canAcceptJob(overview.job)) {
                    accountSyncJob?.cancel()
                    accountSyncJob = viewModelScope.launch {
                        try { watchAccountJob(overview.job) }
                        catch (e: CancellationException) { throw e }
                        catch (e: Exception) {
                            _accountUi.value = _accountUi.value.copy(syncing = false, message = errorMessage(e, "歌单同步失败"))
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _accountUi.value = _accountUi.value.copy(loading = false, message = errorMessage(e, "平台账号暂时无法连接"))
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
                        _accountUi.value = _accountUi.value.copy(message = errorMessage(e, "正在重试登录状态…"))
                        // 断网后由用户重新发起，避免轮询重复弹窗。
                        if (NetworkErrors.isConnectionFailure(e)) {
                            _accountUi.value = _accountUi.value.copy(qr = null, qrPlatform = "")
                            return@launch
                        }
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
                _accountUi.value = _accountUi.value.copy(qr = null, qrPlatform = "", message = errorMessage(e, "平台登录失败，请重试"))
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
                _accountUi.value = _accountUi.value.copy(loading = false, message = errorMessage(e, "读取歌单失败"))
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
                _accountUi.value = _accountUi.value.copy(message = errorMessage(e, "退出平台账号失败"))
            }
        }
    }

    fun syncAccountPlaylists(platform: String) = startAccountSync(platform, _accountUi.value.selectedPlaylistIds.toList())

    fun downloadAccountPlaylists(platform: String) {
        if (allowDownloads) startAccountSync(platform, _accountUi.value.selectedPlaylistIds.toList(), downloadAfter = true)
    }

    fun refreshSyncedPlaylists(platform: String) {
        val available = _accountUi.value.platforms.firstOrNull { it.id == platform }?.catalog.orEmpty().map { it.id }.toSet()
        val ids = _playlists.value.filter { it.platform == platform && it.sourceKey.isNotBlank() }
            .map { it.platformPlaylistId }.filter { it in available }.distinct()
        if (ids.isEmpty()) { notify("本机暂无可刷新的已同步歌单，请先选择目录同步"); return }
        startAccountSync(platform, ids)
    }

    fun restoreAccountSnapshot() {
        if (_accountUi.value.syncing) return
        val epoch = libraryEpoch
        viewModelScope.launch {
            try {
                val result = accountApi.jobResult()
                check(result.playlists.isNotEmpty()) { "服务端暂无已完成的歌单快照" }
                changeLibrary(epoch) { mergePlaylists(it, result.playlists) }
                if (epoch == libraryEpoch) notify("已恢复 ${result.playlists.size} 张服务端歌单快照")
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { notify(errorMessage(e, "恢复快照失败，请重试")) }
        }
    }

    private fun startAccountSync(platform: String, ids: List<String>, downloadAfter: Boolean = false) {
        if (ids.isEmpty() || _accountUi.value.syncing) return
        accountSyncJob?.cancel()
        accountSyncJob = viewModelScope.launch {
            _accountUi.value = _accountUi.value.copy(syncing = true, message = "正在启动歌单同步…")
            try {
                val started = accountApi.sync(platform, ids).job
                if (started != null) {
                    // 显式新建的任务用编号确认，不依赖手机与服务器时钟一致。
                    preferences.edit().putStringSet("started_jobs", setOf(started.id)).commit()
                    _accountUi.value = _accountUi.value.copy(job = started)
                }
                watchAccountJob(started, downloadAfter)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _accountUi.value = _accountUi.value.copy(syncing = false, message = errorMessage(e, "歌单同步失败"))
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

    private fun canAcceptJob(job: AccountJob?) = acceptAccountResult(job, preferences.getLong("cleared_at", 0),
        preferences.getStringSet("blocked_jobs", emptySet()).orEmpty(), preferences.getStringSet("started_jobs", emptySet()).orEmpty())

    private suspend fun watchAccountJob(initial: AccountJob?, downloadAfter: Boolean = false) {
        val epoch = libraryEpoch
        if (!canAcceptJob(initial)) {
            _accountUi.value = _accountUi.value.copy(syncing = false, message = "已忽略清空前的同步结果，可重新选择歌单同步")
            return
        }
        var job = initial
        while (job?.status == "running") {
            _accountUi.value = _accountUi.value.copy(job = job, syncing = true,
                message = "同步中 " + job.completed + "/" + job.total + " · " + job.current.ifBlank { "正在读取歌单" })
            delay(1500)
            job = accountApi.job().job
        }
        val result = accountApi.jobResult()
        if (epoch != libraryEpoch || !canAcceptJob(result.job ?: job)) return
        val imported = if (result.playlists.isNotEmpty()) {
            changeLibrary(epoch) { mergePlaylists(it, result.playlists) }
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
        val warnings = finished?.warnings.orEmpty().joinToString("；") { "${it.name}：${it.warning}" }
        _accountUi.value = _accountUi.value.copy(job = finished, syncing = false,
            message = displayMessage(message + if (warnings.isBlank()) "" else "\n$warnings"))
        if (downloadAfter && finished?.status in setOf("completed", "partial")) {
            requestDownload("所选平台歌单", result.playlists.flatMap { it.tracks })
        }
    }

    fun deletePlaylist(key: String) {
        _playlists.value.firstOrNull { it.stableKey == key }?.id?.let { importJobs.remove(it)?.cancel() }
        editLibrary { it.filter { playlist -> playlist.stableKey != key } }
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
