import Shared
import XCTest

@testable import Papo

/// As gravações de voz dos outros clientes Papo (Opus em WebM e em Ogg) tocam no iOS: o Kotlin tira os pacotes do
/// contêiner e o AudioToolbox os decodifica em WAV. Os arquivos de teste são um segundo de tom gravado pelo libopus.
final class OpusDecoderTests: XCTestCase {
    private func fixture(_ name: String, _ ext: String) throws -> Data {
        let url = try XCTUnwrap(Bundle(for: Self.self).url(forResource: name, withExtension: ext), "falta \(name).\(ext)")
        return try Data(contentsOf: url)
    }

    private func assertDecodesAboutOneSecond(_ ext: String) throws {
        let bytes = Bytes.shared.fromData(data: try fixture("audio_teste", ext))
        let stream = try XCTUnwrap(OpusContainers.shared.parse(bytes: bytes), "o contêiner \(ext) não abriu")
        let packets = stream.packets.map { Bytes.shared.toData(bytes: $0) }
        let wav = try XCTUnwrap(
            OpusWavDecoder.decode(channels: Int(stream.channels), preSkip: Int(stream.preSkip), packets: packets),
            "o Opus de \(ext) não decodificou"
        )
        XCTAssertEqual(Data("RIFF".utf8), wav.prefix(4))
        let seconds = Double(wav.count - 44) / Double(48_000 * 2)
        XCTAssertEqual(seconds, 1.0, accuracy: 0.1, "duração de \(ext)")
    }

    func testDecodesAWebmRecording() throws {
        try assertDecodesAboutOneSecond("webm")
    }

    func testDecodesAnOggRecording() throws {
        try assertDecodesAboutOneSecond("ogg")
    }

    func testWavHeaderDescribesThePcm() {
        let wav = OpusWavDecoder.wav(Data(count: 96_000), channels: 1, sampleRate: 48_000)
        XCTAssertEqual(96_044, wav.count)
        XCTAssertEqual(Data("WAVE".utf8), wav.subdata(in: 8..<12))
    }
}
