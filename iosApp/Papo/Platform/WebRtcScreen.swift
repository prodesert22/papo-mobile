import CoreVideo
import Foundation
import ReplayKit
import UIKit
import WebRTC

/// O app abre o socket e espera: a extensão de transmissão do ReplayKit (`PapoBroadcast`) conecta nele quando a pessoa inicia a
/// transmissão, e cada quadro que ela manda vira um `RTCVideoFrame` da fonte de vídeo da tela. Os quadros chegam só pelo socket
/// (um por vez, na memória) e nunca vão para o disco (AGENTS.md, regra 8). O app escuta uma conexão só e acaba com ela: quem
/// fecha, o app (`stop`) ou a extensão (a pessoa parou a transmissão pelo sistema), encerra a transmissão.
final class BroadcastServer {
    var onHello: (() -> Void)?
    var onFrame: ((BroadcastWire.Header, UnsafeRawBufferPointer) -> Void)?
    /// A extensão fechou a conexão (ou mandou algo que o app não entende). Não é chamado depois de [stop].
    var onClosed: (() -> Void)?

    private let path: String
    private let address: sockaddr_un
    private let lock = NSLock()
    private var stopped = false
    private var clientDescriptor: Int32 = -1

    /// nil se [path] não cabe num socket Unix (no simulador o container é longo demais).
    init?(path: String) {
        guard let address = UnixSocket.address(for: path) else { return nil }
        self.path = path
        self.address = address
    }

    /// Cria o socket e começa a esperar a extensão. Falso se o sistema não deixou.
    func start() -> Bool {
        unlink(path)
        let listening = socket(AF_UNIX, SOCK_STREAM, 0)
        guard listening >= 0 else { return false }
        var local = address
        let size = socklen_t(MemoryLayout<sockaddr_un>.size)
        let bound = withUnsafePointer(to: &local) { pointer in
            pointer.withMemoryRebound(to: sockaddr.self, capacity: 1) { Darwin.bind(listening, $0, size) }
        }
        guard bound == 0, Darwin.listen(listening, 1) == 0 else {
            Darwin.close(listening)
            unlink(path)
            return false
        }
        DispatchQueue(label: "chat.papo.mobile.broadcast.server", qos: .userInitiated).async { [self] in run(listening) }
        return true
    }

    /// Fecha tudo e tira o socket do container: uma extensão que conectar depois não acha ninguém esperando e termina.
    func stop() {
        lock.lock()
        stopped = true
        // O descritor do cliente só é fechado por `serve`, depois de zerar este campo sob o mesmo lock: sem reaproveitamento.
        if clientDescriptor >= 0 { shutdown(clientDescriptor, SHUT_RDWR) }
        lock.unlock()
        unlink(path)
    }

    private var isStopped: Bool {
        lock.lock()
        defer { lock.unlock() }
        return stopped
    }

    private func run(_ listening: Int32) {
        defer { Darwin.close(listening) }
        while !isStopped {
            guard UnixSocket.waitReadable(listening, milliseconds: 200) else { continue }
            let client = accept(listening, nil, nil)
            guard client >= 0 else { continue }
            serve(client)
            return
        }
    }

    private func serve(_ client: Int32) {
        UnixSocket.configure(client)
        lock.lock()
        clientDescriptor = client
        lock.unlock()
        defer {
            lock.lock()
            clientDescriptor = -1
            lock.unlock()
            Darwin.close(client)
            if !isStopped { onClosed?() }
        }
        var header = [UInt8](repeating: 0, count: BroadcastWire.headerSize)
        var payload = [UInt8]()
        while !isStopped {
            guard receive(client, into: &header, count: BroadcastWire.headerSize),
                  let message = BroadcastWire.Header.decode(header) else { return }
            switch message.kind {
            case .hello:
                onHello?()
            case .frame:
                let count = Int(message.payload)
                if payload.count < count { payload = [UInt8](repeating: 0, count: count) }
                guard receive(client, into: &payload, count: count) else { return }
                payload.withUnsafeBytes { onFrame?(message, UnsafeRawBufferPointer(rebasing: $0.prefix(count))) }
            }
        }
    }

    private func receive(_ client: Int32, into bytes: inout [UInt8], count: Int) -> Bool {
        bytes.withUnsafeMutableBytes { raw in
            guard let base = raw.baseAddress else { return count == 0 }
            return UnixSocket.read(client, into: base, count: count, shouldStop: { isStopped })
        }
    }
}

