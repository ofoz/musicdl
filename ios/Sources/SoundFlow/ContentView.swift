import SwiftUI
import UIKit
import CoreImage.CIFilterBuiltins
import PhotosUI
import Vision
import AVFoundation

private enum SFColor {
    static func hex(_ value: UInt32) -> Color { Color(red: Double((value >> 16) & 255) / 255, green: Double((value >> 8) & 255) / 255, blue: Double(value & 255) / 255) }
    static let lightPage = hex(0xF3F2EE), lightPanel = hex(0xFBFAF7), lightInput = hex(0xE9EAE4)
    static let darkPage = hex(0x181B1A), darkPanel = hex(0x222624), darkInput = hex(0x222725)
    static let lightText = hex(0x303631), darkText = hex(0xE5E8E2), sage = hex(0x526B5C), paleSage = hex(0xB3C8B7)
}

private struct AccountAuthorizationLaunch {
    let appURL: URL
    let fallbackURL: URL
}

/// 仅接受本次二维码对应的平台授权目标，再构造原生 App 路由。
private func nativeAccountAuthorizationURL(platform: String, value: String?) -> AccountAuthorizationLaunch? {
    guard let value, value.count <= 4096, let target = URLComponents(string: value),
          target.user == nil, target.password == nil, target.fragment == nil else { return nil }
    let query = target.queryItems ?? []
    switch platform {
    case "qq":
        guard target.scheme?.lowercased() == "https", target.host?.lowercased() == "y.qq.com", target.path == "/m/client/qr_code_login/authorize.html",
              query.count == 1, query[0].name == "qrcode_id",
              let id = query[0].value, !id.isEmpty, id.count <= 1024 else { return nil }
        let payload: [String: String] = ["url": target.string ?? value, "_from_outside": "1"]
        guard let data = try? JSONSerialization.data(withJSONObject: payload, options: [.sortedKeys]),
              let json = String(data: data, encoding: .utf8) else { return nil }
        var app = URLComponents()
        app.scheme = "qqmusic"; app.host = "qq.com"; app.path = "/ui/openUrl"
        app.queryItems = [URLQueryItem(name: "p", value: json)]
        guard let appURL = app.url, let fallbackURL = target.url else { return nil }
        return AccountAuthorizationLaunch(appURL: appURL, fallbackURL: fallbackURL)
    case "kugou":
        guard target.scheme?.lowercased() == "https", target.host?.lowercased() == "h5.kugou.com", target.path == "/apps/loginQRCode/html/index.html",
              query.count == 1, query[0].name == "qrcode",
              let id = query[0].value, !id.isEmpty, id.count <= 1024 else { return nil }
        let payload: [String: Any] = ["cmd": "303", "jsonStr": ["url": target.string ?? value, "title": "扫码结果"], "type": 9, "action": 0]
        guard let data = try? JSONSerialization.data(withJSONObject: payload, options: [.sortedKeys]),
              let json = String(data: data, encoding: .utf8) else { return nil }
        var allowed = CharacterSet.alphanumerics
        allowed.insert(charactersIn: "-_.!~*'()")
        guard let encoded = json.addingPercentEncoding(withAllowedCharacters: allowed),
              let appURL = URL(string: "kugouurl://start.weixin?\(encoded)"), let fallbackURL = target.url else { return nil }
        return AccountAuthorizationLaunch(appURL: appURL, fallbackURL: fallbackURL)
    case "qishui":
        let expected = ["certification_scope", "client_key", "not_skip_confirm", "openid", "optional_scope_check", "optional_scope_uncheck", "qr_source_aid", "scopes", "source", "token", "user_ticket"]
        let names = query.map(\.name).sorted()
        guard target.scheme?.lowercased() == "aweme", target.host?.lowercased() == "authorizedy", target.path.isEmpty,
              query.count == expected.count, names == expected.sorted(),
              query.first(where: { $0.name == "client_key" })?.value == "aw4bbxfujo741d09",
              query.first(where: { $0.name == "source" })?.value == "pc_auth",
              query.first(where: { $0.name == "not_skip_confirm" })?.value == "true",
              query.first(where: { $0.name == "qr_source_aid" })?.value == "0",
              query.first(where: { $0.name == "scopes" })?.value == "user_info,luna.openapi.platform.interaction,luna.openapi.platform.me_tab,luna.commerce.openapi_platform.vip_info",
              let token = query.first(where: { $0.name == "token" })?.value, !token.isEmpty, token.count <= 512,
              ["certification_scope", "openid", "optional_scope_check", "optional_scope_uncheck", "user_ticket"].allSatisfy({ key in query.first(where: { $0.name == key })?.value == "" }),
              let appURL = target.url, let fallbackURL = URL(string: "https://www.douyin.com/") else { return nil }
        return AccountAuthorizationLaunch(appURL: appURL, fallbackURL: fallbackURL)
    default:
        return nil
    }
}

private struct Palette { let dark: Bool
    var page: Color { dark ? SFColor.darkPage : SFColor.lightPage }
    var panel: Color { dark ? SFColor.darkPanel : SFColor.lightPanel }
    var input: Color { dark ? SFColor.darkInput : SFColor.lightInput }
    var text: Color { dark ? SFColor.darkText : SFColor.lightText }
    var muted: Color { dark ? Color(white: 0.65) : Color(white: 0.42) }
    var accent: Color { dark ? SFColor.paleSage : SFColor.sage }
}

private struct SoundFlowFontScaleKey: EnvironmentKey { static let defaultValue: CGFloat = 1 }
private extension EnvironmentValues {
    var soundFlowFontScale: CGFloat { get { self[SoundFlowFontScaleKey.self] } set { self[SoundFlowFontScaleKey.self] = newValue } }
}
private struct SoundFlowScaledFont: ViewModifier {
    @Environment(\.soundFlowFontScale) private var scale
    let size: CGFloat
    var weight: Font.Weight = .regular
    var design: Font.Design = .default
    func body(content: Content) -> some View { content.font(.system(size: size * scale, weight: weight, design: design)) }
}
private extension View {
    func sfFont(size: CGFloat, weight: Font.Weight = .regular, design: Font.Design = .default) -> some View {
        modifier(SoundFlowScaledFont(size: size, weight: weight, design: design))
    }
}

struct SoundFlowRootView: View {
    @StateObject private var model: AppModel
    @ObservedObject private var player: PlayerStore
    @Environment(\.colorScheme) private var systemScheme
    @Environment(\.scenePhase) private var scenePhase
    @State private var tab = 0
    @State private var showPlayer = false
    @State private var showImport = false
    @State private var showSync = false
    @State private var showSettings = false
    @State private var showAccounts = false
    @State private var showDownloads = false
    @Environment(\.dynamicTypeSize) private var systemDynamicTypeSize
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    init() {
        let appModel = AppModel()
        _model = StateObject(wrappedValue: appModel)
        _player = ObservedObject(wrappedValue: appModel.player)
    }
    private var dark: Bool { model.appearance == "dark" || (model.appearance == "system" && systemScheme == .dark) }
    private var palette: Palette { Palette(dark: dark) }

    var body: some View {
        ZStack { palette.page.ignoresSafeArea();
            VStack(spacing: 0) {
                Group { if tab == 0 { DiscoverView(model: model, palette: palette, onDownloads: { showDownloads = true }) } else { LibraryView(model: model, palette: palette, onImport: { showImport = true }, onSync: { showSync = true }, onAccounts: { showAccounts = true }, onDownloads: { showDownloads = true }) } }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                if player.current != nil { MiniPlayer(model: model, palette: palette, player: player) { showPlayer = true } }
                HStack(spacing: 0) {
                    tabButton("safari", "发现", 0)
                    tabButton("music.note.list", "我的歌单", 1)
                }.padding(.top, 8).padding(.bottom, 4).background(palette.page)
            }
        }
        .preferredColorScheme(model.appearance == "system" ? nil : (dark ? .dark : .light))
        .dynamicTypeSize(displayDynamicTypeSize)
        .environment(\.soundFlowFontScale, displayFontScale)
        .tint(palette.accent)
        .fullScreenCover(isPresented: $showPlayer) { FullPlayerView(model: model, palette: palette, player: player) }
        .sheet(isPresented: $showImport) { PlaylistImportSheet(model: model, palette: palette) }
        .sheet(isPresented: $showSync) { SyncSheet(model: model, palette: palette) }
        .sheet(isPresented: $showSettings) { SettingsSheet(model: model, palette: palette) }
        .sheet(isPresented: $showAccounts) { AccountSyncSheet(model: model, palette: palette) }
        .sheet(isPresented: $showDownloads) { DownloadsSheet(model: model, palette: palette) }
        .sheet(item: $model.downloadSelection) { selection in DownloadSelectionSheet(selection: selection, model: model, palette: palette) }
        .alert("SoundFlow", isPresented: Binding(get: { model.message != nil }, set: { if !$0 { model.message = nil } })) {
            Button("好", role: .cancel) { model.message = nil }
        } message: { Text(model.message ?? "") }
        .onChange(of: player.current?.id) { _, identifier in
            if identifier != nil { model.loadLyrics(); showPlayer = true }
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active { model.resumePlatformLoginIfNeeded() }
        }
    }
    private var displayDynamicTypeSize: DynamicTypeSize {
        switch model.displayMode {
        case "standard": .large
        case "large": .xxxLarge
        case "car": .accessibility1
        default: systemDynamicTypeSize
        }
    }
    private var displayFontScale: CGFloat {
        let automatic: CGFloat = horizontalSizeClass == .regular ? 1.15 : 1
        let modeScale: CGFloat = switch model.displayMode {
        case "standard": 1
        case "large": automatic * 1.15
        case "car": horizontalSizeClass == .regular ? max(automatic, 1.36) : 1
        default: automatic
        }
        let systemScale: CGFloat
        switch systemDynamicTypeSize {
        case .xSmall: systemScale = 0.82
        case .small: systemScale = 0.9
        case .medium: systemScale = 0.95
        case .large: systemScale = 1
        case .xLarge: systemScale = 1.1
        case .xxLarge: systemScale = 1.2
        case .xxxLarge: systemScale = 1.3
        default: systemScale = systemDynamicTypeSize > .xxxLarge ? 1.48 : 1
        }
        return modeScale * systemScale
    }
    private func tabButton(_ icon: String, _ title: String, _ index: Int) -> some View {
        Button { tab = index } label: { VStack(spacing: 4) { Image(systemName: icon).sfFont(size: 19); Text(title).sfFont(size: 11, weight: .medium) }.foregroundStyle(tab == index ? palette.accent : palette.muted).frame(maxWidth: .infinity).contentShape(Rectangle()) }
            .buttonStyle(.plain).accessibilityAddTraits(tab == index ? .isSelected : [])
    }
}

private struct DiscoverView: View {
    @ObservedObject var model: AppModel
    let palette: Palette
    let onDownloads: () -> Void
    @State private var query = ""
    @State private var showSources = false
    @State private var showSettings = false
    @State private var showRandomPlaylist = false
    private var isSearch: Bool { !query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                Text("SoundFlow").sfFont(size: 22, weight: .semibold).foregroundStyle(palette.accent)
                Spacer()
                if model.allowDownloads || !model.downloadItems.isEmpty {
                    Button(action: onDownloads) { Image(systemName: "arrow.down.circle").sfFont(size: 18).frame(width: 32, height: 36) }
                        .buttonStyle(.plain).foregroundStyle(palette.text).accessibilityLabel("下载记录")
                }
                Button { showSources = true } label: { Text("音源 \(model.selectedSources.count)").sfFont(size: 13, weight: .medium) }.buttonStyle(.plain).foregroundStyle(palette.text)
                Menu {
                    Button("跟随系统") { model.setAppearance("system") }
                    Button("日间模式") { model.setAppearance("light") }
                    Button("夜间模式") { model.setAppearance("dark") }
                } label: { Image(systemName: palette.dark ? "moon.fill" : "sun.max.fill").sfFont(size: 17).foregroundStyle(palette.text).frame(width: 34, height: 36) }
                Button { showSettings = true } label: { Image(systemName: "ellipsis.circle").sfFont(size: 19) }.buttonStyle(.plain).foregroundStyle(palette.text)
            }.padding(.horizontal, 18).padding(.top, 8).padding(.bottom, 10)
            HStack(spacing: 10) {
                Image(systemName: "magnifyingglass").foregroundStyle(palette.muted)
                TextField("搜索歌曲、歌手…", text: $query).submitLabel(.search).onSubmit { model.search(query) }.onChange(of: query) { _, value in if value.isEmpty { model.search("") } }
                if model.searching { Button("停止") { model.stopSearch() }.sfFont(size: 13, weight: .medium).buttonStyle(.plain) }
                else if !query.isEmpty { Button { query = ""; model.search("") } label: { Image(systemName: "xmark.circle.fill").foregroundStyle(palette.muted) }.buttonStyle(.plain) }
            }.padding(.horizontal, 14).frame(height: 46).background(palette.input, in: RoundedRectangle(cornerRadius: 13)).padding(.horizontal, 16).padding(.bottom, 8)

