import Combine
import Foundation

@MainActor
final class AppModel: ObservableObject {
    @Published var charts: [Chart] = []
    @Published var chartPlatform = UserDefaults.standard.string(forKey: "soundflow.chartPlatform") ?? "qq"
    @Published var selectedChart: Chart?
    @Published var chartTracks: [Track] = []
    @Published var chartLoading = false
    @Published var chartError: String?
    @Published var sources: [Source] = []
    @Published var selectedSources: Set<String> = Set(UserDefaults.standard.stringArray(forKey: "soundflow.selectedSources") ?? []) {
        didSet { UserDefaults.standard.set(Array(selectedSources), forKey: "soundflow.selectedSources") }
    }
    @Published var results: [Track] = []
    @Published var searching = false
    @Published var playlists: [Playlist] = []
    @Published var playlistSort = UserDefaults.standard.string(forKey: "soundflow.playlistSort") ?? "default"
    @Published var message: String?
    @Published var busy = false
    @Published var syncCode: String?
    @Published var syncURL: String?
    @Published var syncExpiresAt: Date?
    @Published var lyricText = ""
    @Published var lyricDocument = LyricDocument()
    @Published var lyricLoading = false
    @Published var lyricError: String?
    @Published var account = AccountUIState()
    @Published var allowDownloads = false
    @Published var downloadItems: [DownloadRecord] = []
    @Published var downloadSelection: DownloadSelection?
    @Published var downloadSubmitting = false
    @Published var appearance = UserDefaults.standard.string(forKey: "appearance") ?? "system"
    @Published var displayMode = UserDefaults.standard.string(forKey: "soundflow.displayMode") ?? "auto"
    @Published var drawSound = UserDefaults.standard.object(forKey: "soundflow.drawSound") as? Bool ?? true
    @Published var playlistPreview: ParsePlaylistResponse?
    @Published var playlistPreviewLoading = false
    var preservedPreferences: [String: JSONValue] = [:]
    let player = PlayerStore()
    private var searchTask: Task<Void, Never>?
    private var accountLoginTask: Task<Void, Never>?
    private var accountLoginTaskID: UUID?
    private var accountLoginRunning = false
    private var accountLoginResumeTask: Task<Void, Never>?
    private var accountLoginResumeTaskID: UUID?
    private var activeAccountLogin: (platform: String, qr: AccountQR)?
    private var accountSyncTask: Task<Void, Never>?
    private var chartTask: Task<Void, Never>?
    private var chartRequest = 0
    private var lyricTask: Task<Void, Never>?
    private var lyricCache: [String: LyricDocument] = [:]
    private var libraryEpoch = 0
    private var downloadTasks: [String: Task<Void, Never>] = [:]
    private var playlistImportTasks: [String: Task<Void, Never>] = [:]
    private var previewTask: Task<Void, Never>?
    private var previewRequest = 0
    struct DownloadSelection: Identifiable { var id = UUID(); var title: String; var tracks: [Track] }

    init() {
        if let data = UserDefaults.standard.data(forKey: "soundflow.playlists"), let saved = try? JSONDecoder().decode([Playlist].self, from: data) { playlists = saved }
        if let data = UserDefaults.standard.data(forKey: "soundflow.backupPreferences"), let saved = try? JSONDecoder().decode([String: JSONValue].self, from: data) { preservedPreferences = saved }
        if let data = UserDefaults.standard.data(forKey: "soundflow.downloads"), let saved = try? JSONDecoder().decode([DownloadRecord].self, from: data) {
            downloadItems = saved.map { record in
                var copy = record
                if ["resolving", "downloading"].contains(copy.status) { copy.status = "queued"; copy.message = "应用重启后继续下载" }
                return copy
            }
        }
        Task { await loadHome() }
        resumePlaylistImports()
        refreshDownloadAvailability()
    }
    var visibleCharts: [Chart] { charts.filter { $0.platform == chartPlatform } }
    func setAppearance(_ value: String) { appearance = value; UserDefaults.standard.set(value, forKey: "appearance") }
    func setDisplayMode(_ value: String) { displayMode = value; UserDefaults.standard.set(value, forKey: "soundflow.displayMode") }
    func toggleDrawSound() { drawSound.toggle(); UserDefaults.standard.set(drawSound, forKey: "soundflow.drawSound") }
    func loadHome() async {
        do {
            charts = try await SoundFlowAPI.shared.charts()
            sources = try await SoundFlowAPI.shared.sources()
            if selectedSources.isEmpty { selectedSources = Set(sources.filter(\.isDefault).map(\.id)) }
            if !charts.contains(where: { $0.platform == chartPlatform }) {
                chartPlatform = charts.first(where: { $0.platform == "qq" })?.platform ?? charts.first?.platform ?? "qq"
            }
            if selectedChart == nil || !charts.contains(where: { $0.id == selectedChart?.id }) {
                if let chart = visibleCharts.first ?? charts.first { select(chart) }
            }
        }
        catch { message = APIError.userFacingMessage(error) }
    }
    func select(_ chart: Chart) {
        chartTask?.cancel()
        chartRequest += 1
        let request = chartRequest
        selectedChart = chart; chartPlatform = chart.platform; UserDefaults.standard.set(chart.platform, forKey: "soundflow.chartPlatform")
        chartTracks = []; chartError = nil; chartLoading = true
        chartTask = Task {
            defer { if request == chartRequest { chartLoading = false } }
            do {
                let detail = try await SoundFlowAPI.shared.chart(chart.id)
                guard request == chartRequest else { return }
                chartTracks = detail.tracks
            } catch is CancellationError {
            } catch {
                if request == chartRequest { chartError = APIError.userFacingMessage(error) }
            }
        }
    }
    func selectChartPlatform(_ platform: String) {
        guard charts.contains(where: { $0.platform == platform }) else { return }
        chartPlatform = platform
        UserDefaults.standard.set(platform, forKey: "soundflow.chartPlatform")
        if let chart = charts.first(where: { $0.platform == platform }) { select(chart) }
    }
    func search(_ text: String) {
        searchTask?.cancel()
        guard !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { results = []; searching = false; return }
        results = []; searching = true
        let sources = Array(selectedSources)
        searchTask = Task {
            defer { searching = false }
            do { try await SoundFlowAPI.shared.search(text, sources: sources) { track in await MainActor.run { self.results.append(track) } } }
            catch is CancellationError {} catch { message = APIError.userFacingMessage(error) }
        }
    }
    func stopSearch() { searchTask?.cancel(); searching = false }

