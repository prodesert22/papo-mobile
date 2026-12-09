import AVFoundation
import Foundation
import Shared

/// A compressão de vídeo do iOS para o `IosCompressibleVideo` do Kotlin: AVAssetReader e AVAssetWriter, H.264 e AAC, na
/// taxa, no tamanho e nos quadros por segundo do plano comum. O AVFoundation só trabalha com arquivos: a entrada e a saída
/// são cópias temporárias com `NSFileProtectionComplete`, apagadas assim que os bytes voltam para a memória (exceção do
/// iOS na regra 8). As sobras de uma compressão interrompida saem em `TemporaryMedia.sweep()`.
final class AVVideoTranscoder: NSObject, VideoTranscoder {
    private let queue = DispatchQueue(label: "papo.video", qos: .userInitiated)

    func probe(data: Data, completion: @escaping (TranscodeInfo?) -> Void) {
        queue.async {
            guard let input = TemporaryMedia.write(data, extension: "mov") else {
                completion(nil)
                return
            }
            defer { TemporaryMedia.remove(input) }
            let asset = AVURLAsset(url: input)
            completion(Blocking.wait { await Self.describe(asset) })
        }
    }

    private static func describe(_ asset: AVURLAsset) async -> TranscodeInfo? {
        guard let video = try? await asset.loadTracks(withMediaType: .video).first,
              let duration = try? await asset.load(.duration),
              let size = try? await video.load(.naturalSize),
              let rate = try? await video.load(.nominalFrameRate) else { return nil }
        let audio = (try? await asset.loadTracks(withMediaType: .audio))?.isEmpty == false
        let hdr = (try? await video.load(.mediaCharacteristics))?.contains(.containsHDRVideo) ?? false
        return TranscodeInfo(
            durationMs: Int64(max(0, duration.seconds) * 1000),
            width: Int32(abs(size.width)),
            height: Int32(abs(size.height)),
            frameRate: rate > 0 ? rate : 30,
            hasAudio: audio,
            hdr: hdr
        )
    }

    func transcode(
        data: Data,
        videoBitrate: Int32,
        audioBitrate: Int32,
        shortSide: Int32,
        frameRate: Float,
        progress: @escaping (KotlinFloat) -> Void,
        completion: @escaping (Data?, String?) -> Void
    ) -> TranscodeJob? {
        let job = Transcode()
        queue.async {
            job.run(
                data: data,
                videoBitrate: Int(videoBitrate),
                audioBitrate: Int(audioBitrate),
                shortSide: Int(shortSide),
                frameRate: Double(frameRate),
                progress: { value in progress(KotlinFloat(float: value)) },
                completion: completion
            )
        }
        return job
    }
}

/// Uma compressão, com o cancelamento que a tela pede.
private final class Transcode: NSObject, TranscodeJob {
    private let lock = NSLock()
    private var cancelled = false
    private var reader: AVAssetReader?
    private var writer: AVAssetWriter?

    func cancel() {
        lock.lock()
        cancelled = true
        let reader = self.reader
        let writer = self.writer
        lock.unlock()
        reader?.cancelReading()
        writer?.cancelWriting()
    }

    private var isCancelled: Bool {
        lock.lock()
        defer { lock.unlock() }
        return cancelled
    }

