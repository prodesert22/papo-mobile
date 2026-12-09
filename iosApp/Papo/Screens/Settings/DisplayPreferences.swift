import Combine
import Shared
import SwiftUI

/// A fonte de verdade das preferências de exibição de uma conta (tamanho do texto, espaço entre as mensagens, hora e foto de quem
/// escreveu), as que o servidor guarda e "Preferências da conta" muda. Observável: acompanha a mudança feita ali (e a que outro
/// cliente Papo fez no servidor) sem reabrir a conversa. Os valores são os do Android (`messageDisplayOf`), em pontos, no
/// `MessageMetrics` que as linhas da conversa leem do ambiente (`\.messageMetrics`).
///
/// Uso: `@StateObject private var display = DisplayPreferences(session: session)` e `display.metrics`; ou, mais curto, o
/// `.chatAppearance(graph:session:)` abaixo, que também traz o fundo da conversa.
@MainActor
final class DisplayPreferences: ObservableObject {
    private let source: FlowValue<MessageMetrics>
    private var watching: AnyCancellable?

    /// O que vale agora na conta; o padrão do Android até a primeira leitura do servidor.
    var metrics: MessageMetrics { source.value }

    init(session: AccountSession) {
        source = FlowValue(IosAccountPreferences.shared.config(session: session)) { value in
            guard let config = value as? UserConfig else { return MessageMetrics() }
            return MessageMetrics(IosAccountPreferences.shared.display(config: config))
        }
        watching = source.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() }
    }
}

extension View {
    /// Põe no ambiente da conversa o que muda o aspecto dela, vindo da conta: as medidas das mensagens (`\.messageMetrics`, das
    /// preferências de exibição) e a imagem de fundo (`\.chatBackdrop`, a da conta ou, sem ela, a do app), como o `ChatScreen` do
    /// Android. Uma vez, acima da lista de mensagens:
    /// `ChatMessages(...).chatAppearance(graph: graph, session: session)`.
    func chatAppearance(graph: AppGraph, session: AccountSession) -> some View {
        modifier(ChatAppearanceModifier(graph: graph, session: session))
    }
}

private struct ChatAppearanceModifier: ViewModifier {
    @StateObject private var display: DisplayPreferences
    @StateObject private var backdrop: BackdropModel

    init(graph: AppGraph, session: AccountSession) {
        _display = StateObject(wrappedValue: DisplayPreferences(session: session))
        _backdrop = StateObject(wrappedValue: BackdropModel(graph: graph, session: session))
    }

    func body(content: Content) -> some View {
        content
            .environment(\.messageMetrics, display.metrics)
            .environment(\.chatBackdrop, backdrop.image.map { ChatBackdropImage(image: $0, dim: backdrop.dim) })
    }
}
