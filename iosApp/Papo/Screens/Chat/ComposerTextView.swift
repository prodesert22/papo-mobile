import SwiftUI
import UIKit
import UniformTypeIdentifiers

/// O campo do compositor sobre um `UITextView`: o SwiftUI do iOS 17 não informa o cursor, e as sugestões de `@` e `:`, a
/// barra de formatação e o emoji no cursor precisam dele. Também recebe imagem colada e, num teclado físico, envia com
/// Enter e quebra a linha com Shift+Enter, como o Android.
struct ComposerTextView: UIViewRepresentable {
    let text: String
    let selection: NSRange
    let placeholder: String
    /// O texto e a seleção novos depois de digitar, com o texto de antes (para fechar `:atalho:`) e se há composição em curso.
    let onEdit: (String, NSRange, String, Bool) -> Void
    let onSelection: (NSRange) -> Void
    let onSubmit: () -> Void
    /// Imagens coladas, já em bytes; null quando a conversa não aceita anexos (aí o colar segue o normal do sistema).
    let onPasteImages: (([(Data, UTType)]) -> Void)?

    func makeCoordinator() -> Coordinator { Coordinator() }

    func makeUIView(context: Context) -> ComposerUITextView {
        let view = ComposerUITextView()
        view.delegate = context.coordinator
        view.font = UIFont.preferredFont(forTextStyle: .body)
        view.adjustsFontForContentSizeCategory = true
        view.backgroundColor = .clear
        view.textContainerInset = UIEdgeInsets(top: 8, left: 8, bottom: 8, right: 8)
        view.isScrollEnabled = true
        view.accessibilityIdentifier = "chat.composer"
        view.setContentHuggingPriority(.defaultHigh, for: .vertical)
        view.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        return view
    }

    func updateUIView(_ view: ComposerUITextView, context: Context) {
        context.coordinator.parent = self
        view.onSubmit = onSubmit
        view.onPasteImages = onPasteImages
        view.accessibilityLabel = placeholder
        view.placeholder = placeholder
        // Só o que veio de fora (envio, edição, menção escolhida) é escrito de volta; o que a pessoa digita já está nele.
        guard view.markedTextRange == nil else { return }
        if view.text != text {
            context.coordinator.updating = true
            view.text = text
            context.coordinator.updating = false
            view.setNeedsDisplay()
        }
        let length = (view.text as NSString).length
        let clamped = NSRange(location: min(selection.location, length), length: min(selection.length, length - min(selection.location, length)))
        if view.selectedRange != clamped {
            context.coordinator.updating = true
            view.selectedRange = clamped
            context.coordinator.updating = false
        }
    }

    func sizeThatFits(_ proposal: ProposedViewSize, uiView: ComposerUITextView, context: Context) -> CGSize? {
        let width = proposal.width ?? 240
        let fit = uiView.sizeThatFits(CGSize(width: width, height: .greatestFiniteMagnitude))
        let line = uiView.font?.lineHeight ?? 20
        let insets = uiView.textContainerInset.top + uiView.textContainerInset.bottom
        return CGSize(width: width, height: min(max(fit.height, line + insets), line * 6 + insets))
    }

    final class Coordinator: NSObject, UITextViewDelegate {
        var parent: ComposerTextView?
        var updating = false
        private var previous = ""

        func textViewDidBeginEditing(_ textView: UITextView) {
            previous = textView.text
        }

        func textView(_ textView: UITextView, shouldChangeTextIn range: NSRange, replacementText text: String) -> Bool {
            previous = textView.text
            return true
        }

        func textViewDidChange(_ textView: UITextView) {
            guard !updating else { return }
            textView.setNeedsDisplay()
            parent?.onEdit(textView.text, textView.selectedRange, previous, textView.markedTextRange != nil)
            previous = textView.text
        }

        func textViewDidChangeSelection(_ textView: UITextView) {
            guard !updating else { return }
            parent?.onSelection(textView.selectedRange)
        }
    }
}

final class ComposerUITextView: UITextView {
    var onSubmit: (() -> Void)?
    var onPasteImages: (([(Data, UTType)]) -> Void)?
    var placeholder = "" {
        didSet { if oldValue != placeholder { setNeedsDisplay() } }
    }

    override func draw(_ rect: CGRect) {
        super.draw(rect)
        guard text.isEmpty, !placeholder.isEmpty else { return }
        let origin = CGPoint(x: textContainerInset.left + textContainer.lineFragmentPadding, y: textContainerInset.top)
        (placeholder as NSString).draw(
            at: origin,
            withAttributes: [.font: font ?? UIFont.preferredFont(forTextStyle: .body), .foregroundColor: UIColor.placeholderText]
        )
    }

    override var keyCommands: [UIKeyCommand]? {
        let send = UIKeyCommand(input: "\r", modifierFlags: [], action: #selector(submitFromKeyboard))
        send.wantsPriorityOverSystemBehavior = true
        let newline = UIKeyCommand(input: "\r", modifierFlags: .shift, action: #selector(newlineFromKeyboard))
        newline.wantsPriorityOverSystemBehavior = true
        return [send, newline]
    }

    @objc private func submitFromKeyboard() {
        onSubmit?()
    }

    @objc private func newlineFromKeyboard() {
        insertText("\n")
    }

    override func canPerformAction(_ action: Selector, withSender sender: Any?) -> Bool {
        if action == #selector(paste(_:)), onPasteImages != nil, UIPasteboard.general.hasImages { return true }
        return super.canPerformAction(action, withSender: sender)
    }

    override func paste(_ sender: Any?) {
        let board = UIPasteboard.general
        guard let onPasteImages, board.hasImages else {
            super.paste(sender)
            return
        }
        // O original quando o app de origem o deu (um GIF continua animado); senão a imagem redesenhada em PNG.
        var images: [(Data, UTType)] = []
        for (index, item) in board.items.enumerated() {
            if let gif = item[UTType.gif.identifier] as? Data {
                images.append((gif, .gif))
            } else if let jpeg = item[UTType.jpeg.identifier] as? Data {
                images.append((jpeg, .jpeg))
            } else if let png = item[UTType.png.identifier] as? Data {
                images.append((png, .png))
            } else if let image = board.images?[safe: index], let png = image.pngData() {
                images.append((png, .png))
            }
        }
        if images.isEmpty, let png = board.image?.pngData() { images.append((png, .png)) }
        if images.isEmpty {
            super.paste(sender)
        } else {
            onPasteImages(images)
        }
    }
}

extension Array {
    subscript(safe index: Int) -> Element? { indices.contains(index) ? self[index] : nil }
}