            if isSearch {
                HStack {
                    Text(model.searching ? (model.results.isEmpty ? "正在搜索…" : "已找到 \(model.results.count) 首…") : model.results.isEmpty ? "未找到相关曲目，换个关键词试试" : "共找到 \(model.results.count) 首")
                        .sfFont(size: 12).foregroundStyle(palette.muted)
                    Spacer()
                    if model.allowDownloads { Button { model.requestDownload("搜索结果", tracks: model.results) } label: { Image(systemName: "arrow.down.to.line").frame(width: 30, height: 30) }.buttonStyle(.plain).disabled(model.results.isEmpty).accessibilityLabel("批量下载搜索结果") }
                }.padding(.horizontal, 20).padding(.vertical, 7)
                TrackList(tracks: model.results, model: model, palette: palette)
            } else {
                chartHome
            }
        }
        .sheet(isPresented: $showSources) { SourcePicker(model: model, palette: palette) }
        .sheet(isPresented: $showSettings) { SettingsSheet(model: model, palette: palette) }
        .fullScreenCover(isPresented: $showRandomPlaylist) { RandomPlaylistSheet(model: model, palette: palette) }
        .onAppear { if model.sources.isEmpty { Task { await model.loadHome() } } }
        .task(id: query) {
            let text = query.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !text.isEmpty else { model.search(""); return }
            do { try await Task.sleep(for: .milliseconds(350)) } catch { return }
            guard !Task.isCancelled else { return }
            model.search(text)
        }
    }

    private var chartHome: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 3) {
                    Text("今天，听点什么").sfFont(size: 15, weight: .semibold).lineLimit(1)
                    Button { showRandomPlaylist = true } label: { Image(systemName: "die.face.5").sfFont(size: 17).frame(width: 32, height: 32) }
                        .buttonStyle(.plain).accessibilityLabel("随机歌单")
                    Spacer(minLength: 2)
                    Text("榜单来源").sfFont(size: 11).foregroundStyle(palette.muted).lineLimit(1)
                    Menu {
                        ForEach(Array(Dictionary(grouping: model.charts, by: \.platform).keys.sorted()), id: \.self) { platform in
                            let label = model.charts.first(where: { $0.platform == platform })?.sourceLabel ?? platform
                            Button { model.selectChartPlatform(platform) } label: { if platform == model.chartPlatform { Label(label, systemImage: "checkmark") } else { Text(label) } }
                        }
                    } label: {
                        HStack(spacing: 2) { Text(model.charts.first(where: { $0.platform == model.chartPlatform })?.sourceLabel ?? "平台").lineLimit(1); Image(systemName: "chevron.down").sfFont(size: 9) }
                            .sfFont(size: 11, weight: .medium).foregroundStyle(palette.text).padding(.horizontal, 8).frame(height: 28)
                    }
                }
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 3) {
                        ForEach(model.visibleCharts) { chart in
                            let selected = model.selectedChart?.id == chart.id
                            Button { model.select(chart) } label: {
                                Text(chart.title).sfFont(size: 11, weight: selected ? .semibold : .regular)
                                    .foregroundStyle(selected ? palette.text : palette.muted)
                                    .padding(.horizontal, 9).frame(height: 30)
                            }.buttonStyle(.plain).accessibilityAddTraits(selected ? .isSelected : [])
                        }
                    }
                }
                HStack(spacing: 8) {
                    HStack(spacing: 5) {
                        Text(model.selectedChart?.title ?? "音乐榜单").sfFont(size: 17, weight: .semibold).lineLimit(1)
                        if !model.chartTracks.isEmpty { Text("\(model.chartTracks.count) 首").sfFont(size: 11).foregroundStyle(palette.muted) }
                    }.frame(maxWidth: .infinity, alignment: .leading)
                    if model.chartLoading { ProgressView().controlSize(.small) }
                    if model.allowDownloads { Button { model.requestDownload(model.selectedChart?.title ?? "榜单", tracks: model.chartTracks) } label: { Image(systemName: "arrow.down.to.line").frame(width: 30, height: 30) }.buttonStyle(.plain).disabled(model.chartTracks.isEmpty).accessibilityLabel("批量下载榜单") }
                    Button { if let chart = model.selectedChart { model.select(chart) } else { Task { await model.loadHome() } } } label: { Image(systemName: "arrow.clockwise").frame(width: 32, height: 32) }
                        .buttonStyle(.plain).disabled(model.chartLoading).accessibilityLabel("刷新榜单")
                    Button { model.player.play(model.chartTracks, at: 0, stored: false) } label: {
                        Label("播放全部", systemImage: "play.fill").sfFont(size: 11, weight: .medium).padding(.horizontal, 9).frame(height: 28).background(palette.input, in: Capsule())
                    }.buttonStyle(.plain).disabled(model.chartTracks.isEmpty)
                }
                if let chartError = model.chartError {
                    VStack(alignment: .leading, spacing: 8) { Text(chartError).sfFont(size: 13); Button("重新加载") { if let chart = model.selectedChart { model.select(chart) } }.buttonStyle(.bordered) }
                        .foregroundStyle(.red).padding(12).frame(maxWidth: .infinity, alignment: .leading).background(palette.panel, in: RoundedRectangle(cornerRadius: 12))
                }
                if model.chartLoading && model.chartTracks.isEmpty { ProgressView("正在获取榜单…").frame(maxWidth: .infinity).padding(24) }
                else if model.chartTracks.isEmpty { ContentUnavailableView("暂无曲目", systemImage: "music.note", description: Text("选择榜单后加载曲目")) }
                else { TrackRows(tracks: model.chartTracks, model: model, palette: palette, stored: false, showSource: false, showDuration: false) }
            }.padding(.horizontal, 12).padding(.vertical, 4)
        }.scrollDismissesKeyboard(.interactively)
    }
}

private struct RandomPlaylistSheet: View {
    @ObservedObject var model: AppModel
    let palette: Palette
    @Environment(\.dismiss) private var dismiss
    @State private var network = false
    @State private var phase = "choose"
    @State private var headline = "选一个来源，抽一张歌单"
    @State private var cards: [Playlist] = []
    @State private var flipOrder: [Int] = []
    @State private var winner: Playlist?
    @State private var tick = 0
    @State private var task: Task<Void, Never>?
    @State private var cuePlayer: AVAudioPlayer?

    private var localPool: [Playlist] { model.playlists.filter(\.isPlayableForDraw) }
    private func artworkTrack(_ playlist: Playlist) -> Track {
        var track = playlist.tracks.first ?? Track()
        if !playlist.coverURL.isEmpty { track.coverURL = playlist.coverURL }
        return track
    }

