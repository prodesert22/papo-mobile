import Shared
import SwiftUI

/// A prévia de uma linha de uma mensagem (a respondida, a fixada, o resultado de uma busca, a última de uma conversa), pela
/// mesma função do Android (`previewPieces`): sem Markdown, o spoiler vira "▇▇▇" e não mostra o que esconde, a menção vira
/// `@nome` e o emoji do servidor que o catálogo tem sai como imagem parada, no tamanho do texto. [prefix] vem antes, como está
/// ("Fulano: "); [fallback] a substitui quando a mensagem não tem texto (o nome do primeiro anexo: `PreviewLine.fallbackName(of:)`).
/// Uma linha só por padrão, com reticências no fim; [lineLimit] nil deixa quantas couberem.
///
/// É a prévia que as outras telas (busca, caixa de entrada, conversas) devem usar no lugar de imprimir `message.content`.
struct PreviewLine: View {
    let content: String
    let users: [String: User]
    let emojiNames: [String: String]
    @ObservedObject var emojis: EmojiImages
    var prefix = ""
    var fallback = ""
    var lineLimit: Int? = 1

    var body: some View {
        text
            .lineLimit(lineLimit)
            .truncationMode(.tail)
    }

    /// O nome do primeiro anexo de [message], ou a máscara se ele é spoiler: o que uma mensagem sem texto mostra na prévia.
    static func fallbackName(of message: Message) -> String {
        IosPreview.shared.fallback(message: message)
    }

    private var text: Text {
        let pieces = IosPreview.shared.pieces(
            content: content,
            idByName: emojiNames,
            users: users,
            unknownUser: L("notif_system_unknown_user"),
            prefix: prefix,
            fallback: fallback
        )
        var out = Text(verbatim: "")
        for piece in pieces {
            if let custom = piece as? EmojiPieceCustom {
                if let image = emojis.image(custom.id) {
                    out = out + Text(Image(uiImage: image)).baselineOffset(-4)
                } else {
                    out = out + Text(verbatim: ":\(custom.name):")
                }
            } else if let plain = piece as? EmojiPiecePlain {
                out = out + Text(verbatim: plain.text)
            }
        }
        return out
    }
}

/// Um texto simples (a descrição de um canal, uma frase de status) com os `:nome:` dos emojis do servidor como imagem, no tamanho
/// do texto. Nada além disso: sem Markdown, menção nem link, e o que não é emoji do servidor aparece como foi escrito (os emojis
/// Unicode já são texto), como o `EmojiPlainText` do Android.
struct PlainEmojiText: View {
    let text: String
    let emojiNames: [String: String]
    @ObservedObject var emojis: EmojiImages

    var body: some View {
        if emojiNames.isEmpty || !text.contains(":") {
            Text(verbatim: text)
        } else {
            built
        }
    }

    private var built: Text {
        var out = Text(verbatim: "")
        for piece in EmojiText.shared.split(text: text, idByName: emojiNames) {
            if let custom = piece as? EmojiPieceCustom {
                if let image = emojis.image(custom.id) {
                    out = out + Text(Image(uiImage: image)).baselineOffset(-4)
                } else {
                    out = out + Text(verbatim: ":\(custom.name):")
                }
            } else if let plain = piece as? EmojiPiecePlain {
                out = out + Text(verbatim: plain.text)
            }
        }
        return out
    }
}
