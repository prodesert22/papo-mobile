import CoreVideo
import XCTest

@testable import Papo

/// A transmissão de tela: o formato dos quadros entre a extensão e o app e o socket por onde eles passam. O libwebrtc e o ReplayKit
/// não entram: só a conversa entre os dois processos, com o servidor do app e o cliente da extensão no mesmo processo de teste.
final class BroadcastTests: XCTestCase {
    // MARK: Cabeçalho

    func testAFrameHeaderSurvivesTheRoundTrip() throws {
        let header = BroadcastWire.Header.frame(width: 1280, height: 591, bytesPerRow: 5120, rotation: 270)
        let bytes = header.encoded()
        XCTAssertEqual(BroadcastWire.headerSize, bytes.count)
        XCTAssertEqual(header, BroadcastWire.Header.decode(bytes))
        XCTAssertEqual(5120 * 591, Int(header.payload))
    }

    func testTheHelloHeaderHasNoBody() throws {
        let decoded = try XCTUnwrap(BroadcastWire.Header.decode(BroadcastWire.Header.hello.encoded()))
        XCTAssertEqual(.hello, decoded.kind)
        XCTAssertEqual(0, decoded.payload)
    }

    func testTheHeaderIsLittleEndianWithTheMagicFirst() {
        let bytes = BroadcastWire.Header.frame(width: 2, height: 2, bytesPerRow: 8, rotation: 90).encoded()
        XCTAssertEqual(Array("PAPO".utf8), Array(bytes[0..<4]))
        XCTAssertEqual([1, 2, 90, 0], Array(bytes[4..<8]))
        XCTAssertEqual([2, 0, 0, 0, 2, 0, 0, 0, 8, 0, 0, 0, 16, 0, 0, 0], Array(bytes[8..<24]))
    }

    func testAHeaderThatDoesNotMakeSenseIsRefused() {
        let good = BroadcastWire.Header.frame(width: 100, height: 50, bytesPerRow: 400, rotation: 0)
        XCTAssertNotNil(BroadcastWire.Header.decode(good.encoded()))

        var wrongMagic = good.encoded()
        wrongMagic[0] = 0
        XCTAssertNil(BroadcastWire.Header.decode(wrongMagic))

        var wrongVersion = good.encoded()
        wrongVersion[4] = 9
        XCTAssertNil(BroadcastWire.Header.decode(wrongVersion))

        var wrongKind = good.encoded()
        wrongKind[5] = 7
        XCTAssertNil(BroadcastWire.Header.decode(wrongKind))

        XCTAssertNil(BroadcastWire.Header.decode(Array(good.encoded().dropLast())))
        XCTAssertNil(BroadcastWire.Header.decode(good.encoded() + [0]))

        var rotated = good
        rotated.rotation = 45
        XCTAssertNil(BroadcastWire.Header.decode(rotated.encoded()))

        var empty = good
        empty.width = 0
        XCTAssertNil(BroadcastWire.Header.decode(empty.encoded()))

        var huge = good
        huge.height = BroadcastWire.maxSide + 1
        XCTAssertNil(BroadcastWire.Header.decode(huge.encoded()))

        var shortRow = good
        shortRow.bytesPerRow = 399
        XCTAssertNil(BroadcastWire.Header.decode(shortRow.encoded()))

        var wrongBody = good
        wrongBody.payload += 1
        XCTAssertNil(BroadcastWire.Header.decode(wrongBody.encoded()))

        var helloWithBody = BroadcastWire.Header.hello
        helloWithBody.payload = 1
        XCTAssertNil(BroadcastWire.Header.decode(helloWithBody.encoded()))
    }

    func testTheBodyOfAFrameHasALimit() {
        // 4096 x 4096 x 4 bytes passa de 32 MiB: um quadro assim não existe na transmissão (o lado maior é 1280).
        let header = BroadcastWire.Header.frame(width: 4096, height: 4096, bytesPerRow: 4096 * 4, rotation: 0)
        XCTAssertNil(BroadcastWire.Header.decode(header.encoded()))
    }