    private func playlistCardBack(_ index: Int) -> some View {
        ZStack {
            LinearGradient(colors: [palette.accent, palette.accent.opacity(0.78), palette.accent],
                           startPoint: .topLeading, endPoint: .bottomTrailing)
            Circle().stroke(.white.opacity(0.2), lineWidth: 1).frame(width: 34, height: 34)
            Image(systemName: index.isMultiple(of: 2) ? "music.note" : "music.note.list")
                .sfFont(size: 17, weight: .semibold).foregroundStyle(.white)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(palette.accent)
        .clipShape(RoundedRectangle(cornerRadius: 8))
    }

    var body: some View {
        VStack(spacing: 14) {
            HStack {
                Label("随机歌单", systemImage: "die.face.5").sfFont(size: 17, weight: .semibold).foregroundStyle(palette.accent)
                Spacer()
                Button { task?.cancel(); dismiss() } label: { Image(systemName: "xmark.circle.fill").sfFont(size: 22).foregroundStyle(palette.muted) }
                    .buttonStyle(.plain).accessibilityLabel("关闭随机歌单")
            }
            Text(headline).sfFont(size: 14).foregroundStyle(palette.muted).multilineTextAlignment(.center)
            if phase == "choose" {
                Image(systemName: "opticaldisc").sfFont(size: 74, weight: .ultraLight).foregroundStyle(palette.accent)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if phase == "loading" {
                ProgressView("正在准备封面…").frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                GeometryReader { geometry in
                    let columns = max(4, min(7, Int((geometry.size.width + 5) / 94)))
                    let horizontalGap: CGFloat = 5
                    let cardWidth = max(48, (geometry.size.width - CGFloat(columns - 1) * horizontalGap) / CGFloat(columns))
                    let cardHeight: CGFloat = 82
                    let rowCapacity = max(3, min(6, Int((geometry.size.height + 5) / (cardHeight + 5))))
                    let visibleCount = min(cards.count, min(columns * rowCapacity, 36))
                    let rows = max(1, (visibleCount + columns - 1) / columns)
                    ZStack {
                        let visibleFlipOrder = flipOrder.filter { $0 < visibleCount }
                        let activeFlipIndex = visibleFlipOrder.isEmpty ? -1 : visibleFlipOrder[(tick / 2) % visibleFlipOrder.count]
                        ForEach(Array(cards.prefix(visibleCount).enumerated()), id: \.element.id) { index, playlist in
                            let isWinner = winner?.id == playlist.id
                            let opening = phase == "shuffle" && tick.isMultiple(of: 2) && index == activeFlipIndex
                            let column = index % columns
                            let row = index / columns
                            let gridX = CGFloat(column) * (cardWidth + horizontalGap) + cardWidth / 2 - geometry.size.width / 2
                            let gridY = CGFloat(row) * (cardHeight + 5) + cardHeight / 2 - CGFloat(rows) * (cardHeight + 5) / 2
                            let front = AnyView(
                                VStack(alignment: .leading, spacing: 3) {
                                    Artwork(track: artworkTrack(playlist), palette: palette)
                                        .frame(width: cardWidth - 8, height: 52).clipShape(RoundedRectangle(cornerRadius: 6))
                                    Text(playlist.name).sfFont(size: 9, weight: .medium).lineLimit(1)
                                        .frame(maxWidth: .infinity, alignment: .leading)
                                }.padding(4).frame(width: cardWidth, height: cardHeight, alignment: .topLeading)
                                    .background(palette.panel, in: RoundedRectangle(cornerRadius: 8))
                            )
                            let back = AnyView(playlistCardBack(index).frame(width: cardWidth, height: cardHeight))
                            let flipAngle: Double = (phase == "reveal" && isWinner) || opening ? 180 : 0
                            let cardFace = PlaylistFlipFace(angle: flipAngle, front: front, back: back)
                                .animation(.easeInOut(duration: 0.24), value: tick)
                            Group {
                                if model.allowDownloads && (phase != "reveal" || isWinner) {
                                    Button { download(playlist) } label: { cardFace }
                                        .buttonStyle(.plain)
                                        .accessibilityLabel("下载歌单《\(playlist.name)》")
                                } else {
                                    cardFace.accessibilityLabel(playlist.name)
                                }
                            }
                            .offset(x: phase == "reveal" && isWinner ? 0 : gridX,
                                    y: phase == "reveal" && isWinner ? 0 : gridY)
                            .scaleEffect(phase == "reveal" && isWinner ? 2.1 : 1)
                            .opacity(phase == "reveal" && !isWinner ? 0 : 1)
                            .zIndex(phase == "reveal" && isWinner ? 20 : Double(index))
                            .animation(.spring(response: 0.8, dampingFraction: 0.78), value: phase)
                        }
                    }.frame(width: geometry.size.width, height: geometry.size.height)
                }.frame(maxHeight: .infinity)
                if model.allowDownloads && !cards.isEmpty { Text("轻点封面可下载这张歌单").sfFont(size: 11).foregroundStyle(palette.muted) }
            }
            Picker("歌单来源", selection: $network) { Text("我的歌单").tag(false); Text("网络歌单").tag(true) }.pickerStyle(.segmented).disabled(phase == "loading" || phase == "shuffle" || phase == "reveal")
            if !network && localPool.isEmpty { Text("我的歌单为空时会自动改用网络歌单").sfFont(size: 12).foregroundStyle(palette.muted) }
            Toggle(isOn: Binding(get: { model.drawSound }, set: { _ in model.toggleDrawSound() })) { Label("抽取音效", systemImage: "speaker.wave.2").sfFont(size: 13) }.tint(palette.accent)
            Button { startDraw() } label: {
                HStack { if phase == "loading" { ProgressView().tint(palette.accent) }; Text(phase == "loading" || phase == "shuffle" ? "正在抽取…" : phase == "reveal" ? "已抽中，准备播放…" : phase == "error" ? "重新抽取" : "开始抽取") }
                    .frame(maxWidth: .infinity).padding(.vertical, 12).background(palette.input, in: RoundedRectangle(cornerRadius: 12))
            }.buttonStyle(.plain).disabled(["loading", "shuffle", "reveal"].contains(phase))
        }
        .padding(20)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(palette.page.ignoresSafeArea())
        .foregroundStyle(palette.text)
        .preferredColorScheme(palette.dark ? .dark : .light)
            .onDisappear { task?.cancel(); cuePlayer?.stop() }
    }

    private func startDraw() {
        task?.cancel()
        phase = "loading"
        task = Task {
            do {
                let localPool = self.localPool
                let useNetwork = network || localPool.isEmpty
                if !network && useNetwork { headline = "我的歌单为空，正在改用网络歌单" }
                let pool: [Playlist] = useNetwork ? try await SoundFlowAPI.shared.discover() : localPool
                guard !pool.isEmpty else { throw APIError.message("没有可抽取的歌单") }
                let picked = pool.randomElement()!
                let deckLimit = 36
                let deck = [picked] + Array(pool.filter { $0.id != picked.id }.shuffled().prefix(deckLimit - 1))
                winner = picked
                cards = deck
                flipOrder = Array(deck.indices).shuffled()
                tick = 0
                phase = "shuffle"
                async let activeTracks: [Track] = {
                    let selected = useNetwork ? try await SoundFlowAPI.shared.discoveryDetail(picked.id) : picked
                    try Task.checkCancellation()
                    guard !selected.tracks.isEmpty else { throw APIError.message("这张歌单暂无可播放曲目") }
                    let activated = try await SoundFlowAPI.shared.activate(selected.tracks)
                    guard let firstTrack = activated.first else { throw APIError.message("这张歌单暂无可播放曲目") }
                    let preparedFirst: Track
                    do { preparedFirst = try await SoundFlowAPI.shared.resolve(firstTrack) }
                    catch is CancellationError { throw CancellationError() }
                    catch { preparedFirst = firstTrack }
                    return [preparedFirst] + activated.dropFirst()
                }()
                for step in 0..<10 {
                    try Task.checkCancellation()
                    tick = step
                    if model.drawSound { playCue() }
                    try await Task.sleep(for: .milliseconds(300))
                }
                withAnimation(.spring(response: 0.8, dampingFraction: 0.78)) {
                    phase = "reveal"
                    headline = "已抽中《\(picked.name)》，正在准备播放…"
                }
                try await Task.sleep(for: .milliseconds(800))
                let preparedTracks = try await activeTracks
                try Task.checkCancellation()
                model.player.play(preparedTracks, at: 0, stored: false)
                dismiss()
            } catch is CancellationError {
            } catch { phase = "error"; headline = APIError.userFacingMessage(error) }
        }
    }

    private func download(_ playlist: Playlist) {
        guard model.allowDownloads else { return }
        task?.cancel()
        dismiss()
        Task {
            try? await Task.sleep(for: .milliseconds(300))
            model.requestPlaylistDownload(playlist)
        }
    }

    private func playCue() {
        let rate = 16_000.0
        let count = Int(rate * 0.055)
        var pcm = Data(capacity: count * 2)
        for sample in 0..<count {
            let t = Double(sample) / rate
            let fade = min(1, Double(sample) / 120, Double(count - sample) / 250)
            let value = Int16(sin(2 * .pi * 880 * t) * 3_500 * fade)
            var little = value.littleEndian
            withUnsafeBytes(of: &little) { pcm.append(contentsOf: $0) }
        }
        var wav = Data("RIFF".utf8)
        func append32(_ value: UInt32) { for shift in stride(from: 0, to: 32, by: 8) { wav.append(UInt8(truncatingIfNeeded: value >> shift)) } }
        func append16(_ value: UInt16) { for shift in stride(from: 0, to: 16, by: 8) { wav.append(UInt8(truncatingIfNeeded: value >> shift)) } }
        append32(UInt32(36 + pcm.count)); wav.append(Data("WAVEfmt ".utf8)); append32(16); append16(1); append16(1)
        append32(UInt32(rate)); append32(UInt32(rate) * 2); append16(2); append16(16); wav.append(Data("data".utf8)); append32(UInt32(pcm.count)); wav.append(pcm)
        cuePlayer = try? AVAudioPlayer(data: wav)
        cuePlayer?.volume = 0.18
        cuePlayer?.play()
    }
}

private struct PlaylistFlipFace: View, @preconcurrency Animatable {
    var angle: Double
    let front: AnyView
    let back: AnyView

    var animatableData: Double {
        get { angle }
        set { angle = newValue }
    }

    var body: some View {
        ZStack {
            front.opacity(angle >= 90 ? 1 : 0)
            back.opacity(angle < 90 ? 1 : 0)
        }
        .scaleEffect(x: max(abs(cos(angle * .pi / 180)), 0.045), y: 1)
        .clipShape(RoundedRectangle(cornerRadius: 8))
    }
}

private struct TrackList: View {
    let tracks: [Track]
    @ObservedObject var model: AppModel
    let palette: Palette
    @State private var addingTrack: Track?
    var body: some View {
        List(Array(tracks.enumerated()), id: \.offset) { index, track in
            TrackRowItem(track: track, tracks: tracks, index: index, model: model, palette: palette,
                         stored: false, showSource: true, showDuration: true)
                .listRowBackground(palette.page).listRowSeparatorTint(palette.muted.opacity(0.18))
        }.listStyle(.plain).scrollContentBackground(.hidden).overlay { if tracks.isEmpty { ContentUnavailableView("暂无曲目", systemImage: "music.note", description: Text("搜索或选择榜单开始听歌")) } }
    }
}

private struct TrackRows: View {
    let tracks: [Track]
    @ObservedObject var model: AppModel
    let palette: Palette
    let stored: Bool
    let showSource: Bool
    let showDuration: Bool
    var body: some View {
        LazyVStack(spacing: 0) {
            ForEach(Array(tracks.enumerated()), id: \.offset) { index, track in
                TrackRowItem(track: track, tracks: tracks, index: index, model: model, palette: palette,
                             stored: stored, showSource: showSource, showDuration: showDuration)
                Divider().overlay(palette.muted.opacity(0.18))
            }
        }
    }
}

private struct TrackRowItem: View {
    let track: Track
    let tracks: [Track]
    let index: Int
    @ObservedObject var model: AppModel
    let palette: Palette
    let stored: Bool
    let showSource: Bool
    let showDuration: Bool
    @State private var addingTrack: Track?
    private var detail: String {
        [track.singers, showSource ? (track.sourceShort.isEmpty ? track.sourceLabel : track.sourceShort) : "",
         showDuration ? track.duration : ""].filter { !$0.isEmpty }.joined(separator: " · ")
    }
    var body: some View {
        HStack(spacing: 10) {
            Button { model.player.play(tracks, at: index, stored: stored) } label: {
                Artwork(track: track, palette: palette).frame(width: 44, height: 44).clipShape(RoundedRectangle(cornerRadius: 7))
            }.buttonStyle(.plain)
            Button { model.player.play(tracks, at: index, stored: stored) } label: {
                VStack(alignment: .leading, spacing: 3) {
                    Text(track.songName).sfFont(size: 14, weight: .medium).lineLimit(1)
                    HStack(spacing: 4) {
                        Text(detail).sfFont(size: 11).foregroundStyle(palette.muted).lineLimit(1)
                        if track.lossless { Text(track.qualityLabel.isEmpty ? "无损" : track.qualityLabel).sfFont(size: 9, weight: .medium).foregroundStyle(palette.accent) }
                    }
                }.frame(maxWidth: .infinity, alignment: .leading)
            }.buttonStyle(.plain)
            Button { model.toggleFavorite(track) } label: {
                Image(systemName: model.isFavorite(track) ? "heart.fill" : "heart")
                    .foregroundStyle(model.isFavorite(track) ? .pink : palette.muted).frame(width: 28, height: 36)
            }.buttonStyle(.plain).accessibilityLabel(model.isFavorite(track) ? "取消收藏" : "收藏")
            if model.allowDownloads {
                Button { model.requestDownload(track.songName, tracks: [track]) } label: {
                    Image(systemName: "arrow.down.to.line").foregroundStyle(palette.muted).frame(width: 28, height: 36)
                }.buttonStyle(.plain).accessibilityLabel("下载《\(track.songName)》")
            }
            Button { addingTrack = track } label: {
                Image(systemName: "text.badge.plus").foregroundStyle(palette.muted).frame(width: 28, height: 36)
            }.buttonStyle(.plain).accessibilityLabel("添加到歌单")
        }.padding(.vertical, 7)
            .sheet(item: $addingTrack) { selected in AddToPlaylistSheet(track: selected, model: model, palette: palette) }
    }
}

private struct Artwork: View {
    let track: Track
    let palette: Palette
    var body: some View {
        Group { if !track.coverURL.isEmpty, let url = URL(string: SoundFlowAPI.absolute(track.coverURL)) { AsyncImage(url: url) { image in image.resizable().scaledToFill() } placeholder: { placeholder } } else { placeholder } }
    }
    private var placeholder: some View { ZStack { palette.input; Image(systemName: "music.note").sfFont(size: 20).foregroundStyle(palette.accent) } }
}

private struct AddToPlaylistSheet: View {
    let track: Track; @ObservedObject var model: AppModel; let palette: Palette
    @Environment(\.dismiss) private var dismiss
    @State private var newName = ""
    @State private var showCreate = false
    var body: some View { NavigationStack { List {
        ForEach(model.playlists.filter { $0.sourceKey.isEmpty }) { playlist in
            Button { if model.contains(track, in: playlist) { model.remove(track, from: playlist) } else { model.add(track, to: playlist) } } label: { HStack { Text(playlist.name); Spacer(); Image(systemName: model.contains(track, in: playlist) ? "checkmark.circle.fill" : "plus.circle").foregroundStyle(palette.accent) } }.buttonStyle(.plain).listRowBackground(palette.page)
        }
        Button { showCreate = true } label: { Label("新建歌单", systemImage: "plus") }.listRowBackground(palette.page)
    }.scrollContentBackground(.hidden).background(palette.page).navigationTitle("添加到歌单").navigationBarTitleDisplayMode(.inline).toolbar { ToolbarItem(placement: .confirmationAction) { Button("完成") { dismiss() } } }.alert("新建歌单", isPresented: $showCreate) { TextField("歌单名称", text: $newName); Button("取消", role: .cancel) {}; Button("创建并添加") { model.createPlaylist(newName); if let playlist = model.playlists.first(where: { $0.name == newName.trimmingCharacters(in: .whitespacesAndNewlines) }) { model.add(track, to: playlist) }; newName = "" } } }.preferredColorScheme(palette.dark ? .dark : .light).presentationDetents([.medium, .large]) }
}

private struct MiniPlayer: View {
    @ObservedObject var model: AppModel
    let palette: Palette
    @ObservedObject var player: PlayerStore
    let open: () -> Void
    @State private var showQueue = false
    private var progress: CGFloat {
        guard player.duration > 0 else { return 0 }
        return CGFloat(min(max(player.position / player.duration, 0), 1))
    }
    var body: some View {
        HStack(spacing: 10) {
            Button(action: open) { HStack(spacing: 10) { Artwork(track: model.player.current ?? Track(), palette: palette).frame(width: 42, height: 42).clipShape(RoundedRectangle(cornerRadius: 6)); VStack(alignment: .leading, spacing: 3) { Text(model.player.current?.songName ?? "").sfFont(size: 14, weight: .semibold).lineLimit(1); Text(model.player.current?.singers ?? "").sfFont(size: 11).foregroundStyle(palette.muted).lineLimit(1) } }.frame(maxWidth: .infinity, alignment: .leading) }.buttonStyle(.plain)
            if model.allowDownloads {
                Button {
                    if let track = model.player.current { model.requestDownload(track.songName, tracks: [track]) }
                } label: { Image(systemName: "arrow.down.to.line").frame(width: 34, height: 40) }
                    .buttonStyle(.plain).accessibilityLabel("下载当前歌曲")
            }
            Button { model.player.toggle() } label: { Image(systemName: model.player.isPlaying ? "pause.fill" : "play.fill").sfFont(size: 20).frame(width: 36, height: 40) }.buttonStyle(.plain).accessibilityLabel(model.player.isPlaying ? "暂停" : "播放")
            Button { showQueue = true } label: { Image(systemName: "text.line.first.and.arrowtriangle.forward").frame(width: 34, height: 40) }
                .buttonStyle(.plain).accessibilityLabel("播放队列")
        }.foregroundStyle(palette.text).padding(.horizontal, 14).padding(.vertical, 8).background(palette.panel)
            .overlay(alignment: .bottomLeading) {
                GeometryReader { geometry in
                    Rectangle().fill(palette.accent).frame(width: geometry.size.width * progress, height: 2)
                        .frame(maxHeight: .infinity, alignment: .bottom)
                }.allowsHitTesting(false)
            }
            .sheet(isPresented: $showQueue) { QueueSheet(model: model, palette: palette) }
    }
}

private struct LibraryView: View {
    @ObservedObject var model: AppModel
    let palette: Palette
    let onImport: () -> Void
    let onSync: () -> Void
    let onAccounts: () -> Void
    let onDownloads: () -> Void
    @State private var backupURL: URL?
    @State private var showExport = false
    @State private var showBackupImporter = false
    @State private var showCreate = false
    @State private var showManagement = false
    @State private var showClearConfirmation = false
    @State private var deleteTarget: Playlist?
    @State private var sortMenu = false
    @State private var renaming: Playlist?
    @State private var selectedPlaylist: Playlist?
    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack {
                Text("我的歌单（\(model.playlists.count)）").sfFont(size: 22, weight: .semibold)
                Spacer()
                if model.allowDownloads || !model.downloadItems.isEmpty { Button(action: onDownloads) { Image(systemName: "arrow.down.circle") }.buttonStyle(.plain).accessibilityLabel("下载记录") }
                if !model.playlists.isEmpty {
                    Button { showCreate = true } label: { Image(systemName: "plus") }.buttonStyle(.plain).accessibilityLabel("新建歌单")
                    Button { showManagement = true } label: { Image(systemName: "slider.horizontal.3") }.buttonStyle(.plain).accessibilityLabel("导入与管理")
                }
            }.padding(.horizontal, 18).padding(.vertical, 12)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    Button { showManagement = true } label: { Label("导入与管理", systemImage: "square.and.arrow.down") }
                    if !model.playlists.isEmpty {
                        Menu {
                            Button("默认排序") { model.setPlaylistSort("default") }
                            Button("名称") { model.setPlaylistSort("name") }
                            Button("曲目数量") { model.setPlaylistSort("count") }
                            Button("来源平台") { model.setPlaylistSort("source") }
                        } label: { Label(sortLabel, systemImage: "arrow.up.arrow.down") }
                        Button("清空全部") { showClearConfirmation = true }.disabled(model.playlists.isEmpty)
                        if model.allowDownloads { Button { model.requestDownload("我的全部歌单", tracks: model.playlists.flatMap(\.tracks)) } label: { Label("批量下载", systemImage: "arrow.down.to.line") }.disabled(model.playlists.flatMap(\.tracks).isEmpty) }
                    }
                }.buttonStyle(.bordered).sfFont(size: 12, weight: .medium).padding(.horizontal, 14).padding(.bottom, 8)
            }
            if model.playlists.isEmpty { ContentUnavailableView { Label("歌单库还是空的", systemImage: "music.note.list") } description: { Text("通过上方的导入与管理添加歌单。") } }
            else { List { ForEach(model.sortedPlaylists) { playlist in
                HStack(spacing: 12) {
                    Button { selectedPlaylist = playlist } label: { VStack(alignment: .leading, spacing: 4) { Text(playlist.name).sfFont(size: 16, weight: .semibold); Text(playlistSummary(playlist)).sfFont(size: 12).foregroundStyle(palette.muted) }.frame(maxWidth: .infinity, alignment: .leading) }.buttonStyle(.plain)
                    Button { if !playlist.tracks.isEmpty { model.player.play(playlist.tracks, at: 0, stored: true) } } label: { Image(systemName: "play.fill") }.buttonStyle(.plain).disabled(playlist.tracks.isEmpty)
                    Menu { if playlist.status == "error" && !playlist.url.isEmpty { Button("重新导入", systemImage: "arrow.clockwise") { model.retryPlaylistImport(playlist) } }; if playlist.sourceKey.isEmpty { Button("重命名", systemImage: "pencil") { renaming = playlist } }; Button("删除歌单", systemImage: "trash", role: .destructive) { deleteTarget = playlist } } label: { Image(systemName: "ellipsis").padding(8) }.buttonStyle(.plain)
                }.padding(.vertical, 5).listRowBackground(palette.page)
            } }.listStyle(.plain).scrollContentBackground(.hidden) }
        }.foregroundStyle(palette.text)
        .sheet(isPresented: $showManagement) { LibraryManagementSheet(model: model, palette: palette, onImport: onImport, onSync: onSync, onAccounts: onAccounts) }
        .sheet(isPresented: $showExport) { if let backupURL { ShareLink(item: backupURL) { Label("分享备份文件", systemImage: "square.and.arrow.up") }.padding(32).presentationDetents([.medium]) } }
        .sheet(isPresented: $showCreate) { PlaylistNameSheet(title: "新建歌单", initial: "", palette: palette) { model.createPlaylist($0) } }
        .sheet(item: $renaming) { playlist in PlaylistNameSheet(title: "重命名歌单", initial: playlist.name, palette: palette) { model.renamePlaylist(playlist, to: $0) } }
        .sheet(item: $selectedPlaylist) { playlist in PlaylistDetailSheet(playlist: model.playlists.first(where: { $0.id == playlist.id }) ?? playlist, model: model, palette: palette) }
        .confirmationDialog("清空本机全部歌单？", isPresented: $showClearConfirmation, titleVisibility: .visible) {
            Button("确认清空", role: .destructive) { model.clearPlaylists() }
            Button("取消", role: .cancel) {}
        } message: { Text("只移除本机歌单，保留平台登录和服务端快照。建议先导出备份。") }
        .alert("删除《\(deleteTarget?.name ?? "歌单")》？", isPresented: Binding(get: { deleteTarget != nil }, set: { if !$0 { deleteTarget = nil } })) {
            Button("删除", role: .destructive) { if let deleteTarget { model.deletePlaylist(deleteTarget) }; deleteTarget = nil }
            Button("取消", role: .cancel) { deleteTarget = nil }
        } message: { Text("此操作只删除本机歌单。") }
        .fileImporter(isPresented: $showBackupImporter, allowedContentTypes: [.json], allowsMultipleSelection: false) { result in
            do {
                let url = try result.get().first!
                let scoped = url.startAccessingSecurityScopedResource()
                defer { if scoped { url.stopAccessingSecurityScopedResource() } }
                model.importBackup(try Data(contentsOf: url))
            } catch {
                model.message = APIError.userFacingMessage(error)
            }
        }
    }
    private var sortLabel: String { ["default": "默认排序", "name": "名称", "count": "曲目数量", "source": "来源平台"][model.playlistSort] ?? "默认排序" }
    private func playlistSummary(_ playlist: Playlist) -> String {
        if playlist.status == "parsing" { return "正在后台导入…" }
        if playlist.status == "error" { return playlist.errorMsg.isEmpty ? "导入失败，点“更多”重试" : playlist.errorMsg }
        return "\(playlist.tracks.count) 首歌曲 · \(playlist.sourceLabel.isEmpty ? playlist.source : playlist.sourceLabel)"
    }
}

