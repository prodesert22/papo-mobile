import Shared
import SwiftUI
import UIKit

/// As imagens dos emojis do servidor de uma conta, já na altura da linha de texto, carregadas uma vez pelo catálogo (que as
/// guarda no cache cifrado). Uma tela de conversa é dona de uma e a descarta ao sair.
@MainActor
final class EmojiImages: ObservableObject {
    @Published private(set) var images: [String: UIImage] = [:]
    private var requested: Set<String> = []
    private let session: AccountSession
    private let height: CGFloat

    init(session: AccountSession, height: CGFloat = 22) {
        self.session = session
        self.height = height
    }

    /// A imagem de [id] se já carregou; senão pede a carga e devolve nil (a linha mostra `:nome:` até ela chegar).
    func image(_ id: String) -> UIImage? {
        if let image = images[id] { return image }
        if !requested.contains(id) {
            requested.insert(id)
            Task { await load(id) }
        }
        return nil
    }

    private func load(_ id: String) async {
        guard let data = try? await IosMedia.shared.emoji(session: session, id: id),
              let image = UIImage(data: data) else { return }
        images[id] = Self.scaled(image, to: height)
    }

    /// A imagem no tamanho da linha: dentro de um `Text` ela entra no tamanho que tem.
    private static func scaled(_ image: UIImage, to height: CGFloat) -> UIImage {
        let ratio = image.size.height > 0 ? image.size.width / image.size.height : 1
        let size = CGSize(width: height * ratio, height: height)
        return UIGraphicsImageRenderer(size: size).image { _ in image.draw(in: CGRect(origin: .zero, size: size)) }
    }
}
