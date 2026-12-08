import AVFoundation
import Foundation
import WebRTC

/// A câmera da chamada: o `RTCCameraVideoCapturer` alimentando uma fonte de vídeo do libwebrtc. Só a `WebRtcBridge` a usa, na
/// fila dela; os avisos de câmera tomada voltam por `onEnded`, de qualquer thread.
final class CameraCapture {
    let track: RTCVideoTrack
    private(set) var front = true
    /// A fonte é o `delegate` do capturador, que a guarda como fraca: quem a segura é esta classe.
    private let videoSource: RTCVideoSource
    private let capturer: RTCCameraVideoCapturer
    private let onEnded: (CameraCapture) -> Void
    private var observers: [NSObjectProtocol] = []

    init(factory: RTCPeerConnectionFactory, onEnded: @escaping (CameraCapture) -> Void) {
        let source = factory.videoSource()
        videoSource = source
        capturer = RTCCameraVideoCapturer(delegate: source)
        track = factory.videoTrack(with: source, trackId: "papo-camera")
        self.onEnded = onEnded
    }

    /// Abre a câmera (a da frente ou a de trás; a outra, se o aparelho só tem uma) e começa a capturar. `completion` diz se abriu.
    func start(front: Bool, completion: @escaping (Bool) -> Void) {
        guard let choice = Self.choose(front: front) else {
            completion(false)
            return
        }
        self.front = choice.device.position == .front
        observe()
        capturer.startCapture(with: choice.device, format: choice.format, fps: choice.fps) { error in
            completion(error == nil)
        }
    }

    /// Troca entre a câmera da frente e a de trás, com a captura no ar. `completion` diz se trocou.
    func switchCamera(completion: @escaping (Bool) -> Void) {
        start(front: !front, completion: completion)
    }

    func stop() {
        for observer in observers {
            NotificationCenter.default.removeObserver(observer)
        }
        observers = []
        capturer.stopCapture()
    }

    /// Outro app tomou a câmera ou a captura falhou: a chamada precisa saber, para desfazer a publicação (como no Android). Uma
    /// interrupção passageira (o app foi para o segundo plano, o aparelho esquentou) não conta: o libwebrtc retoma sozinho.
    private func observe() {
        guard observers.isEmpty else { return }
        let session = capturer.captureSession
        let center = NotificationCenter.default
        observers.append(center.addObserver(forName: AVCaptureSession.runtimeErrorNotification, object: session, queue: nil) { [weak self] _ in
            if let self { self.onEnded(self) }
        })
        observers.append(center.addObserver(forName: AVCaptureSession.wasInterruptedNotification, object: session, queue: nil) { [weak self] note in
            let raw = (note.userInfo?[AVCaptureSessionInterruptionReasonKey] as? NSNumber)?.intValue
            guard raw == AVCaptureSession.InterruptionReason.videoDeviceInUseByAnotherClient.rawValue, let self else { return }
            self.onEnded(self)
        })
    }

    /// A câmera pedida e o formato mais próximo de 1280x720 a até 30 quadros por segundo, como no Android.
    private static func choose(front: Bool) -> (device: AVCaptureDevice, format: AVCaptureDevice.Format, fps: Int)? {
        let devices = RTCCameraVideoCapturer.captureDevices()
        let wanted: AVCaptureDevice.Position = front ? .front : .back
        guard let device = devices.first(where: { $0.position == wanted }) ?? devices.first else { return nil }
        let target = 1280 * 720
        let formats = RTCCameraVideoCapturer.supportedFormats(for: device)
        guard let format = formats.min(by: { distance($0, to: target) < distance($1, to: target) }) else { return nil }
        let highest = format.videoSupportedFrameRateRanges.map { $0.maxFrameRate }.max() ?? 30
        return (device, format, Int(min(30, highest)))
    }

    private static func distance(_ format: AVCaptureDevice.Format, to pixels: Int) -> Int {
        let size = CMVideoFormatDescriptionGetDimensions(format.formatDescription)
        return abs(Int(size.width) * Int(size.height) - pixels)
    }
}
