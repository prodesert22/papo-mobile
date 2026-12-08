import Shared
import SwiftUI
import UIKit

/// Tirar uma foto ou gravar um vídeo com a câmera do sistema. A foto volta como imagem na memória (nada vai para a galeria
/// nem para o disco) e é redesenhada em JPEG, o que a deixa em pé e sem metadados, a localização incluída. O vídeo o iOS
/// grava num arquivo temporário: ele é lido para a memória e apagado na hora (exceção do iOS na regra 8).
struct CameraPicker: UIViewControllerRepresentable {
    let onPhoto: (Data) -> Void
    let onVideo: (Data) -> Void
    let onCancel: () -> Void

    static var available: Bool { UIImagePickerController.isSourceTypeAvailable(.camera) }

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIViewController(context: Context) -> UIImagePickerController {
        let picker = UIImagePickerController()
        picker.sourceType = .camera
        picker.mediaTypes = ["public.image", "public.movie"]
        picker.videoQuality = .typeHigh
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ controller: UIImagePickerController, context: Context) {}

    final class Coordinator: NSObject, UIImagePickerControllerDelegate, UINavigationControllerDelegate {
        let parent: CameraPicker

        init(_ parent: CameraPicker) {
            self.parent = parent
        }

        func imagePickerController(_ picker: UIImagePickerController, didFinishPickingMediaWithInfo info: [UIImagePickerController.InfoKey: Any]) {
            if let movie = info[.mediaURL] as? URL {
                let data = try? Data(contentsOf: movie)
                try? FileManager.default.removeItem(at: movie)
                if let data { parent.onVideo(data) } else { parent.onCancel() }
                return
            }
            guard let image = info[.originalImage] as? UIImage else {
                parent.onCancel()
                return
            }
            let format = UIGraphicsImageRendererFormat()
            format.scale = 1
            let upright = UIGraphicsImageRenderer(size: image.size, format: format).image { _ in image.draw(at: .zero) }
            if let jpeg = upright.jpegData(compressionQuality: 0.88) {
                parent.onPhoto(jpeg)
            } else {
                parent.onCancel()
            }
        }

        func imagePickerControllerDidCancel(_ picker: UIImagePickerController) {
            parent.onCancel()
        }
    }
}

/// O aviso de que a foto escolhida tem localização, que sai do arquivo no envio (como no Android).
struct LocationNotice: View {
    let file: OutgoingFile
    @State private var carries = false

    var body: some View {
        Group {
            if carries {
                Label(L("attach_location_removed"), systemImage: "location.slash")
                    .font(.caption2)
                    .foregroundStyle(Brand.error)
                    .lineLimit(2)
            }
        }
        .task(id: file.name) {
            carries = (try? await IosMediaRules.shared.carriesLocation(file: file))?.boolValue ?? false
        }
    }
}
