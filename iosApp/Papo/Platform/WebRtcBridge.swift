import AVFoundation
import Foundation
import Shared
import WebRTC

/// A camada fina em Swift do motor de chamadas (`IosVoiceEngine`, no Kotlin) sobre o libwebrtc. O Kotlin decide o que negociar e
/// quando; aqui só se chama a API do `RTCPeerConnection`, e cada pedido termina por um `RtcDone` (o Swift não implementa as
/// funções `suspend` do Kotlin, e uma exceção do Kotlin que chegasse aqui derrubaria o processo, então nada aqui lança para ele).
///
/// Cada chamada tem a sua ponte, que a fecha em `shutdown`. Todas rodam numa fila só: o estado abaixo é dela, o `shutdown` de uma
/// chamada sai antes do `openConnection` da seguinte, e a sessão de áudio (que é do processo) nunca é mexida por duas ao mesmo tempo.
///
/// A tela compartilhada vem da extensão de transmissão do ReplayKit (`PapoBroadcast`), que manda os quadros pelo App Group a um
/// `ScreenCapture`; a faixa dele sai pela mesma m-line de vídeo da câmera, uma de cada vez, como no Android. O som do aparelho
/// não existe no iOS. A chamada também é contada ao sistema (CallKit, em `CallSystem`), por `CallAudioSession`.
final class WebRtcBridge: NSObject, RtcBridge {
    private static let sharedQueue = DispatchQueue(label: "chat.papo.mobile.rtc")
    private let queue = WebRtcBridge.sharedQueue
    private let audio = CallAudioSession(queue: WebRtcBridge.sharedQueue)

    // O que vem daqui até o fim da lista só é lido e escrito na fila.
    private var events: RtcEvents?
    private var factory: RTCPeerConnectionFactory?
    private var peer: RTCPeerConnection?
    private var observer: PeerObserver?
    private var micSource: RTCAudioSource?
    private var micTrack: RTCAudioTrack?
    private var audioTransceivers: [RTCRtpTransceiver] = []
    private var camera: CameraCapture?
    private var frontCamera = true
    /// A m-line de vídeo que sai, criada na primeira publicação e reaproveitada pela vida da conexão: ligar a câmera de novo só
    /// troca a faixa, sem mudar SSRC nem a linha do tempo RTP, e quem assiste continua decodificando.
    private var videoTransceiver: RTCRtpTransceiver?
    /// Quem sai pela m-line de vídeo agora; nil com ela inativa. Ligar a câmera com a tela no ar (ou o contrário) só troca a faixa,
    /// e quem desliga a fonte que já foi substituída não mexe na m-line.
    private var videoOwner: VideoOwner?
    private var screen: ScreenCapture?
    /// Quantas vezes a estimativa de banda foi semeada de novo (`reseedBandwidth`).
    private var reseeds = 0
    private var closed = false

    // Piso e início da estimativa de banda de envio, e os limites da câmera: os mesmos do Android.
    private static let minBitrate = 150_000
    private static let startBitrate = 1_200_000
    private static let cameraBitrate = 1_800_000
    private static let cameraFps = 30
    // A extensão manda no máximo 30 quadros por segundo e 1280 no lado maior; o teto de banda e de quadros é o do Android.
    private static let screenBitrate = 2_500_000
    private static let screenFps = 30

    // MARK: Permissões

    func requestPermission(camera: Bool, done: RtcDone) {
        if camera {
            switch AVCaptureDevice.authorizationStatus(for: .video) {
            case .authorized:
                done.finished(ok: true, text: nil)
            case .notDetermined:
                AVCaptureDevice.requestAccess(for: .video) { granted in
                    done.finished(ok: granted, text: nil)
                }
            default:
                // O iOS só pergunta uma vez: depois disso, só os ajustes do sistema liberam.
                done.finished(ok: false, text: nil)
            }
        } else {
            switch AVAudioApplication.shared.recordPermission {
            case .granted:
                done.finished(ok: true, text: nil)
            case .undetermined:
                AVAudioApplication.requestRecordPermission { granted in
                    done.finished(ok: granted, text: nil)
                }
            default:
                done.finished(ok: false, text: nil)
            }
        }
    }

    // MARK: Conexão

