import Shared
import SwiftUI

/// Um campo de texto de uma ou várias linhas que aceita emoji como o compositor de mensagens, o `EmojiTextField` do Android: o
/// `:abc` digitado sugere emojis (do servidor e Unicode), um `:atalho:` Unicode completo vira o emoji ao digitar o segundo
/// dois-pontos, e o botão ao lado abre o seletor de emoji da conta. Escolher uma sugestão ou um emoji põe o mesmo texto que o
/// compositor põe: `:nome:` para o emoji do servidor e o próprio caractere para o Unicode. O `:nome:` fica como texto no campo
/// (o Android o desenha como imagem; aqui não).
///
/// Serve à descrição e ao status do perfil: `EmojiTextField(session: session, label: …, text: $text, counter: …)`. O limite de
/// tamanho é de quem usa o campo, que também diz o texto do contador (contado como o servidor conta) e se há erro ([isError]).
struct EmojiTextField: View {
    let session: AccountSession
    let label: String
    @Binding var text: String
    var counter: String?
    var isError = false
    var minLines = 1
    var maxLines = 4
    /// Uma linha só (o status): a quebra de linha não entra.
    var singleLine = false
    var identifier = "emoji.field"

    @State private var selection: NSRange
    @State private var choosing = false
    @StateObject private var images: EmojiImages

    init(
        session: AccountSession,
        label: String,
        text: Binding<String>,
        counter: String? = nil,
        isError: Bool = false,
        minLines: Int = 1,
        maxLines: Int = 4,
        singleLine: Bool = false,
        identifier: String = "emoji.field"
    ) {
        self.session = session
        self.label = label
        _text = text
        self.counter = counter
        self.isError = isError
        self.minLines = minLines
        self.maxLines = maxLines
        self.singleLine = singleLine
        self.identifier = identifier
        // O cursor começa no fim do texto que o campo já traz.
        _selection = State(initialValue: NSRange(location: (text.wrappedValue as NSString).length, length: 0))
        _images = StateObject(wrappedValue: EmojiImages(session: session))
    }

    var body: some View {
        let suggestions = EmojiFieldAssist.shared.suggestions(
            session: session,
            text: text,
            selectionStart: Int32(selection.location),
            selectionEnd: Int32(selection.location + selection.length)
        )
        VStack(alignment: .leading, spacing: 4) {
            if !suggestions.isEmpty {
                SuggestionList(
                    session: session,
                    suggestions: ComposerSuggestions(users: [], everyone: false, emojis: suggestions),
                    emojis: images,
                    onUser: { _ in },
                    onEmoji: { pick($0) }
                )
            }
            HStack(alignment: .bottom, spacing: 8) {
                ComposerTextView(
                    text: text,
                    selection: selection,
                    placeholder: label,
                    onEdit: { new, range, previous, composing in edited(new, range, previous, composing) },
                    onSelection: { selection = $0 },
                    onSubmit: nil,
                    onPasteImages: nil,
                    minLines: minLines,
                    maxLines: maxLines,
                    singleLine: singleLine,
                    identifier: identifier
                )
                .background(Brand.surfaceVariant, in: RoundedRectangle(cornerRadius: 12))
                .overlay(RoundedRectangle(cornerRadius: 12).stroke(isError ? Brand.error : Color.clear, lineWidth: 1))
                Button { choosing = true } label: {
                    Image(systemName: "face.smiling").font(.title3)
                }
                .accessibilityLabel(L("chat_emoji"))
            }
            if let counter {
                Text(counter)
                    .font(.caption)
                    .foregroundStyle(isError ? Brand.error : Brand.muted)
                    .frame(maxWidth: .infinity, alignment: .trailing)
            }
        }
        // Abrir o campo relê a lista de emojis do servidor se ela estiver velha (a carga é espaçada).
        .task { session.emojis.start(force: false) }
        .sheet(isPresented: $choosing) {
            EmojiChooser(session: session, onPick: { choice in
                insert(choice)
                choosing = false
            }, onClose: { choosing = false })
        }
    }

    /// A pessoa digitou: o texto sobe, e um `:atalho:` fechado vira o emoji (fora de uma composição do teclado).
    private func edited(_ new: String, _ range: NSRange, _ previous: String, _ composing: Bool) {
        text = new
        selection = range
        guard !composing,
              let edit = EmojiFieldAssist.shared.closeShortcode(
                  session: session,
                  previous: previous,
                  text: new,
                  selectionStart: Int32(range.location),
                  selectionEnd: Int32(range.location + range.length),
                  composing: false
              ) else { return }
        apply(edit)
    }

    private func pick(_ suggestion: EmojiSuggestion) {
        guard let edit = EmojiFieldAssist.shared.pick(text: text, cursor: Int32(selection.location), suggestion: suggestion) else { return }
        apply(edit)
    }

    private func apply(_ edit: ComposerEdit) {
        text = edit.text
        selection = NSRange(location: Int(edit.selectionStart), length: Int(edit.selectionEnd - edit.selectionStart))
    }

    /// Põe o emoji no cursor, no lugar do que estiver selecionado: o Unicode, ou `:nome:` do servidor.
    private func insert(_ choice: EmojiChoice) {
        let piece: String
        switch choice {
        case let .unicode(char): piece = char
        case let .server(_, name): piece = ":\(name):"
        }
        let current = text as NSString
        let location = min(selection.location, current.length)
        let range = NSRange(location: location, length: min(selection.length, current.length - location))
        text = current.replacingCharacters(in: range, with: piece)
        selection = NSRange(location: location + (piece as NSString).length, length: 0)
    }
}
