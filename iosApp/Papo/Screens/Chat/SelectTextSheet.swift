import Shared
import SwiftUI
import UIKit

/// A folha com o texto da mensagem para selecionar um trecho e copiar, como a `SelectTextSheet` do Android. A seleção fica numa
/// folha à parte porque, na lista, o toque longo já abre as ações da mensagem (e o `textSelection` do SwiftUI briga com ele).
/// O texto sai com o Markdown aplicado e `@nome` nas menções, e é um `UITextView` para o trecho poder ser escolhido pelas
/// alças. Um spoiler fechado aparece como a máscara "▇▇▇", e é ela que se copia: o texto dele não está na seleção. O toque
/// no spoiler o mostra, aqui e na conversa. O emoji do servidor fica como `:nome:`, o que a cópia leva.
struct SelectTextSheet: View {
    let message: Message
    let users: [String: User]
    let highlightEveryone: Bool
    let spoilers: SpoilerMemory?
    let onClose: () -> Void

    @State private var revealed: Set<Int> = []
    @State private var pendingLink: String?

    var body: some View {
        NavigationStack {
            ScrollView {
                SelectableText(
                    text: attributed(),
                    onSpoiler: { number in
                        revealed.insert(number)
                        spoilers?.reveal(message, spoiler: number)
                    },
                    onLink: { url in open(url) }
                )
                .padding(20)
                .accessibilityIdentifier("select.text")
            }
            .navigationTitle(L("msg_select"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(L("action_close"), action: onClose) }
            }
        }
        .presentationDetents([.medium, .large])
        .onAppear { revealed = spoilers?.text(message) ?? [] }
        .alert(L("link_confirm_title"), isPresented: Binding(get: { pendingLink != nil }, set: { if !$0 { pendingLink = nil } })) {
            Button(L("link_confirm_open")) {
                if let link = pendingLink, let url = URL(string: link), MessageLinks.allowed(url) {
                    UIApplication.shared.open(url)
                }
                pendingLink = nil
            }
            Button(L("action_cancel"), role: .cancel) { pendingLink = nil }
        } message: {
            Text(L("link_confirm_body") + "\n" + (pendingLink ?? ""))
        }
    }

    /// Um link de texto que esconde o destino pergunta antes; os outros abrem (só `http` e `https`, regra 6).
    private func open(_ url: URL) {
        if let destination = MessageLinks.destination(of: url) {
            pendingLink = destination
        } else if MessageLinks.allowed(url) {
            UIApplication.shared.open(url)
        }
    }

    private var bodyFont: UIFont { UIFont.preferredFont(forTextStyle: .body) }

    private var baseAttributes: [NSAttributedString.Key: Any] {
        [.font: bodyFont, .foregroundColor: UIColor.label]
    }

    /// O texto da mensagem pelos mesmos blocos e trechos do corpo da conversa.
    private func attributed() -> NSAttributedString {
        let out = NSMutableAttributedString()
        let blocks: [MarkdownBlock] = Markdown.shared.blocks(content: message.content)
        for (index, block) in blocks.enumerated() {
            if index > 0 { out.append(NSAttributedString(string: "\n")) }
            switch block {
            case let paragraph as MarkdownBlockParagraph:
                append(paragraph.spans, to: out)
            case let item as MarkdownBlockListItem:
                let indent = String(repeating: "    ", count: Int(item.level))
                out.append(NSAttributedString(string: indent + item.marker + " ", attributes: baseAttributes))
                append(item.spans, to: out)
            default:
                out.append(NSAttributedString(string: "────────", attributes: [.font: bodyFont, .foregroundColor: UIColor.secondaryLabel]))
            }
        }
        return out
    }