private struct LibraryManagementSheet: View {
    @ObservedObject var model: AppModel
    let palette: Palette
    let onImport: () -> Void
    let onSync: () -> Void
    let onAccounts: () -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var backupURL: URL?
    @State private var showImporter = false
    var body: some View {
        NavigationStack {
            Form {
                Section("平台账号") {
                    Button { closeThen(onAccounts) } label: { Label("平台账号同步", systemImage: "person.crop.circle.badge.checkmark") }
                }
                Section("导入与同步") {
                    Button { closeThen(onImport) } label: { Label("导入歌单链接", systemImage: "link") }
                    Button { closeThen(onSync) } label: { Label("同步码导入 / 生成", systemImage: "qrcode") }
                }
                Section("本机备份") {
                    if let backupURL { ShareLink(item: backupURL) { Label("分享备份文件", systemImage: "square.and.arrow.up") } }
                    Button { backupURL = model.exportBackup() } label: { Label("导出 JSON 备份", systemImage: "square.and.arrow.up") }
                    Button { showImporter = true } label: { Label("导入 JSON 备份", systemImage: "square.and.arrow.down") }
                }
                Section {
                    Text("平台账号会话由服务端按设备隔离；本机歌单备份仅包含歌单与曲目元数据。")
                        .sfFont(size: 12).foregroundStyle(palette.muted)
                }
            }.scrollContentBackground(.hidden).background(palette.page)
                .navigationTitle("导入与管理").navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .confirmationAction) { Button("完成") { dismiss() } } }
        }.preferredColorScheme(palette.dark ? .dark : .light)
            .fileImporter(isPresented: $showImporter, allowedContentTypes: [.json], allowsMultipleSelection: false) { result in
                do {
                    let url = try result.get().first!
                    let scoped = url.startAccessingSecurityScopedResource()
                    defer { if scoped { url.stopAccessingSecurityScopedResource() } }
                    model.importBackup(try Data(contentsOf: url))
                } catch { model.message = APIError.userFacingMessage(error) }
            }
            .presentationDetents([.medium, .large])
    }
    private func closeThen(_ action: @escaping () -> Void) {
        dismiss()
        Task { @MainActor in try? await Task.sleep(for: .milliseconds(250)); action() }
    }
}

private struct PlaylistNameSheet: View {
    let title: String; let initial: String; let palette: Palette; let save: (String) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var name = ""
    var body: some View { NavigationStack { Form { TextField("歌单名称", text: $name).onAppear { name = initial } }.scrollContentBackground(.hidden).background(palette.page).navigationTitle(title).navigationBarTitleDisplayMode(.inline).toolbar { ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } }; ToolbarItem(placement: .confirmationAction) { Button("保存") { save(name); dismiss() }.disabled(name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty) } } }.preferredColorScheme(palette.dark ? .dark : .light).presentationDetents([.medium]) }
}

