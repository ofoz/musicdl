import Foundation

final class SoundFlowAPI: @unchecked Sendable {
    static let baseURL = "https://music.dbas.fun"
    static let shared = SoundFlowAPI()
    private let session: URLSession
    private let decoder = JSONDecoder()
    private let encoder = JSONEncoder()

    private init() {
        let config = URLSessionConfiguration.default
        config.timeoutIntervalForRequest = 30
        config.timeoutIntervalForResource = 300
        session = URLSession(configuration: config)
    }

    static func absolute(_ value: String) -> String {
        if value.hasPrefix("http") { return value }
        return baseURL + (value.hasPrefix("/") ? value : "/" + value)
    }
    private func url(_ path: String, query: [URLQueryItem] = []) throws -> URL {
        var c = URLComponents(string: Self.absolute(path))!
        c.queryItems = query.isEmpty ? nil : query
        guard let url = c.url else { throw APIError.invalidURL }
        return url
    }
    private func get<T: Decodable & Sendable>(_ path: String, query: [URLQueryItem] = []) async throws -> T {
        let (data, response) = try await session.data(from: url(path, query: query))
        try validate(data, response)
        return try decoder.decode(T.self, from: data)
    }
    private func post<B: Encodable & Sendable, T: Decodable & Sendable>(_ path: String, body: B) async throws -> T {
        var request = URLRequest(url: try url(path))
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = try encoder.encode(body)
        let (data, response) = try await session.data(for: request)
        try validate(data, response)
        return try decoder.decode(T.self, from: data)
    }
    private func validate(_ data: Data, _ response: URLResponse) throws {
        guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            if let error = try? decoder.decode(ServerError.self, from: data), !error.error.isEmpty { throw APIError.message(error.error) }
            throw APIError.message("服务暂时不可用，请稍后重试")
        }
    }

    func charts() async throws -> [Chart] { try await get("/api/charts", query: [], as: ChartsResponse.self).charts }
    func runtimeConfig() async throws -> RuntimeConfig { try await get("/api/config") }
    func prepareDownload(_ track: Track, refresh: Bool = false) async throws -> DownloadTicket {
        let request = DownloadPrepareRequest(track: track, refresh: refresh)
        let ticket: DownloadTicket = try await post("/api/download/prepare", body: request)
        guard let url = URL(string: ticket.url), url.scheme == "https", let host = url.host,
              host != URL(string: Self.baseURL)?.host, url.user == nil,
              !url.path.hasPrefix("/api/") else {
            throw APIError.message("未取得安全的音源直链，已停止下载")
        }
        return ticket
    }
    func discover() async throws -> [Playlist] { try await get("/api/discover/playlists", query: [], as: DiscoveryResponse.self).playlists }
    func discoveryDetail(_ id: String) async throws -> Playlist {
        guard id.range(of: "^[0-9]+$", options: .regularExpression) != nil else { throw APIError.message("歌单编号无效") }
        return try await get("/api/discover/playlists/\(id)")
    }
    private func get<T: Decodable & Sendable>(_ path: String, query: [URLQueryItem] = [], as type: T.Type) async throws -> T {
        let (data, response) = try await session.data(from: url(path, query: query))
        try validate(data, response)
        return try decoder.decode(T.self, from: data)
    }
    func chart(_ id: String) async throws -> ChartDetail { try await get("/api/charts/\(id)") }
    func sources() async throws -> [Source] { try await get("/api/sources", query: [], as: SourcesResponse.self).sources }
    func search(_ keyword: String, sources: [String], onTrack: @escaping @Sendable (Track) async -> Void) async throws {
        let request = URLRequest(url: try url("/api/search/stream", query: [URLQueryItem(name: "q", value: keyword), URLQueryItem(name: "sources", value: sources.joined(separator: ","))]))
        let (bytes, response) = try await session.bytes(for: request)
        guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else { throw APIError.message("搜索失败，请重试") }
        var event = ""
        for try await line in bytes.lines {
            try Task.checkCancellation()
            if line.hasPrefix("event: ") { event = String(line.dropFirst(7)); continue }
            guard line.hasPrefix("data: ") else { continue }
            let raw = Data(line.dropFirst(6).utf8)
            if event == "result", let track = try? decoder.decode(Track.self, from: raw) { await onTrack(track) }
            if event == "done" { return }
            event = ""
        }
    }
    func parsePlaylist(_ value: String) async throws -> ParsePlaylistResponse { try await post("/api/playlist/parse", body: URLBody(url: value)) }
    func activate(_ tracks: [Track]) async throws -> [Track] {
        let result: TracksResponse = try await post("/api/playlist/activate", body: TracksBody(tracks: tracks))
        guard result.tracks.count == tracks.count else { throw APIError.message(result.error ?? "歌单曲目加载不完整，请重试") }
        return result.tracks
    }
    func resolve(_ track: Track) async throws -> Track {
        let result: ResolveResponse = try await post("/api/track/resolve", body: track)
        guard let resolved = result.track else { throw APIError.message(result.error ?? "这首歌暂时无法播放") }
        return resolved
    }
    func lyrics(_ track: Track) async throws -> String {
        let token = track.token.isEmpty ? "metadata" : track.token
        let query = [URLQueryItem(name: "source", value: track.source), URLQueryItem(name: "song_name", value: track.songName), URLQueryItem(name: "singers", value: track.singers), URLQueryItem(name: "song_id", value: track.identifier)]
        return try await get("/api/lyric/\(token)", query: query, as: LyricResponse.self).lyric
    }
    func importSync(_ token: String, base: String = baseURL) async throws -> SyncPayload {
        guard let url = URL(string: base + "/api/sync/get/" + token) else { throw APIError.invalidURL }
        let (data, response) = try await URLSession.shared.data(from: url)
        try validate(data, response)
        let result = try decoder.decode(SyncGetResponse.self, from: data)
        guard result.success, let payload = result.data else { throw APIError.message(result.error ?? "同步码无效或已过期") }
        return payload
    }
    func createSync(_ payload: SyncPayload) async throws -> SyncCreateResponse {
        struct Response: Decodable, Sendable { var success = false; var code = ""; var url = ""; var expires = 900; var error: String?; enum CodingKeys: String, CodingKey { case success, code, url, error; case expires = "expires_in" } }
        let result: Response = try await post("/api/sync/create", body: payload)
        guard result.success else { throw APIError.message(result.error ?? "同步码生成失败") }
        return SyncCreateResponse(success: result.success, code: result.code, url: result.url, expiresIn: result.expires, error: result.error)
    }
}

