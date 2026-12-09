import Foundation

/// A conversa entre a extensão de transmissão da tela (`PapoBroadcast`) e o app, por um socket Unix no App Group. Os quadros
/// passam só pelo socket: nunca vão para o disco (AGENTS.md, regra 8). O app escuta (`BroadcastServer`) e a extensão conecta
/// (`BroadcastClient`); quem fecha a conexão encerra a transmissão, nos dois sentidos.
///
/// A extensão manda uma mensagem `hello` ao conectar e, depois, um `frame` por quadro: o cabeçalho abaixo e os pixels (BGRA, 8 bits
/// por canal, `bytesPerRow` por linha). Tudo em little-endian. Este arquivo entra no app e na extensão, e só usa o Foundation.
enum BroadcastWire {
    /// O socket dentro do container do App Group. O nome é curto de propósito: um caminho de socket Unix cabe em 103 bytes, e o
    /// do container já passa de 80.
    static let socketName = "screen.sock"

    static let magic: UInt32 = 0x4F50_4150 // "PAPO", em little-endian
    static let version: UInt8 = 1
    static let headerSize = 24

    /// O lado maior que se aceita (a extensão manda no máximo 1280) e o maior corpo de um quadro.
    static let maxSide: UInt32 = 4096
    static let maxPayload: UInt32 = 32 * 1024 * 1024

    /// O caminho do socket, ou nil sem App Group.
    static func socketPath() -> String? {
        AppGroup.containerURL?.appendingPathComponent(socketName).path
    }

    enum Kind: UInt8 {
        case hello = 1
        case frame = 2
    }

    struct Header: Equatable {
        var kind: Kind
        /// Quanto o quadro precisa girar, em graus no sentido horário, para ficar em pé: 0, 90, 180 ou 270.
        var rotation: UInt16 = 0
        var width: UInt32 = 0
        var height: UInt32 = 0
        var bytesPerRow: UInt32 = 0
        var payload: UInt32 = 0

        static let hello = Header(kind: .hello)

        static func frame(width: Int, height: Int, bytesPerRow: Int, rotation: UInt16) -> Header {
            Header(kind: .frame, rotation: rotation, width: UInt32(width), height: UInt32(height), bytesPerRow: UInt32(bytesPerRow), payload: UInt32(bytesPerRow * height))
        }

        func encoded() -> [UInt8] {
            var bytes = [UInt8]()
            bytes.reserveCapacity(BroadcastWire.headerSize)
            Self.append(BroadcastWire.magic, to: &bytes)
            bytes.append(BroadcastWire.version)
            bytes.append(kind.rawValue)
            bytes.append(UInt8(rotation & 0xFF))
            bytes.append(UInt8(rotation >> 8))
            Self.append(width, to: &bytes)
            Self.append(height, to: &bytes)
            Self.append(bytesPerRow, to: &bytes)
            Self.append(payload, to: &bytes)
            return bytes
        }

        /// O cabeçalho de [bytes], ou nil se não é um que o app aceita: o tamanho, o número mágico, a versão, o tipo, a rotação
        /// e as medidas de um quadro (lados, linha e corpo coerentes entre si e dentro dos limites).
        static func decode(_ bytes: [UInt8]) -> Header? {
            guard bytes.count == BroadcastWire.headerSize,
                  read(bytes, at: 0) == BroadcastWire.magic,
                  bytes[4] == BroadcastWire.version,
                  let kind = Kind(rawValue: bytes[5]) else { return nil }
            let header = Header(
                kind: kind,
                rotation: UInt16(bytes[6]) | UInt16(bytes[7]) << 8,
                width: read(bytes, at: 8),
                height: read(bytes, at: 12),
                bytesPerRow: read(bytes, at: 16),
                payload: read(bytes, at: 20)
            )
            return header.isValid ? header : nil
        }

        private var isValid: Bool {
            switch kind {
            case .hello:
                return payload == 0
            case .frame:
                guard [0, 90, 180, 270].contains(rotation),
                      (1...BroadcastWire.maxSide).contains(width), (1...BroadcastWire.maxSide).contains(height),
                      bytesPerRow >= width * 4, bytesPerRow <= BroadcastWire.maxSide * 4 * 2 else { return false }
                return UInt64(payload) == UInt64(bytesPerRow) * UInt64(height) && payload <= BroadcastWire.maxPayload
            }
        }

        private static func append(_ value: UInt32, to bytes: inout [UInt8]) {
            for shift in stride(from: 0, to: 32, by: 8) {
                bytes.append(UInt8((value >> UInt32(shift)) & 0xFF))
            }
        }

        private static func read(_ bytes: [UInt8], at offset: Int) -> UInt32 {
            (0..<4).reduce(UInt32(0)) { $0 | UInt32(bytes[offset + $1]) << UInt32($1 * 8) }
        }
    }
}