/// O seletor de transmissão do sistema (`RPSystemBroadcastPickerView`) e a extensão que ele oferece.
enum BroadcastExtension {
    /// O identificador da extensão de transmissão dentro do app (o instalador pode ter trocado o prefixo ao assinar); nil se ela
    /// não está lá, e então nem o seletor aparece.
    static func identifier() -> String? {
        guard let plugins = Bundle.main.builtInPlugInsURL,
              let urls = try? FileManager.default.contentsOfDirectory(at: plugins, includingPropertiesForKeys: nil) else { return nil }
        for url in urls where url.pathExtension == "appex" {
            guard let bundle = Bundle(url: url),
                  let info = bundle.infoDictionary?["NSExtension"] as? [String: Any],
                  info["NSExtensionPointIdentifier"] as? String == "com.apple.broadcast-services-upload" else { continue }
            return bundle.bundleIdentifier
        }
        return nil
    }

    /// A transmissão de tela existe neste aparelho: o App Group abre (o socket cabe nele) e a extensão está instalada.
    static var isAvailable: Bool {
        guard let path = BroadcastWire.socketPath() else { return false }
        return UnixSocket.address(for: path) != nil && identifier() != nil
    }
}

@MainActor
enum BroadcastPicker {
    /// Abre a folha do sistema que pede à pessoa para iniciar a transmissão, já na extensão do Papo. O seletor é uma visão com um
    /// botão, e tocar nele (por código, sem a visão estar na tela) é a forma de abrir a folha.
    static func present() {
        guard let extensionIdentifier = BroadcastExtension.identifier() else { return }
        let picker = RPSystemBroadcastPickerView(frame: CGRect(x: 0, y: 0, width: 44, height: 44))
        picker.preferredExtension = extensionIdentifier
        picker.showsMicrophoneButton = false
        for case let button as UIButton in picker.subviews {
            button.sendActions(for: .allTouchEvents)
        }
    }
}

/// A transmissão de tela de uma chamada: o dono da fonte e da faixa de vídeo e do servidor do socket. Só a `WebRtcBridge` a usa,
/// na fila dela; o fim da transmissão (a pessoa a parou pelo sistema, a extensão caiu) volta por `onEnded`, de qualquer thread.
///
/// A faixa é de "screencast" (a fonte `videoSource(forScreenCast:)`), como a do Android. Uma tela parada não gera quadros, e do outro
/// lado a imagem ficaria preta: o último quadro é repetido uma vez por segundo enquanto não vem outro.
///
/// A extensão manda até 30 quadros por segundo, e nenhum fica esperando na fila: os buffers dos quadros vêm de um conjunto de
/// tamanho limitado (`ScreenFramePool`), e se o libwebrtc ainda segura todos o quadro novo é descartado, em vez de a fila e a
/// memória crescerem.
final class ScreenCapture {
    let track: RTCVideoTrack
    private let source: RTCVideoSource
    private let capturer: RTCVideoCapturer
    private let onEnded: (ScreenCapture) -> Void
    private let feedQueue = DispatchQueue(label: "chat.papo.mobile.screen.feed", qos: .userInitiated)

    /// O que o tempo, os avisos do sistema e a extensão mexem juntos: tudo abaixo, até [last], é protegido por [lock].
    private let lock = NSLock()
    private var server: BroadcastServer?
    private var completion: ((Bool) -> Void)?
    private var begun = false
    private var stopped = false
    private var timeout: DispatchWorkItem?
    private var repeater: DispatchSourceTimer?
    private var observers: [NSObjectProtocol] = []
    /// Só na thread principal: a pessoa saiu do app (para o seletor do sistema) e ainda não voltou.
    private var leftApp = false
    /// Só na [feedQueue].
    private var last: (buffer: CVPixelBuffer, rotation: RTCVideoRotation, at: UInt64)?
    /// Só na thread do socket (`BroadcastServer`), a única que recebe quadros.
    private let pool = ScreenFramePool()

    /// Quanto se espera a pessoa iniciar a transmissão no seletor, e depois de ela voltar ao app sem que a extensão apareça
    /// (cancelou o seletor). Depois de tocar em iniciar o sistema faz uma contagem de 3 segundos antes de a extensão começar.
    private static let startTimeout: TimeInterval = 60
    private static let afterPickerTimeout: TimeInterval = 10
    private static let repeatInterval: UInt64 = 1_000_000_000