    // MARK: Endereço do socket

    func testASocketPathLongerThanTheSystemAllowsHasNoAddress() {
        XCTAssertNotNil(UnixSocket.address(for: "/tmp/papo.sock"))
        XCTAssertNil(UnixSocket.address(for: "/" + String(repeating: "a", count: 200)))
    }

    // MARK: O socket de ponta a ponta

    /// Um caminho curto o bastante para o socket: o diretório temporário do simulador passa dos 103 bytes.
    private func socketPath() -> String {
        "/tmp/papo-\(UUID().uuidString.prefix(8)).sock"
    }

    private func pixels(width: Int, height: Int, fill: UInt8) throws -> CVPixelBuffer {
        var buffer: CVPixelBuffer?
        XCTAssertEqual(kCVReturnSuccess, CVPixelBufferCreate(kCFAllocatorDefault, width, height, kCVPixelFormatType_32BGRA, nil, &buffer))
        let created = try XCTUnwrap(buffer)
        CVPixelBufferLockBaseAddress(created, [])
        defer { CVPixelBufferUnlockBaseAddress(created, []) }
        let base = try XCTUnwrap(CVPixelBufferGetBaseAddress(created))
        memset(base, Int32(fill), CVPixelBufferGetBytesPerRow(created) * height)
        return created
    }

    func testTheClientsFramesReachTheServerWithTheirPixels() throws {
        let path = socketPath()
        let server = try XCTUnwrap(BroadcastServer(path: path))
        defer { server.stop() }
        let hello = expectation(description: "hello")
        let frame = expectation(description: "quadro")
        var received: (BroadcastWire.Header, [UInt8])?
        server.onHello = { hello.fulfill() }
        server.onFrame = { header, bytes in
            received = (header, Array(bytes))
            frame.fulfill()
        }
        XCTAssertTrue(server.start())

        let client = try XCTUnwrap(BroadcastClient(path: path), "o cliente conecta no socket do app")
        client.watch {}
        defer { client.stop() }
        XCTAssertTrue(client.sendHello())
        wait(for: [hello], timeout: 5)
        XCTAssertTrue(client.send(frame: try pixels(width: 8, height: 4, fill: 0x7F), rotation: 90))
        wait(for: [frame], timeout: 5)

        let (header, bytes) = try XCTUnwrap(received)
        XCTAssertEqual(8, header.width)
        XCTAssertEqual(4, header.height)
        XCTAssertEqual(90, header.rotation)
        XCTAssertEqual(Int(header.payload), bytes.count)
        XCTAssertTrue(bytes.allSatisfy { $0 == 0x7F })
    }

    func testTheServerStoppingEndsTheClientsWatch() throws {
        let path = socketPath()
        let server = try XCTUnwrap(BroadcastServer(path: path))
        let hello = expectation(description: "hello")
        server.onHello = { hello.fulfill() }
        XCTAssertTrue(server.start())
        let client = try XCTUnwrap(BroadcastClient(path: path))
        let closed = expectation(description: "a extensão vê a conexão fechada")
        client.watch { closed.fulfill() }
        XCTAssertTrue(client.sendHello())
        wait(for: [hello], timeout: 5)

        server.stop()

        wait(for: [closed], timeout: 5)
        XCTAssertFalse(FileManager.default.fileExists(atPath: path), "o socket sai do container ao parar")
    }

    func testTheClientStoppingTellsTheServer() throws {
        let path = socketPath()
        let server = try XCTUnwrap(BroadcastServer(path: path))
        defer { server.stop() }
        let hello = expectation(description: "hello")
        let closed = expectation(description: "o app vê a conexão fechada")
        server.onHello = { hello.fulfill() }
        server.onClosed = { closed.fulfill() }
        XCTAssertTrue(server.start())
        let client = try XCTUnwrap(BroadcastClient(path: path))
        client.watch {}
        XCTAssertTrue(client.sendHello())
        wait(for: [hello], timeout: 5)

        client.stop()

        wait(for: [closed], timeout: 5)
    }

