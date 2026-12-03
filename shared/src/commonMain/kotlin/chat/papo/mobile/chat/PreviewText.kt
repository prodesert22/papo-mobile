package chat.papo.mobile.chat

/**
 * O texto de uma prévia de uma linha de uma mensagem (a respondida, a última de uma conversa) em trechos: o que é
 * texto comum e os emojis do servidor, que a tela desenha como imagem. Sem Markdown: o que está escrito aparece como
 * foi escrito, só com as menções trocadas por `@nome`. Um `:nome:` que o servidor não tem fica como texto, e os emojis
 * Unicode já são texto.
 *
 * Um `@nome` de menção nunca vira emoji, mesmo que o nome tenha `:x:` dentro, como no corpo da mensagem. [prefix] vem
 * antes, como está ("Fulano: "). [content] em branco mostra [fallback] no lugar (o nome do arquivo de uma mensagem só
 * com anexo). Trechos de texto vizinhos saem juntos num só. Um spoiler vira [Markdown.SPOILER_MASK]: a prévia não mostra o que ele esconde.
 * [cut] diz que [content] é um texto que o servidor corta em 512 caracteres (a linha da caixa de notificações): um `||` sem par
 * esconde até o fim, porque o do fim pode ter ficado de fora.
 */
fun previewPieces(
    content: String,
    idByName: Map<String, String>,
    nameOf: (String) -> String?,
    prefix: String = "",
    fallback: String = "",
    cut: Boolean = false,
): List<EmojiPiece> {
    val out = ArrayList<EmojiPiece>()
    val shown = Markdown.maskSpoilers(content, cut = cut)

    fun text(value: String) {
        if (value.isEmpty()) return
        val last = out.lastOrNull()
        if (last is EmojiPiece.Plain) out[out.lastIndex] = EmojiPiece.Plain(last.text + value) else out += EmojiPiece.Plain(value)
    }

    fun plain(run: String) {
        for (piece in EmojiText.split(run, idByName)) {
            when (piece) {
                is EmojiPiece.Plain -> text(piece.text)
                is EmojiPiece.Custom -> out += piece
            }
        }
    }

    text(prefix)
    if (shown.isBlank()) {
        text(fallback)
        return out
    }
    var from = 0
    for (mention in mentionPattern.findAll(shown)) {
        plain(shown.substring(from, mention.range.first))
        text(mentionLabel(mention.groupValues[1], nameOf))
        from = mention.range.last + 1
    }
    plain(shown.substring(from))
    return out
}
