import Foundation

struct Track: Codable, Identifiable, Hashable, Sendable {
    var token = ""
    var source = ""
    var sourceLabel = ""
    var sourceShort = ""
    var songName = "未知曲目"
    var singers = "未知艺人"
    var album = ""
    var duration = ""
    var fileSize = ""
    var ext = "mp3"
    var lossless = false
    var qualityType = ""
    var qualityLabel = ""
    var identifier = ""
    var coverURL = ""
    var hasLyric = false
    var lyric = ""
    var streamURL = ""
    var downloadURL = ""

    var id: String { "\(source):\(identifier.isEmpty ? token : identifier):\(songName):\(singers)" }
    var artistLine: String { [singers, sourceShort.isEmpty ? sourceLabel : sourceShort].filter { !$0.isEmpty }.joined(separator: " · ") }
    var playableURL: URL? { URL(string: streamURL.isEmpty ? SoundFlowAPI.baseURL + "/api/stream/\(token)" : SoundFlowAPI.absolute(streamURL)) }

    enum CodingKeys: String, CodingKey {
        case token, source, singers, album, duration, ext, lossless, identifier, lyric
        case sourceLabel = "source_label", sourceShort = "source_short", songName = "song_name"
        case fileSize = "file_size", qualityType = "quality_type", qualityLabel = "quality_label"
        case coverURL = "cover_url", hasLyric = "has_lyric", streamURL = "stream_url", downloadURL = "download_url"
    }

    init() {}
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        token = try c.decodeIfPresent(String.self, forKey: .token) ?? ""
        source = try c.decodeIfPresent(String.self, forKey: .source) ?? ""
        sourceLabel = try c.decodeIfPresent(String.self, forKey: .sourceLabel) ?? ""
        sourceShort = try c.decodeIfPresent(String.self, forKey: .sourceShort) ?? ""
        songName = try c.decodeIfPresent(String.self, forKey: .songName) ?? "未知曲目"
        singers = try c.decodeIfPresent(String.self, forKey: .singers) ?? "未知艺人"
        album = try c.decodeIfPresent(String.self, forKey: .album) ?? ""
        duration = try c.decodeIfPresent(String.self, forKey: .duration) ?? ""
        fileSize = try c.decodeIfPresent(String.self, forKey: .fileSize) ?? ""
        ext = try c.decodeIfPresent(String.self, forKey: .ext) ?? "mp3"
        lossless = try c.decodeIfPresent(Bool.self, forKey: .lossless) ?? false
        qualityType = try c.decodeIfPresent(String.self, forKey: .qualityType) ?? ""
        qualityLabel = try c.decodeIfPresent(String.self, forKey: .qualityLabel) ?? ""
        identifier = try c.decodeIfPresent(String.self, forKey: .identifier) ?? ""
        coverURL = try c.decodeIfPresent(String.self, forKey: .coverURL) ?? ""
        hasLyric = try c.decodeIfPresent(Bool.self, forKey: .hasLyric) ?? false
        lyric = try c.decodeIfPresent(String.self, forKey: .lyric) ?? ""
        streamURL = try c.decodeIfPresent(String.self, forKey: .streamURL) ?? ""
        downloadURL = try c.decodeIfPresent(String.self, forKey: .downloadURL) ?? ""
    }
}

struct Playlist: Codable, Identifiable, Hashable, Sendable {
    var name = "未命名歌单"
    var tracks: [Track] = []
    var id = UUID().uuidString
    var source = ""
    var sourceLabel = ""
    var coverURL = ""
    var status = "ready"
    var hasCustomName = false
    var url = ""
    var errorMsg = ""
    var sourceKey = ""
    var platform = ""
    var accountID = ""
    var platformPlaylistID = ""
    var relation = ""
    var syncedAt: Int64 = 0

    // 平台同步歌单也属于我的歌单；sourceKey 仅限制编辑，不限制抽取。
    var isPlayableForDraw: Bool {
        (status.isEmpty || status == "ready") && tracks.contains {
            !$0.songName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        }
    }