    func testNobodyListeningMeansNoConnection() {
        XCTAssertNil(BroadcastClient(path: socketPath()))
    }

    func testAStoppedServerLeavesNoSocketForALateExtension() throws {
        let path = socketPath()
        let server = try XCTUnwrap(BroadcastServer(path: path))
        XCTAssertTrue(server.start())
        server.stop()
        XCTAssertNil(BroadcastClient(path: path))
    }

    // MARK: Ritmo dos quadros

    /// Quantos quadros de uma fonte que entrega [sourceFps] por segundo, durante [seconds], o ritmo deixa passar.
    private func sent(framesPerSecond: Double, sourceFps: Double, seconds: Double) -> Int {
        var pacer = FramePacer(framesPerSecond: framesPerSecond)
        var count = 0
        for index in 0..<Int(sourceFps * seconds) {
            let time = Double(index) / sourceFps
            if pacer.isDue(at: time) {
                pacer.sent(at: time)
                count += 1
            }
        }
        return count
    }

    func testAThirtyFrameLimitPassesHalfOfASixtyFrameSource() {
        XCTAssertEqual(30 * 3, sent(framesPerSecond: 30, sourceFps: 60, seconds: 3))
    }

    func testASourceBelowTheLimitPassesWhole() {
        XCTAssertEqual(24 * 2, sent(framesPerSecond: 30, sourceFps: 24, seconds: 2))
        XCTAssertEqual(30 * 2, sent(framesPerSecond: 30, sourceFps: 30, seconds: 2))
    }

    func testTheOldFifteenFrameLimitStillHoldsBack() {
        XCTAssertEqual(15 * 2, sent(framesPerSecond: 15, sourceFps: 60, seconds: 2))
    }

    func testTheFirstFrameAlwaysPassesAndAnEarlyOneDoesNot() {
        var pacer = FramePacer(framesPerSecond: 30)
        XCTAssertTrue(pacer.isDue(at: 100))
        pacer.sent(at: 100)
        XCTAssertFalse(pacer.isDue(at: 100.010))
        XCTAssertTrue(pacer.isDue(at: 100.034))
    }

    func testAClockThatStartsOverLetsTheNextFrameThrough() {
        var pacer = FramePacer(framesPerSecond: 30)
        pacer.sent(at: 500)
        XCTAssertTrue(pacer.isDue(at: 2))
    }

    // MARK: Buffers dos quadros recebidos

    func testThePoolHandsOutTheFrameSizeAndRefusesPastItsLimit() throws {
        let pool = ScreenFramePool()
        var held: [CVPixelBuffer] = []
        for _ in 0..<ScreenFramePool.limit {
            let buffer = try XCTUnwrap(pool.next(width: 64, height: 32))
            XCTAssertEqual(64, CVPixelBufferGetWidth(buffer))
            XCTAssertEqual(32, CVPixelBufferGetHeight(buffer))
            XCTAssertEqual(kCVPixelFormatType_32BGRA, CVPixelBufferGetPixelFormatType(buffer))
            held.append(buffer)
        }
        XCTAssertNil(pool.next(width: 64, height: 32), "com o conjunto cheio o quadro é descartado")
        held.removeLast()
        XCTAssertNotNil(pool.next(width: 64, height: 32), "um buffer devolvido volta a ser entregue")
    }

    func testThePoolFollowsTheFrameSizeAndRefusesEmptyOnes() throws {
        let pool = ScreenFramePool()
        XCTAssertNil(pool.next(width: 0, height: 10))
        XCTAssertNil(pool.next(width: 10, height: 0))
        let portrait = try XCTUnwrap(pool.next(width: 32, height: 64))
        let landscape = try XCTUnwrap(pool.next(width: 64, height: 32))
        XCTAssertEqual(32, CVPixelBufferGetWidth(portrait))
        XCTAssertEqual(64, CVPixelBufferGetWidth(landscape))
    }
}
