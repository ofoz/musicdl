import Foundation

// 仅替代曲目 URL 依赖，同步响应使用实际生产模型。
enum SoundFlowAPI {
    static let baseURL = "https://example.invalid"
    static func absolute(_ value: String) -> String { baseURL + value }
}

@main
private enum SyncCreateRegression {
    static func main() throws {
        let data = try Data(contentsOf: URL(fileURLWithPath: CommandLine.arguments[1]))
        let raw = try JSONSerialization.jsonObject(with: data) as! [String: Any]
        let response = try JSONDecoder().decode(SyncCreateResponse.self, from: data)
        precondition(response.success, "生成接口应成功")
        precondition(response.code == raw["sync_code"] as? String, "同步码必须逐字保留，包括前导零")
        precondition(response.url == raw["sync_url"] as? String, "二维码必须使用服务器返回的完整链接")
        precondition(response.expiresIn == raw["expires_in"] as? Int, "倒计时必须使用服务器有效期")
        precondition(response.error == nil, "成功响应不应包含错误")

        // 缺失字段不能静默生成空码或使用默认有效期。
        for key in ["sync_code", "sync_url", "expires_in"] {
            var incomplete = raw
            incomplete.removeValue(forKey: key)
            let invalid = try JSONSerialization.data(withJSONObject: incomplete)
            do {
                _ = try JSONDecoder().decode(SyncCreateResponse.self, from: invalid)
                preconditionFailure("缺失 \(key) 时应拒绝解码")
            } catch DecodingError.keyNotFound(let missing, _) {
                precondition(missing.stringValue == key)
            }
        }
        print("通过：实际后端响应、前导零、完整同步链接、有效期及缺失字段检查")
    }
}
