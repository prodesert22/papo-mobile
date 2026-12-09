import CoreMedia
import Foundation
import ImageIO
import ReplayKit

/// A extensão de transmissão da tela (ReplayKit, `com.apple.broadcast-services-upload`): recebe os quadros de vídeo do sistema,
/// os reduz (no máximo 1280 no lado maior, 30 por segundo, como o Android) e os manda ao app por um socket Unix do App Group, de
/// onde o app os põe na chamada. Os quadros nunca vão para o disco, e a extensão não sabe de conta, servidor nem chamada: só
/// entrega o que vê.
///
/// A extensão tem uns 50 MB de memória, e o ritmo não muda o que ela guarda: cada quadro é reduzido e escrito no socket dentro da
/// própria chamada do ReplayKit, um por vez, num buffer só reaproveitado. Nada espera na fila; se o app ou a GPU atrasam, o
/// ReplayKit deixa de entregar quadros, e o que passa do ritmo ([FramePacer]) é descartado.
///
/// O som do aparelho (`.audioApp`) e o do microfone (`.audioMic`) são ignorados: o Papo para iOS não os transmite.
final class SampleHandler: RPBroadcastSampleHandler {
    private var client: BroadcastClient?
    private let scaler = FrameScaler(maxSide: 1280)
    private var pacer = FramePacer(framesPerSecond: 30)

    override func broadcastStarted(withSetupInfo setupInfo: [String: NSObject]?) {
        // Sem o app esperando (fora de uma chamada, ou sem o App Group) não há para onde mandar: a pessoa vê o motivo.
        guard let path = BroadcastWire.socketPath(), let connected = BroadcastClient(path: path), connected.sendHello() else {
            finishBroadcastWithError(Self.error(text("ios_broadcast_not_in_call")))
            return
        }
        client = connected
        // O app fechou a conexão (a chamada acabou ou a transmissão foi parada por ele): a extensão termina.
        connected.watch { [weak self] in
            self?.finishBroadcastWithError(Self.error(self?.text("ios_broadcast_ended") ?? ""))
        }
    }

    override func broadcastFinished() {
        client?.stop()
        client = nil
    }

    override func processSampleBuffer(_ sampleBuffer: CMSampleBuffer, with sampleBufferType: RPSampleBufferType) {
        guard sampleBufferType == .video else { return }
        // Os objetos do Core Image de cada quadro saem da memória ao fim dele, e não quando o sistema esvaziar o pool da fila.
        autoreleasepool { send(sampleBuffer) }
    }

    private func send(_ sampleBuffer: CMSampleBuffer) {
        guard let client, CMSampleBufferIsValid(sampleBuffer), let pixels = CMSampleBufferGetImageBuffer(sampleBuffer) else { return }
        let time = CMTimeGetSeconds(CMSampleBufferGetPresentationTimeStamp(sampleBuffer))
        guard pacer.isDue(at: time), let scaled = scaler.scaled(pixels) else { return }
        pacer.sent(at: time)
        if !client.send(frame: scaled, rotation: Self.rotation(of: sampleBuffer)) {
            finishBroadcastWithError(Self.error(text("ios_broadcast_ended")))
        }
    }

    /// Quanto girar o quadro, em graus no sentido horário, para ficar em pé: o ReplayKit entrega o buffer na orientação do
    /// aparelho em retrato e diz a orientação real no anexo `RPVideoSampleOrientationKey` (um `CGImagePropertyOrientation`).
    private static func rotation(of buffer: CMSampleBuffer) -> UInt16 {
        guard let value = CMGetAttachment(buffer, key: RPVideoSampleOrientationKey as CFString, attachmentModeOut: nil) as? NSNumber,
              let orientation = CGImagePropertyOrientation(rawValue: value.uint32Value) else { return 0 }
        switch orientation {
        case .up, .upMirrored: return 0
        case .right, .rightMirrored: return 90
        case .down, .downMirrored: return 180
        case .left, .leftMirrored: return 270
        }
    }

    /// O erro com que a extensão termina; o sistema mostra o motivo à pessoa.
    private static func error(_ reason: String) -> NSError {
        NSError(domain: "chat.papo.mobile.broadcast", code: 1, userInfo: [NSLocalizedFailureReasonErrorKey: reason])
    }

    private func text(_ key: String) -> String {
        NSLocalizedString(key, comment: "")
    }
}
