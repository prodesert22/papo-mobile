import AVFoundation
import Foundation
import Shared
import UIKit
import WebRTC

/// A sessão de áudio da chamada: o `RTCAudioSession` do libwebrtc em `playAndRecord` no modo `voiceChat`, as saídas que o
/// aparelho oferece e o botão do fone. Quem decide a saída é o Kotlin (`AudioOutputPolicy`, a mesma do Android); aqui só se
/// conta o que existe e se aplica o que ele pede. `start` e `stop` rodam na fila da `WebRtcBridge`; os métodos de saída podem
/// ser chamados de qualquer thread e não esperam por essa fila (o Kotlin os chama de dentro de um evento dela).
///
/// Quem ativa a sessão é o CallKit (`CallSystem`) quando ele toma a chamada: o app configura a categoria e o libwebrtc fica com o
/// áudio desligado (`useManualAudio`) até o sistema avisar, em `systemActivated`, que a sessão está ativa. Se o CallKit não existe
/// (simulador), recusa o pedido ou não ativa a sessão em [activationTimeout], o app a ativa sozinho, como sempre fez: o CallKit
/// nunca é a única via para a chamada ter som.
final class CallAudioSession {
    private let rtc = RTCAudioSession.sharedInstance()
    private let queue: DispatchQueue
    private let headset = HeadsetCommands()
    private var events: RtcEvents?
    private var routeObserver: NSObjectProtocol?
    private var interruptionObserver: NSObjectProtocol?
    /// O CallKit tomou a chamada e a sessão é dele ativar.
    private var systemOwned = false
    /// O app ativou a sessão ele mesmo (e precisa desativá-la ao fim).
    private var appActivated = false
    /// O libwebrtc foi posto em áudio manual (e precisa voltar ao automático).
    private var manualAudio = false
    /// A sessão está ativa, por quem for.
    private var active = false
    private var running = false

    /// Quanto se espera o CallKit ativar a sessão antes de o app ativá-la. Ele costuma levar décimos de segundo.
    private static let activationTimeout: TimeInterval = 2

    init(queue: DispatchQueue) {
        self.queue = queue
    }

    // MARK: Chamada em curso (qualquer thread)

    private static let runningLock = NSLock()
    private static var runningCount = 0

    /// Há uma chamada com a sessão de áudio nas mãos dela: o player de mensagens de áudio não pode trocar a categoria (o que pararia
    /// o microfone da chamada) e toca pela sessão da chamada.
    static var isRunning: Bool {
        runningLock.lock()
        defer { runningLock.unlock() }
        return runningCount > 0
    }

    private static func mark(_ started: Bool) {
        runningLock.lock()
        runningCount = max(0, runningCount + (started ? 1 : -1))
        runningLock.unlock()
    }

    // MARK: Início e fim (na fila da ponte)

    /// Configura a sessão para a chamada, a deixa ativar (pelo CallKit ou pelo app) e começa a ouvir as mudanças de saída, as
    /// interrupções e o botão do fone.
    func start(events: RtcEvents) throws {
        self.events = events
        let queue = self.queue
        // Quando o áudio começa o libwebrtc reaplica a configuração dele à sessão: ela precisa ser a da chamada, senão o
        // `defaultToSpeaker` dele tiraria o fone do aparelho da lista de saídas possíveis.
        let configuration = RTCAudioSessionConfiguration.webRTC()
        configuration.category = AVAudioSession.Category.playAndRecord.rawValue
        configuration.mode = AVAudioSession.Mode.voiceChat.rawValue
        configuration.categoryOptions = [.allowBluetooth]
        RTCAudioSessionConfiguration.setWebRTC(configuration)

        rtc.lockForConfiguration()
        do {
            try rtc.setCategory(.playAndRecord, mode: .voiceChat, options: [.allowBluetooth])
        } catch {
            rtc.unlockForConfiguration()
            throw error
        }
        rtc.unlockForConfiguration()

        running = true
        Self.mark(true)
        systemOwned = CallSystem.shared.begin(audio: self)
        if systemOwned {
            // O sistema ativa a sessão e avisa; até lá o libwebrtc não liga o áudio. Se o aviso não vier, o app ativa.
            rtc.useManualAudio = true
            rtc.isAudioEnabled = false
            manualAudio = true
            queue.asyncAfter(deadline: .now() + Self.activationTimeout) { [self] in
                fallBackToApp()
            }
        } else {
            try activate()
        }

        routeObserver = NotificationCenter.default.addObserver(forName: AVAudioSession.routeChangeNotification, object: nil, queue: nil) { note in
            let raw = (note.userInfo?[AVAudioSessionRouteChangeReasonKey] as? NSNumber)?.uintValue ?? 0
            let reason = AVAudioSession.RouteChangeReason(rawValue: raw)
            let deviceChanged = reason == .newDeviceAvailable || reason == .oldDeviceUnavailable
            // Pela fila: o Kotlin pode aplicar uma saída ao responder, e o sistema avisa dessa troca também.
            queue.async {
                if deviceChanged {
                    events.devicesChanged()
                } else {
                    events.currentChanged()
                }
            }
        }
        interruptionObserver = NotificationCenter.default.addObserver(forName: AVAudioSession.interruptionNotification, object: nil, queue: nil) { [weak self] note in
            let rawType = (note.userInfo?[AVAudioSessionInterruptionTypeKey] as? NSNumber)?.uintValue ?? 0
            let rawOptions = (note.userInfo?[AVAudioSessionInterruptionOptionKey] as? NSNumber)?.uintValue ?? 0
            guard AVAudioSession.InterruptionType(rawValue: rawType) == .ended,
                  AVAudioSession.InterruptionOptions(rawValue: rawOptions).contains(.shouldResume) else { return }
            queue.async { self?.resumeAfterInterruption() }
        }
        headset.start { events.headsetButton() }
    }

