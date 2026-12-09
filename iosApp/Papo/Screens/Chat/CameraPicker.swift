import Shared
import SwiftUI
import UIKit

/// Por que o vídeo gravado não chegou ao compositor (a foto não tem problema próprio: ou chega, ou a pessoa desistiu).
enum CameraPickerProblem {
    /// O vídeo passa do que um arquivo pode ter (100 MB, o limite de cada anexo): o arquivo nem é lido.
    case tooLarge(bytes: Int64)
    /// O arquivo não pôde ser lido.
    case failed
}

/// Tirar uma foto ou gravar um vídeo com a câmera do sistema. A foto volta como imagem na memória (nada vai para a galeria
/// nem para o disco) e é redesenhada em JPEG, o que a deixa em pé e sem metadados, a localização incluída. O vídeo o iOS
/// grava num arquivo temporário: ele é lido para a memória e apagado na hora (exceção do iOS na regra 8). A gravação para em
/// 150 s, como no Android, e um vídeo que passa de 100 MB não é lido (o iOS não deixa pedir um limite de tamanho à câmera).
struct CameraPicker: UIViewControllerRepresentable {
    let onPhoto: (Data) -> Void
    let onVideo: (Data) -> Void
    let onProblem: (CameraPickerProblem) -> Void
    let onCancel: () -> Void

    static var available: Bool { UIImagePickerController.isSourceTypeAvailable(.camera) }

    /// O maior vídeo que se lê, em bytes: o mesmo limite de cada anexo do Android.
    static var maxVideoBytes: Int64 { OutgoingRulesKt.MAX_ATTACHMENT_BYTES }

    /// A maior gravação, em segundos: a mesma do Android (`VIDEO_MAX_SECONDS`).
    static var maxVideoSeconds: TimeInterval { TimeInterval(CameraCaptureKt.VIDEO_MAX_SECONDS) }

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIViewController(context: Context) -> UIImagePickerController {
        let picker = UIImagePickerController()
        picker.sourceType = .camera
        picker.mediaTypes = ["public.image", "public.movie"]
        picker.videoQuality = .typeHigh
        picker.videoMaximumDuration = Self.maxVideoSeconds
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ controller: UIImagePickerController, context: Context) {}

    /// O tamanho do arquivo, ou nil se não se sabe.
    static func fileSize(of url: URL) -> Int64? {
        guard let size = try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize else { return nil }
        return Int64(size)
    }

    final class Coordinator: NSObject, UIImagePickerControllerDelegate, UINavigationControllerDelegate {
        let parent: CameraPicker

        init(_ parent: CameraPicker) {
            self.parent = parent
        }

        func imagePickerController(_ picker: UIImagePickerController, didFinishPickingMediaWithInfo info: [UIImagePickerController.InfoKey: Any]) {
            if let movie = info[.mediaURL] as? URL {
                finish(movie: movie)
                return
            }
            guard let image = info[.originalImage] as? UIImage,
                  let jpeg = UprightPhoto.encode(image, quality: 0.88) else {
                parent.onCancel()
                return
            }
            parent.onPhoto(jpeg)
        }

        func imagePickerControllerDidCancel(_ picker: UIImagePickerController) {
            parent.onCancel()
        }

        /// O arquivo do vídeo é do sistema, na pasta temporária do app: fica protegido enquanto existe e é apagado assim que
        /// é lido (ou assim que se vê que passa do limite, sem lê-lo). A leitura roda fora da thread principal.
        private func finish(movie: URL) {
            try? FileManager.default.setAttributes([.protectionKey: FileProtectionType.complete], ofItemAtPath: movie.path)
            let parent = self.parent
            guard let size = CameraPicker.fileSize(of: movie) else {
                try? FileManager.default.removeItem(at: movie)
                parent.onProblem(.failed)
                return
            }
            guard size <= CameraPicker.maxVideoBytes else {
                try? FileManager.default.removeItem(at: movie)
                parent.onProblem(.tooLarge(bytes: size))
                return
            }
            Task.detached(priority: .userInitiated) {
                let data = try? Data(contentsOf: movie)
                try? FileManager.default.removeItem(at: movie)
                await MainActor.run {
                    if let data, !data.isEmpty { parent.onVideo(data) } else { parent.onProblem(.failed) }
                }
            }
        }
    }
}