private struct PlaylistDetailSheet: View {
    let playlist: Playlist; @ObservedObject var model: AppModel; let palette: Palette
    @Environment(\.dismiss) private var dismiss
    private var current: Playlist { model.playlists.first(where: { $0.id == playlist.id }) ?? playlist }
    var body: some View {
        NavigationStack {
            List(Array(current.tracks.enumerated()), id: \.element.id) { index, track in
                HStack(spacing: 12) {
                    Button { model.player.play(current.tracks, at: index, stored: true); dismiss() } label: {
                        VStack(alignment: .leading, spacing: 4) {
                            Text(track.songName).lineLimit(1)
                            Text(track.singers).sfFont(size: 12).foregroundStyle(palette.muted).lineLimit(1)
                        }.frame(maxWidth: .infinity, alignment: .leading)
                    }.buttonStyle(.plain)
                    Button { model.toggleFavorite(track) } label: {
                        Image(systemName: model.isFavorite(track) ? "heart.fill" : "heart")
                            .foregroundStyle(model.isFavorite(track) ? .pink : palette.muted)
                    }.buttonStyle(.plain).accessibilityLabel(model.isFavorite(track) ? "取消收藏" : "收藏")
                    if model.allowDownloads {
                        Button { model.requestDownload(track.songName, tracks: [track]) } label: {
                            Image(systemName: "arrow.down.to.line").foregroundStyle(palette.muted)
                        }.buttonStyle(.plain).accessibilityLabel("下载《\(track.songName)》")
                    }
                    if current.sourceKey.isEmpty {
                        Button(role: .destructive) { model.remove(track, from: current) } label: { Image(systemName: "minus.circle") }
                            .buttonStyle(.plain).accessibilityLabel("从歌单移除")
                    }
                }.listRowBackground(palette.page)
            }
            .scrollContentBackground(.hidden).background(palette.page)
            .overlay { if current.tracks.isEmpty { ContentUnavailableView("歌单为空", systemImage: "music.note.list") } }
            .navigationTitle(current.name).navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("完成") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("播放全部") { model.player.play(current.tracks, at: 0, stored: true); dismiss() }
                        .disabled(current.tracks.isEmpty)
                }
            }
        }.preferredColorScheme(palette.dark ? .dark : .light).presentationDetents([.large])
    }
}

private struct DownloadSelectionSheet: View {
    let selection: AppModel.DownloadSelection
    @ObservedObject var model: AppModel
    let palette: Palette
    @Environment(\.dismiss) private var dismiss
    @State private var selected: Set<String>

    init(selection: AppModel.DownloadSelection, model: AppModel, palette: Palette) {
        self.selection = selection; self.model = model; self.palette = palette
        _selected = State(initialValue: Set(selection.tracks.map(\.id)))
    }

    var body: some View {
        NavigationStack {
            VStack(alignment: .leading, spacing: 10) {
                Text(selection.title).sfFont(size: 16, weight: .semibold).lineLimit(2)
                Text("保留音源原始格式，文件保存到“文件”App 的 SoundFlow 文件夹。下载使用当前网络，可能消耗移动数据。")
                    .sfFont(size: 12).foregroundStyle(palette.muted)
                if selection.tracks.count > 1 {
                    HStack {
                        Button(selected.count == selection.tracks.count ? "取消全选" : "全选") {
                            selected = selected.count == selection.tracks.count ? [] : Set(selection.tracks.map(\.id))
                        }
                        Spacer(); Text("已选 \(selected.count)/\(selection.tracks.count)").sfFont(size: 12).foregroundStyle(palette.muted)
                    }.buttonStyle(.bordered)
                }
                List(selection.tracks, id: \.id) { track in
                    Button { if selected.contains(track.id) { selected.remove(track.id) } else { selected.insert(track.id) } } label: {
                        HStack(spacing: 10) {
                            Image(systemName: selected.contains(track.id) ? "checkmark.circle.fill" : "circle")
                                .foregroundStyle(selected.contains(track.id) ? palette.accent : palette.muted)
                            VStack(alignment: .leading, spacing: 3) {
                                Text(track.songName).lineLimit(1).foregroundStyle(palette.text)
                                Text(track.singers).sfFont(size: 11).foregroundStyle(palette.muted).lineLimit(1)
                            }
                        }.contentShape(Rectangle())
                    }.buttonStyle(.plain).listRowBackground(palette.page)
                }.listStyle(.plain).scrollContentBackground(.hidden)
            }.padding(16).background(palette.page)
                .navigationTitle(selection.tracks.count == 1 ? "下载原始音频" : "批量下载")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } }
                    ToolbarItem(placement: .confirmationAction) {
                        Button(model.downloadSubmitting ? "正在添加…" : "下载（\(selected.count)）") {
                            model.enqueueDownloads(selection.tracks.filter { selected.contains($0.id) })
                            dismiss()
                        }.disabled(selected.isEmpty || model.downloadSubmitting)
                    }
                }
        }.tint(palette.accent).preferredColorScheme(palette.dark ? .dark : .light).presentationDetents([.medium, .large])
    }
}

private struct DownloadsSheet: View {
    @ObservedObject var model: AppModel
    let palette: Palette
    @Environment(\.dismiss) private var dismiss
    private var active: Set<String> { ["queued", "resolving", "downloading"] }
    var body: some View {
        NavigationStack {
            List {
                Section {
                    Text("音频文件保存在“文件”App → 我的 iPhone → SoundFlow。")
                        .sfFont(size: 12).foregroundStyle(palette.muted).listRowBackground(palette.page)
                    if !model.allowDownloads { Text("本站已关闭新下载，已加入的任务仍保留在记录中。")
                        .sfFont(size: 12).foregroundStyle(palette.muted).listRowBackground(palette.page) }
                }
                if model.downloadItems.isEmpty { ContentUnavailableView("暂无下载任务", systemImage: "arrow.down.circle") }
                ForEach(model.downloadItems) { item in
                    VStack(alignment: .leading, spacing: 6) {
                        Text(item.track.songName).sfFont(size: 14, weight: .medium).lineLimit(1)
                        Text(item.message).sfFont(size: 12).foregroundStyle(palette.muted).lineLimit(2)
                        if !item.filename.isEmpty { Text(item.filename).sfFont(size: 10).foregroundStyle(palette.muted).lineLimit(2) }
                        HStack(spacing: 12) {
                            if active.contains(item.status) {
                                Button("取消下载") { model.cancelDownload(item.key) }.disabled(!["queued", "resolving", "downloading"].contains(item.status))
                            } else if item.status != "done" && model.allowDownloads {
                                Button("重试") { model.retryDownload(item.key) }
                            }
                            if item.status == "done", !item.filePath.isEmpty {
                                ShareLink(item: URL(fileURLWithPath: item.filePath), preview: SharePreview(item.filename)) { Label("打开 / 分享", systemImage: "square.and.arrow.up") }
                            }
                            Button("移除", role: .destructive) { model.removeDownload(item.key) }
                        }.sfFont(size: 12)
                    }.padding(.vertical, 4).listRowBackground(palette.page)
                }
            }.scrollContentBackground(.hidden).background(palette.page)
                .navigationTitle("下载记录").navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .confirmationAction) { Button("完成") { dismiss() } } }
        }.task { model.refreshDownloadAvailability() }
            .tint(palette.accent).preferredColorScheme(palette.dark ? .dark : .light).presentationDetents([.medium, .large])
    }
}

