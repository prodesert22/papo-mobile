package chat.papo.mobile.chat

/**
 * O texto de uma prévia de uma linha de uma mensagem (a respondida, a última de uma conversa) em trechos: o que é
 * texto comum e os emojis do servidor, que a tela desenha como imagem. Sem Markdown: o que está escrito aparece como
 * foi escrito, só com as menções trocadas por `@nome`. Um `:nome:` que o servidor não tem fica como texto, e os emojis
 * Unicode já são texto.
 *
 * Um `@nome` de menção nunca vira emoji, mesmo que o nome tenha `:x:` dentro, como no corpo da mensagem. [prefix] vem
 * antes, como está ("Fulano: "). [content] em branco mostra [fallback] no lugar (o nome do arquivo de uma mensagem só
 * com anexo). Trechos de texto vizinhos saem juntos num só.
 */
fun previewPieces(
    content: String,
    idByName: Map<String, String>,
    nameOf: (String) -> String?,
    prefix: String = "",
    fallback: String = "",
): List<EmojiPiece> {
    val out = ArrayList<EmojiPiece>()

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
    if (content.isBlank()) {
        text(fallback)
        return out
    }
    var from = 0
    for (mention in mentionPattern.findAll(content)) {
        plain(content.substring(from, mention.range.first))
        text(mentionLabel(mention.groupValues[1], nameOf))
        from = mention.range.last + 1
    }
    plain(content.substring(from))
    return out
}
