import Foundation

@MainActor
final class AccountAPI {
    static let shared = AccountAPI()
    private let baseURL = URL(string: SoundFlowAPI.baseURL)!
    private let session: URLSession
    private let defaultsKey = "soundflow.accounts.csrf"
    private var csrf = UserDefaults.standard.string(forKey: "soundflow.accounts.csrf") ?? ""
    private let decoder = JSONDecoder()
    private let encoder = JSONEncoder()

    private init() {
        let configuration = URLSessionConfiguration.default
        configuration.httpCookieStorage = .shared
        configuration.httpShouldSetCookies = true
        configuration.httpCookieAcceptPolicy = .always
        configuration.timeoutIntervalForRequest = 30
        configuration.timeoutIntervalForResource = 150
        session = URLSession(configuration: configuration)
    }

    func overview() async throws -> AccountOverview {
        try await establishSession()
        return try await get("state")
    }
    func start(platform: String, channel: QQLoginChannel) async throws -> AccountQR {
        try await post("\(platform)/start", body: StartRequest(channel: channel))
    }
    func poll(platform: String, id: String) async throws -> AccountPoll { try await post("\(platform)/poll", body: IDRequest(id: id)) }
    func cancel(platform: String, id: String) async throws { let _: AccountSuccess = try await post("\(platform)/cancel", body: IDRequest(id: id)) }
    func playlists(platform: String) async throws -> AccountCatalog { try await post("\(platform)/playlists", body: EmptyRequest()) }
    func logout(platform: String) async throws { let _: AccountSuccess = try await post("\(platform)/logout", body: EmptyRequest()) }
    func sync(platform: String, ids: [String]) async throws -> AccountJobEnvelope { try await post("\(platform)/sync", body: SyncRequest(ids: ids)) }
    func job() async throws -> AccountJobEnvelope { try await get("job") }
    func jobResult() async throws -> AccountJobResult { try await get("job/result") }
    func cancelJob() async throws { let _: AccountSuccess = try await post("job/cancel", body: EmptyRequest()) }

    private func establishSession() async throws {
        var request = URLRequest(url: baseURL.appending(path: "/api/accounts/session"))
        request.httpMethod = "POST"
        request.setValue("ios", forHTTPHeaderField: "X-SoundFlow-Client")
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = Data("{}".utf8)
        let (data, response) = try await session.data(for: request)
        try validate(data, response)
        let result = try decoder.decode(SessionResponse.self, from: data)
        guard !result.csrf.isEmpty else { throw APIError.message("账号请求校验初始化失败") }
        csrf = result.csrf
        UserDefaults.standard.set(csrf, forKey: defaultsKey)
    }

    private func get<T: Decodable & Sendable>(_ path: String) async throws -> T {
        var request = URLRequest(url: baseURL.appending(path: "/api/accounts/\(path)"))
        request.httpMethod = "GET"
        request.setValue("ios", forHTTPHeaderField: "X-SoundFlow-Client")
        let (data, response) = try await session.data(for: request)
        try validate(data, response)
        return try decoder.decode(T.self, from: data)
    }

    private func post<B: Encodable & Sendable, T: Decodable & Sendable>(_ path: String, body: B) async throws -> T {
        if csrf.isEmpty { try await establishSession() }
        var request = URLRequest(url: baseURL.appending(path: "/api/accounts/\(path)"))
        request.httpMethod = "POST"
        request.setValue("ios", forHTTPHeaderField: "X-SoundFlow-Client")
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.setValue(csrf, forHTTPHeaderField: "X-SoundFlow-CSRF")
        request.httpBody = try encoder.encode(body)
        let (data, response) = try await session.data(for: request)
        try validate(data, response)
        return try decoder.decode(T.self, from: data.isEmpty ? Data("{}".utf8) : data)
    }

    private func validate(_ data: Data, _ response: URLResponse) throws {
        guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            if let result = try? decoder.decode(ErrorResponse.self, from: data), !result.error.isEmpty { throw APIError.message(result.error) }
            throw APIError.message("账号服务暂时不可用，请稍后重试")
        }
    }
}

private struct SessionResponse: Decodable { var csrf = "" }
private struct ErrorResponse: Decodable { var error = "" }
private struct StartRequest: Encodable { let channel: QQLoginChannel }
private struct IDRequest: Encodable { var id: String }
private struct SyncRequest: Encodable { var ids: [String] }
private struct EmptyRequest: Encodable {}
