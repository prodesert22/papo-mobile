import Shared
import SwiftUI
import UIKit
import UniformTypeIdentifiers

/// O campo do compositor sobre um `UITextView`: o SwiftUI do iOS 17 não informa o cursor, e as sugestões de `@` e `:`, a
/// barra de formatação e o emoji no cursor precisam dele. Também recebe imagem colada e, num teclado físico, envia com
/// Enter e quebra a linha com Shift+Enter, como o Android. As menções que vão virar menção no envio aparecem na cor de
/// destaque do tema, só na tela: o texto, o cursor e a composição do teclado ficam como estão.
///
/// O mesmo campo serve a outros textos do app (a descrição e o status do perfil, via `EmojiTextField`): sem [onSubmit] o Enter
/// do teclado físico é uma quebra de linha comum, e com [singleLine] ele só fecha o teclado.
struct ComposerTextView: UIViewRepresentable {
    let text: String
    let selection: NSRange
    let placeholder: String
    /// O texto e a seleção novos depois de digitar, com o texto de antes (para fechar `:atalho:`) e se há composição em curso.
    let onEdit: (String, NSRange, String, Bool) -> Void
    let onSelection: (NSRange) -> Void
    /// Enter no teclado físico; nil deixa o Enter inserir a quebra de linha.
    let onSubmit: (() -> Void)?
    /// Imagens coladas, já em bytes; null quando a conversa não aceita anexos (aí o colar segue o normal do sistema).
    let onPasteImages: (([(Data, UTType)]) -> Void)?
    /// Os trechos do texto que o campo pinta como menção, em UTF-16 (a contagem do `NSString`).
    var highlights: [NSRange] = []
    /// A altura do campo em linhas: cresce até [maxLines] e rola dali em diante.
    var minLines = 1
    var maxLines = 6
    /// Uma linha só: a quebra de linha não entra (o Enter fecha o teclado e o texto colado perde as quebras).
    var singleLine = false
    var identifier = "chat.composer"

    func makeCoordinator() -> Coordinator { Coordinator() }

    func makeUIView(context: Context) -> ComposerUITextView {
        let view = ComposerUITextView()
        view.delegate = context.coordinator
        view.font = UIFont.preferredFont(forTextStyle: .body)
        view.adjustsFontForContentSizeCategory = true
        view.backgroundColor = .clear
        view.textContainerInset = UIEdgeInsets(top: 8, left: 8, bottom: 8, right: 8)
        view.isScrollEnabled = true
        view.accessibilityIdentifier = identifier
        view.setContentHuggingPriority(.defaultHigh, for: .vertical)
        view.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        return view
    }

    func updateUIView(_ view: ComposerUITextView, context: Context) {
        let coordinator = context.coordinator
        coordinator.parent = self
        view.onSubmit = onSubmit
        view.onPasteImages = onPasteImages
        view.accessibilityLabel = placeholder
        view.accessibilityIdentifier = identifier
        view.placeholder = placeholder
        view.returnKeyType = singleLine ? .done : .default
        // Só o que veio de fora (envio, edição, menção escolhida) é escrito de volta; o que a pessoa digita já está nele. No
        // meio de uma composição do teclado nada se mexe: nem o texto, nem a seleção, nem os atributos.
        guard view.markedTextRange == nil else { return }
        if view.text != text {
            coordinator.updating = true
            view.text = text
            coordinator.updating = false
            view.setNeedsDisplay()
        }
        let length = (view.text as NSString).length
        let clamped = NSRange(location: min(selection.location, length), length: min(selection.length, length - min(selection.location, length)))
        if view.selectedRange != clamped {
            coordinator.updating = true
            view.selectedRange = clamped
            coordinator.updating = false
        }
        coordinator.updating = true
        view.setHighlights(highlights)
        coordinator.updating = false
    }

