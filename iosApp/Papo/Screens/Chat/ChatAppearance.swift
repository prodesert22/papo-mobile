import Shared
import SwiftUI
import UIKit

// O que muda o aspecto da conversa, cada coisa num lugar só, para os pacotes que o preenchem (a imagem de fundo e as
// preferências de exibição que o servidor guarda da conta) o fazerem pelo ambiente, acima da conversa, sem tocar nas linhas.

/// As medidas das mensagens: o tamanho do texto, o espaço entre elas, e se mostram hora e foto. Os padrões são os do Android
/// (`MessageDisplay`). Quem lê as preferências da conta põe o valor no ambiente: `.environment(\.messageMetrics, MessageMetrics(values))`,
/// com `values` de `IosMessageDisplay.shared.of(config:)`, que aplica a mesma regra do Android.
struct MessageMetrics: Equatable {
    /// Multiplica o tamanho do texto da mensagem.
    var textScale: CGFloat = 1
    /// O espaço acima da primeira mensagem de um grupo, e acima das seguintes.
    var groupTop: CGFloat = 8
    var followTop: CGFloat = 1
    var showTimestamps = true
    var showAvatars = true

    init() {}

    init(_ values: MessageDisplayValues) {
        textScale = CGFloat(values.textScale)
        groupTop = CGFloat(values.groupTop)
        followTop = CGFloat(values.followTop)
        showTimestamps = values.showTimestamps
        showAvatars = values.showAvatars
    }

    /// A fonte do corpo da mensagem: a do sistema (que acompanha o tamanho de texto do aparelho) quando a escala é 1.
    var bodyFont: Font {
        textScale == 1 ? .body : .system(size: UIFont.preferredFont(forTextStyle: .body).pointSize * textScale)
    }
}

/// A imagem de fundo da conversa, já decodificada, com [dim] (0 a 1) de escurecimento: a cor de fundo do tema por cima, que no
/// escuro escurece a foto e no claro a clareia, para o texto continuar legível (o mesmo que o `ChatBackdrop` do Android).
struct ChatBackdropImage {
    let image: UIImage
    let dim: Double
}

private struct MessageMetricsKey: EnvironmentKey {
    static let defaultValue = MessageMetrics()
}

private struct ChatBackdropKey: EnvironmentKey {
    static let defaultValue: ChatBackdropImage? = nil
}

extension EnvironmentValues {
    var messageMetrics: MessageMetrics {
        get { self[MessageMetricsKey.self] }
        set { self[MessageMetricsKey.self] = newValue }
    }

    /// A imagem de fundo desta conversa; nil, o fundo do tema.
    var chatBackdrop: ChatBackdropImage? {
        get { self[ChatBackdropKey.self] }
        set { self[ChatBackdropKey.self] = newValue }
    }
}

/// O fundo da conversa: o do tema, ou a imagem escolhida recortada para cobrir a área, atrás de tudo. As mensagens não pintam
/// fundo próprio.
struct ChatBackdropView: View {
    @Environment(\.chatBackdrop) private var backdrop

    var body: some View {
        Brand.background
            .overlay {
                if let backdrop {
                    GeometryReader { proxy in
                        ZStack {
                            Image(uiImage: backdrop.image)
                                .resizable()
                                .scaledToFill()
                                .frame(width: proxy.size.width, height: proxy.size.height)
                                .clipped()
                            Brand.background.opacity(backdrop.dim)
                        }
                    }
                }
            }
            .ignoresSafeArea()
            .accessibilityHidden(true)
    }
}