private struct AccountSyncSheet: View {
    @ObservedObject var model: AppModel
    let palette: Palette
    @Environment(\.dismiss) private var dismiss
    private let categoryOrder = [("liked", "我喜欢"), ("owned", "自建"), ("collected", "收藏")]
    private var current: AccountPlatform? { model.account.platforms.first { $0.id == model.account.selectedPlatform } }
    private var qrImage: UIImage? {
        guard let image = model.account.qr?.image else { return nil }
        let encoded = image.components(separatedBy: ",").last ?? image
        guard let data = Data(base64Encoded: encoded) else { return nil }
        return UIImage(data: data)
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    VStack(alignment: .leading, spacing: 4) {
                        Text("平台账号同步").sfFont(size: 20, weight: .semibold)
                        Text("扫码连接音乐平台，选择自建、收藏和喜欢的歌单同步到本机。").sfFont(size: 13).foregroundStyle(palette.muted)
                    }
                    if model.account.loading && !model.account.loaded {
                        ProgressView("正在连接账号服务…").frame(maxWidth: .infinity).padding(24)
                    } else if !model.account.loaded {
                        VStack(spacing: 12) {
                            Text(model.account.message ?? "账号服务暂时不可用").foregroundStyle(palette.muted)
                            Button("重新连接") { model.loadPlatformAccounts(force: true) }.buttonStyle(.bordered)
                        }.frame(maxWidth: .infinity).padding(22)
                    } else {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 8) {
                                ForEach(model.account.platforms) { platform in
                                    Button { model.selectAccountPlatform(platform.id) } label: {
                                        Text(shortPlatform(platform.id, platform.label))
                                            .sfFont(size: 13, weight: platform.id == model.account.selectedPlatform ? .semibold : .regular)
                                            .foregroundStyle(platform.id == model.account.selectedPlatform ? palette.accent : palette.muted)
                                            .padding(.horizontal, 12).padding(.vertical, 8)
                                            .background(platform.id == model.account.selectedPlatform ? palette.input : .clear, in: Capsule())
                                    }.buttonStyle(.plain)
                                }
                                Button { model.loadPlatformAccounts(force: true) } label: {
                                    Image(systemName: "arrow.clockwise").foregroundStyle(palette.text).padding(8)
                                }.buttonStyle(.plain).disabled(model.account.loading)
                            }
                        }
                        if let current { accountPlatformContent(current) }
                    }
                    if let message = model.account.message {
                        Text(message).sfFont(size: 13)
                            .foregroundStyle(message.contains("失败") || message.contains("失效") ? .red : palette.muted)
                            .textSelection(.enabled)
                    }
                }.padding(18)
            }
            .background(palette.page)
            .navigationTitle("平台账号同步").navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("完成") { dismiss() } } }
        }
        .task { model.loadPlatformAccounts() }
        .preferredColorScheme(palette.dark ? .dark : .light)
        .presentationDetents([.large])
    }

    @ViewBuilder private func accountPlatformContent(_ platform: AccountPlatform) -> some View {
        if let profile = platform.profile {
            HStack {
                VStack(alignment: .leading, spacing: 3) {
                    Text("已连接：\(profile.name)").sfFont(size: 15, weight: .medium).lineLimit(1)
                    Text("账号歌单目录").sfFont(size: 12).foregroundStyle(palette.muted)
                }
                Spacer()
                Button("刷新") { model.refreshPlatformCatalog(platform.id) }.disabled(model.account.syncing || model.account.loading)
                Button("退出", role: .destructive) { model.logoutPlatformAccount(platform.id) }.disabled(model.account.syncing)
            }.buttonStyle(.bordered).sfFont(size: 12)
            if let qr = model.account.qr, model.account.qrPlatform == platform.id { qrView(qr, platform: platform) }
            if platform.catalog.isEmpty {
                ContentUnavailableView("暂未读取歌单", systemImage: "music.note.list", description: Text("点击刷新读取平台歌单目录"))
            } else {
                HStack {
                    Button("全选") { model.selectAllAccountPlaylists(true) }
                    Button("清空") { model.selectAllAccountPlaylists(false) }
                    Spacer()
                    Text("已选 \(model.account.selectedPlaylistIDs.count)/\(platform.catalog.count)").foregroundStyle(palette.muted)
                }.sfFont(size: 12).buttonStyle(.bordered)
                ForEach(categoryOrder, id: \.0) { kind, title in
                    let entries = platform.catalog.filter { $0.kind == kind }
                    if !entries.isEmpty {
                        VStack(alignment: .leading, spacing: 0) {
                            Text("\(title) · \(entries.count)").sfFont(size: 13, weight: .semibold)
                                .foregroundStyle(palette.accent).padding(.vertical, 6)
                            ForEach(entries) { playlist in
                                Button { model.toggleAccountPlaylist(playlist.id) } label: {
                                    HStack(spacing: 10) {
                                        Image(systemName: model.account.selectedPlaylistIDs.contains(playlist.id) ? "checkmark.circle.fill" : "circle")
                                            .foregroundStyle(model.account.selectedPlaylistIDs.contains(playlist.id) ? palette.accent : palette.muted)
                                        Text(playlist.name).lineLimit(1).foregroundStyle(palette.text)
                                        Spacer()
                                        if let count = playlist.count { Text("\(count) 首").sfFont(size: 11).foregroundStyle(palette.muted) }
                                    }.padding(.vertical, 9).contentShape(Rectangle())
                                }.buttonStyle(.plain).disabled(model.account.syncing)
                                Divider().overlay(palette.muted.opacity(0.15))
                            }
                        }
                    }
                }
                Button { model.syncAccountPlaylists(platform.id) } label: {
                    HStack {
                        if model.account.syncing { ProgressView().tint(palette.accent) }
                        Text(model.account.syncing ? accountProgress : "同步所选歌单")
                    }.frame(maxWidth: .infinity).padding(.vertical, 11)
                }.buttonStyle(.borderedProminent).tint(palette.accent)
                    .disabled(model.account.syncing || model.account.selectedPlaylistIDs.isEmpty)
                if model.allowDownloads {
                    Button { model.syncAccountPlaylists(platform.id, downloadAfter: true) } label: {
                        Text(model.account.syncing ? "同步并下载处理中…" : "同步并下载所选歌单")
                            .frame(maxWidth: .infinity).padding(.vertical, 10)
                    }.buttonStyle(.bordered)
                        .disabled(model.account.syncing || model.account.selectedPlaylistIDs.isEmpty)
                }
                if model.account.syncing {
                    Button("取消同步") { model.cancelAccountSync() }.frame(maxWidth: .infinity).buttonStyle(.bordered)
                }
            }
        } else {
            Text("尚未连接\(platform.label)账号").sfFont(size: 15, weight: .medium)
            Button { model.connectPlatformAccount(platform.id) } label: {
                Text("扫码登录 \(shortPlatform(platform.id, platform.label))").frame(maxWidth: .infinity).padding(.vertical, 10)
            }.buttonStyle(.borderedProminent).tint(palette.accent).disabled(model.account.loading || model.account.syncing)
            if platform.id == "qq" {
                Menu("其他扫码方式") {
                    Button("用手机 QQ 扫码") { model.connectPlatformAccount(platform.id, channel: .qq) }
                    Button("用微信扫码") { model.connectPlatformAccount(platform.id, channel: .wechat) }
                }.buttonStyle(.bordered).disabled(model.account.loading || model.account.syncing)
            }
            if let qr = model.account.qr, model.account.qrPlatform == platform.id { qrView(qr, platform: platform) }
        }
    }

    @ViewBuilder private func qrView(_ qr: AccountQR, platform: AccountPlatform) -> some View {
        let launch = nativeAccountAuthorizationURL(platform: platform.id, value: qr.appAuthorizeURL)
        VStack(spacing: 10) {
            if let qrImage {
                Image(uiImage: qrImage).resizable().interpolation(.none).scaledToFit().frame(width: 220, height: 220)
                    .padding(8).background(.white, in: RoundedRectangle(cornerRadius: 12))
                if platform.id == "qishui" {
                    Text("请截图二维码，再到抖音扫一扫登录汽水音乐。")
                        .sfFont(size: 13).foregroundStyle(palette.muted).multilineTextAlignment(.center)
                }
            } else { Text("二维码暂时无法显示，请重新申请").foregroundStyle(.red) }
            Text(qr.hint).sfFont(size: 13).foregroundStyle(palette.muted).multilineTextAlignment(.center)
            HStack {
                if let launch {
                    Button(nativeAuthorizationLabel(platform.id)) {
                        UIApplication.shared.open(launch.appURL, options: [:]) { opened in
                            guard !opened else { return }
                            UIApplication.shared.open(launch.fallbackURL, options: [:]) { fallbackOpened in
                                if fallbackOpened {
                                    model.account.message = platform.id == "qishui"
                                        ? "未能直接打开抖音授权页，已打开抖音入口；请截图二维码后在抖音扫一扫中登录。"
                                        : "未能直接唤起 App，已打开官方授权页；如未跳转，请使用另一台设备在对应 App 中扫码。"
                                } else {
                                    model.account.message = platform.id == "qishui"
                                        ? "无法打开抖音，请截图二维码后打开抖音扫一扫登录。"
                                        : "无法打开平台 App 或授权页，请确认已安装对应 App，或使用另一台设备扫码。"
                                }
                            }
                        }
                    }
                }
                Button("取消登录") { model.cancelPlatformLogin() }
            }.buttonStyle(.bordered)
            if let launch {
                Button(platform.id == "qishui" ? "打开抖音备用入口" : "打开备用授权页") {
                    UIApplication.shared.open(launch.fallbackURL, options: [:])
                }.font(.footnote)
            }
            if platform.id == "qq", launch == nil {
                Text("可用另一台设备打开上方指定的 App 扫码，也可截图后尝试从该 App 的扫一扫相册中选择。")
                    .sfFont(size: 11).foregroundStyle(palette.muted).multilineTextAlignment(.center)
            } else if ["netease", "qq", "kugou", "qishui"].contains(platform.id) {
                Text(platform.id == "qishui"
                    ? "请截图二维码，再打开抖音扫一扫登录汽水音乐。"
                    : "也可由另一台设备扫码，在对应音乐 App 的扫一扫中确认登录。")
                    .sfFont(size: 11).foregroundStyle(palette.muted).multilineTextAlignment(.center)
            }
        }.frame(maxWidth: .infinity).padding(14).background(palette.panel, in: RoundedRectangle(cornerRadius: 16))
    }

    private var accountProgress: String {
        guard let job = model.account.job else { return "正在同步…" }
        return "同步中 \(job.completed)/\(job.total) · \(job.current.isEmpty ? "正在读取歌单" : job.current)"
    }
    private func shortPlatform(_ id: String, _ label: String) -> String {
        switch id { case "netease": "网易云"; case "qq": "QQ音乐"; case "kugou": "酷狗"; case "qishui": "汽水"; default: label }
    }
    private func nativeAuthorizationLabel(_ id: String) -> String {
        switch id { case "qq": "打开 QQ 音乐确认"; case "kugou": "打开酷狗确认"; case "qishui": "打开抖音尝试授权汽水"; default: "打开平台 App" }
    }
}

private struct FullPlayerView: View {
    @ObservedObject var model: AppModel
    let palette: Palette
    @ObservedObject var player: PlayerStore
    @Environment(\.dismiss) private var dismiss
    @State private var showLyrics = false
    @State private var showQueue = false
    @State private var showVolume = false
    @State private var addingTrack: Track?
    @State private var interactionToken = 0
    @State private var controlsHidden = false
    @AppStorage("soundflow.spatialLyrics") private var spatialLyrics = true
    private var track: Track { model.player.current ?? Track() }
    var body: some View {
        GeometryReader { geometry in
            let wide = geometry.size.width >= 600 || geometry.size.width > geometry.size.height * 1.3
            ZStack { palette.page.ignoresSafeArea()
                VStack(spacing: 8) {
                    header.opacity(controlsHidden ? 0.1 : 1)
                    if palette.dark {
                        PlayerLyricsStage(document: model.lyricDocument, player: player, loading: model.lyricLoading,
                                          palette: palette, spatial: spatialLyrics)
                            .frame(maxWidth: .infinity, maxHeight: .infinity)
                    } else if wide {
                        HStack(spacing: 20) { cover(size: min(geometry.size.height * 0.58, geometry.size.width * 0.38)); PlayerLyricsStage(document: model.lyricDocument, player: player, loading: model.lyricLoading, palette: palette, spatial: false) }
                            .frame(maxHeight: .infinity)
                    } else {
                        VStack(spacing: 8) {
                            cover(size: min(geometry.size.width * 0.64, geometry.size.height * 0.34))
                            PlayerLyricsStage(document: model.lyricDocument, player: player, loading: model.lyricLoading, palette: palette, spatial: false)
                                .frame(maxWidth: .infinity, maxHeight: .infinity)
                        }.frame(maxHeight: .infinity)
                    }
                    footer.opacity(controlsHidden ? 0.1 : 1)
                }.padding(.horizontal, 18).padding(.top, 8).padding(.bottom, 12)
            }
        }
        .preferredColorScheme(palette.dark ? .dark : .light)
        .statusBarHidden(palette.dark)
        .persistentSystemOverlays(palette.dark ? .hidden : .automatic)
        .simultaneousGesture(TapGesture().onEnded { interactionToken += 1 })
        .task(id: interactionToken) {
            controlsHidden = false
            guard palette.dark, player.isPlaying else { return }
            do { try await Task.sleep(for: .seconds(3)) } catch { return }
            guard !Task.isCancelled else { return }
            controlsHidden = true
        }
        .sheet(isPresented: $showLyrics) {
            LyricsView(document: model.lyricDocument, player: player, loading: model.lyricLoading,
                       error: model.lyricError, palette: palette, onSeek: player.seek,
                       onRetry: { model.loadLyrics(force: true) })
                .onAppear { model.loadLyrics() }
        }
        .sheet(isPresented: $showQueue) { QueueSheet(model: model, palette: palette) }
        .sheet(item: $addingTrack) { selected in AddToPlaylistSheet(track: selected, model: model, palette: palette) }
        .sheet(isPresented: $showVolume) {
            VStack(spacing: 18) {
                Text("音量").sfFont(size: 18, weight: .semibold)
                Slider(value: Binding(get: { Double(player.volume) }, set: { player.setVolume(Float($0)) }), in: 0...1)
                Button(player.volume == 0 ? "取消静音" : "静音") { player.toggleMute() }.buttonStyle(.bordered)
                Text("\(Int(player.volume * 100))%").sfFont(size: 13, design: .monospaced).foregroundStyle(palette.muted)
            }.padding(24).background(palette.page).presentationDetents([.height(170)])
        }
    }
    private var header: some View {
        HStack(spacing: 8) {
            Button { dismiss() } label: { Image(systemName: "chevron.down").sfFont(size: 17, weight: .medium).frame(width: 40, height: 40) }.buttonStyle(.plain).accessibilityLabel("收起播放器")
            VStack(spacing: 2) { Text(track.songName).sfFont(size: 14, weight: .bold).lineLimit(1); Text(track.singers).sfFont(size: 11).foregroundStyle(palette.accent).lineLimit(1) }.frame(maxWidth: .infinity)
            Menu {
                Button("跟随系统") { model.setAppearance("system") }; Button("日间模式") { model.setAppearance("light") }; Button("夜间模式") { model.setAppearance("dark") }
                Button("刷新歌词") { model.loadLyrics(force: true) }
                Button("播放队列（\(player.queue.count)）") { showQueue = true }
                Button("选择收藏歌单") { addingTrack = track }
            } label: { Image(systemName: palette.dark ? "moon.fill" : "sun.max.fill").frame(width: 36, height: 40) }
            if palette.dark { Button(spatialLyrics ? "3D" : "2D") { spatialLyrics.toggle() }.sfFont(size: 12, weight: .semibold).frame(width: 38, height: 34).background(palette.input, in: Capsule()).buttonStyle(.plain).accessibilityLabel("切换空间歌词") }
            Button { model.player.cycleMode() } label: { Image(systemName: player.mode == "shuffle" ? "shuffle" : player.mode == "one" ? "repeat.1" : "repeat").frame(width: 34, height: 40) }.buttonStyle(.plain).accessibilityLabel("切换播放模式")
        }.foregroundStyle(palette.text)
    }
    private func cover(size: CGFloat) -> some View {
        VStack(spacing: 8) {
            Artwork(track: track, palette: palette).frame(width: size, height: size).clipShape(RoundedRectangle(cornerRadius: 18))
                .shadow(color: .black.opacity(0.12), radius: 14, y: 6)
            HStack(spacing: 8) {
                if !track.sourceLabel.isEmpty { Text(track.sourceLabel).sfFont(size: 10).foregroundStyle(palette.muted) }
                Text(track.qualityLabel.isEmpty ? track.ext.uppercased() + (track.lossless ? " 无损" : "") : track.qualityLabel)
                    .sfFont(size: 10, weight: .medium).foregroundStyle(palette.accent)
            }
        }.frame(maxWidth: .infinity)
    }
    private var footer: some View {
        VStack(spacing: 5) {
            if player.recovering {
                Text("正在重新获取音源…").sfFont(size: 11).foregroundStyle(palette.muted)
            }
            if let error = player.error {
                HStack(spacing: 8) {
                    Text(error).sfFont(size: 11).foregroundStyle(.red).lineLimit(2).frame(maxWidth: .infinity, alignment: .leading)
                    Button("重试播放") { player.retryCurrent(); interactionToken += 1 }.sfFont(size: 11, weight: .medium).buttonStyle(.bordered)
                }
            }
            VStack(spacing: 1) {
                PlaybackProgressLine(position: player.position, duration: player.duration, tint: palette.accent, onSeek: player.seek)
                HStack { Text(time(player.position)); Spacer(); Text(time(player.duration)) }.sfFont(size: 10, design: .monospaced).foregroundStyle(palette.muted)
            }
            HStack(spacing: 0) {
                Button { showQueue = true } label: { Image(systemName: "list.bullet").frame(maxWidth: .infinity, minHeight: 42) }.accessibilityLabel("播放队列")
                Button { model.toggleFavorite(track) } label: { Image(systemName: model.isFavorite(track) ? "heart.fill" : "heart").foregroundStyle(model.isFavorite(track) ? .pink : palette.text).frame(maxWidth: .infinity, minHeight: 42) }.accessibilityLabel(model.isFavorite(track) ? "取消收藏" : "收藏")
                Button { player.previous() } label: { Image(systemName: "backward.end.fill").sfFont(size: 20).frame(maxWidth: .infinity, minHeight: 46) }.accessibilityLabel("上一首")
                Button { player.toggle() } label: { Image(systemName: player.isPlaying ? "pause.fill" : "play.fill").sfFont(size: 23).frame(width: 54, height: 54).background(palette.input, in: Circle()) }.accessibilityLabel(player.isPlaying ? "暂停" : "播放")
                Button { player.next() } label: { Image(systemName: "forward.end.fill").sfFont(size: 20).frame(maxWidth: .infinity, minHeight: 46) }.accessibilityLabel("下一首")
                Button { showVolume = true } label: { Image(systemName: player.volume == 0 ? "speaker.slash" : "speaker.wave.2").frame(maxWidth: .infinity, minHeight: 42) }.accessibilityLabel("音量")
                Button { showLyrics = true; model.loadLyrics() } label: { Image(systemName: "quote.bubble").frame(maxWidth: .infinity, minHeight: 42) }.accessibilityLabel("全屏歌词")
            }.buttonStyle(.plain).foregroundStyle(palette.text)
        }
    }
    private func time(_ value: Double) -> String { guard value.isFinite else { return "0:00" }; return String(format: "%d:%02d", Int(value) / 60, Int(value) % 60) }
}

