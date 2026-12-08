import CoreVideo
import Foundation

/// O lado da extensão no socket Unix do App Group (`BroadcastServer`, no app): conecta, manda o `hello` e um quadro por vez, e
/// avisa quando o app fecha a conexão (a chamada acabou, a pessoa parou a transmissão pelo app). Os quadros passam só pelo socket,
/// nunca pelo disco. O descritor é fechado só pela thread de [watch], para nenhuma escrita cair num descritor já reaproveitado.
final class BroadcastClient {
    private let descriptor: Int32
    private let lock = NSLock()
    private var closed = false
    private var stopRequested = false

    /// Conecta em [path]; nil se o app não está esperando (fora de uma chamada, sem App Group, ou o app foi encerrado).
    init?(path: String) {
        guard var address = UnixSocket.address(for: path) else { return nil }
        let created = socket(AF_UNIX, SOCK_STREAM, 0)
        guard created >= 0 else { return nil }
        UnixSocket.configure(created)
        let size = socklen_t(MemoryLayout<sockaddr_un>.size)
        let result = withUnsafePointer(to: &address) { pointer in
            pointer.withMemoryRebound(to: sockaddr.self, capacity: 1) { connect(created, $0, size) }
        }
        guard result == 0 else {
            Darwin.close(created)
            return nil
        }
        descriptor = created
    }

    /// Avisa o app de que a transmissão começou (ele a dá por iniciada ao receber isto, sem esperar o primeiro quadro: uma tela
    /// parada não gera quadros).
    func sendHello() -> Bool {
        send(BroadcastWire.Header.hello.encoded(), pixels: nil, count: 0)
    }

    /// Manda um quadro BGRA. Falso se o app fechou, ou se a escrita passou do limite de tempo: o quadro seguinte não teria como
    /// seguir um quadro cortado no meio, e a transmissão termina.
    func send(frame buffer: CVPixelBuffer, rotation: UInt16) -> Bool {
        CVPixelBufferLockBaseAddress(buffer, .readOnly)
        defer { CVPixelBufferUnlockBaseAddress(buffer, .readOnly) }
        guard let base = CVPixelBufferGetBaseAddress(buffer) else { return false }
        let header = BroadcastWire.Header.frame(
            width: CVPixelBufferGetWidth(buffer),
            height: CVPixelBufferGetHeight(buffer),
            bytesPerRow: CVPixelBufferGetBytesPerRow(buffer),
            rotation: rotation
        )
        return send(header.encoded(), pixels: UnsafeRawPointer(base), count: Int(header.payload))
    }

    /// Vigia a conexão: [onClosed] roda quando o app a fecha, a menos que [stop] tenha sido chamado antes.
    func watch(onClosed: @escaping () -> Void) {
        Thread.detachNewThread { [self] in
            var byte: UInt8 = 0
            while !stopWasRequested {
                guard UnixSocket.waitReadable(descriptor, milliseconds: 200) else { continue }
                let received = recv(descriptor, &byte, 1, 0)
                if received == 0 || (received < 0 && errno != EINTR && errno != EAGAIN) { break }
            }
            lock.lock()
            closed = true
            Darwin.close(descriptor)
            let asked = stopRequested
            lock.unlock()
            if !asked { onClosed() }
        }
    }

    /// Pede para encerrar: a thread de [watch] fecha o descritor em até 200 ms.
    func stop() {
        lock.lock()
        stopRequested = true
        lock.unlock()
    }

    private var stopWasRequested: Bool {
        lock.lock()
        defer { lock.unlock() }
        return stopRequested
    }

    private func send(_ header: [UInt8], pixels: UnsafeRawPointer?, count: Int) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        guard !closed else { return false }
        let wroteHeader = header.withUnsafeBytes { raw in
            raw.baseAddress.map { UnixSocket.write(descriptor, from: $0, count: header.count) } ?? false
        }
        guard wroteHeader else { return false }
        guard let pixels, count > 0 else { return true }
        return UnixSocket.write(descriptor, from: pixels, count: count)
    }
}