    /// Solta o botão do fone e os ouvintes, conta o fim ao CallKit e devolve a saída e a sessão ao sistema.
    func stop() {
        headset.stop()
        if let routeObserver { NotificationCenter.default.removeObserver(routeObserver) }
        if let interruptionObserver { NotificationCenter.default.removeObserver(interruptionObserver) }
        routeObserver = nil
        interruptionObserver = nil
        events = nil
        guard running else { return }
        running = false
        Self.mark(false)

        let activatedByApp = appActivated
        let wasManual = manualAudio
        appActivated = false
        manualAudio = false
        active = false
        systemOwned = false
        // O sistema encerra a chamada dele e desativa a sessão sozinho (`didDeactivate`).
        CallSystem.shared.end(audio: self)

        rtc.lockForConfiguration()
        defer { rtc.unlockForConfiguration() }
        try? AVAudioSession.sharedInstance().overrideOutputAudioPort(.none)
        try? AVAudioSession.sharedInstance().setPreferredInput(nil)
        if wasManual {
            rtc.useManualAudio = false
            rtc.isAudioEnabled = true
        }
        if activatedByApp { try? rtc.setActive(false) }
    }

    // MARK: Ativação

    /// O CallKit ativou a sessão (`didActivate`, na fila principal): o libwebrtc liga o áudio.
    func systemActivated(_ session: AVAudioSession) {
        queue.async { [self] in
            guard running else { return }
            rtc.audioSessionDidActivate(session)
            rtc.isAudioEnabled = true
            active = true
            // A ativação pode ter desfeito a saída escolhida: o Kotlin a confere e aplica de novo se for preciso.
            events?.devicesChanged()
        }
    }

    /// O sistema recusou a chamada do CallKit: o app ativa a sessão, como sem ele.
    func systemFailed() {
        queue.async { [self] in
            fallBackToApp()
        }
    }

    /// O CallKit não ativou a sessão (recusou a chamada ou não avisou a tempo): o app a ativa. Na fila da ponte. Não faz nada se
    /// a sessão já está ativa ou a chamada acabou. No caminho do CallKit não há a quem levar uma recusa, e a chamada segue sem som.
    private func fallBackToApp() {
        guard running, !active else { return }
        do {
            try activate()
        } catch {
            return
        }
        // Ativada agora, a saída escolhida pode não ser a em uso: o Kotlin confere.
        events?.devicesChanged()
    }

    /// Ativa a sessão pelo app e devolve o libwebrtc ao áudio automático. Uma recusa do sistema sobe para quem chama.
    private func activate() throws {
        rtc.lockForConfiguration()
        defer { rtc.unlockForConfiguration() }
        if manualAudio {
            rtc.useManualAudio = false
            rtc.isAudioEnabled = true
            manualAudio = false
        }
        try rtc.setActive(true)
        appActivated = true
        active = true
    }

    /// Uma ligação ou outro app interrompeu o áudio e terminou: o app reativa a sessão e o libwebrtc retoma. Com o CallKit é o
    /// sistema quem a devolve (`didActivate`), e aqui não se faz nada.
    private func resumeAfterInterruption() {
        guard running, appActivated else { return }
        rtc.lockForConfiguration()
        defer { rtc.unlockForConfiguration() }
        // Direto no AVAudioSession: o `setActive` do libwebrtc conta ativações, e esta é a mesma que ele já conhece.
        try? AVAudioSession.sharedInstance().setActive(true)
        events?.currentChanged()
    }

