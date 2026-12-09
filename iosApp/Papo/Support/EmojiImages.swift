import Shared
import SwiftUI
import UIKit

/// As imagens dos emojis do servidor de uma conta, já na altura da linha de texto, carregadas uma vez pelo catálogo (que as
/// guarda no cache cifrado). Uma tela de conversa é dona de uma e a descarta ao sair.
///
/// Um emoji animado (GIF, APNG, WebP) guarda todos os quadros. `image(_:)` devolve o primeiro, parado, para quem desenha uma
/// imagem só (as sugestões, o seletor, as prévias de uma linha); `frame(_:at:)` devolve o quadro de um instante, para quem
/// redesenha com o tempo (o texto da mensagem, as reações).
@MainActor
final class EmojiImages: ObservableObject {
    @Published private(set) var loaded: [String: ImageFrames] = [:]
    private var requested: Set<String> = []
    private let session: AccountSession
    private let height: CGFloat

    init(session: AccountSession, height: CGFloat = 22) {
        self.session = session
        self.height = height
    }

    /// O primeiro quadro de [id] se já carregou; senão pede a carga e devolve nil (a linha mostra `:nome:` até ela chegar).
    func image(_ id: String) -> UIImage? {
        frame(id, at: nil)
    }

    /// O quadro de [id] em [date] (o primeiro, sem data ou se o emoji é parado); nil enquanto não carregou, e então pede a carga.
    func frame(_ id: String, at date: Date?) -> UIImage? {
        if let frames = loaded[id] {
            guard let date else { return frames.images.first }
            return frames.frame(at: date)
        }
        if !requested.contains(id) {
            requested.insert(id)
            Task { await load(id) }
        }
        return nil
    }

    /// O emoji [id] já carregou e tem mais de um quadro.
    func isAnimated(_ id: String) -> Bool {
        loaded[id]?.isAnimated == true
    }

    private func load(_ id: String) async {
        guard let data = try? await IosMedia.shared.emoji(session: session, id: id),
              let frames = AnimatedImages.frames(data, maxPixelSize: Self.sourcePixels) else { return }
        loaded[id] = ImageFrames(images: frames.images.map { Self.scaled($0, to: height) }, delays: frames.delays)
    }

    /// O lado maior em que os quadros são lidos (o do Android): mais pixels só gastariam memória em cada animação.
    private static let sourcePixels: CGFloat = 96

    /// A imagem no tamanho da linha: dentro de um `Text` ela entra no tamanho que tem.
    private static func scaled(_ image: UIImage, to height: CGFloat) -> UIImage {
        let ratio = image.size.height > 0 ? image.size.width / image.size.height : 1
        let size = CGSize(width: height * ratio, height: height)
        return UIGraphicsImageRenderer(size: size).image { _ in image.draw(in: CGRect(origin: .zero, size: size)) }
    }
}

/// O emoji de uma linha de texto: um `Text` que troca de quadro com o tempo quando algum emoji da linha anima e o aparelho não
/// pede "Reduzir movimento"; senão é o `Text` parado de sempre. [build] monta o texto de um instante (nil: parado).
struct AnimatedEmojiText: View {
    let animated: Bool
    let build: (Date?) -> Text
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        if animated && !reduceMotion {
            TimelineView(.animation(minimumInterval: 0.1)) { context in
                build(context.date)
            }
        } else {
            build(nil)
        }
    }
}
