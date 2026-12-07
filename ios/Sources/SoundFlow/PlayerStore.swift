import AVFoundation
import MediaPlayer
import Combine
import Foundation
import UIKit

@MainActor
final class PlayerStore: ObservableObject {
    @Published private(set) var queue: [Track] = []
    @Published private(set) var index = 0
    @Published private(set) var isPlaying = false
    @Published private(set) var position: Double = 0
    @Published private(set) var duration: Double = 0
    @Published var error: String?
    @Published var mode = "loop"
    @Published var volume: Float = 1

    private let player = AVPlayer()
    private var observer: Any?
    private var endObserver: NSObjectProtocol?
    private var requestID = 0
    private var commandTargets: [Any] = []
    private var artworkTask: Task<Void, Never>?
    private var artworkKey: String?
    private var nowPlayingArtwork: MPMediaItemArtwork?
    var current: Track? { queue.indices.contains(index) ? queue[index] : nil }

    init() {
        do { try AVAudioSession.sharedInstance().setCategory(.playback, mode: .default, options: [.allowAirPlay, .allowBluetoothA2DP]); try AVAudioSession.sharedInstance().setActive(true) }
        catch { self.error = "音频会话初始化失败：\(error.localizedDescription)" }
        observer = player.addPeriodicTimeObserver(forInterval: CMTime(seconds: 0.5, preferredTimescale: 600), queue: .main) { [weak self] time in
            Task { @MainActor in self?.updateTime(time) }
        }
        endObserver = NotificationCenter.default.addObserver(forName: .AVPlayerItemDidPlayToEndTime, object: nil, queue: .main) { [weak self] _ in
            Task { @MainActor in self?.next(automatic: true) }
        }
        configureRemoteControls()
    }

    isolated deinit {
        if let observer { player.removeTimeObserver(observer) }
        if let endObserver { NotificationCenter.default.removeObserver(endObserver) }
    }

    func play(_ tracks: [Track], at start: Int, stored: Bool = false) {
        guard !tracks.isEmpty else { return }
        requestID += 1
        let request = requestID
        Task {
            do {
                error = nil
                var prepared = tracks
                if stored { prepared = try await SoundFlowAPI.shared.activate(tracks) }
                guard request == requestID else { return }
                queue = prepared
                index = min(max(start, 0), prepared.count - 1)
                try await playCurrent()
            } catch { self.error = error.localizedDescription }
        }
    }
    func toggle() {
        if player.timeControlStatus == .playing { player.pause(); isPlaying = false }
        else if current != nil { player.play(); isPlaying = true; updateNowPlaying() }
    }
    func playCommand() { guard current != nil else { return }; player.play(); isPlaying = true; updateNowPlaying() }
    func pauseCommand() { player.pause(); isPlaying = false; updateNowPlaying() }
    func next(automatic: Bool = false) {
        guard !queue.isEmpty else { return }
        if mode == "one", automatic { player.seek(to: .zero); player.play(); return }
        let nextIndex = mode == "shuffle" ? Int.random(in: queue.indices) : (index + 1) % queue.count
        index = nextIndex
        Task { try? await playCurrent() }
    }
    func previous() {
        guard !queue.isEmpty else { return }
        if position > 3 { player.seek(to: .zero); return }
        index = (index - 1 + queue.count) % queue.count
        Task { try? await playCurrent() }
    }
    func play(_ track: Track) { play([track], at: 0) }
    func playIndex(_ newIndex: Int) { guard queue.indices.contains(newIndex) else { return }; index = newIndex; Task { try? await playCurrent() } }
    func seek(_ value: Double) { player.seek(to: CMTime(seconds: value, preferredTimescale: 600)) }
    func cycleMode() { mode = mode == "loop" ? "one" : mode == "one" ? "shuffle" : "loop" }
    func setVolume(_ value: Float) { volume = min(max(value, 0), 1); player.volume = volume }

    private func playCurrent() async throws {
        guard let selected = current else { return }
        var track = selected
        if track.streamURL.isEmpty && track.token.isEmpty { track = try await SoundFlowAPI.shared.resolve(track); queue[index] = track }
        guard let url = track.playableURL else { throw APIError.message("没有可播放的音源地址") }
        player.replaceCurrentItem(with: AVPlayerItem(url: url))
        player.play()
        isPlaying = true
        error = nil
        duration = Double(track.duration.split(separator: ":").reversed().enumerated().reduce(0) { $0 + (Double($1.element) ?? 0) * pow(60, Double($1.offset)) })
        updateNowPlaying()
    }
    private func updateTime(_ time: CMTime) {
        position = time.seconds.isFinite ? max(0, time.seconds) : 0
        let itemDuration = player.currentItem?.duration.seconds ?? 0
        if itemDuration.isFinite, itemDuration > 0 { duration = itemDuration }
        isPlaying = player.timeControlStatus == .playing
        updateNowPlaying()
    }
    private func updateNowPlaying() {
        guard let track = current else {
            artworkTask?.cancel(); artworkTask = nil; artworkKey = nil; nowPlayingArtwork = nil
            MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
            return
        }
        var info: [String: Any] = [MPMediaItemPropertyTitle: track.songName, MPMediaItemPropertyArtist: track.singers, MPNowPlayingInfoPropertyElapsedPlaybackTime: position, MPNowPlayingInfoPropertyPlaybackRate: isPlaying ? 1.0 : 0.0]
        if duration > 0 { info[MPMediaItemPropertyPlaybackDuration] = duration }
        if let nowPlayingArtwork { info[MPMediaItemPropertyArtwork] = nowPlayingArtwork }
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
        loadNowPlayingArtwork(for: track)
    }

    private func loadNowPlayingArtwork(for track: Track) {
        let key = track.id + "|" + track.coverURL
        guard artworkKey != key else { return }
        artworkTask?.cancel()
        artworkTask = nil
        artworkKey = key
        nowPlayingArtwork = nil
        guard !track.coverURL.isEmpty, let url = URL(string: SoundFlowAPI.absolute(track.coverURL)) else { return }
        artworkTask = Task { [weak self] in
            do {
                let (data, response) = try await URLSession.shared.data(from: url)
                guard !Task.isCancelled, let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode),
                      let image = UIImage(data: data), let self, self.artworkKey == key, self.current?.id == track.id else { return }
                self.nowPlayingArtwork = MPMediaItemArtwork(boundsSize: image.size) { _ in image }
                self.updateNowPlaying()
            } catch {
                // 封面加载失败时保留音频控制和文字信息。
            }
        }
    }
    private func configureRemoteControls() {
        let center = MPRemoteCommandCenter.shared()
        func bind(_ command: MPRemoteCommand, _ action: @escaping @MainActor () -> Void) {
            let target = command.addTarget { _ in Task { @MainActor in action() }; return .success }
            commandTargets.append(target)
        }
        bind(center.playCommand) { self.playCommand() }
        bind(center.pauseCommand) { self.pauseCommand() }
        bind(center.nextTrackCommand) { self.next() }
        bind(center.previousTrackCommand) { self.previous() }
        center.changePlaybackPositionCommand.addTarget { [weak self] event in
            guard let event = event as? MPChangePlaybackPositionCommandEvent else { return .commandFailed }
            Task { @MainActor in self?.seek(event.positionTime) }
            return .success
        }
    }
}
