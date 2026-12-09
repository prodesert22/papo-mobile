import Shared
import SwiftUI

/// O texto de uma mensagem, a partir dos blocos que o `Markdown` comum devolve (o mesmo leitor do Compose). Tudo vira texto:
/// nada do conteúdo é interpretado como marcação que roda ou navega sozinha (AGENTS.md, regra 6), e um link só abre com
/// `http` ou `https`. Os `:nome:` que o servidor tem viram a imagem do emoji (animada, se ele é), como no Compose
/// (`EmojiText.split`). Um link cujo texto esconde o destino (`[banco](https://outro.example)`) não abre sozinho: o toque
/// mostra o endereço inteiro e pergunta, como no Android.
struct MessageBody: View {
    let content: String
    let users: [String: User]
    let emojiNames: [String: String]
    @ObservedObject var emojis: EmojiImages
    /// Os spoilers desta mensagem que a pessoa já abriu.
    @Binding var revealed: Set<Int>
    /// O `@everyone` só sai em destaque quando o autor pode usá-lo; senão é texto comum, como no Android.
    var highlightEveryone = false
    /// Avisa que o toque abriu o spoiler de número [n], para quem guarda o que já foi aberto (a lista não os esconde de novo).
    var onReveal: (Int) -> Void = { _ in }

    @State private var pendingLink: String?
    @Environment(\.messageMetrics) private var metrics

    var body: some View {
        let blocks: [MarkdownBlock] = Markdown.shared.blocks(content: content)
        // Só emojis (até o limite do Android): saem em tamanho grande.
        let jumbo = IosEmojiCatalog.shared.isEmojiOnly(content: content, idByName: emojiNames)
        VStack(alignment: .leading, spacing: 4) {
            ForEach(Array(blocks.enumerated()), id: \.offset) { _, block in
                switch block {
                case let paragraph as MarkdownBlockParagraph:
                    line(paragraph.spans).font(jumbo ? .system(size: 40 * metrics.textScale) : metrics.bodyFont)
                case let item as MarkdownBlockListItem:
                    HStack(alignment: .firstTextBaseline, spacing: 6) {
                        Text(item.marker)
                        line(item.spans)
                    }
                    .font(metrics.bodyFont)
                    .padding(.leading, CGFloat(item.level) * 16)
                default:
                    Divider()
                }
            }
        }
        .environment(\.openURL, OpenURLAction { url in
            if let destination = MessageLinks.destination(of: url) {
                pendingLink = destination
                return .handled
            }
            return MessageLinks.allowed(url) ? .systemAction : .discarded
        })
        .alert(L("link_confirm_title"), isPresented: Binding(get: { pendingLink != nil }, set: { if !$0 { pendingLink = nil } })) {
            Button(L("link_confirm_open")) {
                if let link = pendingLink, let url = URL(string: link), MessageLinks.allowed(url) {
                    UIApplication.shared.open(url)
                }
                pendingLink = nil
            }
            Button(L("action_cancel"), role: .cancel) { pendingLink = nil }
        } message: {
            // O endereço inteiro, em quantas linhas precisar: é o que o texto do link não mostrava.
            Text(L("link_confirm_body") + "\n" + (pendingLink ?? ""))
        }
    }

    @ViewBuilder
    private func line(_ rawSpans: [TextSpan]) -> some View {
        let spans = highlightEveryone ? rawSpans : Markdown.shared.withoutEveryone(spans: rawSpans)
        let hidden = spans.compactMap { $0.spoiler?.intValue }.filter { !revealed.contains($0) }
        let segments = MessageLinks.segments(spans, users: users, revealed: revealed, emojiNames: emojiNames)
        AnimatedEmojiText(animated: MessageLinks.animates(segments, emojis: emojis)) { date in
            MessageLinks.render(segments, emojis: emojis, at: date)
        }
        .onTapGesture {
            // Um toque abre os spoilers fechados da linha; com todos abertos o toque segue para os links.
            if !hidden.isEmpty {
                revealed.formUnion(hidden)
                for id in hidden { onReveal(id) }
            }
        }
    }
}

/// Um pedaço de uma linha de texto: o texto com o estilo dele, ou o emoji do servidor (e o `:nome:` que fica enquanto a
/// imagem não chega).
enum LineSegment {
    case styled(AttributedString)
    case emoji(id: String, fallback: AttributedString)
}

enum MessageLinks {
    /// Só endereços web abrem a partir de uma mensagem.
    static func allowed(_ url: URL) -> Bool {
        guard let scheme = url.scheme?.lowercased() else { return false }
        return scheme == "http" || scheme == "https"
    }

