import Shared
import SwiftUI

/// O texto de uma mensagem, a partir dos blocos que o `Markdown` comum devolve (o mesmo leitor do Compose). Tudo vira texto:
/// nada do conteúdo é interpretado como marcação que roda ou navega sozinha (AGENTS.md, regra 6), e um link só abre com
/// `http` ou `https`.
struct MessageBody: View {
    let content: String
    let users: [String: User]
    /// Os spoilers desta mensagem que a pessoa já abriu.
    @Binding var revealed: Set<Int>

    var body: some View {
        let blocks: [MarkdownBlock] = Markdown.shared.blocks(content: content)
        VStack(alignment: .leading, spacing: 4) {
            ForEach(Array(blocks.enumerated()), id: \.offset) { _, block in
                switch block {
                case let paragraph as MarkdownBlockParagraph:
                    line(paragraph.spans)
                case let item as MarkdownBlockListItem:
                    HStack(alignment: .firstTextBaseline, spacing: 6) {
                        Text(item.marker)
                        line(item.spans)
                    }
                    .padding(.leading, CGFloat(item.level) * 16)
                default:
                    Divider()
                }
            }
        }
        .environment(\.openURL, OpenURLAction { url in
            MessageLinks.allowed(url) ? .systemAction : .discarded
        })
    }

    @ViewBuilder
    private func line(_ spans: [TextSpan]) -> some View {
        let hidden = spans.compactMap { $0.spoiler?.intValue }.filter { !revealed.contains($0) }
        Text(MessageLinks.attributed(spans, users: users, revealed: revealed))
            .textSelection(.enabled)
            .onTapGesture {
                // Um toque abre os spoilers fechados da linha; com todos abertos o toque segue para os links.
                if !hidden.isEmpty { revealed.formUnion(hidden) }
            }
    }
}

enum MessageLinks {
    /// Só endereços web abrem a partir de uma mensagem.
    static func allowed(_ url: URL) -> Bool {
        guard let scheme = url.scheme?.lowercased() else { return false }
        return scheme == "http" || scheme == "https"
    }

    static func attributed(_ spans: [TextSpan], users: [String: User], revealed: Set<Int>) -> AttributedString {
        var out = AttributedString()
        for span in spans {
            var piece = AttributedString(text(of: span, users: users))
            if let spoiler = span.spoiler?.intValue, !revealed.contains(spoiler) {
                // Fechado: o texto não aparece (nem para o leitor de tela) até o toque.
                piece = AttributedString(String(repeating: "▇", count: max(3, min(piece.characters.count, 12))))
                piece.foregroundColor = Brand.muted
                out += piece
                continue
            }
            var intents: InlinePresentationIntent = []
            if span.bold || span.mentionUserId != nil || span.everyone { intents.insert(.stronglyEmphasized) }
            if span.italic { intents.insert(.emphasized) }
            if span.strike { intents.insert(.strikethrough) }
            if span.code { intents.insert(.code) }
            if !intents.isEmpty { piece.inlinePresentationIntent = intents }
            if span.quote { piece.foregroundColor = Brand.muted }
            if span.mentionUserId != nil || span.everyone { piece.foregroundColor = Brand.accent }
            if let link = span.link, let url = URL(string: link), allowed(url) {
                piece.link = url
                piece.foregroundColor = Brand.accent
                piece.underlineStyle = .single
            }
            out += piece
        }
        return out
    }

    /// Como o `spanText` do Compose: a menção vira `@nome` e a citação ganha a barra.
    private static func text(of span: TextSpan, users: [String: User]) -> String {
        if let id = span.mentionUserId {
            return "@" + (users[id]?.displayName ?? L("notif_system_unknown_user"))
        }
        if span.quote && !span.everyone { return "▎ " + span.text }
        return span.text
    }
}