    func openConnection(iceServers: [IceServer], videoSlots: Int32, audioSlots: Int32, events: RtcEvents, done: RtcDone) {
        queue.async { [self] in
            guard !closed, peer == nil else {
                done.finished(ok: false, text: "conexão fechada")
                return
            }
            do {
                try build(iceServers: iceServers, videoSlots: Int(videoSlots), audioSlots: Int(audioSlots), events: events)
                done.finished(ok: true, text: nil)
            } catch {
                // O Kotlin chama `shutdown` ao desistir da chamada: é ele quem solta o que ficou pela metade.
                done.finished(ok: false, text: (error as? RtcFailure)?.message ?? error.localizedDescription)
            }
        }
    }

    func createOffer(done: RtcDone) {
        queue.async { [self] in
            guard let connection = peer else {
                done.finished(ok: false, text: "conexão fechada")
                return
            }
            connection.offer(for: RTCMediaConstraints(mandatoryConstraints: nil, optionalConstraints: nil)) { description, error in
                if let description {
                    done.finished(ok: true, text: description.sdp)
                } else {
                    done.finished(ok: false, text: error?.localizedDescription ?? "falha ao criar a oferta")
                }
            }
        }
    }

    func setLocalOffer(sdp: String, done: RtcDone) {
        queue.async { [self] in
            guard let connection = peer else {
                done.finished(ok: false, text: "conexão fechada")
                return
            }
            connection.setLocalDescription(RTCSessionDescription(type: .offer, sdp: sdp)) { error in
                done.finished(ok: error == nil, text: error?.localizedDescription)
            }
        }
    }

    func setRemoteAnswer(sdp: String, done: RtcDone) {
        queue.async { [self] in
            guard let connection = peer else {
                done.finished(ok: false, text: "conexão fechada")
                return
            }
            connection.setRemoteDescription(RTCSessionDescription(type: .answer, sdp: sdp)) { error in
                done.finished(ok: error == nil, text: error?.localizedDescription)
            }
        }
    }

    func addRemoteCandidate(candidate: String, sdpMid: String?, sdpMLineIndex_ sdpMLineIndex: Int32) {
        queue.async { [self] in
            guard let connection = peer else { return }
            connection.add(RTCIceCandidate(sdp: candidate, sdpMLineIndex: sdpMLineIndex, sdpMid: sdpMid)) { _ in }
        }
    }

    func setMicrophoneEnabled(enabled: Bool) {
        queue.async { [self] in
            micTrack?.isEnabled = enabled
            // O sistema (CallKit) mostra o mesmo estado de silêncio, e quem silencia por ele vê o app acompanhar.
            if !closed { CallSystem.shared.muted(!enabled) }
        }
    }

    func setAudioGain(mid: String, gain: Double) {
        queue.async { [self] in
            // O servidor identifica a faixa pelo id (`papo-audio-N`), que o Kotlin já ligou ao `mid` da m-line.
            let receiver = audioTransceivers.first { Self.mid(of: $0) == mid }?.receiver
            // O volume da fonte de uma faixa recebida é o ganho de reprodução dela (de 0 a 10), a única forma que o libwebrtc dá.
            (receiver?.track as? RTCAudioTrack)?.source.volume = gain
        }
    }

    // MARK: Câmera

    func startCamera(done: RtcDone) {
        queue.async { [self] in
            guard !closed, let connection = peer, let created = factory, let events else {
                done.finished(ok: false, text: nil)
                return
            }
            releaseCamera()
            let capture = CameraCapture(factory: created) { [weak self] ended in
                self?.cameraEnded(ended)
            }
            camera = capture
            capture.start(front: frontCamera) { started in
                self.queue.async {
                    guard started, !self.closed, self.camera === capture else {
                        if self.camera === capture { self.releaseCamera() }
                        done.finished(ok: false, text: nil)
                        return
                    }
                    do {
                        try self.publishVideo(capture.track, owner: .camera, in: connection)
                        self.frontCamera = capture.front
                        events.localCamera(track: capture.track, mirrored: capture.front)
                        done.finished(ok: true, text: nil)
                    } catch {
                        self.releaseCamera()
                        done.finished(ok: false, text: nil)
                    }
                }
            }
        }
    }

    func stopCamera(done: RtcDone) {
        queue.async { [self] in
            unpublishVideo(owner: .camera)
            releaseCamera()
            events?.localCamera(track: nil, mirrored: false)
            done.finished(ok: true, text: nil)
        }
    }

