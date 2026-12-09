import AVFoundation
import Shared
import SwiftUI
import UniformTypeIdentifiers

/// Um vídeo do servidor da conta que o AVPlayer lê enquanto baixa. O AVFoundation pede trechos do arquivo pelo esquema
/// `papo-video://`, e este carregador os entrega, lidos pelo `VideoStream` do Kotlin: o pedido sai pelo `PapoClient` da conta,
/// que põe o cookie e renova a sessão (regras 4, 5 e 16), então o cookie nunca passa pelo Swift nem pelo AVFoundation, e nada
/// vai para o disco (regra 8). O vídeo começa a tocar quando chegam os primeiros bytes, em vez de depois do arquivo inteiro. Os
/// bytes que o AVFoundation ainda não consumiu ficam na memória dele: o uso de memória segue o do arquivo, como já era.
///
/// Quem o cria o guarda enquanto o player vive (o `AVURLAsset` não retém o carregador); sem dono, a leitura se encerra.
final class StreamingAsset: NSObject, AVAssetResourceLoaderDelegate {
    let asset: AVURLAsset
    /// Avisa, na fila principal, a chave (`strings.xml`) do texto de por que o servidor não entregou o vídeo.
    var onFailure: ((String) -> Void)?
    private(set) var failure: String?

    private let stream: VideoStream
    private let contentType: String
    private let queue = DispatchQueue(label: "chat.papo.mobile.streaming-asset")
    private var size: Int64
    private var reads: [ObjectIdentifier: StreamHandle] = [:]
    private var waitingForSize: [AVAssetResourceLoadingRequest] = []
    private var probe: StreamHandle?
    private var closed = false

    init(stream: VideoStream, source: VideoSource) {
        self.stream = stream
        size = source.size
        let ext = (source.title as NSString).pathExtension
        let type = UTType(mimeType: source.mimeType) ?? UTType(filenameExtension: ext) ?? .movie
        contentType = type.identifier
        // A extensão ajuda o AVFoundation a reconhecer o contêiner; o endereço não aponta para lugar nenhum.
        let suffix = type.preferredFilenameExtension ?? (ext.isEmpty ? "mp4" : ext)
        asset = AVURLAsset(url: URL(string: "papo-video://midia/\(UUID().uuidString).\(suffix)")!)
        super.init()
        asset.resourceLoader.setDelegate(self, queue: queue)
    }

    deinit {
        stream.close()
    }

    /// Encerra as leituras em curso (o player saiu).
    func close() {
        queue.async { [self] in
            closed = true
            for handle in reads.values { handle.cancel() }
            reads.removeAll()
            probe?.cancel()
            probe = nil
            stream.close()
        }
        asset.cancelLoading()
    }

    // MARK: AVAssetResourceLoaderDelegate

    func resourceLoader(
        _ resourceLoader: AVAssetResourceLoader,
        shouldWaitForLoadingOfRequestedResource loadingRequest: AVAssetResourceLoadingRequest
    ) -> Bool {
        if closed { return false }
        if size > 0 {
            serve(loadingRequest)
        } else {
            // O vídeo de um embed não diz o tamanho: um pedido de um byte o descobre antes do primeiro trecho.
            waitingForSize.append(loadingRequest)
            measure()
        }
        return true
    }

    func resourceLoader(_ resourceLoader: AVAssetResourceLoader, didCancel loadingRequest: AVAssetResourceLoadingRequest) {
        reads.removeValue(forKey: ObjectIdentifier(loadingRequest))?.cancel()
        waitingForSize.removeAll { $0 === loadingRequest }
    }

    // Tudo abaixo roda na fila do carregador.

    private func measure() {
        guard probe == nil else { return }
        probe = stream.probe { [weak self] length, problem in
            self?.queue.async {
                guard let self, !self.closed else { return }
                self.probe = nil
                let waiting = self.waitingForSize
                self.waitingForSize = []
                if length.int64Value > 0 {
                    self.size = length.int64Value
                    for request in waiting where !request.isCancelled { self.serve(request) }
                } else {
                    let key = problem ?? "video_failed_network"
                    for request in waiting where !request.isCancelled { request.finishLoading(with: Self.error(key)) }
                    self.fail(key)
                }
            }
        }
    }

    /// Responde a um pedido do AVFoundation: o tipo e o tamanho, quando ele os quer, e os bytes do trecho, conforme chegam.
    private func serve(_ request: AVAssetResourceLoadingRequest) {
        if let information = request.contentInformationRequest {
            information.contentType = contentType
            information.contentLength = size
            information.isByteRangeAccessSupported = true
        }
        guard let data = request.dataRequest else {
            request.finishLoading()
            return
        }
        let start = data.requestedOffset
        let end: Int64 = data.requestsAllDataToEndOfResource ? -1 : start + Int64(data.requestedLength) - 1
        let id = ObjectIdentifier(request)
        reads[id] = stream.read(
            start: start,
            endInclusive: end,
            onChunk: { [weak self] bytes in
                self?.queue.async {
                    guard let self, self.reads[id] != nil, !request.isCancelled else { return }
                    data.respond(with: bytes)
                }
            },
            onDone: { [weak self] problem in
                self?.queue.async {
                    guard let self, self.reads.removeValue(forKey: id) != nil, !request.isCancelled else { return }
                    if let problem {
                        request.finishLoading(with: Self.error(problem))
                        self.fail(problem)
                    } else {
                        request.finishLoading()
                    }
                }
            }
        )
    }

    private func fail(_ key: String) {
        // Passar do orçamento da capa não é uma falha do servidor: a capa só desiste.
        guard failure == nil, !IosVideo.shared.isBudget(key: key) else { return }
        failure = key
        DispatchQueue.main.async { [weak self] in self?.onFailure?(key) }
    }