    init(factory: RTCPeerConnectionFactory, onEnded: @escaping (ScreenCapture) -> Void) {
        let created = factory.videoSource(forScreenCast: true)
        source = created
        capturer = RTCVideoCapturer(delegate: created)
        track = factory.videoTrack(with: created, trackId: "papo-screen")
        self.onEnded = onEnded
    }

    /// Abre o socket, mostra o seletor do sistema e espera a extensão dizer que começou. [completion] diz se começou; falso se a
    /// pessoa desistiu, o tempo acabou ou o aparelho não tem o App Group ou a extensão. É chamado uma única vez.
    func start(completion: @escaping (Bool) -> Void) {
        guard BroadcastExtension.isAvailable, let path = BroadcastWire.socketPath(), let created = BroadcastServer(path: path) else {
            completion(false)
            return
        }
        lock.lock()
        self.completion = completion
        server = created
        lock.unlock()
        created.onHello = { [weak self] in self?.began() }
        created.onFrame = { [weak self] header, pixels in self?.received(header, pixels) }
        created.onClosed = { [weak self] in self?.closedByExtension() }
        guard created.start() else {
            stop()
            return
        }
        scheduleTimeout(after: Self.startTimeout)
        Task { @MainActor [weak self] in
            guard let self, !self.isStopped else { return }
            self.watchApplicationState()
            BroadcastPicker.present()
        }
    }

    /// Para a transmissão e solta tudo. Uma espera pendente termina com falso. Pode ser chamado mais de uma vez.
    func stop() {
        lock.lock()
        stopped = true
        let pending = completion
        completion = nil
        let work = timeout
        timeout = nil
        let timer = repeater
        repeater = nil
        let watching = observers
        observers = []
        let listening = server
        lock.unlock()
        work?.cancel()
        timer?.cancel()
        watching.forEach { NotificationCenter.default.removeObserver($0) }
        listening?.stop()
        feedQueue.async { [self] in last = nil }
        pending?(false)
    }

    private var isStopped: Bool {
        lock.lock()
        defer { lock.unlock() }
        return stopped
    }

    // MARK: Do socket

    /// A extensão conectou e disse que começou: a transmissão está no ar, mesmo que a tela ainda não tenha gerado um quadro.
    private func began() {
        lock.lock()
        guard !stopped, !begun else {
            lock.unlock()
            return
        }
        begun = true
        let done = completion
        completion = nil
        let work = timeout
        timeout = nil
        lock.unlock()
        work?.cancel()
        startRepeater()
        done?(true)
    }

    /// A conexão acabou. Antes de começar é uma tentativa que não deu certo; depois é a pessoa que parou a transmissão.
    private func closedByExtension() {
        lock.lock()
        let wasBegun = begun
        let wasStopped = stopped
        lock.unlock()
        guard !wasStopped else { return }
        if wasBegun { onEnded(self) } else { stop() }
    }

    private func received(_ header: BroadcastWire.Header, _ pixels: UnsafeRawBufferPointer) {
        // Sem buffer livre o quadro é descartado: o libwebrtc está atrasado, e um quadro velho não serve a ninguém.
        guard !isStopped, header.kind == .frame, let buffer = pixelBuffer(header, pixels) else { return }
        let rotation = Self.rotation(header.rotation)
        feedQueue.async { [weak self] in self?.emit(buffer, rotation) }
    }

    /// Copia os pixels do corpo para um buffer do conjunto (o do servidor é reaproveitado no quadro seguinte). Nil se o conjunto
    /// está cheio ou o quadro não cabe.
    private func pixelBuffer(_ header: BroadcastWire.Header, _ pixels: UnsafeRawBufferPointer) -> CVPixelBuffer? {
        guard let buffer = pool.next(width: Int(header.width), height: Int(header.height)), let source = pixels.baseAddress else { return nil }
        CVPixelBufferLockBaseAddress(buffer, [])
        defer { CVPixelBufferUnlockBaseAddress(buffer, []) }
        guard let target = CVPixelBufferGetBaseAddress(buffer) else { return nil }
        let targetStride = CVPixelBufferGetBytesPerRow(buffer)
        let sourceStride = Int(header.bytesPerRow)
        let rowBytes = Int(header.width) * 4
        for row in 0..<Int(header.height) {
            memcpy(target + row * targetStride, source + row * sourceStride, rowBytes)
        }
        return buffer
    }

    private static func rotation(_ degrees: UInt16) -> RTCVideoRotation {
        switch degrees {
        case 90: return ._90
        case 180: return ._180
        case 270: return ._270
        default: return ._0
        }
    }

    // MARK: Para o libwebrtc (na `feedQueue`)