    /// O endereço de um link que o texto esconde vai dentro de um endereço do app (`papo-confirm://link/<destino>`), que o
    /// `OpenURLAction` do corpo reconhece e responde com a pergunta, em vez de abrir. Nunca chega ao sistema.
    private static let confirmPrefix = "papo-confirm://link/"

    static func confirmURL(for destination: String) -> URL? {
        guard let encoded = destination.addingPercentEncoding(withAllowedCharacters: .alphanumerics) else { return nil }
        return URL(string: confirmPrefix + encoded)
    }

    /// O destino que um endereço de [confirmURL(for:)] carrega; nil para qualquer outro endereço.
    static func destination(of url: URL) -> String? {
        let text = url.absoluteString
        guard text.hasPrefix(confirmPrefix) else { return nil }
        return String(text.dropFirst(confirmPrefix.count)).removingPercentEncoding
    }

    /// Os destinos dos links de [content] que a pessoa vê (os de spoiler fechado não entram), inteiros, na ordem e sem repetir:
    /// o que "Links" do menu da mensagem mostra, já que o texto do link pode dar outro nome a ele.
    static func destinations(in content: String, revealed: Set<Int>) -> [String] {
        let shown = Set(revealed.map { KotlinInt(int: Int32($0)) })
        return Markdown.shared.linksIn(content: content, revealed: shown).compactMap { (link: String) -> String? in
            guard let url = URL(string: link), allowed(url) else { return nil }
            return link
        }
    }

    /// Uma linha da mensagem em pedaços: o texto com o estilo do Markdown, o spoiler fechado como a máscara e o emoji do servidor
    /// à parte, para ficar no meio do texto como imagem (e animar).
    static func segments(
        _ spans: [TextSpan],
        users: [String: User],
        revealed: Set<Int>,
        emojiNames: [String: String]
    ) -> [LineSegment] {
        var out: [LineSegment] = []
        for span in spans {
            if let spoiler = span.spoiler?.intValue, !revealed.contains(spoiler) {
                // Fechado: o texto não aparece (nem para o leitor de tela) até o toque.
                var mask = AttributedString(String(repeating: "▇", count: max(3, min(span.text.count, 12))))
                mask.foregroundColor = Brand.muted
                out.append(.styled(mask))
                continue
            }
            let text = self.text(of: span, users: users)
            // Em código, link e menção o `:nome:` fica como foi escrito (a mesma regra do Compose).
            if span.code || span.link != nil || span.mentionUserId != nil || emojiNames.isEmpty || !text.contains(":") {
                out.append(.styled(styled(text, span)))
                continue
            }
            for piece in EmojiText.shared.split(text: text, idByName: emojiNames) {
                if let custom = piece as? EmojiPieceCustom {
                    out.append(.emoji(id: custom.id, fallback: styled(":\(custom.name):", span)))
                } else if let plain = piece as? EmojiPiecePlain {
                    out.append(.styled(styled(plain.text, span)))
                }
            }
        }
        return out
    }

    /// Algum emoji da linha anima (já carregou e tem mais de um quadro).
    @MainActor
    static func animates(_ segments: [LineSegment], emojis: EmojiImages) -> Bool {
        for segment in segments {
            if case let .emoji(id, _) = segment, emojis.isAnimated(id) { return true }
        }
        return false
    }

    /// A linha como um `Text` só (o que deixa a imagem do emoji no meio do texto e a seleção inteira), no instante [date] da
    /// animação; sem data, os emojis ficam no primeiro quadro.
    @MainActor
    static func render(_ segments: [LineSegment], emojis: EmojiImages, at date: Date?) -> Text {
        var out = Text(verbatim: "")
        for segment in segments {
            switch segment {
            case let .styled(text):
                out = out + Text(text)
            case let .emoji(id, fallback):
                if let image = emojis.frame(id, at: date) {
                    out = out + Text(Image(uiImage: image)).baselineOffset(-4)
                } else {
                    out = out + Text(fallback)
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
            // O texto que esconde o destino leva ao aviso, não ao navegador.
            piece.link = span.hidesDestination() ? (confirmURL(for: link) ?? url) : url
            piece.foregroundColor = Brand.accent
            piece.underlineStyle = .single
        }
        return piece
    }

    /// Como o `spanText` do Compose: a menção vira `@nome` e a citação ganha a barra.
    static func text(of span: TextSpan, users: [String: User]) -> String {
        if let id = span.mentionUserId {
            return "@" + (users[id]?.displayName ?? L("notif_system_unknown_user"))
        }
        if span.quote && !span.everyone { return "▎ " + span.text }
        return span.text
    }
}