private struct PlaybackProgressLine: View {
    let position: Double
    let duration: Double
    let tint: Color
    let onSeek: (Double) -> Void
    @State private var dragPosition: Double?

    private var fraction: Double {
        guard duration.isFinite, duration > 0 else { return 0 }
        return min(max((dragPosition ?? position) / duration, 0), 1)
    }

    var body: some View {
        GeometryReader { geometry in
            let width = max(geometry.size.width, 0)
            ZStack(alignment: .leading) {
                Capsule().fill(Color.secondary.opacity(0.24)).frame(height: 3)
                Capsule().fill(tint).frame(width: width * fraction, height: 3)
            }
            .frame(maxWidth: .infinity).frame(height: 28)
            .contentShape(Rectangle())
            .gesture(DragGesture(minimumDistance: 0)
                .onChanged { value in
                    guard duration.isFinite, duration > 0, width > 0 else { return }
                    dragPosition = min(max(value.location.x / width, 0), 1) * duration
                }
                .onEnded { value in
                    guard duration.isFinite, duration > 0, width > 0 else { dragPosition = nil; return }
                    let target = min(max(value.location.x / width, 0), 1) * duration
                    dragPosition = nil
                    onSeek(target)
                })
        }
        .frame(height: 28)
        .accessibilityElement()
        .accessibilityLabel("播放进度")
        .accessibilityValue("\(Int((dragPosition ?? position).rounded())) / \(Int(max(duration, 0).rounded())) 秒")
        .accessibilityAdjustableAction { direction in
            guard duration.isFinite, duration > 0 else { return }
            let step = max(1, duration / 100)
            switch direction {
            case .increment: onSeek(min(position + step, duration))
            case .decrement: onSeek(max(position - step, 0))
            @unknown default: break
            }
        }
    }
}

private struct QueueSheet: View {
    @ObservedObject var model: AppModel; let palette: Palette
    @Environment(\.dismiss) private var dismiss
    var body: some View { NavigationStack { List(Array(model.player.queue.enumerated()), id: \.element.id) { index, track in
        HStack {
            Button { model.player.playIndex(index); dismiss() } label: {
                HStack { VStack(alignment: .leading, spacing: 4) { Text(track.songName).lineLimit(1); Text(track.singers).sfFont(size: 12).foregroundStyle(palette.muted).lineLimit(1) }; Spacer(); if index == model.player.index { Image(systemName: "waveform").foregroundStyle(palette.accent) } }
            }.buttonStyle(.plain)
            Button { model.toggleFavorite(track) } label: { Image(systemName: model.isFavorite(track) ? "heart.fill" : "heart").foregroundStyle(model.isFavorite(track) ? .pink : palette.muted) }
                .buttonStyle(.plain).accessibilityLabel(model.isFavorite(track) ? "取消收藏" : "收藏")
        }.listRowBackground(palette.page)
    }.scrollContentBackground(.hidden).background(palette.page).navigationTitle("播放队列（\(model.player.queue.count)）").navigationBarTitleDisplayMode(.inline).toolbar { if model.allowDownloads { ToolbarItem(placement: .topBarLeading) { Button("批量下载") { model.requestDownload("播放队列", tracks: model.player.queue) } } }; ToolbarItem(placement: .confirmationAction) { Button("完成") { dismiss() } } } }.preferredColorScheme(palette.dark ? .dark : .light).presentationDetents([.medium, .large]) }
}

private struct LyricsView: View {
    let document: LyricDocument
    @ObservedObject var player: PlayerStore
    let loading: Bool
    let error: String?
    let palette: Palette
    let onSeek: (Double) -> Void
    let onRetry: () -> Void
    @State private var follow = true
    private var activeIndex: Int { document.index(at: Int64(max(0, player.position) * 1000)) }
    var body: some View {
        VStack(spacing: 0) {
            HStack {
                Text("歌词").sfFont(size: 17, weight: .semibold)
                Spacer()
                if !document.lines.isEmpty && document.timed && !follow { Button("跟随播放") { follow = true } }
                if let error { Button("重试", action: onRetry).sfFont(size: 13); Text(error).sfFont(size: 10).foregroundStyle(.red).lineLimit(1) }
            }.padding(.horizontal, 18).padding(.vertical, 12)
            if loading && document.lines.isEmpty { ProgressView("正在加载歌词…").frame(maxWidth: .infinity, maxHeight: .infinity) }
            else if document.lines.isEmpty { ContentUnavailableView(error ?? "纯音乐或暂无歌词", systemImage: "quote.bubble") }
            else {
                ScrollViewReader { proxy in
                    ScrollView {
                        LazyVStack(spacing: document.timed ? 17 : 10) {
                            ForEach(Array(document.lines.enumerated()), id: \.offset) { index, line in
                                let active = document.timed && index == activeIndex
                                let adjacent = document.timed && abs(index - activeIndex) == 1
                                Text(line.text).sfFont(size: active ? 19 : adjacent ? 16 : 14, weight: active ? .bold : .medium)
                                    .foregroundStyle(active ? palette.text : palette.muted.opacity(adjacent ? 0.9 : 0.68))
                                    .multilineTextAlignment(.center).lineSpacing(active ? 7 : 4).frame(maxWidth: .infinity)
                                    .padding(.horizontal, 20).padding(.vertical, 4).contentShape(Rectangle()).id(index)
                                    .onTapGesture { if document.timed { follow = true; onSeek(Double(line.timeMs) / 1000) } }
                            }
                        }.padding(.vertical, 150)
                    }
                    .simultaneousGesture(DragGesture(minimumDistance: 8).onChanged { _ in if document.timed { follow = false } })
                    .onAppear { if document.timed && activeIndex >= 0 { proxy.scrollTo(activeIndex, anchor: .center) } }
                    .onChange(of: activeIndex) { _, index in
                        guard document.timed, follow, index >= 0 else { return }
                        withAnimation(.easeInOut(duration: 0.35)) { proxy.scrollTo(index, anchor: .center) }
                    }
                    .overlay {
                        LinearGradient(colors: [palette.page, .clear, .clear, palette.page], startPoint: .top, endPoint: .bottom)
                            .allowsHitTesting(false)
                    }
                }
            }
        }.background(palette.page).foregroundStyle(palette.text).presentationDetents([.medium, .large])
    }
}

