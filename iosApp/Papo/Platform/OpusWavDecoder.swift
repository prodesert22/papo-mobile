import AVFoundation
import Foundation
import Shared

/// O decodificador de Opus do iOS para o `IosAudioEngine`: o AudioToolbox decodifica Opus (`kAudioFormatOpus`), mas o
/// AVFoundation não abre os contêineres em que os outros clientes Papo gravam a voz (WebM e Ogg). O Kotlin tira os pacotes
/// do contêiner; aqui eles viram PCM de 16 bits a 48 kHz e um WAV na memória, que o AVPlayer toca. Nada vai para o disco.
final class OpusWavDecoder: NSObject, OpusDecoder {
    private let queue = DispatchQueue(label: "chat.papo.mobile.opus", qos: .userInitiated)

    func decodeToWav(channels: Int32, preSkip: Int32, packets: [Data], completion: @escaping (Data?) -> Void) {
        queue.async { completion(Self.decode(channels: Int(channels), preSkip: Int(preSkip), packets: packets)) }
    }

    static func decode(channels: Int, preSkip: Int, packets: [Data]) -> Data? {
        let usable = packets.filter { !$0.isEmpty }
        guard channels > 0, !usable.isEmpty else { return nil }
        var description = AudioStreamBasicDescription(
            mSampleRate: 48_000,
            mFormatID: kAudioFormatOpus,
            mFormatFlags: 0,
            mBytesPerPacket: 0,
            mFramesPerPacket: 960,
            mBytesPerFrame: 0,
            mChannelsPerFrame: UInt32(channels),
            mBitsPerChannel: 0,
            mReserved: 0
        )
        guard let input = AVAudioFormat(streamDescription: &description),
              let output = AVAudioFormat(commonFormat: .pcmFormatInt16, sampleRate: 48_000, channels: AVAudioChannelCount(channels), interleaved: true),
              let converter = AVAudioConverter(from: input, to: output) else { return nil }

        var pcm = Data()
        var next = 0
        while true {
            // 120 ms, o maior pacote que o Opus permite.
            guard let buffer = AVAudioPCMBuffer(pcmFormat: output, frameCapacity: 5_760) else { return nil }
            var error: NSError?
            let status = converter.convert(to: buffer, error: &error) { _, inputStatus in
                guard next < usable.count else {
                    inputStatus.pointee = .endOfStream
                    return nil
                }
                let packet = usable[next]
                next += 1
                let compressed = AVAudioCompressedBuffer(format: input, packetCapacity: 1, maximumPacketSize: packet.count)
                packet.withUnsafeBytes { raw in
                    compressed.data.copyMemory(from: raw.baseAddress!, byteCount: packet.count)
                }
                compressed.byteLength = UInt32(packet.count)
                compressed.packetCount = 1
                compressed.packetDescriptions?.pointee = AudioStreamPacketDescription(
                    mStartOffset: 0, mVariableFramesInPacket: 0, mDataByteSize: UInt32(packet.count)
                )
                inputStatus.pointee = .haveData
                return compressed
            }
            if status == .error { return nil }
            if buffer.frameLength > 0, let samples = buffer.int16ChannelData {
                pcm.append(Data(bytes: samples[0], count: Int(buffer.frameLength) * channels * 2))
            }
            if status == .endOfStream || status == .inputRanDry { break }
        }
        // O começo que o codificador marcou para descartar (`pre-skip` do OpusHead).
        let skip = min(pcm.count, max(0, preSkip) * channels * 2)
        if skip > 0 { pcm.removeFirst(skip) }
        guard !pcm.isEmpty else { return nil }
        return wav(pcm, channels: channels, sampleRate: 48_000)
    }

    /// Um WAV PCM de 16 bits em volta de [pcm].
    static func wav(_ pcm: Data, channels: Int, sampleRate: Int) -> Data {
        var data = Data()
        func append32(_ value: UInt32) { withUnsafeBytes(of: value.littleEndian) { data.append(contentsOf: $0) } }
        func append16(_ value: UInt16) { withUnsafeBytes(of: value.littleEndian) { data.append(contentsOf: $0) } }
        let blockAlign = channels * 2
        data.append(contentsOf: Array("RIFF".utf8))
        append32(UInt32(36 + pcm.count))
        data.append(contentsOf: Array("WAVE".utf8))
        data.append(contentsOf: Array("fmt ".utf8))
        append32(16)
        append16(1)
        append16(UInt16(channels))
        append32(UInt32(sampleRate))
        append32(UInt32(sampleRate * blockAlign))
        append16(UInt16(blockAlign))
        append16(16)
        data.append(contentsOf: Array("data".utf8))
        append32(UInt32(pcm.count))
        data.append(pcm)
        return data
    }
}