    private func emit(_ buffer: CVPixelBuffer, _ rotation: RTCVideoRotation) {
        guard !isStopped else { return }
        let now = Self.nowNs()
        last = (buffer, rotation, now)
        let frame = RTCVideoFrame(buffer: RTCCVPixelBuffer(pixelBuffer: buffer), rotation: rotation, timeStampNs: Int64(now))
        source.capturer(capturer, didCapture: frame)
    }

    private func startRepeater() {
        let timer = DispatchSource.makeTimerSource(queue: feedQueue)
        timer.schedule(deadline: .now() + 1, repeating: .seconds(1))
        timer.setEventHandler { [weak self] in
            guard let self, let last = self.last, Self.nowNs() - last.at >= Self.repeatInterval else { return }
            self.emit(last.buffer, last.rotation)
        }
        lock.lock()
        let late = stopped
        if !late { repeater = timer }
        lock.unlock()
        if late { return }
        timer.resume()
    }

    private static func nowNs() -> UInt64 {
        DispatchTime.now().uptimeNanoseconds
    }

    // MARK: Espera

    private func scheduleTimeout(after seconds: TimeInterval) {
        let work = DispatchWorkItem { [weak self] in self?.timedOut() }
        lock.lock()
        timeout?.cancel()
        timeout = work
        lock.unlock()
        DispatchQueue.global().asyncAfter(deadline: .now() + seconds, execute: work)
    }

    private func timedOut() {
        lock.lock()
        let waiting = !begun && !stopped
        lock.unlock()
        if waiting { stop() }
    }

    /// O seletor do sistema tira o app da frente: se a pessoa volta sem que a extensão tenha começado, ela cancelou o seletor, e
    /// não vale esperar o minuto inteiro.
    @MainActor
    private func watchApplicationState() {
        let center = NotificationCenter.default
        let left = center.addObserver(forName: UIApplication.willResignActiveNotification, object: nil, queue: .main) { [weak self] _ in
            self?.leftApp = true
        }
        let back = center.addObserver(forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main) { [weak self] _ in
            guard let self, self.leftApp else { return }
            self.leftApp = false
            self.scheduleTimeout(after: Self.afterPickerTimeout)
        }
        lock.lock()
        let late = stopped
        if !late { observers += [left, back] }
        lock.unlock()
        if late { [left, back].forEach { center.removeObserver($0) } }
    }
}

/// Os buffers dos quadros que chegam da extensão: BGRA, do tamanho do quadro, tirados de um conjunto que o Core Video reaproveita
/// (a 30 quadros por segundo, criar um buffer novo por quadro seria um alocador de IOSurface a 100 MB/s) e que não passa de
/// [limit] buffers vivos. Ao passar, `next` devolve nil e quem chamou descarta o quadro. Quando o tamanho muda (a tela girou) o
/// conjunto é refeito; os buffers do tamanho antigo seguem válidos para quem ainda os segura. Só uma thread o usa.
final class ScreenFramePool {
    /// Um sendo codificado, um repetido (o último), e alguns de folga para a fila de quadros do libwebrtc.
    static let limit = 8

    private var pool: CVPixelBufferPool?
    private var width = 0
    private var height = 0

    func next(width: Int, height: Int) -> CVPixelBuffer? {
        guard width > 0, height > 0 else { return nil }
        if pool == nil || width != self.width || height != self.height {
            let poolAttributes: [String: Any] = [kCVPixelBufferPoolMinimumBufferCountKey as String: 2]
            let bufferAttributes: [String: Any] = [
                kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA,
                kCVPixelBufferWidthKey as String: width,
                kCVPixelBufferHeightKey as String: height,
                kCVPixelBufferIOSurfacePropertiesKey as String: [String: Any](),
            ]
            var created: CVPixelBufferPool?
            guard CVPixelBufferPoolCreate(kCFAllocatorDefault, poolAttributes as CFDictionary, bufferAttributes as CFDictionary, &created) == kCVReturnSuccess,
                  created != nil else { return nil }
            pool = created
            self.width = width
            self.height = height
        }
        guard let pool else { return nil }
        var buffer: CVPixelBuffer?
        let auxiliary: [String: Any] = [kCVPixelBufferPoolAllocationThresholdKey as String: Self.limit]
        guard CVPixelBufferPoolCreatePixelBufferWithAuxAttributes(kCFAllocatorDefault, pool, auxiliary as CFDictionary, &buffer) == kCVReturnSuccess else {
            return nil
        }
        return buffer
    }
}