    func run(
        data: Data,
        videoBitrate: Int,
        audioBitrate: Int,
        shortSide: Int,
        frameRate: Double,
        progress: @escaping (Float) -> Void,
        completion: @escaping (Data?, String?) -> Void
    ) {
        guard let input = TemporaryMedia.write(data, extension: "mov") else {
            completion(nil, "memory")
            return
        }
        let output = TemporaryMedia.url(extension: "mp4")
        defer {
            TemporaryMedia.remove(input)
            TemporaryMedia.remove(output)
        }
        let asset = AVURLAsset(url: input)
        let loaded = Blocking.wait { () async -> SourceTracks? in
            guard let video = try? await asset.loadTracks(withMediaType: .video).first,
                  let duration = try? await asset.load(.duration),
                  let size = try? await video.load(.naturalSize),
                  let transform = try? await video.load(.preferredTransform) else { return nil }
            let audio = try? await asset.loadTracks(withMediaType: .audio).first
            return SourceTracks(video: video, audio: audio, duration: duration, natural: size, transform: transform)
        }
        guard let loaded,
              let reader = try? AVAssetReader(asset: asset),
              let writer = try? AVAssetWriter(outputURL: output, fileType: .mp4) else {
            completion(nil, "unsupported")
            return
        }
        let videoTrack = loaded.video
        let audioTrack = loaded.audio
        let duration = loaded.duration
        let natural = loaded.natural
        let transform = loaded.transform
        lock.lock()
        self.reader = reader
        self.writer = writer
        lock.unlock()
        writer.shouldOptimizeForNetworkUse = true

        // O lado menor do quadro vira [shortSide], sem aumentar, com as duas medidas pares (o H.264 pede).
        let width = abs(natural.width)
        let height = abs(natural.height)
        let scale = min(1, CGFloat(shortSide) / max(1, min(width, height)))
        let outWidth = Int((width * scale / 2).rounded()) * 2
        let outHeight = Int((height * scale / 2).rounded()) * 2

        let videoOut = AVAssetReaderTrackOutput(track: videoTrack, outputSettings: [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange,
        ])
        videoOut.alwaysCopiesSampleData = false
        let videoIn = AVAssetWriterInput(mediaType: .video, outputSettings: [
            AVVideoCodecKey: AVVideoCodecType.h264,
            AVVideoWidthKey: outWidth,
            AVVideoHeightKey: outHeight,
            AVVideoScalingModeKey: AVVideoScalingModeResizeAspectFill,
            AVVideoCompressionPropertiesKey: [
                AVVideoAverageBitRateKey: videoBitrate,
                AVVideoExpectedSourceFrameRateKey: Int(frameRate.rounded()),
                AVVideoMaxKeyFrameIntervalKey: max(1, Int(frameRate.rounded()) * 2),
                AVVideoProfileLevelKey: AVVideoProfileLevelH264HighAutoLevel,
            ],
        ])
        videoIn.transform = transform
        videoIn.expectsMediaDataInRealTime = false
        guard reader.canAdd(videoOut), writer.canAdd(videoIn) else {
            completion(nil, "unsupported")
            return
        }
        reader.add(videoOut)
        writer.add(videoIn)

        var audioOut: AVAssetReaderTrackOutput?
        var audioIn: AVAssetWriterInput?
        if let audioTrack, audioBitrate > 0 {
            let out = AVAssetReaderTrackOutput(track: audioTrack, outputSettings: [AVFormatIDKey: kAudioFormatLinearPCM])
            let input = AVAssetWriterInput(mediaType: .audio, outputSettings: [
                AVFormatIDKey: kAudioFormatMPEG4AAC,
                AVNumberOfChannelsKey: 2,
                AVSampleRateKey: 44_100,
                AVEncoderBitRateKey: audioBitrate,
            ])
            input.expectsMediaDataInRealTime = false
            if reader.canAdd(out), writer.canAdd(input) {
                reader.add(out)
                writer.add(input)
                audioOut = out
                audioIn = input
            }
        }

        guard reader.startReading(), writer.startWriting() else {
            completion(nil, "unsupported")
            return
        }
        writer.startSession(atSourceTime: .zero)

        let total = max(duration.seconds, 0.001)
        let minGap = frameRate > 0 ? 1 / frameRate : 0
        let group = DispatchGroup()
        let videoQueue = DispatchQueue(label: "papo.video.frames")
        let audioQueue = DispatchQueue(label: "papo.video.audio")

        group.enter()
        let clock = FrameClock()
        videoIn.requestMediaDataWhenReady(on: videoQueue) { [weak self] in
            while videoIn.isReadyForMoreMediaData {
                guard self?.isCancelled == false, let sample = videoOut.copyNextSampleBuffer() else {
                    videoIn.markAsFinished()
                    group.leave()
                    return
                }
                let time = CMSampleBufferGetPresentationTimeStamp(sample).seconds
                // Menos quadros por segundo que o original: pula os que chegam antes do intervalo do plano.
                if time - clock.last + 0.0005 < minGap { continue }
                clock.last = time
                if !videoIn.append(sample) {
                    videoIn.markAsFinished()
                    group.leave()
                    return
                }
                progress(Float(min(0.99, time / total)))
            }
        }
        if let audioOut, let audioIn {
            group.enter()
            audioIn.requestMediaDataWhenReady(on: audioQueue) { [weak self] in
                while audioIn.isReadyForMoreMediaData {
                    guard self?.isCancelled == false, let sample = audioOut.copyNextSampleBuffer(), audioIn.append(sample) else {
                        audioIn.markAsFinished()
                        group.leave()
                        return
                    }
                }
            }
        }
        group.wait()

        if isCancelled || reader.status == .failed {
            writer.cancelWriting()
            completion(nil, "unsupported")
            return
        }
        let finished = DispatchSemaphore(value: 0)
        writer.finishWriting { finished.signal() }
        finished.wait()
        guard writer.status == .completed else {
            completion(nil, "unsupported")
            return
        }
        guard let bytes = try? Data(contentsOf: output) else {
            completion(nil, "memory")
            return
        }
        progress(1)
        completion(bytes, nil)
    }
}

