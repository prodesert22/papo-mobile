import AVFoundation
import Foundation
import Shared
import UIKit

/// O microfone do app para o `IosVoiceRecorder` do Kotlin: pede a permissão, grava e abre os ajustes do sistema.
final class MicrophoneRecorder: NSObject, MicrophoneBridge {
    func requestAccess(completion: @escaping (MicrophoneAccess) -> Void) {
        switch AVAudioApplication.shared.recordPermission {
        case .granted:
            completion(MicrophoneAccess.granted)
        case .denied:
            // O iOS só pergunta uma vez: depois disso, só os ajustes do sistema liberam.
            completion(MicrophoneAccess.blocked)
        default:
            AVAudioApplication.requestRecordPermission { granted in
                completion(granted ? MicrophoneAccess.granted : MicrophoneAccess.denied)
            }
        }
    }

    func openSettings() {
        DispatchQueue.main.async {
            if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) }
        }
    }

    func start(maxDurationMs: Int64, onError: @escaping () -> Void) -> MicrophoneRecording? {
        AacRecording.start(maxDurationMs: maxDurationMs, onError: onError)
    }
}

/// Uma gravação em curso: o AVAudioEngine entrega o microfone em PCM, o AVAudioConverter o codifica em AAC-LC mono a
/// 32 kbps, e cada pacote ganha o cabeçalho ADTS. Tudo fica na memória (regra 8).
final class AacRecording: NSObject, MicrophoneRecording {
    private let engine = AVAudioEngine()
    private let converter: AVAudioConverter
    private let output: AVAudioFormat
    private let maxFrames: AVAudioFramePosition
    private let sampleIndex: UInt8
    private let lock = NSLock()
    private var adts = Data()
    private var frames: AVAudioFramePosition = 0
    private var stopped = false
    private var interruption: NSObjectProtocol?

    private init?(maxDurationMs: Int64, onError: @escaping () -> Void) {
        let session = AVAudioSession.sharedInstance()
        do {
            try session.setCategory(.playAndRecord, mode: .spokenAudio, options: [.defaultToSpeaker, .allowBluetooth])
            try session.setActive(true)
        } catch {
            return nil
        }
        let input = engine.inputNode.outputFormat(forBus: 0)
        guard input.sampleRate > 0, let index = Self.adtsIndex(input.sampleRate) else { return nil }
        var description = AudioStreamBasicDescription(
            mSampleRate: input.sampleRate,
            mFormatID: kAudioFormatMPEG4AAC,
            mFormatFlags: 0,
            mBytesPerPacket: 0,
            mFramesPerPacket: 1024,
            mBytesPerFrame: 0,
            mChannelsPerFrame: 1,
            mBitsPerChannel: 0,
            mReserved: 0
        )
        guard let aac = AVAudioFormat(streamDescription: &description),
              let converter = AVAudioConverter(from: input, to: aac) else { return nil }
        converter.bitRate = 32_000 // o mesmo `IosVoiceRecorder.BITRATE` do Kotlin
        converter.downmix = true
        self.converter = converter
        output = aac
        sampleIndex = index
        maxFrames = AVAudioFramePosition(Double(maxDurationMs) / 1000 * input.sampleRate)
        super.init()

        engine.inputNode.installTap(onBus: 0, bufferSize: 4_096, format: input) { [weak self] buffer, _ in
            self?.encode(buffer)
        }
        // Outro app tomou o microfone (uma ligação, por exemplo): a gravação não serve mais.
        interruption = NotificationCenter.default.addObserver(
            forName: AVAudioSession.interruptionNotification, object: nil, queue: nil
        ) { _ in onError() }
        do {
            try engine.start()
        } catch {
            engine.inputNode.removeTap(onBus: 0)
            return nil
        }
    }

    static func start(maxDurationMs: Int64, onError: @escaping () -> Void) -> AacRecording? {
        AacRecording(maxDurationMs: maxDurationMs, onError: onError)
    }

    func finish() -> Data? {
        stop()
        lock.lock()
        defer { lock.unlock() }
        return adts.isEmpty ? nil : adts
    }

    func cancel() {
        stop()
        lock.lock()
        adts.resetBytes(in: 0..<adts.count)
        adts = Data()
        lock.unlock()
    }

    private func stop() {
        lock.lock()
        let alreadyStopped = stopped
        stopped = true
        lock.unlock()
        guard !alreadyStopped else { return }
        engine.inputNode.removeTap(onBus: 0)
        engine.stop()
        if let interruption { NotificationCenter.default.removeObserver(interruption) }
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
    }