    func refreshDownloadAvailability() {
        Task {
            do { allowDownloads = try await SoundFlowAPI.shared.runtimeConfig().allowDownload }
            catch { allowDownloads = false }
            if allowDownloads { resumeDownloads() }
        }
    }

    func requestDownload(_ title: String, tracks: [Track]) {
        guard allowDownloads else { message = "本站已关闭下载，仅支持在线收听"; return }
        let unique = Array(Dictionary(tracks.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first }).values)
        guard !unique.isEmpty else { message = "暂无可下载曲目"; return }
        downloadSelection = DownloadSelection(title: title, tracks: unique)
    }

    func dismissDownloadSelection() { downloadSelection = nil }

    func requestPlaylistDownload(_ playlist: Playlist) {
        guard allowDownloads else { message = "本站已关闭下载，仅支持在线收听"; return }
        if !playlist.tracks.isEmpty { requestDownload(playlist.name, tracks: playlist.tracks); return }
        guard !playlist.id.isEmpty else { message = "这张歌单暂无可下载曲目"; return }
        Task {
            do {
                let detail = try await SoundFlowAPI.shared.discoveryDetail(playlist.id)
                requestDownload(playlist.name, tracks: detail.tracks)
            } catch { message = APIError.userFacingMessage(error) }
        }
    }

    func enqueueDownloads(_ tracks: [Track]) {
        guard !downloadSubmitting, !tracks.isEmpty else { return }
        downloadSubmitting = true
        defer { downloadSubmitting = false; downloadSelection = nil }
        let active = Set(downloadItems.filter { ["queued", "resolving", "downloading"].contains($0.status) }.map(\.key))
        var added = 0
        for track in tracks {
            guard !active.contains(track.id), !downloadItems.contains(where: { $0.key == track.id && $0.status == "done" }) else { continue }
            downloadItems.insert(DownloadRecord(key: track.id, track: Self.downloadMetadata(track)), at: 0)
            added += 1
        }
        persistDownloads()
        if added == 0 { message = "这些歌曲已下载或已在队列中"; return }
        resumeDownloads()
        message = "已加入 \(added) 首下载任务，文件保存到“文件”App 的 SoundFlow 文件夹"
    }

    func cancelDownload(_ key: String) {
        downloadTasks[key]?.cancel(); downloadTasks[key] = nil
        updateDownload(key) { $0.status = "cancelled"; $0.message = "已取消下载" }
    }

    func retryDownload(_ key: String) {
        guard let index = downloadItems.firstIndex(where: { $0.key == key }) else { return }
        downloadItems[index].status = "queued"; downloadItems[index].message = "等待重试"
        persistDownloads(); resumeDownloads()
    }

    func removeDownload(_ key: String) {
        downloadTasks[key]?.cancel(); downloadTasks[key] = nil
        downloadItems.removeAll { $0.key == key }
        persistDownloads()
    }

    private func resumeDownloads() {
        guard allowDownloads else { return }
        for record in downloadItems where record.status == "queued" && downloadTasks[record.key] == nil {
            let key = record.key
            downloadTasks[key] = Task { await self.performDownload(key) }
        }
    }

    private func performDownload(_ key: String) async {
        defer { downloadTasks[key] = nil }
        guard let track = downloadItems.first(where: { $0.key == key })?.track else { return }
        do {
            updateDownload(key) { $0.status = "resolving"; $0.message = "正在获取原始音源" }
            guard try await SoundFlowAPI.shared.runtimeConfig().allowDownload else { allowDownloads = false; throw APIError.message("本站已关闭下载") }
            let ticket = try await SoundFlowAPI.shared.prepareDownload(track)
            guard let url = URL(string: ticket.url) else { throw APIError.invalidURL }
            var request = URLRequest(url: url)
            ticket.headers.forEach { request.setValue($1, forHTTPHeaderField: $0) }
            updateDownload(key) { $0.status = "downloading"; $0.message = "正在下载原始音频" }
            let (temporaryURL, response) = try await URLSession.shared.download(for: request)
            guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else { throw APIError.message("音源下载失败，请稍后重试") }
            let ext = Self.safeAudioExtension(ticket.ext, response: http, url: url)
            let prefix = try Data(contentsOf: temporaryURL, options: .mappedIfSafe).prefix(512)
            let text = String(decoding: prefix, as: UTF8.self).trimmingCharacters(in: .whitespacesAndNewlines)
            let mime = (http.value(forHTTPHeaderField: "Content-Type") ?? "").lowercased()
            guard !text.hasPrefix("{") && !text.hasPrefix("<") && !text.hasPrefix("#EXTM3U") && !mime.contains("json") && !mime.hasPrefix("text/") else {
                throw APIError.message("音源没有返回可下载的音频文件")
            }
            let directory = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "SoundFlow", directoryHint: .isDirectory)
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
            var filename = Self.downloadFilename(track, ext: ext)
            var destination = directory.appending(path: filename)
            var suffix = 2
            while FileManager.default.fileExists(atPath: destination.path) {
                filename = Self.downloadFilename(track, ext: ext, suffix: suffix)
                destination = directory.appending(path: filename)
                suffix += 1
            }
            try FileManager.default.moveItem(at: temporaryURL, to: destination)
            var values = URLResourceValues(); values.isExcludedFromBackup = true
            var savedURL = destination; try? savedURL.setResourceValues(values)
            updateDownload(key) { $0.status = "done"; $0.message = "已保存到 SoundFlow 文件夹"; $0.filePath = destination.path; $0.filename = filename }
        } catch is CancellationError {
            updateDownload(key) { $0.status = "cancelled"; $0.message = "已取消下载" }
        } catch {
            updateDownload(key) { $0.status = "failed"; $0.message = APIError.userFacingMessage(error) }
        }
    }

    private func updateDownload(_ key: String, change: (inout DownloadRecord) -> Void) {
        guard let index = downloadItems.firstIndex(where: { $0.key == key }) else { return }
        change(&downloadItems[index]); persistDownloads()
    }

    private func persistDownloads() {
        guard let data = try? JSONEncoder().encode(downloadItems) else { return }
        UserDefaults.standard.set(data, forKey: "soundflow.downloads")
    }

    private static func downloadMetadata(_ track: Track) -> Track {
        var result = Track(); result.token = track.token; result.source = track.source; result.identifier = track.identifier
        result.songName = track.songName; result.singers = track.singers; result.album = track.album; result.ext = track.ext
        return result
    }

    private static func safeAudioExtension(_ hint: String, response: HTTPURLResponse, url: URL) -> String {
        let allowed = Set(["mp3", "flac", "m4a", "aac", "wav", "ogg", "opus", "ape", "webm", "aiff"])
        let mime = (response.value(forHTTPHeaderField: "Content-Type") ?? "").lowercased().split(separator: ";").first.map(String.init) ?? ""
        let byMime: [String: String] = ["audio/mpeg": "mp3", "audio/mp3": "mp3", "audio/flac": "flac", "audio/x-flac": "flac", "audio/mp4": "m4a", "audio/aac": "aac", "audio/wav": "wav", "audio/x-wav": "wav", "audio/ogg": "ogg", "application/ogg": "ogg", "audio/opus": "opus", "audio/webm": "webm", "audio/aiff": "aiff"]
        let path = url.pathExtension.lowercased()
        return [byMime[mime], path, hint.lowercased()].compactMap { $0 }.first(where: { allowed.contains($0) }) ?? "mp3"
    }

    private static func downloadFilename(_ track: Track, ext: String, suffix: Int = 1) -> String {
        func clean(_ value: String) -> String {
            let invalid = CharacterSet(charactersIn: "\\/:*?\"<>|").union(.controlCharacters)
            let cleaned = value.unicodeScalars.map { invalid.contains($0) || CharacterSet.newlines.contains($0) ? "_" : String($0) }.joined()
            return cleaned.trimmingCharacters(in: .whitespacesAndNewlines).trimmingCharacters(in: CharacterSet(charactersIn: "."))
        }
        let base = [clean(track.songName).isEmpty ? "未知曲目" : clean(track.songName), clean(track.singers)].filter { !$0.isEmpty }.joined(separator: " - ")
        return "\(base)\(suffix == 1 ? "" : " (\(suffix))").\(ext)"
    }
    func persist() {
        guard let data = try? JSONEncoder().encode(playlists) else { return }
        UserDefaults.standard.set(data, forKey: "soundflow.playlists")
    }
    var sortedPlaylists: [Playlist] {
        switch playlistSort {
        case "name": playlists.sorted { $0.name.localizedStandardCompare($1.name) == .orderedAscending }
        case "count": playlists.sorted { $0.tracks.count > $1.tracks.count }
        case "source": playlists.sorted { ($0.sourceLabel.isEmpty ? $0.source : $0.sourceLabel).localizedStandardCompare($1.sourceLabel.isEmpty ? $1.source : $1.sourceLabel) == .orderedAscending }
        default: playlists
        }
    }
    func setPlaylistSort(_ value: String) { playlistSort = value; UserDefaults.standard.set(value, forKey: "soundflow.playlistSort") }
    func clearPlaylists() {
        let wasSyncing = account.syncing
        libraryEpoch += 1
        accountSyncTask?.cancel(); accountSyncTask = nil
        playlists = []; persist()
        account.syncing = false; account.job = nil
        account.message = "本机歌单已清空，平台登录和服务端快照保留"
        if wasSyncing { Task { try? await AccountAPI.shared.cancelJob() } }
    }
    func addPlaylist(_ playlist: Playlist) {
        let existing = playlists.firstIndex { current in
            if !playlist.sourceKey.isEmpty { return current.sourceKey == playlist.sourceKey }
            return current.sourceKey.isEmpty && current.name == playlist.name
        }
        guard let index = existing else { playlists.insert(playlist, at: 0); persist(); return }
        let current = playlists[index]
        var seen = Set(current.tracks.map(\.id))
        let merged = current.tracks + playlist.tracks.filter { seen.insert($0.id).inserted }
        if playlist.sourceKey.isEmpty {
            var updated = current
            updated.tracks = merged
            if playlist.hasCustomName { updated.name = playlist.name; updated.hasCustomName = true }
            if updated.source.isEmpty { updated.source = playlist.source }
            if updated.url.isEmpty { updated.url = playlist.url }
            playlists[index] = updated
        } else {
            var updated = playlist
            updated.tracks = merged
            playlists[index] = updated
        }
        persist()
    }
    func importBackup(_ data: Data) {
        do {
            let payload = try JSONDecoder().decode(SyncPayload.self, from: data)
            guard !payload.playlists.isEmpty else { throw APIError.message("备份中没有歌单") }
            preservedPreferences = payload.preferences
            persistPreservedPreferences()
            payload.playlists.forEach(addPlaylist)
            message = "已导入 \(payload.playlists.count) 个歌单，共 \(payload.playlists.reduce(0) { $0 + $1.tracks.count }) 首歌曲"
        } catch {
            message = APIError.userFacingMessage(error)
        }
    }
    func createPlaylist(_ name: String) {
        let clean = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty else { message = "请输入歌单名称"; return }
        guard !playlists.contains(where: { $0.sourceKey.isEmpty && $0.name == clean }) else { message = "已有同名本地歌单"; return }
        playlists.insert(Playlist(name: clean, tracks: []), at: 0)
        persist()
    }
    func renamePlaylist(_ playlist: Playlist, to name: String) {
        guard let index = playlists.firstIndex(where: { $0.id == playlist.id }), playlists[index].sourceKey.isEmpty else { return }
        let clean = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty else { message = "请输入歌单名称"; return }
        guard !playlists.contains(where: { $0.id != playlist.id && $0.sourceKey.isEmpty && $0.name == clean }) else { message = "已有同名本地歌单"; return }
        playlists[index].name = clean
        playlists[index].hasCustomName = true
        persist()
    }
    func add(_ track: Track, to playlist: Playlist) {
        guard let index = playlists.firstIndex(where: { $0.id == playlist.id }), playlists[index].sourceKey.isEmpty else { return }
        guard !playlists[index].tracks.contains(where: { $0.id == track.id }) else { return }
        playlists[index].tracks.insert(track, at: 0)
        persist()
    }
    func remove(_ track: Track, from playlist: Playlist) {
        guard let index = playlists.firstIndex(where: { $0.id == playlist.id }), playlists[index].sourceKey.isEmpty else { return }
        playlists[index].tracks.removeAll { $0.id == track.id }
        persist()
    }
    func contains(_ track: Track, in playlist: Playlist) -> Bool { playlist.tracks.contains { $0.id == track.id } }
    func toggleFavorite(_ track: Track) {
        let key = track.id
        if let index = playlists.firstIndex(where: { $0.name == "我的私藏" && $0.sourceKey.isEmpty }) {
            if playlists[index].tracks.contains(where: { $0.id == key }) { playlists[index].tracks.removeAll { $0.id == key } }
            else { playlists[index].tracks.insert(track, at: 0) }
        } else { addPlaylist(Playlist(name: "我的私藏", tracks: [track])) }
        persist()
    }
    func isFavorite(_ track: Track) -> Bool { playlists.first(where: { $0.name == "我的私藏" && $0.sourceKey.isEmpty })?.tracks.contains(where: { $0.id == track.id }) ?? false }
    func deletePlaylist(_ playlist: Playlist) { playlists.removeAll { $0.id == playlist.id }; persist() }
    func importPlaylist(_ url: String, name: String) {
        let link = url.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !link.isEmpty else { message = "请粘贴歌单链接"; return }
        let customName = name.trimmingCharacters(in: .whitespacesAndNewlines)
        var pending = Playlist(name: customName.isEmpty ? "正在导入歌单…" : customName, tracks: [], url: link)
        pending.status = "parsing"
        pending.hasCustomName = !customName.isEmpty
        playlists.insert(pending, at: 0)
        persist()
        runPlaylistImport(pending)
    }

    func retryPlaylistImport(_ playlist: Playlist) {
        guard let index = playlists.firstIndex(where: { $0.id == playlist.id }), !playlists[index].url.isEmpty else { return }
        playlists[index].status = "parsing"
        playlists[index].errorMsg = ""
        persist()
        runPlaylistImport(playlists[index])
    }

    private func resumePlaylistImports() {
        for playlist in playlists where playlist.status == "parsing" && !playlist.url.isEmpty { runPlaylistImport(playlist) }
    }

    private func runPlaylistImport(_ pending: Playlist) {
        playlistImportTasks[pending.id]?.cancel()
        playlistImportTasks[pending.id] = Task {
            defer { playlistImportTasks[pending.id] = nil }
            do {
                let result = try await SoundFlowAPI.shared.parsePlaylist(pending.url)
                if let error = result.error { throw APIError.message(error) }
                guard !result.tracks.isEmpty else { throw APIError.message("这张歌单暂未返回曲目") }
                guard let index = playlists.firstIndex(where: { $0.id == pending.id }) else { return }
                playlists[index].name = pending.hasCustomName ? pending.name : result.title
                playlists[index].source = result.source
                playlists[index].sourceLabel = result.sourceLabel
                playlists[index].tracks = result.tracks
                playlists[index].status = "ready"
                playlists[index].errorMsg = ""
                persist()
                message = "已导入《\(playlists[index].name)》，共 \(result.tracks.count) 首"
            } catch is CancellationError {
            } catch {
                if let index = playlists.firstIndex(where: { $0.id == pending.id }) {
                    playlists[index].status = "error"
                    playlists[index].errorMsg = APIError.userFacingMessage(error)
                    persist()
                }
                message = APIError.userFacingMessage(error)
            }
        }
    }

    func previewPlaylist(_ url: String) {
        let link = url.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !link.isEmpty else { return }
        previewTask?.cancel()
        previewRequest += 1
        let request = previewRequest
        playlistPreviewLoading = true
        playlistPreview = nil
        previewTask = Task {
            defer { if request == previewRequest { playlistPreviewLoading = false; previewTask = nil } }
            do {
                let parsed = try await SoundFlowAPI.shared.parsePlaylist(link)
                guard request == previewRequest else { return }
                playlistPreview = parsed
            } catch is CancellationError {
            } catch {
                guard request == previewRequest else { return }
                playlistPreview = ParsePlaylistResponse(error: APIError.userFacingMessage(error))
            }
        }
    }

    func savePlaylistPreview(name: String = "") {
        guard let result = playlistPreview, result.error == nil, !result.tracks.isEmpty else { return }
        let title = name.trimmingCharacters(in: .whitespacesAndNewlines)
        var playlist = Playlist(name: title.isEmpty ? result.title : title, tracks: result.tracks, source: result.source)
        playlist.sourceLabel = result.sourceLabel
        addPlaylist(playlist)
        playlistPreview = nil
        message = "已保存《\(playlist.name)》，共 \(playlist.tracks.count) 首"
    }

    func clearPlaylistPreview() { previewRequest += 1; previewTask?.cancel(); previewTask = nil; playlistPreview = nil; playlistPreviewLoading = false }
    func importSync(_ value: String) async throws -> String {
        busy = true
        defer { busy = false }
        let payload: SyncPayload
        switch try SyncContent.parse(value) {
        case .backup(let local): payload = local
        case .remote(let base, let token): payload = try await SoundFlowAPI.shared.importSync(token, base: base)
        }
        guard !payload.playlists.isEmpty else { throw APIError.message("同步数据中没有可导入的歌单") }
        preservedPreferences = payload.preferences
        persistPreservedPreferences()
        payload.playlists.forEach(addPlaylist)
        return "已导入 \(payload.playlists.count) 个歌单，共 \(payload.playlists.reduce(0) { $0 + $1.tracks.count }) 首歌曲"
    }
    func exportBackup() -> URL? {
        let payload = SyncPayload(playlists: playlists, preferences: preservedPreferences)
        guard let data = try? JSONEncoder().encode(payload) else { return nil }
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("SoundFlow-backup.json")
        try? data.write(to: url, options: .atomic)
        return url
    }
    func createSyncCode() {
        syncCode = nil; syncURL = nil; syncExpiresAt = nil
        busy = true
        Task {
            defer { busy = false }
            do {
                let result = try await SoundFlowAPI.shared.createSync(SyncPayload(playlists: playlists, preferences: preservedPreferences))
                syncCode = result.code; syncURL = result.url; syncExpiresAt = Date().addingTimeInterval(TimeInterval(result.expiresIn))
            } catch { message = APIError.userFacingMessage(error) }
        }
    }
    private func persistPreservedPreferences() {
        guard let data = try? JSONEncoder().encode(preservedPreferences) else { return }
        UserDefaults.standard.set(data, forKey: "soundflow.backupPreferences")
    }
    func loadLyrics(force: Bool = false) {
        guard let track = player.current else { lyricDocument = LyricDocument(); return }
        let key = [track.source, track.identifier, track.songName, track.singers].joined(separator: "\u{0}")
        if !force, let cached = lyricCache[key] { lyricDocument = cached; lyricLoading = false; lyricError = nil; return }
        let embedded = LyricParser.parse(track.lyric)
        if !embedded.lines.isEmpty { lyricDocument = embedded; lyricCache[key] = embedded; lyricError = nil; lyricLoading = false; return }
        lyricTask?.cancel()
        lyricLoading = true; lyricError = nil; lyricDocument = LyricDocument()
        lyricTask = Task {
            defer { if player.current?.id == track.id { lyricLoading = false } }
            do {
                let raw = try await SoundFlowAPI.shared.lyrics(track)
                guard player.current?.id == track.id else { return }
                let document = LyricParser.parse(raw)
                lyricDocument = document
                lyricCache[key] = document
                if lyricCache.count > 32, let firstKey = lyricCache.keys.first { lyricCache.removeValue(forKey: firstKey) }
                lyricText = raw
            } catch is CancellationError {
            } catch {
                guard player.current?.id == track.id else { return }
                lyricError = APIError.userFacingMessage(error)
            }
        }
    }

    func loadPlatformAccounts(force: Bool = false) {
        guard !account.loading, force || !account.loaded else { return }
        account.loading = true
        account.message = nil
        Task {
            do {
                let overview = try await AccountAPI.shared.overview()
                let selected = overview.platforms.contains(where: { $0.id == account.selectedPlatform })
                    ? account.selectedPlatform : (overview.platforms.first?.id ?? "qq")
                let platform = overview.platforms.first(where: { $0.id == selected })
                let ids = account.loaded && account.selectedPlatform == selected
                    ? account.selectedPlaylistIDs.intersection(Set(platform?.catalog.map(\.id) ?? []))
                    : Set(platform?.catalog.map(\.id) ?? [])
                account.platforms = overview.platforms
                account.selectedPlatform = selected
                account.selectedPlaylistIDs = ids
                account.job = overview.job
                account.loaded = true
                account.loading = false
                account.message = nil
                if overview.job?.status == "running" { await watchAccountJob(overview.job) }
            } catch {
                account.loading = false
                account.message = APIError.userFacingMessage(error)
            }
        }
    }

    func selectAccountPlatform(_ platform: String) {
        guard let selected = account.platforms.first(where: { $0.id == platform }) else { return }
        if let qr = account.qr, !account.qrPlatform.isEmpty, account.qrPlatform != platform {
            let oldPlatform = account.qrPlatform
            stopAccountLoginTask()
            Task { try? await AccountAPI.shared.cancel(platform: oldPlatform, id: qr.id) }
            account.qr = nil
            account.qrPlatform = ""
        }
        account.selectedPlatform = platform
        account.selectedPlaylistIDs = Set(selected.catalog.map(\.id))
        account.message = nil
    }

    func connectPlatformAccount(_ platform: String, channel: QQLoginChannel = .qqMusic) {
        guard account.loaded, !account.loading, !account.syncing else { return }
        stopAccountLoginTask()
        let taskID = UUID()
        accountLoginTaskID = taskID
        accountLoginRunning = true
        accountLoginTask = Task { [weak self] in
            guard let self else { return }
            defer { self.finishAccountLoginTask(taskID) }
            do {
                if let old = account.qr, !account.qrPlatform.isEmpty {
                    try? await AccountAPI.shared.cancel(platform: account.qrPlatform, id: old.id)
                }
                try Task.checkCancellation()
                activeAccountLogin = nil
                account.qr = nil
                account.qrPlatform = ""
                account.message = "正在申请登录二维码…"
                let qr = try await AccountAPI.shared.start(platform: platform, channel: channel)
                try Task.checkCancellation()
                activeAccountLogin = (platform, qr)
                account.qr = qr
                account.qrPlatform = platform
                account.selectedPlatform = platform
                account.message = qr.hint
                await pollPlatformLogin(platform, qr: qr)
            } catch is CancellationError {
            } catch {
                if !Task.isCancelled {
                    activeAccountLogin = nil
                    account.qr = nil; account.qrPlatform = ""
                    account.message = APIError.userFacingMessage(error)
                }
            }
        }
    }

    func resumePlatformLoginIfNeeded() {
        guard let login = activeAccountLogin else { return }
        // 切回前台时独立核验一次服务端账号状态，即使后台轮询任务仍处于挂起状态。
        // 只在确实没有轮询任务时另开一条二维码轮询，避免重复消费二维码结果。
        if accountLoginResumeTask == nil {
            let resumeID = UUID()
            accountLoginResumeTaskID = resumeID
            accountLoginResumeTask = Task { [weak self] in
                guard let self else { return }
                defer { self.finishAccountLoginResumeTask(resumeID) }
                do {
                    let overview = try await AccountAPI.shared.overview()
                    guard self.activeAccountLogin?.qr.id == login.qr.id else { return }
                    if let profile = overview.platforms.first(where: { $0.id == login.platform })?.profile {
                        await self.completePlatformLogin(login.platform, profile: profile, expectedQRID: login.qr.id)
                        return
                    }
                } catch is CancellationError {
                    return
                } catch {
                    // 状态查询失败时继续二维码轮询，让轮询本身负责网络重试。
                }
            }
        }
        guard !accountLoginRunning else { return }
        account.message = "正在恢复平台登录状态…"
        let taskID = UUID()
        accountLoginTaskID = taskID
        accountLoginRunning = true
        accountLoginTask = Task { [weak self] in
            guard let self else { return }
            defer { self.finishAccountLoginTask(taskID) }
            await self.pollPlatformLogin(login.platform, qr: login.qr, immediately: true)
        }
    }

    private func pollPlatformLogin(_ platform: String, qr: AccountQR, immediately: Bool = false) async {
        var shouldPollImmediately = immediately
        var networkFailureCount = 0
        while activeAccountLogin?.qr.id == qr.id, Date().timeIntervalSince1970 * 1000 < qr.expiresAt {
            do {
                try Task.checkCancellation()
                if !shouldPollImmediately { try await Task.sleep(for: .seconds(2.5)) }
                shouldPollImmediately = false
                try Task.checkCancellation()
                let result = try await AccountAPI.shared.poll(platform: platform, id: qr.id)
                try Task.checkCancellation()
                networkFailureCount = 0
                if result.status == "connected" {
                    await completePlatformLogin(platform, profile: result.profile, expectedQRID: qr.id)
                    return
                }
                if result.status == "expired" {
                    await resolveExpiredPlatformLogin(platform, qr: qr, message: result.message)
                    return
                }
                if result.status == "failed" {
                    guard activeAccountLogin?.qr.id == qr.id else { return }
                    activeAccountLogin = nil
                    account.qr = nil; account.qrPlatform = ""
                    account.message = result.message ?? "平台登录未完成，请重新发起登录"
                    return
                }
                if result.status == "scanned" { account.message = "已扫码，请在平台 App 中确认登录" }
            } catch is CancellationError {
                return
            } catch {
                guard Self.isTemporaryNetworkError(error) else {
                    activeAccountLogin = nil
                    account.qr = nil; account.qrPlatform = ""
                    account.message = APIError.userFacingMessage(error)
                    return
                }
                networkFailureCount += 1
                let retrySeconds = min(pow(2.0, Double(min(networkFailureCount - 1, 3))), 8.0)
                account.message = "网络暂时中断，正在自动重试登录状态…"
                do {
                    try await Task.sleep(for: .seconds(retrySeconds))
                    shouldPollImmediately = true
                } catch { return }
            }
        }
        guard activeAccountLogin?.qr.id == qr.id else { return }
        await resolveExpiredPlatformLogin(platform, qr: qr)
    }

    private func resolveExpiredPlatformLogin(_ platform: String, qr: AccountQR, message: String? = nil) async {
        guard activeAccountLogin?.qr.id == qr.id else { return }
        var lastError: Error?
        // 平台授权完成和服务端保存 profile 之间可能有很短的延迟，连续确认几次再提示失效。
        for attempt in 0..<5 {
            guard activeAccountLogin?.qr.id == qr.id else { return }
            do {
                let overview = try await AccountAPI.shared.overview()
                lastError = nil
                if let profile = overview.platforms.first(where: { $0.id == platform })?.profile {
                    await completePlatformLogin(platform, profile: profile, expectedQRID: qr.id)
                    return
                }
            } catch is CancellationError {
                return
            } catch {
                lastError = error
            }
            if attempt < 4 {
                do { try await Task.sleep(for: .seconds(attempt == 0 ? 0.8 : 1.5)) }
                catch { return }
            }
        }
        guard activeAccountLogin?.qr.id == qr.id else { return }
        activeAccountLogin = nil
        account.qr = nil; account.qrPlatform = ""
        account.message = lastError == nil
            ? (message ?? "二维码已失效，请重新发起登录")
            : "登录状态暂时无法确认，请检查网络后刷新账号状态。"
    }

    private func completePlatformLogin(_ platform: String, profile: AccountProfile?, expectedQRID: String? = nil) async {
        if let expectedQRID, activeAccountLogin?.qr.id != expectedQRID { return }
        activeAccountLogin = nil
        account.qr = nil; account.qrPlatform = ""
        account.selectedPlatform = platform
        account.platforms = account.platforms.map { item in
            guard item.id == platform else { return item }
            var copy = item; copy.profile = profile; copy.catalog = []; return copy
        }
        account.message = "已连接\((profile?.name).map { "：\($0)" } ?? "")，正在读取歌单…"
        await loadConnectedPlatformCatalog(platform, profile: profile)
    }

    private func loadConnectedPlatformCatalog(_ platform: String, profile: AccountProfile?) async {
        for attempt in 0..<6 {
            do {
                let catalog = try await AccountAPI.shared.playlists(platform: platform).playlists
                try Task.checkCancellation()
                account.platforms = account.platforms.map { item in
                    guard item.id == platform else { return item }
                    var copy = item; copy.profile = profile; copy.catalog = catalog; return copy
                }
                account.selectedPlaylistIDs = Set(catalog.map(\.id))
                account.message = "已连接\((profile?.name).map { "：\($0)" } ?? "")，读取到 \(catalog.count) 张歌单"
                return
            } catch is CancellationError {
                return
            } catch {
                guard Self.isTemporaryNetworkError(error), attempt < 5 else {
                    account.message = "账号已连接，但读取歌单失败：\(APIError.userFacingMessage(error))；可点“刷新”重试"
                    return
                }
                account.message = "账号已连接，网络中断，正在重试读取歌单…"
                do { try await Task.sleep(for: .seconds(min(pow(2.0, Double(attempt)), 8.0))) }
                catch { return }
            }
        }
    }

    private static func isTemporaryNetworkError(_ error: Error) -> Bool {
        let value = error as NSError
        guard value.domain == NSURLErrorDomain else { return false }
        let temporaryCodes: Set<Int> = [
            URLError.Code.timedOut.rawValue, URLError.Code.networkConnectionLost.rawValue,
            URLError.Code.notConnectedToInternet.rawValue, URLError.Code.cannotConnectToHost.rawValue,
            URLError.Code.cannotFindHost.rawValue, URLError.Code.dnsLookupFailed.rawValue,
            URLError.Code.internationalRoamingOff.rawValue, URLError.Code.dataNotAllowed.rawValue
        ]
        return temporaryCodes.contains(value.code)
    }

    func cancelPlatformLogin() {
        let platform = account.qrPlatform
        let qr = account.qr
        stopAccountLoginTask()
        account.qr = nil; account.qrPlatform = ""; account.message = "已取消登录"
        if let qr, !platform.isEmpty { Task { try? await AccountAPI.shared.cancel(platform: platform, id: qr.id) } }
    }

    private func stopAccountLoginTask() {
        accountLoginTask?.cancel()
        accountLoginTask = nil
        accountLoginTaskID = nil
        accountLoginRunning = false
        accountLoginResumeTask?.cancel()
        accountLoginResumeTask = nil
        accountLoginResumeTaskID = nil
        activeAccountLogin = nil
    }

    private func finishAccountLoginTask(_ taskID: UUID) {
        guard accountLoginTaskID == taskID else { return }
        accountLoginTask = nil
        accountLoginTaskID = nil
        accountLoginRunning = false
    }

    private func finishAccountLoginResumeTask(_ taskID: UUID) {
        guard accountLoginResumeTaskID == taskID else { return }
        accountLoginResumeTask = nil
        accountLoginResumeTaskID = nil
    }

    func refreshPlatformCatalog(_ platform: String) {
        guard !account.syncing else { return }
        account.loading = true; account.message = "正在读取平台歌单…"
        Task {
            do {
                let catalog = try await AccountAPI.shared.playlists(platform: platform).playlists
                account.platforms = account.platforms.map { item in
                    guard item.id == platform else { return item }
                    var copy = item; copy.catalog = catalog; return copy
                }
                account.selectedPlaylistIDs = Set(catalog.map(\.id))
                account.loading = false; account.message = "已读取 \(catalog.count) 张歌单"
            } catch { account.loading = false; account.message = APIError.userFacingMessage(error) }
        }
    }

    func toggleAccountPlaylist(_ id: String) {
        if account.selectedPlaylistIDs.contains(id) { account.selectedPlaylistIDs.remove(id) }
        else { account.selectedPlaylistIDs.insert(id) }
    }
    func selectAllAccountPlaylists(_ selected: Bool) {
        let catalog = account.platforms.first(where: { $0.id == account.selectedPlatform })?.catalog ?? []
        account.selectedPlaylistIDs = selected ? Set(catalog.map(\.id)) : []
    }

    func logoutPlatformAccount(_ platform: String) {
        Task {
            do {
                try await AccountAPI.shared.logout(platform: platform)
                account.platforms = account.platforms.map { item in
                    guard item.id == platform else { return item }
                    var copy = item; copy.profile = nil; copy.catalog = []; return copy
                }
                if account.selectedPlatform == platform { account.selectedPlaylistIDs = [] }
                account.message = "已退出平台账号，已保存的本地歌单不受影响"
            } catch { account.message = APIError.userFacingMessage(error) }
        }
    }

    func syncAccountPlaylists(_ platform: String, downloadAfter: Bool = false) {
        let ids = Array(account.selectedPlaylistIDs)
        guard !ids.isEmpty, !account.syncing else { return }
        accountSyncTask?.cancel()
        accountSyncTask = Task {
            do {
                account.syncing = true; account.message = "正在启动歌单同步…"
                let job = try await AccountAPI.shared.sync(platform: platform, ids: ids).job
                account.job = job
                await watchAccountJob(job, downloadAfter: downloadAfter)
            } catch is CancellationError {
            } catch { account.syncing = false; account.message = APIError.userFacingMessage(error) }
        }
    }

    func cancelAccountSync() {
        guard account.syncing else { return }
        Task { try? await AccountAPI.shared.cancelJob(); account.message = "正在取消同步…" }
    }

    func restoreAccountSnapshot() {
        guard !account.syncing else { return }
        account.loading = true
        Task {
            defer { account.loading = false }
            do {
                let result = try await AccountAPI.shared.jobResult()
                guard !result.playlists.isEmpty else { throw APIError.message("服务端暂无已完成的歌单快照") }
                result.playlists.forEach(addPlaylist)
                account.message = "已恢复 \(result.playlists.count) 张服务端歌单快照"
            } catch { account.message = APIError.userFacingMessage(error) }
        }
    }

    func refreshSyncedPlaylists(_ platform: String) {
        let available = Set(account.platforms.first(where: { $0.id == platform })?.catalog.map(\.id) ?? [])
        let ids = playlists.filter { $0.platform == platform && !$0.sourceKey.isEmpty }
            .map(\.platformPlaylistID).filter { available.contains($0) }
        guard !ids.isEmpty else { message = "本机暂无可刷新的已同步歌单，请先选择目录同步"; return }
        accountSyncTask?.cancel()
        accountSyncTask = Task {
            do {
                account.syncing = true
                let job = try await AccountAPI.shared.sync(platform: platform, ids: Array(Set(ids))).job
                account.job = job
                await watchAccountJob(job)
            } catch is CancellationError {
            } catch { account.syncing = false; account.message = APIError.userFacingMessage(error) }
        }
    }

    private func watchAccountJob(_ initial: AccountJob?, downloadAfter: Bool = false) async {
        let epoch = libraryEpoch
        var job = initial
        account.syncing = job?.status == "running" || account.syncing
        while job?.status == "running" {
            account.job = job
            account.message = "同步中 \(job?.completed ?? 0)/\(job?.total ?? 0) · \(job?.current.isEmpty == false ? job!.current : "正在读取歌单")"
            do { try await Task.sleep(for: .seconds(1.5)); job = try await AccountAPI.shared.job().job }
            catch is CancellationError { account.syncing = false; return }
            catch { account.syncing = false; account.message = APIError.userFacingMessage(error); return }
        }
        let result = try? await AccountAPI.shared.jobResult()
        guard epoch == libraryEpoch else { account.syncing = false; account.message = "已忽略清空前的同步结果，可重新选择歌单同步"; return }
        if let result, !result.playlists.isEmpty { result.playlists.forEach(addPlaylist) }
        let finished = result?.job ?? job
        account.job = finished; account.syncing = false
        let count = result?.playlists.count ?? 0
        switch finished?.status {
        case "completed": account.message = "同步完成，已更新 \(count) 张歌单"
        case "partial": account.message = "部分歌单同步失败，已更新 \(count) 张；\(finished?.errors.first?.error ?? "请检查失败详情")"
        case "cancelled": account.message = "同步已取消，已保存已完成的歌单"
        case "interrupted": account.message = finished?.error.isEmpty == false ? finished!.error : "服务重启中断了同步，已完成的歌单已保留"
        case "failed": account.message = finished?.error.isEmpty == false ? finished!.error : "同步失败，旧歌单内容已保留"
        default: account.message = count > 0 ? "已更新 \(count) 张歌单" : "没有可保存的同步结果"
        }
        let warnings = finished?.warnings.map { "\($0.name)：\($0.warning)" }.joined(separator: "；") ?? ""
        if !warnings.isEmpty { account.message? += "\n\(warnings)" }
        if downloadAfter, ["completed", "partial"].contains(finished?.status ?? ""), let result, allowDownloads {
            requestDownload("所选平台歌单", tracks: result.playlists.flatMap(\.tracks))
        }
    }
}