/// As cópias temporárias de mídia que o iOS exige em arquivo (vídeo da câmera, compressão, o arquivo que a folha de compartilhar
/// do sistema leva a outro app): protegidas, com nome aleatório e apagadas logo depois do uso. `sweep()` apaga as sobras
/// (ao abrir e ao bloquear o app), inclusive as pastas `share-*` de um arquivo compartilhado que o app deixou para trás.
enum TemporaryMedia {
    private static var folder: URL {
        FileManager.default.temporaryDirectory.appendingPathComponent("papo-media", isDirectory: true)
    }

    /// As pastas `share-*` que uma folha de compartilhar ainda tem aberta: o `sweep()` as deixa, porque o app passa ao fundo
    /// quando a pessoa escolhe outro app na folha, e o arquivo ainda não foi lido por ele.
    private static let lock = NSLock()
    private static var openShares: Set<String> = []

    /// Uma pasta nova, só para um arquivo que vai à folha de compartilhar: o nome do arquivo é o que o outro app vê. Quem a pede
    /// a devolve com `releaseShare` quando a folha fecha; se o app morrer antes, o `sweep()` da próxima abertura a apaga.
    static func shareFolder() -> URL {
        let attributes: [FileAttributeKey: Any] = [.protectionKey: FileProtectionType.complete]
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: attributes)
        let share = folder.appendingPathComponent("share-\(UUID().uuidString)", isDirectory: true)
        try? FileManager.default.createDirectory(at: share, withIntermediateDirectories: true, attributes: attributes)
        lock.lock()
        openShares.insert(share.lastPathComponent)
        lock.unlock()
        return share
    }

    /// A folha fechou: a pasta do arquivo compartilhado sai.
    static func releaseShare(_ share: URL) {
        lock.lock()
        openShares.remove(share.lastPathComponent)
        lock.unlock()
        remove(share)
    }

    static func url(extension ext: String) -> URL {
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: [
            .protectionKey: FileProtectionType.complete,
        ])
        return folder.appendingPathComponent("\(UUID().uuidString).\(ext)")
    }

    static func write(_ data: Data, extension ext: String) -> URL? {
        let url = url(extension: ext)
        do {
            try data.write(to: url, options: [.atomic, .completeFileProtection])
            return url
        } catch {
            return nil
        }
    }

    static func remove(_ url: URL) {
        try? FileManager.default.removeItem(at: url)
    }

    /// Apaga tudo o que sobrou, menos o que uma folha de compartilhar ainda tem aberto.
    static func sweep() {
        guard let names = try? FileManager.default.contentsOfDirectory(atPath: folder.path) else { return }
        lock.lock()
        let keep = openShares
        lock.unlock()
        for name in names where !keep.contains(name) {
            try? FileManager.default.removeItem(at: folder.appendingPathComponent(name))
        }
    }
}

/// As faixas do vídeo de entrada, lidas de uma vez.
private struct SourceTracks {
    let video: AVAssetTrack
    let audio: AVAssetTrack?
    let duration: CMTime
    let natural: CGSize
    let transform: CGAffineTransform
}

/// Espera uma operação assíncrona numa fila que não é a principal (o trabalho do vídeo já roda numa fila própria).
private final class Blocking<T>: @unchecked Sendable {
    private var value: T?
    private let done = DispatchSemaphore(value: 0)

    static func wait(_ operation: @escaping @Sendable () async -> T?) -> T? {
        let box = Blocking<T>()
        Task {
            box.value = await operation()
            box.done.signal()
        }
        box.done.wait()
        return box.value
    }
}

/// O instante do último quadro mantido, entre as voltas da fila do vídeo.
private final class FrameClock: @unchecked Sendable {
    var last = -Double.infinity
}