/// O que os dois lados do socket Unix fazem igual, sobre a API de soquetes do sistema.
enum UnixSocket {
    /// O endereço de [path]; nil se não cabe em `sockaddr_un` (no simulador o container é longo demais, e a transmissão fica
    /// indisponível).
    static func address(for path: String) -> sockaddr_un? {
        var address = sockaddr_un()
        address.sun_family = sa_family_t(AF_UNIX)
        let name = Array(path.utf8CString)
        guard name.count <= MemoryLayout.size(ofValue: address.sun_path) else { return nil }
        withUnsafeMutableBytes(of: &address.sun_path) { raw in
            raw.copyBytes(from: name.map { UInt8(bitPattern: $0) })
        }
        address.sun_len = UInt8(MemoryLayout<sockaddr_un>.size)
        return address
    }

    /// Sem SIGPIPE (o sistema mataria o processo ao escrever num socket que o outro lado fechou), com um buffer grande para
    /// caber um quadro inteiro e um limite para a escrita, que não pode travar a extensão.
    static func configure(_ descriptor: Int32, buffer: Int32 = 4 * 1024 * 1024) {
        var enabled: Int32 = 1
        setsockopt(descriptor, SOL_SOCKET, SO_NOSIGPIPE, &enabled, socklen_t(MemoryLayout<Int32>.size))
        var size = buffer
        setsockopt(descriptor, SOL_SOCKET, SO_SNDBUF, &size, socklen_t(MemoryLayout<Int32>.size))
        setsockopt(descriptor, SOL_SOCKET, SO_RCVBUF, &size, socklen_t(MemoryLayout<Int32>.size))
        var limit = timeval(tv_sec: 2, tv_usec: 0)
        setsockopt(descriptor, SOL_SOCKET, SO_SNDTIMEO, &limit, socklen_t(MemoryLayout<timeval>.size))
    }

    /// Espera [descriptor] ficar legível por até [milliseconds]; falso se o tempo acabou ou deu erro.
    static func waitReadable(_ descriptor: Int32, milliseconds: Int32) -> Bool {
        var request = pollfd(fd: descriptor, events: Int16(POLLIN), revents: 0)
        while true {
            let ready = poll(&request, 1, milliseconds)
            if ready >= 0 { return ready > 0 }
            if errno != EINTR { return false }
        }
    }

    /// Lê exatamente [count] bytes em [buffer]. Falso se o outro lado fechou, se deu erro ou se [shouldStop] pediu para parar
    /// (é consultado a cada 200 ms, para a espera não prender quem quer sair).
    static func read(_ descriptor: Int32, into buffer: UnsafeMutableRawPointer, count: Int, shouldStop: () -> Bool) -> Bool {
        var done = 0
        while done < count {
            if shouldStop() { return false }
            guard waitReadable(descriptor, milliseconds: 200) else { continue }
            let received = recv(descriptor, buffer + done, count - done, 0)
            if received > 0 {
                done += received
            } else if received == 0 || (errno != EINTR && errno != EAGAIN) {
                return false
            }
        }
        return true
    }

    /// Escreve [count] bytes de [buffer]; falso se o outro lado fechou ou o limite de escrita estourou.
    static func write(_ descriptor: Int32, from buffer: UnsafeRawPointer, count: Int) -> Bool {
        var done = 0
        while done < count {
            let sent = send(descriptor, buffer + done, count - done, 0)
            if sent > 0 {
                done += sent
            } else if sent < 0 && errno == EINTR {
                continue
            } else {
                return false
            }
        }
        return true
    }
}

/// Escolhe quais quadros da tela seguem para o app: no máximo [framesPerSecond] por segundo, pelo horário de apresentação que o
/// sistema deu a cada quadro. O ReplayKit entrega até 60 por segundo, e o que sobra do ritmo é descartado na hora, sem fila: a
/// extensão tem uns 50 MB e nunca guarda um quadro à espera.
struct FramePacer {
    private let minInterval: Double
    private var lastSentAt = -Double.infinity

    /// [tolerance] deixa passar uma fonte que entrega o ritmo certo com um pouco de jitter (a 30 por segundo, quadros a 33,3 ms
    /// um do outro não podem cair por 0,1 ms de atraso).
    init(framesPerSecond: Double, tolerance: Double = 0.005) {
        minInterval = 1.0 / framesPerSecond - tolerance
    }

    /// Já passou o intervalo desde o último quadro enviado. Um horário menor que o do último (o relógio recomeçou) também vale.
    func isDue(at time: Double) -> Bool {
        time < lastSentAt || time - lastSentAt >= minInterval
    }

    /// O quadro de [time] foi enviado.
    mutating func sent(at time: Double) {
        lastSentAt = time
    }
}