    // MARK: Saídas

    /// As saídas de agora: o fone do aparelho (só no iPhone), o alto-falante e os fones que o sistema lista.
    func routes() -> [RtcRoute] {
        entries().map { $0.route }
    }

    /// A saída em uso, com o mesmo id que `routes` lhe dá.
    func currentRoute() -> RtcRoute? {
        guard let port = AVAudioSession.sharedInstance().currentRoute.outputs.first else { return nil }
        let key = Self.key(of: port)
        return entries().first { $0.key == key }?.route ?? Self.route(of: port)
    }

    /// Fixa a saída `id`. O alto-falante é uma sobreposição da saída; o fone do aparelho e os fones se escolhem pela entrada
    /// preferida (o microfone do aparelho, ou o do fone), que leva a saída junto. False se o sistema recusou.
    func apply(id: String) -> Bool {
        let session = AVAudioSession.sharedInstance()
        rtc.lockForConfiguration()
        defer { rtc.unlockForConfiguration() }
        do {
            switch id {
            case Self.speakerId:
                try session.overrideOutputAudioPort(.speaker)
            case Self.earpieceId:
                try session.overrideOutputAudioPort(.none)
                try session.setPreferredInput(session.availableInputs?.first { $0.portType == .builtInMic })
            default:
                try session.overrideOutputAudioPort(.none)
                // Um fone com fio sem microfone não aparece entre as entradas: sem entrada preferida o sistema o usa sozinho.
                try session.setPreferredInput(session.availableInputs?.first { $0.uid == id })
            }
            return true
        } catch {
            return false
        }
    }

    private static let earpieceId = "earpiece"
    private static let speakerId = "speaker"

    private struct Entry {
        let key: String
        let route: RtcRoute
    }

    /// O tipo da saída no número que o `RtcRoute` do Kotlin entende (0 fone do aparelho, 1 alto-falante, 2 com fio, 3 USB, 4
    /// Bluetooth, 6 outra).
    private static func kind(of port: AVAudioSession.Port) -> Int32 {
        switch port {
        case .builtInReceiver: return 0
        case .builtInSpeaker: return 1
        case .headphones, .headsetMic: return 2
        case .usbAudio: return 3
        case .bluetoothHFP, .bluetoothA2DP, .bluetoothLE: return 4
        default: return 6
        }
    }

    /// Identifica o aparelho entre as portas de entrada e de saída, que têm `uid` diferente: um fone Bluetooth é um só mesmo
    /// que apareça como HFP numa e A2DP na outra, e um fone com fio, um só mesmo que a entrada e a saída tenham nomes distintos.
    private static func key(of port: AVAudioSessionPortDescription) -> String {
        switch kind(of: port.portType) {
        case 0: return earpieceId
        case 1: return speakerId
        case 2: return "wired"
        case 3: return "usb"
        case 4: return "bluetooth:\(port.portName)"
        default: return "other:\(port.uid)"
        }
    }

    private static func route(of port: AVAudioSessionPortDescription) -> RtcRoute {
        RtcRoute(id: port.uid, kind: kind(of: port.portType), name: port.portName)
    }

    private func entries() -> [Entry] {
        let session = AVAudioSession.sharedInstance()
        var list: [Entry] = []
        // O iPad e o iPod sem fone de ouvido embutido não têm a saída do aparelho: só o iPhone a tem.
        if UIDevice.current.userInterfaceIdiom == .phone {
            list.append(Entry(key: Self.earpieceId, route: RtcRoute(id: Self.earpieceId, kind: 0, name: nil)))
        }
        list.append(Entry(key: Self.speakerId, route: RtcRoute(id: Self.speakerId, kind: 1, name: nil)))

        func add(_ port: AVAudioSessionPortDescription) {
            let key = Self.key(of: port)
            if !list.contains(where: { $0.key == key }) { list.append(Entry(key: key, route: Self.route(of: port))) }
        }
        // Primeiro as entradas: o `uid` delas é o que `setPreferredInput` entende. Só fones; o microfone do aparelho não é saída.
        for input in session.availableInputs ?? [] {
            switch Self.kind(of: input.portType) {
            case 2, 3, 4: add(input)
            default: break
            }
        }
        // Depois o que já toca e não tem entrada (fones com fio sem microfone, AirPlay, carro).
        for output in session.currentRoute.outputs {
            switch Self.kind(of: output.portType) {
            case 0, 1: break
            default: add(output)
            }
        }
        return list
    }
}