    func switchCamera() {
        queue.async { [self] in
            guard !closed, let events, let capture = camera else { return }
            capture.switchCamera { switched in
                self.queue.async {
                    guard switched, self.camera === capture else { return }
                    self.frontCamera = capture.front
                    events.localCamera(track: capture.track, mirrored: capture.front)
                }
            }
        }
    }

    // MARK: Tela

    func startScreen(done: RtcDone) {
        queue.async { [self] in
            guard !closed, let connection = peer, let created = factory, let events else {
                done.finished(ok: false, text: nil)
                return
            }
            releaseScreen()
            let capture = ScreenCapture(factory: created) { [weak self] ended in
                self?.screenEnded(ended)
            }
            screen = capture
            // Espera a pessoa iniciar a transmissão no seletor do sistema e a extensão dizer que começou: leva dezenas de segundos,
            // e a fila da ponte não fica presa, porque `start` só responde pelo fechamento.
            capture.start { started in
                self.queue.async {
                    guard started, !self.closed, self.screen === capture else {
                        if self.screen === capture { self.releaseScreen() }
                        done.finished(ok: false, text: nil)
                        return
                    }
                    do {
                        try self.publishVideo(capture.track, owner: .screen, in: connection)
                        events.localScreen(track: capture.track)
                        done.finished(ok: true, text: nil)
                    } catch {
                        self.releaseScreen()
                        done.finished(ok: false, text: nil)
                    }
                }
            }
        }
    }

    func stopScreen(done: RtcDone) {
        queue.async { [self] in
            unpublishVideo(owner: .screen)
            releaseScreen()
            events?.localScreen(track: nil)
            done.finished(ok: true, text: nil)
        }
    }

    // MARK: Saídas de áudio

    func routes() -> [RtcRoute] {
        audio.routes()
    }

    func currentRoute() -> RtcRoute? {
        audio.currentRoute()
    }

    func applyRoute(id: String) -> Bool {
        audio.apply(id: id)
    }

    // MARK: Fim

    func shutdown() {
        queue.async { [self] in
            guard !closed else { return }
            closed = true
            releaseCamera()
            releaseScreen()
            // Os receptores morrem com a conexão; os transmissores não são donos das faixas, que saem depois dela.
            audioTransceivers = []
            videoTransceiver = nil
            observer?.detach()
            peer?.close()
            peer = nil
            observer = nil
            micTrack = nil
            micSource = nil
            factory = nil
            events = nil
            audio.stop()
        }
    }

    // MARK: Montagem

    private func build(iceServers: [IceServer], videoSlots: Int, audioSlots: Int, events: RtcEvents) throws {
        self.events = events
        try audio.start(events: events)

        let created = RTCPeerConnectionFactory(
            encoderFactory: RTCDefaultVideoEncoderFactory(),
            decoderFactory: RTCDefaultVideoDecoderFactory()
        )
        factory = created

        let config = RTCConfiguration()
        config.iceServers = iceServers.map { RTCIceServer(urlStrings: $0.urls, username: $0.username, credential: $0.credential) }
        config.sdpSemantics = .unifiedPlan
        config.bundlePolicy = .maxBundle
        config.continualGatheringPolicy = .gatherContinually
        let watcher = PeerObserver(events: events)
        guard let connection = created.peerConnection(
            with: config,
            constraints: RTCMediaConstraints(mandatoryConstraints: nil, optionalConstraints: nil),
            delegate: watcher
        ) else { throw RtcFailure("não foi possível criar a conexão WebRTC") }
        observer = watcher
        peer = connection
        // O libwebrtc começa estimando ~300 kbps e sobe aos poucos: a câmera saía em 270x480 e levava uns 20 s para chegar a
        // 720p (visto num Galaxy S23, no Android). Começar mais alto encurta isso; o servidor manda o retorno de congestionamento
        // (TWCC), então numa rede que não aguenta a estimativa cai logo.
        _ = connection.setBweMinBitrateBps(NSNumber(value: Self.minBitrate), currentBitrateBps: NSNumber(value: Self.startBitrate), maxBitrateBps: nil)

        // A ordem das m-lines é o contrato com o SFU: vídeo, microfones, áudio de transmissões.
        let receiveOnly = RTCRtpTransceiverInit()
        receiveOnly.direction = .recvOnly
        for slot in 0..<videoSlots {
            guard let transceiver = connection.addTransceiver(of: .video, init: receiveOnly) else {
                throw RtcFailure("não foi possível criar a linha de vídeo")
            }
            events.remoteVideo(slot: Int32(slot), track: transceiver.receiver.track as? RTCVideoTrack)
        }
        for _ in 0..<audioSlots {
            guard let transceiver = connection.addTransceiver(of: .audio, init: receiveOnly) else {
                throw RtcFailure("não foi possível criar a linha de áudio")
            }
            audioTransceivers.append(transceiver)
        }

        // O microfone ocupa a primeira m-line de áudio (vira sendrecv), como no cliente web, e começa desligado.
        guard let first = audioTransceivers.first else { throw RtcFailure("a chamada não tem linha de áudio") }
        let constraints = RTCMediaConstraints(
            mandatoryConstraints: nil,
            optionalConstraints: ["googEchoCancellation": "true", "googNoiseSuppression": "true", "googAutoGainControl": "true"]
        )
        let source = created.audioSource(with: constraints)
        let track = created.audioTrack(with: source, trackId: "papo-mic")
        track.isEnabled = false
        micSource = source
        micTrack = track
        try first.change(.sendRecv)
        first.sender.track = track
        first.sender.streamIds = ["papo-mic"]
    }

