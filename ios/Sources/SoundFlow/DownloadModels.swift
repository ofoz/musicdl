import Foundation

struct RuntimeConfig: Decodable, Sendable {
    var allowDownload = false
    enum CodingKeys: String, CodingKey { case allowDownload = "allow_download" }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        allowDownload = try c.decodeIfPresent(Bool.self, forKey: .allowDownload) ?? false
    }
}

struct DownloadTicket: Decodable, Sendable {
    var url = ""
    var headers: [String: String] = [:]
    var ext = ""
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        url = try c.decodeIfPresent(String.self, forKey: .url) ?? ""
        headers = try c.decodeIfPresent([String: String].self, forKey: .headers) ?? [:]
        ext = try c.decodeIfPresent(String.self, forKey: .ext) ?? ""
    }
    private enum CodingKeys: String, CodingKey { case url, headers, ext }
}

struct DownloadRecord: Codable, Identifiable, Sendable {
    var key: String
    var track: Track
    var status: String = "queued"
    var filename: String = ""
    var message: String = "等待下载"
    var createdAt = Date().timeIntervalSince1970
    var filePath = ""
    var id: String { key }
}
