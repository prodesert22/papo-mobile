import AVFoundation
import Foundation
import Shared
import UIKit
import WebRTC

/// A sessão de áudio da chamada: o `RTCAudioSession` do libwebrtc em `playAndRecord` no modo `voiceChat`, as saídas que o
/// aparelho oferece e o botão do fone. Quem decide a saída é o Kotlin (`AudioOutputPolicy`, a mesma do Android); aqui só se
/// conta o que existe e se aplica o que ele pede. `start` e `stop` rodam na fila da `WebRtcBridge`; os métodos de saída podem
/// ser chamados de qualquer thread e não esperam por essa fila (o Kotlin os chama de dentro de um evento dela).
final class CallAudioSession {
    private let rtc = RTCAudioSession.sharedInstance()
    private let queue: DispatchQueue
    private let headset = HeadsetCommands()
    private var routeObserver: NSObjectProtocol?
    private var active = false

    init(queue: DispatchQueue) {
        self.queue = queue
    }

    /// Configura e ativa a sessão para a chamada e começa a ouvir as mudanças de saída e o botão do fone.
    func start(events: RtcEvents) throws {
        // Quando o áudio começa o libwebrtc reaplica a configuração dele à sessão: ela precisa ser a da chamada, senão o
        // `defaultToSpeaker` dele tiraria o fone do aparelho da lista de saídas possíveis.
        let configuration = RTCAudioSessionConfiguration.webRTC()
        configuration.category = AVAudioSession.Category.playAndRecord.rawValue
        configuration.mode = AVAudioSession.Mode.voiceChat.rawValue
        configuration.categoryOptions = [.allowBluetooth]
        RTCAudioSessionConfiguration.setWebRTC(configuration)

        rtc.lockForConfiguration()
        defer { rtc.unlockForConfiguration() }
        try rtc.setCategory(.playAndRecord, mode: .voiceChat, options: [.allowBluetooth])
        try rtc.setActive(true)
        active = true

        let queue = self.queue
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
        headset.start { events.headsetButton() }
    }

    /// Solta o botão do fone e os ouvintes e devolve a saída e a sessão ao sistema.
    func stop() {
        headset.stop()
        if let routeObserver { NotificationCenter.default.removeObserver(routeObserver) }
        routeObserver = nil
        guard active else { return }
        active = false
        rtc.lockForConfiguration()
        defer { rtc.unlockForConfiguration() }
        try? AVAudioSession.sharedInstance().overrideOutputAudioPort(.none)
        try? AVAudioSession.sharedInstance().setPreferredInput(nil)
        try? rtc.setActive(false)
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
