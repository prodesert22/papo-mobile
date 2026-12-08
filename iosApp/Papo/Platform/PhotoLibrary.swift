import Foundation
import Photos

/// Salva em Fotos o que a pessoa pediu, com a permissão só de adicionar (o app não lê a galeria por aqui).
enum PhotoLibrary {
    /// Grava [data] como foto (um GIF continua animado); [completion] volta na thread principal.
    static func save(_ data: Data, completion: @escaping (Bool) -> Void) {
        PHPhotoLibrary.requestAuthorization(for: .addOnly) { status in
            guard status == .authorized || status == .limited else {
                DispatchQueue.main.async { completion(false) }
                return
            }
            PHPhotoLibrary.shared().performChanges {
                PHAssetCreationRequest.forAsset().addResource(with: .photo, data: data, options: nil)
            } completionHandler: { ok, _ in
                DispatchQueue.main.async { completion(ok) }
            }
        }
    }
}