    private func encode(_ buffer: AVAudioPCMBuffer) {
        lock.lock()
        defer { lock.unlock() }
        guard !stopped, frames < maxFrames else { return }
        frames += AVAudioFramePosition(buffer.frameLength)
        var consumed = false
        while true {
            let packets = AVAudioCompressedBuffer(format: output, packetCapacity: 8, maximumPacketSize: converter.maximumOutputPacketSize)
            var error: NSError?
            let status = converter.convert(to: packets, error: &error) { _, inputStatus in
                if consumed {
                    inputStatus.pointee = .noDataNow
                    return nil
                }
                consumed = true
                inputStatus.pointee = .haveData
                return buffer
            }
            append(packets)
            if status != .haveData { break }
        }
    }

    /// Cada pacote AAC do buffer, com o cabeçalho ADTS de 7 bytes (AAC-LC, mono, sem CRC).
    private func append(_ packets: AVAudioCompressedBuffer) {
        guard let descriptions = packets.packetDescriptions else { return }
        let base = packets.data.assumingMemoryBound(to: UInt8.self)
        for i in 0..<Int(packets.packetCount) {
            let description = descriptions[i]
            let size = Int(description.mDataByteSize)
            guard size > 0 else { continue }
            let length = size + 7
            let header: [UInt8] = [
                0xFF,
                0xF1,
                UInt8((1 << 6) | (Int(sampleIndex) << 2)),
                UInt8((1 << 6) | ((length >> 11) & 0x03)),
                UInt8((length >> 3) & 0xFF),
                UInt8(((length & 0x07) << 5) | 0x1F),
                0xFC,
            ]
            adts.append(contentsOf: header)
            adts.append(base.advanced(by: Int(description.mStartOffset)), count: size)
        }
    }

    /// O índice da taxa de amostragem no cabeçalho ADTS.
    private static func adtsIndex(_ rate: Double) -> UInt8? {
        let rates: [Double] = [96_000, 88_200, 64_000, 48_000, 44_100, 32_000, 24_000, 22_050, 16_000, 12_000, 11_025, 8_000]
        return rates.firstIndex(of: rate).map { UInt8($0) }
    }
}

/// O player da revisão de uma gravação, da memória.
final class ClipPlayers: NSObject, VoiceClipPlayerFactory {
    func create(clip: VoiceClip, listener: VoiceClipPlayerListener) -> VoiceClipPlayer {
        ClipPlayer(clip: clip, listener: listener)
    }
}

/// Sem herdar de NSObject: o `release()` do Kotlin colidiria com o `release` do NSObject.
private final class ClipPlayer: VoiceClipPlayer {
    private let asset: MemoryAsset
    private let player: AVPlayer
    private let listener: VoiceClipPlayerListener
    private var controlObservation: NSKeyValueObservation?
    private var statusObservation: NSKeyValueObservation?
    private var endObserver: NSObjectProtocol?
    private var ended = false

    init(clip: VoiceClip, listener: VoiceClipPlayerListener) {
        self.listener = listener
        asset = MemoryAsset(data: Bytes.shared.toData(bytes: clip.bytes), fileName: clip.name, mimeType: clip.mimeType)
        let item = AVPlayerItem(asset: asset.asset)
        player = AVPlayer(playerItem: item)
        controlObservation = player.observe(\.timeControlStatus, options: [.new]) { [weak self] player, _ in
            let playing = player.timeControlStatus != .paused
            DispatchQueue.main.async { self?.listener.onPlayingChanged(playing: playing) }
        }
        statusObservation = item.observe(\.status, options: [.new]) { [weak self] item, _ in
            if item.status == .failed { DispatchQueue.main.async { self?.listener.onFailure() } }
        }
        endObserver = NotificationCenter.default.addObserver(forName: .AVPlayerItemDidPlayToEndTime, object: item, queue: .main) { [weak self] _ in
            self?.ended = true
            self?.listener.onEnded()
        }
    }

    func play() {
        if ended {
            ended = false
            player.seek(to: .zero)
        }
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .spokenAudio)
        try? AVAudioSession.sharedInstance().setActive(true)
        player.play()
    }

    func pause() {
        player.pause()
    }

    func seekTo(positionMs: Int64) {
        ended = false
        player.seek(to: CMTime(value: max(0, positionMs), timescale: 1000), toleranceBefore: .zero, toleranceAfter: .zero)
    }

    func positionMs() -> Int64 {
        let seconds = player.currentTime().seconds
        return seconds.isFinite ? Int64(max(0, seconds) * 1000) : 0
    }

    func release() {
        player.pause()
        controlObservation = nil
        statusObservation = nil
        if let endObserver { NotificationCenter.default.removeObserver(endObserver) }
    }
}