private struct PlayerLyricsStage: View {
    let document: LyricDocument
    @ObservedObject var player: PlayerStore
    let loading: Bool
    let palette: Palette
    let spatial: Bool
    @State private var follow = true
    private var active: Int { document.index(at: Int64(max(0, player.position) * 1000)) }
    var body: some View {
        Group {
            if loading && document.lines.isEmpty {
                ProgressView("正在加载歌词…").frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if document.lines.isEmpty {
                VStack(spacing: 8) { Image(systemName: "music.note").sfFont(size: 22); Text("纯音乐或暂无歌词").sfFont(size: 12) }
                    .foregroundStyle(palette.muted).frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if spatial && document.timed {
                spatialStage
            } else {
                syncedStage
            }
        }.frame(maxWidth: .infinity, maxHeight: .infinity)
    }
    private var syncedStage: some View {
        ScrollViewReader { proxy in
            ScrollView {
                LazyVStack(spacing: palette.dark ? 18 : 12) {
                    ForEach(Array(document.lines.enumerated()), id: \.offset) { index, line in
                        let isActive = document.timed && index == active
                        let adjacent = document.timed && abs(index - active) == 1
                        Text(line.text).sfFont(size: isActive ? 20 : adjacent ? 16 : 14, weight: isActive ? .bold : .medium)
                            .foregroundStyle(isActive ? palette.text : palette.muted.opacity(adjacent ? 0.9 : 0.65))
                            .multilineTextAlignment(.center).lineSpacing(5).frame(maxWidth: .infinity)
                            .padding(.horizontal, 10).padding(.vertical, 4).contentShape(Rectangle()).id(index)
                            .onTapGesture { if document.timed { follow = true; player.seek(Double(line.timeMs) / 1000) } }
                    }
                }.padding(.vertical, 100)
            }
            .simultaneousGesture(DragGesture(minimumDistance: 8).onChanged { _ in if document.timed { follow = false } })
            .onAppear { if document.timed && active >= 0 { proxy.scrollTo(active, anchor: .center) } }
            .onChange(of: active) { _, index in
                guard document.timed, follow, index >= 0 else { return }
                withAnimation(.easeInOut(duration: 0.35)) { proxy.scrollTo(index, anchor: .center) }
            }
            .overlay { LinearGradient(colors: [palette.page, .clear, .clear, palette.page], startPoint: .top, endPoint: .bottom).allowsHitTesting(false) }
            .overlay(alignment: .topTrailing) {
                if document.timed && !follow { Button("跟随播放") { follow = true }.sfFont(size: 11, weight: .medium).padding(8).background(palette.panel.opacity(0.8), in: Capsule()) }
            }
        }
    }
    private var spatialStage: some View {
        GeometryReader { geometry in
            let columns = geometry.size.width < 400 ? 2 : geometry.size.width < 650 ? 3 : 4
            let rows = max(2, min(7, Int(geometry.size.height / 100)))
            let cells = columns * rows
            ZStack {
                ForEach(0..<cells, id: \.self) { cell in
                    let candidates = document.lines.indices.filter { $0 % cells == cell }
                    if let index = candidates.min(by: { abs($0 - max(active, 0)) < abs($1 - max(active, 0)) }) {
                        let column = cell % columns, row = cell / columns
                        let isActive = index == active
                        Text(document.lines[index].text).sfFont(size: isActive ? 18 : 13, weight: isActive ? .bold : .regular)
                            .foregroundStyle(isActive ? Color(red: 0.72, green: 0.79, blue: 0.86) : palette.muted.opacity(0.45))
                            .multilineTextAlignment(.center).lineLimit(3).frame(width: geometry.size.width / CGFloat(columns) - 8)
                            .rotationEffect(.degrees(isActive ? 0 : Double((cell * 17) % 9) - 4))
                            .scaleEffect(isActive ? 1 : 0.88)
                            .onTapGesture { player.seek(Double(document.lines[index].timeMs) / 1000) }
                            .position(x: (CGFloat(column) + 0.5) * geometry.size.width / CGFloat(columns),
                                      y: (CGFloat(row) + 0.5) * geometry.size.height / CGFloat(rows))
                    }
                }
            }.frame(maxWidth: .infinity, maxHeight: .infinity).background(Color(red: 0.07, green: 0.09, blue: 0.12))
                .clipShape(RoundedRectangle(cornerRadius: 18))
        }
    }
}

private struct PlaylistImportSheet: View {
    @ObservedObject var model: AppModel; let palette: Palette
    @Environment(\.dismiss) private var dismiss
    @State private var url = ""; @State private var name = ""
    var body: some View {
        NavigationStack {
            Form {
                Section("歌单链接") {
                    TextField("粘贴 QQ、网易云等歌单链接", text: $url).textInputAutocapitalization(.never).keyboardType(.URL)
                    TextField("自定义名称（可选）", text: $name)
                }
                Section {
                    HStack {
                        Button("后台导入") { model.importPlaylist(url, name: name); dismiss() }
                            .disabled(url.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                        Spacer()
                        Button(model.playlistPreviewLoading ? "正在预览…" : "预览") { model.previewPlaylist(url) }
                            .disabled(url.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || model.playlistPreviewLoading)
                    }
                    Text("可连续添加多个链接，进度会显示在“我的歌单”中。预览后可先检查曲目再保存。")
                        .sfFont(size: 12).foregroundStyle(palette.muted)
                }
                if model.playlistPreviewLoading { Section { ProgressView("正在解析歌单…") } }
                if let preview = model.playlistPreview {
                    Section("解析结果") {
                        if let error = preview.error { Text(error).foregroundStyle(.red) }
                        else {
                            Text(preview.title).sfFont(size: 16, weight: .semibold)
                            Text("\(preview.sourceLabel) · \(preview.tracks.count) 首").sfFont(size: 12).foregroundStyle(palette.muted)
                            HStack {
                                if model.allowDownloads { Button("批量下载") { model.requestDownload(preview.title, tracks: preview.tracks) } }
                                Button("保存歌单") { model.savePlaylistPreview(); dismiss() }
                                Button("取消") { model.clearPlaylistPreview() }
                            }.disabled(preview.tracks.isEmpty)
                        }
                    }
                }
                Section { Text("服务端解析完成后，歌单会保存在本机。播放前将自动恢复曲目地址。") }
                    .sfFont(size: 13).foregroundStyle(palette.muted)
            }.scrollContentBackground(.hidden).background(palette.page)
                .navigationTitle("导入歌单").navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .cancellationAction) { Button("取消") { model.clearPlaylistPreview(); dismiss() } } }
        }.tint(palette.accent).preferredColorScheme(palette.dark ? .dark : .light).presentationDetents([.medium, .large])
    }
}

private struct SyncSheet: View {
    @ObservedObject var model: AppModel; let palette: Palette
    @Environment(\.dismiss) private var dismiss
    @State private var value = ""
    @State private var showScanner = false
    @State private var scanError: String?
    @State private var offlineCode: String?
    @State private var importStatus: String?
    @State private var importing = false
    @State private var selectedPhoto: PhotosPickerItem?
    var body: some View {
        NavigationStack {
            Form {
                Section("输入同步码或链接") {
                    TextField("六位同步码 / 同步链接", text: $value).textInputAutocapitalization(.never)
                    Button { showScanner = true } label: { Label("扫描同步二维码", systemImage: "qrcode.viewfinder") }
                        .disabled(!QRCodeScannerView.isSupported || model.busy || importing)
                    PhotosPicker(selection: $selectedPhoto, matching: .images) {
                        Label("从相册识别二维码", systemImage: "photo")
                    }
                }
                Section {
                    Button(importing ? "正在导入…" : "导入到我的歌单") { Task { await runImport(value) } }
                        .disabled(value.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || model.busy || importing)
                    Button("生成在线同步二维码") { model.createSyncCode() }.disabled(model.busy)
                    Button("生成离线二维码") {
                        do {
                            let compact = try SyncContent.compact(SyncPayload(playlists: model.playlists, preferences: model.preservedPreferences))
                            guard compact.utf8.count <= 2200 else { throw APIError.message("歌单较多，二维码容量不足，请使用 JSON 备份或在线同步码") }
                            offlineCode = compact
                        } catch { model.message = APIError.userFacingMessage(error) }
                    }
                    if model.busy && !importing { ProgressView("正在生成同步码…") }
                    if importing { ProgressView("正在验证同步码并导入歌单…") }
                    if let importStatus {
                        Text(importStatus).sfFont(size: 13).foregroundStyle(importStatus.hasPrefix("导入失败") ? .red : palette.accent)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    if let code = model.syncCode {
                        Text("同步码：\(code)").sfFont(size: 20, weight: .semibold, design: .monospaced).textSelection(.enabled)
                        if let url = model.syncURL, let qr = makeQRCode(url) {
                            Image(uiImage: qr).resizable().interpolation(.none).scaledToFit().frame(width: 190, height: 190).padding(8).background(.white, in: RoundedRectangle(cornerRadius: 10))
                            HStack {
                                Button("复制同步码") { UIPasteboard.general.string = code; model.message = "同步码已复制" }
                                Button("复制链接") { UIPasteboard.general.string = url; model.message = "同步链接已复制" }
                            }.sfFont(size: 12).buttonStyle(.bordered)
                            if let expires = model.syncExpiresAt {
                                TimelineView(.periodic(from: .now, by: 1)) { context in
                                    let seconds = max(0, Int(expires.timeIntervalSince(context.date)))
                                    Text("剩余 \(seconds / 60) 分 \(seconds % 60) 秒").sfFont(size: 12).foregroundStyle(palette.muted)
                                }
                            }
                        }
                    }
                    if let offlineCode, let qr = makeQRCode(offlineCode) {
                        Divider()
                        Text("离线备份二维码").sfFont(size: 14, weight: .semibold)
                        Image(uiImage: qr).resizable().interpolation(.none).scaledToFit().frame(maxWidth: 220, maxHeight: 220).padding(8).background(.white, in: RoundedRectangle(cornerRadius: 10))
                        Text("离线二维码不经过服务器，其他设备扫码即可导入。歌单较多时请使用 JSON 备份。")
                            .sfFont(size: 11).foregroundStyle(palette.muted).multilineTextAlignment(.center)
                    }
                }
            }
            .background(palette.page).scrollContentBackground(.hidden)
            .navigationTitle("歌单同步").navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("完成") { dismiss() } } }
            .onChange(of: selectedPhoto) { _, item in
                guard let item else { return }
                Task { await importScannedPhoto(item) }
            }
            .alert("二维码识别失败", isPresented: Binding(get: { scanError != nil }, set: { if !$0 { scanError = nil } })) {
                Button("好", role: .cancel) { scanError = nil }
            } message: { Text(scanError ?? "") }
            .sheet(isPresented: $showScanner) {
                NavigationStack {
                    QRCodeScannerView(onCode: { scanned in
                        value = scanned
                        showScanner = false
                        Task { await runImport(scanned) }
                    }, onError: { scanError = $0 })
                    .navigationTitle("扫描同步二维码").navigationBarTitleDisplayMode(.inline)
                    .toolbar { ToolbarItem(placement: .cancellationAction) { Button("关闭") { showScanner = false } } }
                    .alert("扫描失败", isPresented: Binding(get: { scanError != nil }, set: { if !$0 { scanError = nil } })) {
                        Button("好", role: .cancel) { scanError = nil }
                    } message: { Text(scanError ?? "") }
                }
                .presentationDetents([.large])
            }
        }
        .preferredColorScheme(palette.dark ? .dark : .light).presentationDetents([.medium, .large])
    }

    private func importScannedPhoto(_ item: PhotosPickerItem) async {
        importStatus = "正在读取相册二维码…"
        do {
            guard let data = try await item.loadTransferable(type: Data.self) else { throw APIError.message("无法读取所选图片") }
            let value = try await Task.detached(priority: .userInitiated) { () throws -> String in
                let request = VNDetectBarcodesRequest()
                request.symbologies = [.qr]
                try VNImageRequestHandler(data: data).perform([request])
                guard let code = request.results?.first?.payloadStringValue, !code.isEmpty else { throw APIError.message("图片中没有识别到二维码") }
                return code
            }.value
            await runImport(value)
        } catch { importStatus = "导入失败：\(APIError.userFacingMessage(error))" }
    }

    @MainActor private func runImport(_ input: String) async {
        guard !importing else { return }
        importing = true
        importStatus = "正在验证同步码并导入歌单…"
        defer { importing = false }
        do {
            importStatus = try await model.importSync(input)
        } catch {
            importStatus = "导入失败：\(APIError.userFacingMessage(error))"
        }
    }
}

private func makeQRCode(_ value: String) -> UIImage? {
    let filter = CIFilter.qrCodeGenerator()
    filter.message = Data(value.utf8)
    filter.correctionLevel = "M"
    guard let output = filter.outputImage, let cgImage = CIContext().createCGImage(output, from: output.extent) else { return nil }
    return UIImage(cgImage: cgImage)
}

private struct SourcePicker: View {
    @ObservedObject var model: AppModel; let palette: Palette
    @Environment(\.dismiss) private var dismiss
    var body: some View { NavigationStack { List(model.sources) { source in Toggle(isOn: Binding(get: { model.selectedSources.contains(source.id) }, set: { enabled in if enabled { model.selectedSources.insert(source.id) } else { model.selectedSources.remove(source.id) } })) { VStack(alignment: .leading) { Text(source.label); Text(source.short).sfFont(size: 12).foregroundStyle(palette.muted) } }.tint(palette.accent) }.scrollContentBackground(.hidden).background(palette.page).navigationTitle("选择搜索音源").toolbar { ToolbarItem(placement: .cancellationAction) { Button("完成") { dismiss() } }; ToolbarItem(placement: .confirmationAction) { Button("恢复默认") { model.selectedSources = Set(model.sources.filter(\.isDefault).map(\.id)) } } } }.preferredColorScheme(palette.dark ? .dark : .light).presentationDetents([.medium, .large]) }
}

private struct SettingsSheet: View {
    @ObservedObject var model: AppModel; let palette: Palette
    @Environment(\.dismiss) private var dismiss
    var body: some View { NavigationStack { Form {
        Section("外观") {
            Picker("主题", selection: Binding(get: { model.appearance }, set: model.setAppearance)) { Text("跟随系统").tag("system"); Text("日间").tag("light"); Text("夜间").tag("dark") }.pickerStyle(.segmented)
            Picker("显示大小", selection: Binding(get: { model.displayMode }, set: model.setDisplayMode)) {
                Text("自动适配").tag("auto"); Text("标准").tag("standard"); Text("大号").tag("large"); Text("车机大字").tag("car")
            }
            Text("同时调整文字、按钮和操作区域；选择后立即生效并自动保存。").sfFont(size: 12).foregroundStyle(palette.muted)
        }
        Section("服务") {
            LabeledContent("音乐服务", value: "music.dbas.fun")
            LabeledContent("应用版本", value: Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "1.1.0")
            LabeledContent("构建号", value: Bundle.main.infoDictionary?["CFBundleVersion"] as? String ?? "2")
        }
    }.scrollContentBackground(.hidden).background(palette.page).navigationTitle("设置").navigationBarTitleDisplayMode(.inline).toolbar { ToolbarItem(placement: .confirmationAction) { Button("完成") { dismiss() } } } }.preferredColorScheme(palette.dark ? .dark : .light).presentationDetents([.medium, .large]) }
}
