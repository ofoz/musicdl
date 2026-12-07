import Foundation

enum SyncContent {
    enum Parsed { case remote(baseURL: String, token: String); case backup(SyncPayload) }

    static func compact(_ payload: SyncPayload) throws -> String {
        let playlists = payload.playlists.map { playlist in
            CompactPlaylist(name: playlist.name, sourceKey: playlist.sourceKey, platform: playlist.platform,
                            accountID: playlist.accountID, playlistID: playlist.platformPlaylistID,
                            relation: playlist.relation, syncedAt: String(playlist.syncedAt),
                            tracks: playlist.tracks.map { [$0.songName, $0.singers, $0.source, $0.identifier, $0.duration, $0.album] })
        }
        let encoded = try JSONEncoder().encode(CompactBackup(preferences: payload.preferences, playlists: playlists))
        guard let json = String(data: encoded, encoding: .utf8) else { throw APIError.message("无法生成离线备份") }
        var allowed = CharacterSet.alphanumerics
        allowed.insert(charactersIn: "-_.!~*'()")
        guard let percentEncoded = json.addingPercentEncoding(withAllowedCharacters: allowed) else { throw APIError.message("无法编码离线备份") }
        return "SF1:" + Data(percentEncoded.utf8).base64EncodedString()
    }

    static func parse(_ raw: String) throws -> Parsed {
        let text = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { throw APIError.message("请输入同步码或同步链接") }
        if text.hasPrefix("SF1:") {
            guard let bytes = Data(base64Encoded: String(text.dropFirst(4))),
                  let percentText = String(data: bytes, encoding: .utf8),
                  let json = percentText.removingPercentEncoding,
                  let data = json.data(using: .utf8) else { throw APIError.message("离线歌单二维码内容不完整") }
            let compact = try JSONDecoder().decode(CompactBackup.self, from: data)
            guard !compact.playlists.isEmpty else { throw APIError.message("二维码中没有歌单") }
            let playlists = compact.playlists.enumerated().map { index, value -> Playlist in
                let tracks = value.tracks.map { fields -> Track in
                    var track = Track(); track.songName = fields[safe: 0] ?? "未知曲目"
                    track.singers = fields[safe: 1] ?? "未知歌手"; track.source = fields[safe: 2] ?? "QQMusicClient"
                    track.identifier = fields[safe: 3] ?? ""; track.duration = fields[safe: 4] ?? "00:00"
                    track.album = fields[safe: 5] ?? ""
                    return track
                }
                var playlist = Playlist(name: value.name.isEmpty ? "同步歌单 \(index + 1)" : value.name, tracks: tracks, source: value.platform)
                playlist.sourceKey = value.sourceKey; playlist.platform = value.platform; playlist.accountID = value.accountID
                playlist.platformPlaylistID = value.playlistID; playlist.relation = value.relation
                playlist.syncedAt = Int64(value.syncedAt) ?? 0
                if !value.sourceKey.isEmpty { playlist.id = "account_\(value.sourceKey)" }
                return playlist
            }
            return .backup(SyncPayload(playlists: playlists, preferences: compact.preferences))
        }
        if text.hasPrefix("{") {
            let payload = try JSONDecoder().decode(SyncPayload.self, from: Data(text.utf8))
            guard !payload.playlists.isEmpty else { throw APIError.message("备份中没有歌单") }
            return .backup(payload)
        }
        if text.contains("#sync=") {
            let token = String(text.components(separatedBy: "#sync=").last?.split(separator: "&").first ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            guard token.range(of: "^[A-Za-z0-9_-]{6,128}$", options: .regularExpression) != nil else { throw APIError.message("同步链接格式无效") }
            if text.hasPrefix("#sync=") { return .remote(baseURL: SoundFlowAPI.baseURL, token: token) }
            guard let components = URLComponents(string: text), ["https", "http"].contains(components.scheme?.lowercased() ?? ""),
                  let host = components.host, components.user == nil, components.password == nil else { throw APIError.message("同步链接地址无效") }
            let path = (components.path == "/" ? "" : components.path).trimmingCharacters(in: CharacterSet(charactersIn: "/"))
            return .remote(baseURL: "\(components.scheme!)://\(host)\(path.isEmpty ? "" : "/" + path)", token: token)
        }
        if text.range(of: "^(?:[0-9]{6}|[a-fA-F0-9]{12})$", options: .regularExpression) != nil {
            return .remote(baseURL: SoundFlowAPI.baseURL, token: text)
        }
        throw APIError.message("请输入六位数字同步码、完整同步链接或离线备份二维码")
    }
}

private struct CompactBackup: Codable {
    var preferences: [String: JSONValue] = [:]
    var playlists: [CompactPlaylist] = []
    enum CodingKeys: String, CodingKey { case preferences = "p"; case playlists = "l" }
    init(preferences: [String: JSONValue] = [:], playlists: [CompactPlaylist] = []) { self.preferences = preferences; self.playlists = playlists }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        preferences = try c.decodeIfPresent([String: JSONValue].self, forKey: .preferences) ?? [:]
        playlists = try c.decodeIfPresent([CompactPlaylist].self, forKey: .playlists) ?? []
    }
}

private struct CompactPlaylist: Codable {
    var name = ""; var sourceKey = ""; var platform = ""; var accountID = ""; var playlistID = ""; var relation = ""; var syncedAt = ""; var tracks: [[String]] = []
    enum CodingKeys: String, CodingKey { case name = "n", sourceKey = "k", platform = "s", accountID = "a", playlistID = "i", relation = "r", syncedAt = "u", tracks = "t" }
    init(name: String, sourceKey: String, platform: String, accountID: String, playlistID: String, relation: String, syncedAt: String, tracks: [[String]]) {
        self.name = name; self.sourceKey = sourceKey; self.platform = platform; self.accountID = accountID
        self.playlistID = playlistID; self.relation = relation; self.syncedAt = syncedAt; self.tracks = tracks
    }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? ""; sourceKey = try c.decodeIfPresent(String.self, forKey: .sourceKey) ?? ""
        platform = try c.decodeIfPresent(String.self, forKey: .platform) ?? ""; accountID = try c.decodeIfPresent(String.self, forKey: .accountID) ?? ""
        playlistID = try c.decodeIfPresent(String.self, forKey: .playlistID) ?? ""; relation = try c.decodeIfPresent(String.self, forKey: .relation) ?? ""
        if let value = try? c.decode(String.self, forKey: .syncedAt) { syncedAt = value }
        else if let value = try? c.decode(Int64.self, forKey: .syncedAt) { syncedAt = String(value) }
        else { syncedAt = "0" }
        tracks = try c.decodeIfPresent([[String]].self, forKey: .tracks) ?? []
    }
}

private extension Collection {
    subscript(safe index: Index) -> Element? { indices.contains(index) ? self[index] : nil }
}