    func sizeThatFits(_ proposal: ProposedViewSize, uiView: ComposerUITextView, context: Context) -> CGSize? {
        let width = proposal.width ?? 240
        let fit = uiView.sizeThatFits(CGSize(width: width, height: .greatestFiniteMagnitude))
        let line = uiView.font?.lineHeight ?? 20
        let insets = uiView.textContainerInset.top + uiView.textContainerInset.bottom
        let least = line * CGFloat(max(1, minLines)) + insets
        let most = line * CGFloat(max(1, maxLines)) + insets
        return CGSize(width: width, height: min(max(fit.height, least), most))
    }

    final class Coordinator: NSObject, UITextViewDelegate {
        var parent: ComposerTextView?
        var updating = false
        private var previous = ""

        func textViewDidBeginEditing(_ textView: UITextView) {
            previous = textView.text
        }

        func textView(_ textView: UITextView, shouldChangeTextIn range: NSRange, replacementText text: String) -> Bool {
            if parent?.singleLine == true, text.rangeOfCharacter(from: .newlines) != nil {
                // Um Enter só fecha o teclado; um texto colado com quebras entra numa linha, com espaços no lugar delas.
                if text.trimmingCharacters(in: .newlines).isEmpty {
                    textView.resignFirstResponder()
                } else {
                    textView.insertText(text.components(separatedBy: .newlines).joined(separator: " "))
                }
                return false
            }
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

/// A cor das menções no campo, a mesma do Android: a de destaque do tema, com o fundo dela a 18% (o Android também põe o texto em
/// seminegrito; aqui a fonte não muda, para não sair do tamanho dinâmico do sistema). Segue o tema claro e escuro como o resto do
/// app (`Brand`): lê a paleta em uso a cada vez que o UIKit resolve a cor.
enum ComposerHighlight {
    static let color = UIColor { ComposerHighlight.accent(for: $0) }
    static let background = UIColor { ComposerHighlight.accent(for: $0).withAlphaComponent(0.18) }

    private static func accent(for traits: UITraitCollection) -> UIColor {
        let isDark = traits.userInterfaceStyle == .dark
        if let palette = isDark ? ThemeRuntime.dark : ThemeRuntime.light {
            return UIColor(rgb: UInt32(bitPattern: palette.accent))
        }
        return UIColor(rgb: isDark ? 0xFFB238 : 0x0F4C5C)
    }
}

final class ComposerUITextView: UITextView {
    var onSubmit: (() -> Void)?
    var onPasteImages: (([(Data, UTType)]) -> Void)?
    var placeholder = "" {
        didSet { if oldValue != placeholder { setNeedsDisplay() } }
    }

    /// O que já está pintado como menção e para qual texto: o campo só refaz os atributos quando um dos dois muda.
    private var appliedHighlights: [NSRange] = []
    private var appliedText: String?

    /// Pinta [ranges] como menção e o resto na cor do texto. Só muda atributos, nunca os caracteres: o texto, o cursor e o
    /// que o teclado está compondo não mexem. Com uma composição em curso espera por ela (a próxima edição chama de novo).
    func setHighlights(_ ranges: [NSRange]) {
        guard markedTextRange == nil else { return }
        let length = textStorage.length
        let valid = ranges.filter { $0.location >= 0 && $0.length > 0 && NSMaxRange($0) <= length }
        if valid.isEmpty && appliedHighlights.isEmpty { return }
        if valid == appliedHighlights && appliedText == text { return }
        appliedHighlights = valid
        appliedText = text
        // O texto novo herda os atributos do caractere antes dele: sem refazer tudo, o que se digita depois de uma menção
        // nasceria pintado como ela.
        let base = textColor ?? UIColor.label
        let whole = NSRange(location: 0, length: length)
        textStorage.beginEditing()
        textStorage.addAttribute(.foregroundColor, value: base, range: whole)
        textStorage.removeAttribute(.backgroundColor, range: whole)
        for range in valid {
            textStorage.addAttribute(.foregroundColor, value: ComposerHighlight.color, range: range)
            textStorage.addAttribute(.backgroundColor, value: ComposerHighlight.background, range: range)
        }
        textStorage.endEditing()
        typingAttributes = [.font: font ?? UIFont.preferredFont(forTextStyle: .body), .foregroundColor: base]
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
        guard onSubmit != nil else { return super.keyCommands }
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