    private static func error(_ key: String) -> NSError {
        NSError(domain: "chat.papo.mobile.video", code: 1, userInfo: [NSLocalizedDescriptionKey: key])
    }
}

/// O player de um vídeo que a conversa já abriu, com o que o mantém vivo (o carregador): a tela cheia assume o mesmo player, no
/// mesmo ponto e sem baixar de novo, e ao fechar o devolve parado ao cartão.
final class PlayerHandoff {
    let player: AVPlayer
    private let keepAlive: AnyObject

    init(player: AVPlayer, keepAlive: AnyObject) {
        self.player = player
        self.keepAlive = keepAlive
    }
}

/// A capa de um vídeo anexado que o servidor não deu: um quadro tirado do próprio vídeo neste aparelho, guardado no cache
/// cifrado da conta (nunca é tirado duas vezes), como o `VideoPosters` do Android: até [IosVideo.posterParallel] por vez, depois de
/// esperar o cartão assentar, com teto de bytes e de tempo; se o primeiro quadro é preto, tenta um instante depois. O que falhou
/// uma vez nesta sessão não é tentado de novo.
actor VideoCovers {
    static let shared = VideoCovers()

    private var running = 0
    private var waiters: [CheckedContinuation<Void, Never>] = []
    private var failed: Set<String> = []

    /// A capa já guardada, sem rede.
    func cached(session: AccountSession, attachment: AttachmentDto) async -> UIImage? {
        guard let data = try? await IosVideo.shared.cachedPoster(session: session, attachmentId: attachment.id) else { return nil }
        return UIImage(data: data)
    }

    /// Tira a capa de [source] e a guarda; nil se o aparelho não lê o formato, o vídeo pede bytes demais ou a leitura falha.
    func extract(session: AccountSession, attachment: AttachmentDto, source: VideoSource) async -> UIImage? {
        let key = session.accountId + "/" + attachment.id
        if failed.contains(key) { return nil }
        // O cartão que só passou pela tela numa rolagem rápida sai antes e não gasta pedidos.
        try? await Task.sleep(nanoseconds: UInt64(max(0, IosVideo.shared.posterSettleMillis)) * 1_000_000)
        if Task.isCancelled { return nil }
        await acquire()
        defer { release() }
        if Task.isCancelled { return nil }
        guard let jpeg = await render(session: session, source: source) else {
            if !Task.isCancelled { failed.insert(key) }
            return nil
        }
        try? await IosVideo.shared.storePoster(session: session, attachmentId: attachment.id, jpeg: jpeg)
        return UIImage(data: jpeg)
    }

    private func acquire() async {
        if running < Int(IosVideo.shared.posterParallel) {
            running += 1
            return
        }
        await withCheckedContinuation { waiters.append($0) }
    }

    private func release() {
        if waiters.isEmpty {
            running -= 1
        } else {
            waiters.removeFirst().resume()
        }
    }

    private func render(session: AccountSession, source: VideoSource) async -> Data? {
        let stream = IosVideo.shared.open(session: session, source: source, budgetBytes: IosVideo.shared.posterBudgetBytes)
        let streaming = StreamingAsset(stream: stream, source: source)
        defer { streaming.close() }
        let generator = AVAssetImageGenerator(asset: streaming.asset)
        generator.appliesPreferredTrackTransform = true
        let side = CGFloat(IosVideo.shared.posterMaxPx)
        generator.maximumSize = CGSize(width: side, height: side)
        // O quadro-chave mais perto basta, e pede menos bytes que o quadro exato.
        generator.requestedTimeToleranceBefore = .positiveInfinity
        generator.requestedTimeToleranceAfter = .positiveInfinity

        guard var image = await frame(generator, at: .zero) else { return nil }
        if let pixels = Self.sample(image), IosVideo.shared.looksBlack(rgba: pixels) {
            // A abertura em fade: um quadro depois dela.
            let seconds = (try? await streaming.asset.load(.duration))?.seconds ?? 0
            let retry = IosVideo.shared.retryTimeSeconds(durationSeconds: seconds.isFinite ? seconds : 0)
            if retry > 0, let later = await frame(generator, at: CMTime(seconds: retry, preferredTimescale: 600)) {
                image = later
            }
        }
        return UIImage(cgImage: image).jpegData(compressionQuality: 0.8)
    }

    /// O quadro de [time], com o tempo máximo da extração: passado ele a geração é cancelada.
    private func frame(_ generator: AVAssetImageGenerator, at time: CMTime) async -> CGImage? {
        let work = Task { () -> CGImage? in
            guard let result = try? await generator.image(at: time) else { return nil }
            return result.image
        }
        let timeout = UInt64(max(1, IosVideo.shared.posterTimeoutMillis)) * 1_000_000
        let timer = Task {
            try? await Task.sleep(nanoseconds: timeout)
            work.cancel()
            generator.cancelAllCGImageGeneration()
        }
        let image = await work.value
        timer.cancel()
        return image
    }

    /// Alguns pontos do quadro (RGBA, quatro bytes cada) para saber se ele é preto.
    private static func sample(_ image: CGImage) -> Data? {
        let side = 8
        var pixels = [UInt8](repeating: 0, count: side * side * 4)
        let drawn = pixels.withUnsafeMutableBytes { buffer -> Bool in
            guard let context = CGContext(
                data: buffer.baseAddress,
                width: side,
                height: side,
                bitsPerComponent: 8,
                bytesPerRow: side * 4,
                space: CGColorSpaceCreateDeviceRGB(),
                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
            ) else { return false }
            context.draw(image, in: CGRect(x: 0, y: 0, width: side, height: side))
            return true
        }
        return drawn ? Data(pixels) : nil
    }
}
