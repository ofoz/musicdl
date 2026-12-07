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
    @Published private(set) var recovering = false
    @Published private(set) var position: Double = 0
    @Published private(set) var duration: Double = 0
    @Published var error: String?
    @Published var mode = UserDefaults.standard.string(forKey: "soundflow.player.mode") ?? "loop"
    @Published var volume = UserDefaults.standard.object(forKey: "soundflow.player.volume") as? Float ?? 1

    private let player = AVPlayer()
    private var observer: Any?
    private var endObserver: NSObjectProtocol?
    private var failureObserver: NSObjectProtocol?
    private var requestID = 0
    private var commandTargets: [Any] = []
    private var artworkTask: Task<Void, Never>?
    private var autoplayRetryTask: Task<Void, Never>?
    private var artworkKey: String?
    private var nowPlayingArtwork: MPMediaItemArtwork?
    private var lastNonzeroVolume: Float = UserDefaults.standard.object(forKey: "soundflow.player.lastVolume") as? Float ?? 1
    private var persistedPosition: Double = UserDefaults.standard.double(forKey: "soundflow.player.position")
    private var recoveryKey = ""
    var current: Track? { queue.indices.contains(index) ? queue[index] : nil }

    init() {
        if let data = UserDefaults.standard.data(forKey: "soundflow.player.queue"),
           let savedQueue = try? JSONDecoder().decode([Track].self, from: data), !savedQueue.isEmpty {
            queue = savedQueue
            index = min(max(UserDefaults.standard.integer(forKey: "soundflow.player.index"), 0), savedQueue.count - 1)
            position = max(0, persistedPosition)
        }
        if !["loop", "one", "shuffle"].contains(mode) { mode = "loop" }
        volume = min(max(volume, 0), 1)
        if volume > 0 { lastNonzeroVolume = volume }
        player.volume = volume
        do { try AVAudioSession.sharedInstance().setCategory(.playback, mode: .default, options: [.allowAirPlay, .allowBluetoothA2DP]); try AVAudioSession.sharedInstance().setActive(true) }
        catch { self.error = "音频会话初始化失败：\(APIError.userFacingMessage(error))" }
        observer = player.addPeriodicTimeObserver(forInterval: CMTime(seconds: 0.5, preferredTimescale: 600), queue: .main) { [weak self] time in
            Task { @MainActor in self?.updateTime(time) }
        }
        endObserver = NotificationCenter.default.addObserver(forName: .AVPlayerItemDidPlayToEndTime, object: nil, queue: .main) { [weak self] _ in
            Task { @MainActor in self?.next(automatic: true) }
        }
        failureObserver = NotificationCenter.default.addObserver(forName: .AVPlayerItemFailedToPlayToEndTime, object: nil, queue: .main) { [weak self] note in
            guard let self, let item = note.object as? AVPlayerItem, item === self.player.currentItem else { return }
            Task { @MainActor in self.recoverCurrent(automatic: true) }
        }
        configureRemoteControls()
        if current != nil { Task { await restorePersistedPlayback() } }
    }

    isolated deinit {
        if let observer { player.removeTimeObserver(observer) }
        if let endObserver { NotificationCenter.default.removeObserver(endObserver) }
        if let failureObserver { NotificationCenter.default.removeObserver(failureObserver) }
    }

    func play(_ tracks: [Track], at start: Int, stored: Bool = false) {
        guard !tracks.isEmpty else { return }
        requestID += 1
        let request = requestID
        recoveryKey = ""
        recovering = false
        Task {
            do {
                error = nil
                var prepared = tracks
                if stored { prepared = try await SoundFlowAPI.shared.activate(tracks) }
                guard request == requestID else { return }
                queue = prepared
                index = min(max(start, 0), prepared.count - 1)
                position = 0
                persistQueue()
                persistPosition()
                try await playCurrent()
            } catch { self.error = APIError.userFacingMessage(error) }
        }
    }
    func toggle() {
        if player.timeControlStatus == .playing { autoplayRetryTask?.cancel(); player.pause(); isPlaying = false }
        else if current != nil { player.play(); isPlaying = true; updateNowPlaying(); scheduleAutoplayRetry() }
    }
    func playCommand() { guard current != nil else { return }; player.play(); isPlaying = true; updateNowPlaying(); scheduleAutoplayRetry() }
    func pauseCommand() { autoplayRetryTask?.cancel(); player.pause(); isPlaying = false; updateNowPlaying() }
    func next(automatic: Bool = false) {
        guard !queue.isEmpty else { return }
        if mode == "one", automatic { player.seek(to: .zero); player.play(); return }
        let nextIndex = mode == "shuffle" ? Int.random(in: queue.indices) : (index + 1) % queue.count
        index = nextIndex
        position = 0
        recoveryKey = ""
        recovering = false
        persistQueue(); persistPosition()
        Task { try? await playCurrent() }
    }
    func previous() {
        guard !queue.isEmpty else { return }
        if position > 3 { player.seek(to: .zero); return }
        index = (index - 1 + queue.count) % queue.count
        position = 0
        recoveryKey = ""
        recovering = false
        persistQueue(); persistPosition()
        Task { try? await playCurrent() }
    }
    func play(_ track: Track) { play([track], at: 0) }
    func playIndex(_ newIndex: Int) { guard queue.indices.contains(newIndex) else { return }; index = newIndex; position = 0; recoveryKey = ""; recovering = false; persistQueue(); persistPosition(); Task { try? await playCurrent() } }
    func retryCurrent() { recoverCurrent(automatic: false) }
    func seek(_ value: Double) { player.seek(to: CMTime(seconds: value, preferredTimescale: 600)) }
    func cycleMode() { mode = mode == "loop" ? "one" : mode == "one" ? "shuffle" : "loop"; UserDefaults.standard.set(mode, forKey: "soundflow.player.mode") }
    func setVolume(_ value: Float) {
        volume = min(max(value, 0), 1)
        if volume > 0 { lastNonzeroVolume = volume; UserDefaults.standard.set(volume, forKey: "soundflow.player.lastVolume") }
        UserDefaults.standard.set(volume, forKey: "soundflow.player.volume")
        player.volume = volume
    }
    func toggleMute() { setVolume(volume > 0 ? 0 : max(lastNonzeroVolume, 0.1)) }

    private func playCurrent(autoplay: Bool = true) async throws {
        guard let selected = current else { return }
        autoplayRetryTask?.cancel()
        var track = selected
        if track.streamURL.isEmpty && track.token.isEmpty { track = try await SoundFlowAPI.shared.resolve(track); queue[index] = track; persistQueue() }
        guard let url = track.playableURL else { throw APIError.message("没有可播放的音源地址") }
        player.replaceCurrentItem(with: AVPlayerItem(url: url))
        if persistedPosition > 0, position > 0 { _ = await player.seek(to: CMTime(seconds: position, preferredTimescale: 600)) }
        if autoplay { player.play(); scheduleAutoplayRetry() } else { player.pause() }
        isPlaying = autoplay
        recovering = false
        error = nil
        duration = Double(track.duration.split(separator: ":").reversed().enumerated().reduce(0) { $0 + (Double($1.element) ?? 0) * pow(60, Double($1.offset)) })
        updateNowPlaying()
        if autoplay { persistedPosition = 0 }
    }

    private func scheduleAutoplayRetry() {
        autoplayRetryTask?.cancel()
        let expectedRequest = requestID
        let expectedItem = player.currentItem
        autoplayRetryTask = Task { [weak self, weak expectedItem] in
            for _ in 0..<6 {
                do { try await Task.sleep(for: .seconds(1)) } catch { return }
                guard let self, let expectedItem, self.requestID == expectedRequest, self.player.currentItem === expectedItem else { return }
                if self.player.timeControlStatus == .playing { return }
                if expectedItem.status != .failed { self.player.play() }
            }
        }
    }

    private func restorePersistedPlayback() async {
        do { try await playCurrent(autoplay: false) }
        catch { self.error = APIError.userFacingMessage(error) }
    }

    private func recoverCurrent(automatic: Bool) {
        guard let current, !queue.isEmpty else { return }
        let key = current.id
        if automatic && recoveryKey == key {
            recovering = false
            error = "这首歌暂时无法播放，可重试或切换下一首"
            return
        }
        recoveryKey = key
        recovering = true
        error = nil
        requestID += 1
        let request = requestID
        let currentIndex = index
        Task {
            do {
                let resolved = try await SoundFlowAPI.shared.resolve(current)
                guard request == requestID, queue.indices.contains(currentIndex), queue[currentIndex].id == key else { return }
                queue[currentIndex] = resolved
                persistQueue()
                position = 0
                try await playCurrent()
                recovering = false
            } catch is CancellationError {
                recovering = false
            } catch {
                recovering = false
                self.error = APIError.userFacingMessage(error)
            }
        }
    }

    private func persistQueue() {
        guard let data = try? JSONEncoder().encode(queue) else { return }
        UserDefaults.standard.set(data, forKey: "soundflow.player.queue")
        UserDefaults.standard.set(index, forKey: "soundflow.player.index")
    }

    private func persistPosition() {
        persistedPosition = max(position, 0)
        UserDefaults.standard.set(persistedPosition, forKey: "soundflow.player.position")
    }
    private func updateTime(_ time: CMTime) {
        guard player.currentItem != nil else { return }
        position = time.seconds.isFinite ? max(0, time.seconds) : 0
        if abs(position - persistedPosition) >= 1 { persistPosition() }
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
