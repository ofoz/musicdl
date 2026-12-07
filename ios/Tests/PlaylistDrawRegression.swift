import Foundation

// 仅替代本测试不使用的曲目 URL 依赖；歌单解码与抽取资格使用实际生产模型。
enum SoundFlowAPI {
    static let baseURL = "https://music.dbas.fun"
    static func absolute(_ value: String) -> String { baseURL + value }
}

@main
private enum PlaylistDrawRegression {
    static func main() throws {
        let data = Data(#"""
        [
            {"id":"qq","name":"QQ 同步歌单","source_key":"qq:test:owned:1","platform":"qq","status":"ready","tracks":[{"song_name":"同步歌曲"}]},
            {"id":"qishui","name":"汽水同步歌单","source_key":"qishui:test:liked:2","platform":"qishui","tracks":[{"song_name":"收藏歌曲"}]},
            {"id":"local","name":"本地歌单","tracks":[{"song_name":"本地歌曲"}]},
            {"id":"legacy","name":"旧版歌单","status":"","tracks":[{"song_name":"旧版歌曲"}]},
            {"id":"empty","tracks":[]},
            {"id":"parsing","status":"parsing","tracks":[{"song_name":"未完成歌曲"}]},
            {"id":"error","status":"error","tracks":[{"song_name":"失败歌曲"}]},
            {"id":"blank","tracks":[{"song_name":" \t\n"}]},
            {"id":"mixed","tracks":[{"song_name":""},{"song_name":"有效歌曲"}]}
        ]
        """#.utf8)
        let playlists = try JSONDecoder().decode([Playlist].self, from: data)
        let pool = playlists.filter(\.isPlayableForDraw)
        precondition(pool.map(\.id) == ["qq", "qishui", "local", "legacy", "mixed"], "可抽取池包含同步及本地歌单，并排除未就绪或无有效曲目的歌单")
        let synced = playlists.filter { !$0.sourceKey.isEmpty }
        precondition(synced.filter(\.isPlayableForDraw).count == 2, "只有平台同步歌单时不能误判为空")
        precondition(!pool[0].sourceKey.isEmpty && !pool[1].sourceKey.isEmpty, "筛选不能清除平台镜像身份")
        precondition(playlists.filter { ["empty", "parsing", "error", "blank"].contains($0.id) }.allSatisfy { !$0.isPlayableForDraw }, "无可用歌单时允许原有网络回退")
        print("通过：QQ/汽水同步歌单、本地与同步混合、旧版状态、空歌单、导入中、失败状态、空白及混合曲目")
    }
}