    enum CodingKeys: String, CodingKey {
        case name, tracks, id, source, status, url, platform, relation
        case sourceLabel = "source_label", coverURL = "cover_url", hasCustomName
        case errorMsg, sourceKey = "source_key", accountID = "account_id"
        case platformPlaylistID = "platform_playlist_id", syncedAt = "synced_at"
    }
    init(name: String, tracks: [Track], source: String = "", url: String = "") {
        self.name = name; self.tracks = tracks; self.source = source; self.url = url
    }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? "未命名歌单"
        tracks = try c.decodeIfPresent([Track].self, forKey: .tracks) ?? []
        id = try c.decodeIfPresent(String.self, forKey: .id) ?? UUID().uuidString
        source = try c.decodeIfPresent(String.self, forKey: .source) ?? ""
        sourceLabel = try c.decodeIfPresent(String.self, forKey: .sourceLabel) ?? ""
        coverURL = try c.decodeIfPresent(String.self, forKey: .coverURL) ?? ""
        status = try c.decodeIfPresent(String.self, forKey: .status) ?? "ready"
        hasCustomName = try c.decodeIfPresent(Bool.self, forKey: .hasCustomName) ?? false
        url = try c.decodeIfPresent(String.self, forKey: .url) ?? ""
        errorMsg = try c.decodeIfPresent(String.self, forKey: .errorMsg) ?? ""
        sourceKey = try c.decodeIfPresent(String.self, forKey: .sourceKey) ?? ""
        platform = try c.decodeIfPresent(String.self, forKey: .platform) ?? ""
        accountID = try c.decodeIfPresent(String.self, forKey: .accountID) ?? ""
        platformPlaylistID = try c.decodeIfPresent(String.self, forKey: .platformPlaylistID) ?? ""
        relation = try c.decodeIfPresent(String.self, forKey: .relation) ?? ""
        syncedAt = try c.decodeIfPresent(Int64.self, forKey: .syncedAt) ?? 0
    }
}

struct Chart: Codable, Identifiable, Hashable, Sendable {
    var id: String
    var platform: String
    var title: String
    var subtitle: String
    var sourceLabel: String
    enum CodingKeys: String, CodingKey { case id, platform, title, subtitle; case sourceLabel = "source_label" }
}
struct ChartsResponse: Decodable, Sendable { var charts: [Chart] = [] }
struct DiscoveryResponse: Decodable, Sendable { var playlists: [Playlist] = [] }
struct ChartDetail: Decodable, Sendable { var id = ""; var title = ""; var tracks: [Track] = []; var updateTime = ""; var stale = false; enum CodingKeys: String, CodingKey { case id, title, tracks, stale; case updateTime = "update_time" } }
struct SourcesResponse: Decodable, Sendable { var sources: [Source] = [] }
struct Source: Codable, Identifiable, Sendable { var id: String; var label: String; var short: String; var isDefault: Bool; enum CodingKeys: String, CodingKey { case id, label, short; case isDefault = "default" } }
struct ParsePlaylistResponse: Decodable, Sendable { var source = ""; var sourceLabel = ""; var title = ""; var count = 0; var tracks: [Track] = []; var error: String?; enum CodingKeys: String, CodingKey { case source, title, count, tracks, error; case sourceLabel = "source_label" } }
struct TracksResponse: Decodable, Sendable { var tracks: [Track] = []; var error: String? }
struct ResolveResponse: Decodable, Sendable { var track: Track?; var error: String? }
struct LyricResponse: Decodable, Sendable { var lyric = "" }
struct SyncGetResponse: Decodable, Sendable { var success = false; var data: SyncPayload?; var error: String? }
enum JSONValue: Codable, Hashable, Sendable {
    case string(String), number(Double), bool(Bool), object([String: JSONValue]), array([JSONValue]), null
    init(from decoder: Decoder) throws {
        let c = try decoder.singleValueContainer()
        if c.decodeNil() { self = .null }
        else if let v = try? c.decode(Bool.self) { self = .bool(v) }
        else if let v = try? c.decode(Double.self) { self = .number(v) }
        else if let v = try? c.decode(String.self) { self = .string(v) }
        else if let v = try? c.decode([String: JSONValue].self) { self = .object(v) }
        else if let v = try? c.decode([JSONValue].self) { self = .array(v) }
        else { throw DecodingError.dataCorruptedError(in: c, debugDescription: "无效的 JSON 值") }
    }
    func encode(to encoder: Encoder) throws {
        var c = encoder.singleValueContainer()
        switch self { case .string(let v): try c.encode(v); case .number(let v): try c.encode(v); case .bool(let v): try c.encode(v); case .object(let v): try c.encode(v); case .array(let v): try c.encode(v); case .null: try c.encodeNil() }
    }
}
struct SyncPayload: Codable, Sendable {
    var playlists: [Playlist]
    var preferences: [String: JSONValue] = [:]

    enum CodingKeys: String, CodingKey { case playlists, preferences }
    init(playlists: [Playlist], preferences: [String: JSONValue] = [:]) {
        self.playlists = playlists
        self.preferences = preferences
    }
    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        playlists = try container.decode([Playlist].self, forKey: .playlists)
        preferences = try container.decodeIfPresent([String: JSONValue].self, forKey: .preferences) ?? [:]
    }
}
struct SyncCreateResponse: Decodable, Sendable {
    var success = false
    var code = ""
    var url = ""
    var expiresIn = 900
    var error: String?
    enum CodingKeys: String, CodingKey {
        case success, error
        case code = "sync_code", url = "sync_url", expiresIn = "expires_in"
    }
}