    private func append(_ rawSpans: [TextSpan], to out: NSMutableAttributedString) {
        let spans = highlightEveryone ? rawSpans : Markdown.shared.withoutEveryone(spans: rawSpans)
        for span in spans {
            if let spoiler = span.spoiler?.intValue, !revealed.contains(spoiler) {
                var attributes = baseAttributes
                attributes[.link] = URL(string: "papo-spoiler:\(spoiler)")
                attributes[.foregroundColor] = UIColor.secondaryLabel
                let mask = String(repeating: "▇", count: max(3, min(span.text.count, 12)))
                out.append(NSAttributedString(string: mask, attributes: attributes))
                continue
            }
            out.append(NSAttributedString(string: MessageLinks.text(of: span, users: users), attributes: attributes(for: span)))
        }
    }

    private func attributes(for span: TextSpan) -> [NSAttributedString.Key: Any] {
        var attributes = baseAttributes
        var traits: UIFontDescriptor.SymbolicTraits = []
        if span.bold || span.mentionUserId != nil || span.everyone { traits.insert(.traitBold) }
        if span.italic { traits.insert(.traitItalic) }
        if span.code {
            attributes[.font] = UIFont.monospacedSystemFont(ofSize: bodyFont.pointSize, weight: .regular)
        } else if !traits.isEmpty, let descriptor = bodyFont.fontDescriptor.withSymbolicTraits(traits) {
            attributes[.font] = UIFont(descriptor: descriptor, size: bodyFont.pointSize)
        }
        if span.strike { attributes[.strikethroughStyle] = NSUnderlineStyle.single.rawValue }
        if span.quote { attributes[.foregroundColor] = UIColor.secondaryLabel }
        if span.mentionUserId != nil || span.everyone { attributes[.foregroundColor] = UIColor(Brand.accent) }
        if let link = span.link, let url = URL(string: link), MessageLinks.allowed(url) {
            attributes[.link] = span.hidesDestination() ? (MessageLinks.confirmURL(for: link) ?? url) : url
            attributes[.foregroundColor] = UIColor(Brand.accent)
            attributes[.underlineStyle] = NSUnderlineStyle.single.rawValue
        }
        return attributes
    }
}

/// Um `UITextView` só para ler: o texto com a seleção por alças e o menu de copiar do sistema. O toque num link ou num spoiler
/// fechado volta para quem mostra, em vez de o sistema abri-lo.
struct SelectableText: UIViewRepresentable {
    let text: NSAttributedString
    let onSpoiler: (Int) -> Void
    let onLink: (URL) -> Void

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIView(context: Context) -> UITextView {
        let view = UITextView()
        view.isEditable = false
        view.isSelectable = true
        view.isScrollEnabled = false
        view.backgroundColor = .clear
        view.textContainerInset = .zero
        view.textContainer.lineFragmentPadding = 0
        view.adjustsFontForContentSizeCategory = true
        view.delegate = context.coordinator
        view.linkTextAttributes = [.foregroundColor: UIColor(Brand.accent), .underlineStyle: NSUnderlineStyle.single.rawValue]
        return view
    }

    func updateUIView(_ view: UITextView, context: Context) {
        context.coordinator.parent = self
        if !view.attributedText.isEqual(to: text) { view.attributedText = text }
    }

    func sizeThatFits(_ proposal: ProposedViewSize, uiView: UITextView, context: Context) -> CGSize? {
        let width = proposal.width ?? UIScreen.main.bounds.width
        let fitted = uiView.sizeThatFits(CGSize(width: width, height: CGFloat.greatestFiniteMagnitude))
        return CGSize(width: width, height: fitted.height)
    }

    final class Coordinator: NSObject, UITextViewDelegate {
        var parent: SelectableText

        init(_ parent: SelectableText) {
            self.parent = parent
        }

        func textView(
            _ textView: UITextView,
            shouldInteractWith URL: URL,
            in characterRange: NSRange,
            interaction: UITextItemInteraction
        ) -> Bool {
            let prefix = "papo-spoiler:"
            if URL.scheme == "papo-spoiler", let number = Int(URL.absoluteString.dropFirst(prefix.count)) {
                parent.onSpoiler(number)
            } else {
                parent.onLink(URL)
            }
            return false
        }
    }
}
