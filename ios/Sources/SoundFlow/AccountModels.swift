import Foundation

struct AccountProfile: Codable, Sendable {
    var id = ""
    var name = ""
    enum CodingKeys: String, CodingKey { case id, name }
    init(id: String = "", name: String = "") { self.id = id; self.name = name }
    init(from decoder: Decoder) throws { let c = try decoder.container(keyedBy: CodingKeys.self); id = try c.decodeIfPresent(String.self, forKey: .id) ?? ""; name = try c.decodeIfPresent(String.self, forKey: .name) ?? "" }
}

struct AccountPlaylist: Codable, Identifiable, Sendable {
    var id = ""
    var name = ""
    var kind = ""
    var count: Int?
    var coverURL = ""
    enum CodingKeys: String, CodingKey { case id, name, kind, count; case coverURL = "cover_url" }
    init(from decoder: Decoder) throws { let c = try decoder.container(keyedBy: CodingKeys.self); id = try c.decodeIfPresent(String.self, forKey: .id) ?? ""; name = try c.decodeIfPresent(String.self, forKey: .name) ?? ""; kind = try c.decodeIfPresent(String.self, forKey: .kind) ?? ""; count = try c.decodeIfPresent(Int.self, forKey: .count); coverURL = try c.decodeIfPresent(String.self, forKey: .coverURL) ?? "" }
    func encode(to encoder: Encoder) throws { var c = encoder.container(keyedBy: CodingKeys.self); try c.encode(id, forKey: .id); try c.encode(name, forKey: .name); try c.encode(kind, forKey: .kind); try c.encodeIfPresent(count, forKey: .count); try c.encode(coverURL, forKey: .coverURL) }
}

struct AccountPlatform: Codable, Identifiable, Sendable {
    var id = ""
    var label = ""
    var profile: AccountProfile?
    var catalog: [AccountPlaylist] = []
    enum CodingKeys: String, CodingKey { case id, label, profile, catalog }
    init(from decoder: Decoder) throws { let c = try decoder.container(keyedBy: CodingKeys.self); id = try c.decodeIfPresent(String.self, forKey: .id) ?? ""; label = try c.decodeIfPresent(String.self, forKey: .label) ?? ""; profile = try c.decodeIfPresent(AccountProfile.self, forKey: .profile); catalog = try c.decodeIfPresent([AccountPlaylist].self, forKey: .catalog) ?? [] }
}

enum QQLoginChannel: String, Encodable, Sendable {
    case qqMusic = "qqmusic"
    case qq = "qq"
    case wechat = "wechat"
}

struct AccountQR: Codable, Sendable {
    var id = ""
    var image = ""
    var expiresAt: Double = 0
    var appAuthorizeURL: String?
    var hint = ""
    enum CodingKeys: String, CodingKey { case id, image, hint; case expiresAt = "expires_at"; case appAuthorizeURL = "app_authorize_url" }
    init(from decoder: Decoder) throws { let c = try decoder.container(keyedBy: CodingKeys.self); id = try c.decodeIfPresent(String.self, forKey: .id) ?? ""; image = try c.decodeIfPresent(String.self, forKey: .image) ?? ""; expiresAt = try c.decodeIfPresent(Double.self, forKey: .expiresAt) ?? 0; appAuthorizeURL = try c.decodeIfPresent(String.self, forKey: .appAuthorizeURL); hint = try c.decodeIfPresent(String.self, forKey: .hint) ?? "" }
}

struct AccountPoll: Codable, Sendable {
    var status = ""
    var profile: AccountProfile?
    var message: String?
    enum CodingKeys: String, CodingKey { case status, profile, message }
    init(from decoder: Decoder) throws { let c = try decoder.container(keyedBy: CodingKeys.self); status = try c.decodeIfPresent(String.self, forKey: .status) ?? ""; profile = try c.decodeIfPresent(AccountProfile.self, forKey: .profile); message = try c.decodeIfPresent(String.self, forKey: .message) }
}

struct AccountJobError: Codable, Sendable { var name = ""; var error = ""; enum CodingKeys: String, CodingKey { case name, error }; init(from decoder: Decoder) throws { let c = try decoder.container(keyedBy: CodingKeys.self); name = try c.decodeIfPresent(String.self, forKey: .name) ?? ""; error = try c.decodeIfPresent(String.self, forKey: .error) ?? "" } }
struct AccountJobWarning: Codable, Sendable { var name = ""; var warning = ""; enum CodingKeys: String, CodingKey { case name; case warning = "message" }; init(from decoder: Decoder) throws { let c = try decoder.container(keyedBy: CodingKeys.self); name = try c.decodeIfPresent(String.self, forKey: .name) ?? ""; warning = try c.decodeIfPresent(String.self, forKey: .warning) ?? "" } }

struct AccountJob: Codable, Sendable {
    var id = ""
    var platform = ""
    var status = ""
    var total = 0
    var completed = 0
    var current = ""
    var tracks = 0
    var error = ""
    var errors: [AccountJobError] = []
    var warnings: [AccountJobWarning] = []
    var startedAt: Double = 0
    var keys: [String] = []
    enum CodingKeys: String, CodingKey { case id, platform, status, total, completed, current, tracks, error, errors, warnings, keys; case startedAt = "started_at" }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decodeIfPresent(String.self, forKey: .id) ?? ""; platform = try c.decodeIfPresent(String.self, forKey: .platform) ?? ""
        status = try c.decodeIfPresent(String.self, forKey: .status) ?? ""; total = try c.decodeIfPresent(Int.self, forKey: .total) ?? 0
        completed = try c.decodeIfPresent(Int.self, forKey: .completed) ?? 0; current = try c.decodeIfPresent(String.self, forKey: .current) ?? ""
        tracks = try c.decodeIfPresent(Int.self, forKey: .tracks) ?? 0; error = try c.decodeIfPresent(String.self, forKey: .error) ?? ""
        errors = try c.decodeIfPresent([AccountJobError].self, forKey: .errors) ?? []; warnings = try c.decodeIfPresent([AccountJobWarning].self, forKey: .warnings) ?? []
        startedAt = try c.decodeIfPresent(Double.self, forKey: .startedAt) ?? 0; keys = try c.decodeIfPresent([String].self, forKey: .keys) ?? []
    }
}

struct AccountOverview: Decodable, Sendable { var platforms: [AccountPlatform] = []; var job: AccountJob? }
struct AccountCatalog: Decodable, Sendable { var playlists: [AccountPlaylist] = [] }
struct AccountJobEnvelope: Decodable, Sendable { var job: AccountJob? }
struct AccountJobResult: Decodable, Sendable { var job: AccountJob?; var playlists: [Playlist] = [] }
struct AccountSuccess: Decodable, Sendable { var success = false }

struct AccountUIState {
    var loaded = false
    var loading = false
    var platforms: [AccountPlatform] = []
    var selectedPlatform = "qq"
    var qrPlatform = ""
    var qr: AccountQR?
    var selectedPlaylistIDs: Set<String> = []
    var message: String?
    var syncing = false
    var job: AccountJob?
}