private struct ServerError: Decodable, Sendable { var error = "" }
private struct URLBody: Encodable, Sendable { var url: String }
private struct TracksBody: Encodable, Sendable { var tracks: [Track] }
private struct DownloadPrepareRequest: Encodable, Sendable {
    var token: String
    var source: String
    var identifier: String
    var songName: String
    var singers: String
    var album: String
    var ext: String
    var refresh: Bool
    enum CodingKeys: String, CodingKey {
        case token, source, identifier, singers, album, ext, refresh
        case songName = "song_name"
    }
    init(track: Track, refresh: Bool) {
        token = track.token; source = track.source; identifier = track.identifier
        songName = track.songName; singers = track.singers; album = track.album
        ext = track.ext; self.refresh = refresh
    }
}
enum APIError: LocalizedError {
    case invalidURL, message(String)

    var errorDescription: String? {
        switch self { case .invalidURL: "地址无效"; case .message(let value): value }
    }

    static func userFacingMessage(_ error: Error) -> String {
        if isConnectionFailure(error) { return "网络连接失败，请检查网络连接后重试。" }
        return error.localizedDescription
    }

    static func isTemporaryNetworkFailure(_ error: Error) -> Bool {
        guard let code = urlErrorCode(error) else { return false }
        let temporaryCodes: Set<Int> = [
            URLError.Code.timedOut.rawValue, URLError.Code.networkConnectionLost.rawValue,
            URLError.Code.notConnectedToInternet.rawValue, URLError.Code.cannotConnectToHost.rawValue,
            URLError.Code.cannotFindHost.rawValue, URLError.Code.dnsLookupFailed.rawValue,
            URLError.Code.internationalRoamingOff.rawValue, URLError.Code.dataNotAllowed.rawValue,
            URLError.Code.resourceUnavailable.rawValue, URLError.Code.cannotLoadFromNetwork.rawValue
        ]
        return temporaryCodes.contains(code)
    }

    private static func isConnectionFailure(_ error: Error) -> Bool {
        guard let code = urlErrorCode(error) else { return false }
        return code != URLError.Code.cancelled.rawValue
    }

    private static func urlErrorCode(_ error: Error) -> Int? {
        var current: NSError? = error as NSError
        for _ in 0..<16 {
            guard let value = current else { break }
            if value.domain == NSURLErrorDomain { return value.code }
            current = value.userInfo[NSUnderlyingErrorKey] as? NSError
        }
        return nil
    }
}
