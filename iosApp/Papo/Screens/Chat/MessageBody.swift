import Shared
import SwiftUI

/// O texto de uma mensagem, a partir dos blocos que o `Markdown` comum devolve (o mesmo leitor do Compose). Tudo vira texto:
/// nada do conteúdo é interpretado como marcação que roda ou navega sozinha (AGENTS.md, regra 6), e um link só abre com
/// `http` ou `https`. Os `:nome:` que o servidor tem viram a imagem do emoji, como no Compose (`EmojiText.split`).
struct MessageBody: View {
    let content: String
    let users: [String: User]
    let emojiNames: [String: String]
    @ObservedObject var emojis: EmojiImages
    /// Os spoilers desta mensagem que a pessoa já abriu.
    @Binding var revealed: Set<Int>

    var body: some View {
        let blocks: [MarkdownBlock] = Markdown.shared.blocks(content: content)
        // Só emojis (até o limite do Android): saem em tamanho grande.
        let jumbo = IosEmojiCatalog.shared.isEmojiOnly(content: content, idByName: emojiNames)
        VStack(alignment: .leading, spacing: 4) {
            ForEach(Array(blocks.enumerated()), id: \.offset) { _, block in
                switch block {
                case let paragraph as MarkdownBlockParagraph:
                    line(paragraph.spans).font(jumbo ? .system(size: 40) : .body)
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
        MessageLinks.text(spans, users: users, revealed: revealed, emojiNames: emojiNames, emojis: emojis)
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

    /// Uma linha da mensagem como um `Text` só (o que deixa a imagem do emoji no meio do texto e a seleção inteira).
    @MainActor
    static func text(
        _ spans: [TextSpan],
        users: [String: User],
        revealed: Set<Int>,
        emojiNames: [String: String],
        emojis: EmojiImages
    ) -> Text {
        var out = Text(verbatim: "")
        for span in spans {
            if let spoiler = span.spoiler?.intValue, !revealed.contains(spoiler) {
                // Fechado: o texto não aparece (nem para o leitor de tela) até o toque.
                var mask = AttributedString(String(repeating: "▇", count: max(3, min(span.text.count, 12))))
                mask.foregroundColor = Brand.muted
                out = out + Text(mask)
                continue
            }
            let text = self.text(of: span, users: users)
            // Em código, link e menção o `:nome:` fica como foi escrito (a mesma regra do Compose).
            if span.code || span.link != nil || span.mentionUserId != nil || emojiNames.isEmpty || !text.contains(":") {
                out = out + Text(styled(text, span))
                continue
            }
            for piece in EmojiText.shared.split(text: text, idByName: emojiNames) {
                if let custom = piece as? EmojiPieceCustom {
                    if let image = emojis.image(custom.id) {
                        out = out + Text(Image(uiImage: image)).baselineOffset(-4)
                    } else {
                        out = out + Text(styled(":\(custom.name):", span))
                    }
                } else if let plain = piece as? EmojiPiecePlain {
                    out = out + Text(styled(plain.text, span))
                }
            }
        }
        return out
    }

    /// O trecho com o estilo do Markdown dele.
    private static func styled(_ text: String, _ span: TextSpan) -> AttributedString {
        var piece = AttributedString(text)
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
        return piece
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