    /// Põe `track` de `owner` na m-line de vídeo: cria na primeira vez; depois só troca a faixa (no lugar da outra fonte, se ela
    /// estiver no ar) e volta a enviar. O SSRC e a linha do tempo RTP seguem os mesmos, e a troca de resolução gera um quadro-chave
    /// sozinha.
    private func publishVideo(_ track: RTCVideoTrack, owner: VideoOwner, in connection: RTCPeerConnection) throws {
        let transceiver: RTCRtpTransceiver
        if let existing = videoTransceiver {
            existing.sender.track = track
            try existing.change(.sendOnly)
            transceiver = existing
        } else {
            let options = RTCRtpTransceiverInit()
            options.direction = .sendOnly
            options.streamIds = ["papo-video"]
            guard let created = connection.addTransceiver(with: track, init: options) else {
                throw RtcFailure("não foi possível publicar o vídeo")
            }
            videoTransceiver = created
            transceiver = created
        }
        videoOwner = owner
        let parameters = transceiver.sender.parameters
        if let encoding = parameters.encodings.first {
            encoding.maxBitrateBps = NSNumber(value: owner == .camera ? Self.cameraBitrate : Self.screenBitrate)
            encoding.maxFramerate = NSNumber(value: owner == .camera ? Self.cameraFps : Self.screenFps)
        }
        // Rosto em movimento: com pouca banda vale perder um pouco de cada (o padrão do libwebrtc). Já a tela de um celular é quase
        // sempre rolagem ou vídeo: no modo balanceado o libwebrtc só se adapta derrubando quadros, e a imagem sai aos trancos;
        // mantendo os quadros ele reduz a resolução quando falta banda (o mesmo que o Android faz).
        let preference: RTCDegradationPreference = owner == .camera ? .balanced : .maintainFramerate
        parameters.degradationPreference = NSNumber(value: preference.rawValue)
        transceiver.sender.parameters = parameters
        reseedBandwidth(connection)
    }

    /// Recomeça a estimativa de banda de envio no valor inicial quando um vídeo passa a sair. Enquanto a chamada só leva áudio, o
    /// libwebrtc encolhe a estimativa até perto do que o áudio usa e não sonda de novo quando o vídeo chega. Ele só reinicia a
    /// estimativa (e sonda a partir dela) quando o valor inicial muda, por isso o valor alterna em 1 bps a cada vez.
    private func reseedBandwidth(_ connection: RTCPeerConnection) {
        reseeds += 1
        _ = connection.setBweMinBitrateBps(
            NSNumber(value: Self.minBitrate),
            currentBitrateBps: NSNumber(value: Self.startBitrate + reseeds % 2),
            maxBitrateBps: nil
        )
    }

    /// Para de enviar vídeo se quem sai pela m-line é `owner` (se a outra fonte já tomou o lugar, não mexe): a m-line fica inativa e
    /// guardada para a próxima publicação.
    private func unpublishVideo(owner: VideoOwner) {
        guard let transceiver = videoTransceiver, videoOwner == owner else { return }
        videoOwner = nil
        transceiver.sender.track = nil
        try? transceiver.change(.inactive)
    }

