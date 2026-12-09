import AVFoundation
import Foundation
import Shared

/// A saída do player de áudio do app (`PlayerOutput` do Kotlin): um AVPlayer que toca da memória, pela `MemoryAsset`. O
/// `IosAudioEngine` baixa o arquivo e decide o formato; aqui só se toca, se pausa e se conta o que acontece.
final class AVAudioOutput: NSObject, PlayerOutput {
    private var player: AVPlayer?
    private var asset: MemoryAsset?
    private var events: PlayerOutputEvents?
    private var speed: Float = 1
    private var statusObservation: NSKeyValueObservation?
    private var controlObservation: NSKeyValueObservation?
    private var endObserver: NSObjectProtocol?

    func load(data: Data, mimeType: String, fileName: String, startAtMs: Int64, speed: Float, events: PlayerOutputEvents) {
        stop()
        self.events = events
        self.speed = speed
        let memory = MemoryAsset(data: data, fileName: fileName, mimeType: mimeType)
        asset = memory
        let item = AVPlayerItem(asset: memory.asset)
        // Mantém a altura da voz em 1,5× e 2×.
        item.audioTimePitchAlgorithm = .timeDomain
        let player = AVPlayer(playerItem: item)
        self.player = player

        statusObservation = item.observe(\.status, options: [.new]) { [weak self] item, _ in
            switch item.status {
            case .readyToPlay:
                let seconds = item.duration.seconds
                if seconds.isFinite, seconds > 0 { self?.events?.duration(durationMs: Int64(seconds * 1000)) }
            case .failed:
                self?.events?.failed()
            default:
                break
            }
        }
        controlObservation = player.observe(\.timeControlStatus, options: [.new]) { [weak self] player, _ in
            self?.events?.playingChanged(playing: player.timeControlStatus != .paused)
        }
        endObserver = NotificationCenter.default.addObserver(
            forName: .AVPlayerItemDidPlayToEndTime, object: item, queue: .main
        ) { [weak self] _ in
            self?.events?.ended()
        }

        // Numa chamada a sessão de áudio é dela (`playAndRecord`, ativada pelo CallKit ou pelo app): trocar a categoria ou ativá-la
        // aqui pararia o microfone da chamada. O áudio toca por essa mesma sessão; fora da chamada, a próxima mensagem põe a categoria dela de novo.
        if !CallAudioSession.isRunning {
            try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .spokenAudio)
            try? AVAudioSession.sharedInstance().setActive(true)
        }
        if startAtMs > 0 {
            player.seek(to: CMTime(value: startAtMs, timescale: 1000), toleranceBefore: .zero, toleranceAfter: .zero)
        }
        player.playImmediately(atRate: speed)
    }

    func play() {
        player?.playImmediately(atRate: speed)
    }

    func pause() {
        player?.pause()
    }

    func seekTo(positionMs: Int64) {
        player?.seek(to: CMTime(value: max(0, positionMs), timescale: 1000), toleranceBefore: .zero, toleranceAfter: .zero)
    }

    func setSpeed(speed: Float) {
        self.speed = speed
        if let player, player.timeControlStatus != .paused { player.rate = speed }
    }

    func positionMs() -> Int64 {
        guard let seconds = player?.currentTime().seconds, seconds.isFinite else { return 0 }
        return Int64(max(0, seconds) * 1000)
    }

    func stop() {
        player?.pause()
        statusObservation = nil
        controlObservation = nil
        if let endObserver { NotificationCenter.default.removeObserver(endObserver) }
        endObserver = nil
        player = nil
        asset = nil
        events = nil
    }
}