    private func releaseCamera() {
        camera?.stop()
        camera = nil
    }

    private func releaseScreen() {
        screen?.stop()
        screen = nil
    }

    /// A pessoa parou a transmissão pelo sistema (ou a extensão caiu): o Kotlin vê a faixa sumir e desfaz a publicação. A captura
    /// continua guardada até ele chamar `stopScreen`.
    private func screenEnded(_ capture: ScreenCapture) {
        queue.async { [self] in
            guard screen === capture, let events else { return }
            events.localScreen(track: nil)
        }
    }

    /// Câmera tomada por outro app ou que falhou: o Kotlin vê a faixa sumir e desfaz a publicação. A captura continua guardada
    /// até ele chamar `stopCamera`.
    private func cameraEnded(_ capture: CameraCapture) {
        queue.async { [self] in
            guard camera === capture, let events else { return }
            events.localCamera(track: nil, mirrored: false)
        }
    }

    /// O `mid` da m-line, ou nil antes da primeira negociação. Pela chave e não por `.mid`: o cabeçalho o declara sempre
    /// presente, mas o libwebrtc devolve nil, e o Swift não trata esse nil como opcional.
    private static func mid(of transceiver: RTCRtpTransceiver) -> String? {
        transceiver.value(forKey: "mid") as? String
    }
}

/// Quem sai pela m-line de vídeo: a câmera ou a tela.
private enum VideoOwner {
    case camera
    case screen
}

/// Um erro com o texto que o Kotlin mostra como motivo da falha.
private struct RtcFailure: Error {
    let message: String

    init(_ message: String) {
        self.message = message
    }
}

/// O que o `RTCPeerConnection` conta: os candidatos locais e o estado da conexão, que seguem para o Kotlin. O libwebrtc chama de
/// uma thread dele; `detach` corta a ligação quando a chamada fecha, para nada chegar depois.
private final class PeerObserver: NSObject, RTCPeerConnectionDelegate {
    private let lock = NSLock()
    private var events: RtcEvents?

    init(events: RtcEvents) {
        self.events = events
    }

    func detach() {
        lock.lock()
        events = nil
        lock.unlock()
    }

    private var current: RtcEvents? {
        lock.lock()
        defer { lock.unlock() }
        return events
    }

    func peerConnection(_ peerConnection: RTCPeerConnection, didGenerate candidate: RTCIceCandidate) {
        current?.localCandidate(candidate: candidate.sdp, sdpMid: candidate.sdpMid, sdpMLineIndex: candidate.sdpMLineIndex)
    }

    /// `RTCPeerConnectionState` em número: 0 novo, 1 conectando, 2 conectado, 3 desconectado, 4 falhou, 5 fechado.
    func peerConnection(_ peerConnection: RTCPeerConnection, didChange newState: RTCPeerConnectionState) {
        guard let events = current else { return }
        events.connectionState(state: Int32(newState.rawValue))
        // O sistema passa a contar o tempo da ligação a partir daqui.
        if newState == .connected { CallSystem.shared.connected() }
    }

    func peerConnection(_ peerConnection: RTCPeerConnection, didChange stateChanged: RTCSignalingState) {}

    func peerConnection(_ peerConnection: RTCPeerConnection, didAdd stream: RTCMediaStream) {}

    func peerConnection(_ peerConnection: RTCPeerConnection, didRemove stream: RTCMediaStream) {}

    func peerConnectionShouldNegotiate(_ peerConnection: RTCPeerConnection) {}

    func peerConnection(_ peerConnection: RTCPeerConnection, didChange newState: RTCIceConnectionState) {}

    func peerConnection(_ peerConnection: RTCPeerConnection, didChange newState: RTCIceGatheringState) {}

    func peerConnection(_ peerConnection: RTCPeerConnection, didRemove candidates: [RTCIceCandidate]) {}

    func peerConnection(_ peerConnection: RTCPeerConnection, didOpen dataChannel: RTCDataChannel) {}
}

extension RTCRtpTransceiver {
    /// `setDirection(_:error:)` do WebRTC devolve o erro por ponteiro, sem `throws`: aqui ele vira exceção.
    func change(_ direction: RTCRtpTransceiverDirection) throws {
        var error: NSError?
        setDirection(direction, error: &error)
        if let error { throw error }
    }
}
