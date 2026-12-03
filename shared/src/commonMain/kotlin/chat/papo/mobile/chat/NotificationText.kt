package chat.papo.mobile.chat

import chat.papo.mobile.data.api.AttachmentDto
import chat.papo.mobile.data.api.EmbedDto

/** O mais que o texto de uma mensagem leva para a notificação; o resto o sistema cortaria de qualquer jeito. */
private const val MAX_TEXT = 300

/** O mais que um nome leva para a notificação. */
private const val MAX_NAME = 64

private val whitespace = Regex("""\s+""")

/**
 * O texto de uma mensagem para a notificação: simples, numa linha, sem marcação (regra 6: o conteúdo remoto é só texto).
 * O Markdown sai (fica o que ele mostra), `@mention(<@id>)` vira `@nome` pelo [nameOf] (ou `@` e o nome desconhecido),
 * e o que passa de [MAX_TEXT] é cortado com reticências. Uma mensagem com texto mostra só o texto. Sem texto, a linha diz o que
 * foi enviado ([attachmentLabel]: "📷 Foto", "🎤 Mensagem de voz", "📄 nome.pdf"); um anexo que o servidor marcou como sensível ou
 * bloqueou é só "Anexo". Sem texto nem anexo a mensagem só pode ter embed (o `message` do tempo real não traz embeds, que chegam
 * depois no `message_embeds_update`): vale o título do primeiro ([embedLabel]), ou "Embed". Nunca devolve um texto vazio.
 * Um spoiler vira [Markdown.SPOILER_MASK]: a notificação não mostra o que ele esconde. [cut] diz que [content] é um texto que o
 * servidor corta em 512 caracteres (o do push): um `||` sem par esconde até o fim, porque o do fim pode ter ficado de fora.
 */
fun notificationText(
    content: String?,
    attachments: List<AttachmentDto>,
    embeds: List<EmbedDto>,
    nameOf: (String) -> String?,
    texts: NotificationTexts,
    cut: Boolean = false,
): String {
    val text = captionOf(content, nameOf, texts, cut)
    return when {
        text.isNotEmpty() -> ellipsize(text, MAX_TEXT)
        attachments.isNotEmpty() -> attachmentLabel(attachments, texts)
        else -> embedLabel(embeds, texts)
    }
}

/**
 * O rótulo da miniatura de uma mensagem com texto: o do anexo que a notificação mostra ([previewAttachment]), "📷 Foto". A linha
 * fica com o texto como legenda e a miniatura entra numa linha só dela, logo antes ([NotificationLine.imageLabel]). Nulo se a
 * mensagem não tem texto que apareça (então o texto da linha já é o rótulo e a miniatura fica no lugar dele) ou anexo que
 * possa aparecer.
 */
fun captionImageLabel(
    content: String?,
    attachments: List<AttachmentDto>,
    nameOf: (String) -> String?,
    texts: NotificationTexts,
    cut: Boolean = false,
): String? {
    if (captionOf(content, nameOf, texts, cut).isEmpty()) return null
    return previewAttachment(attachments)?.let { attachmentLabel(listOf(it), texts) }
}

/** O texto de [content] como a notificação o mostra (sem marcação, menções pelo nome, spoiler mascarado, limpo); vazio se não sobra nada. */
private fun captionOf(content: String?, nameOf: (String) -> String?, texts: NotificationTexts, cut: Boolean): String {
    var previous: Int? = null
    val plain = Markdown.parse(content.orEmpty(), cut).joinToString("") { span ->
        val mentioned = span.mentionUserId
        val spoiler = span.spoiler
        val shown = when {
            // Uma máscara por spoiler, por mais trechos que ele tenha.
            spoiler != null -> if (spoiler == previous) "" else Markdown.SPOILER_MASK
            mentioned == null -> span.text
            else -> "@" + (nameOf(mentioned)?.let(::cleanName)?.takeIf { it.isNotEmpty() } ?: texts.unknownUser)
        }
        previous = spoiler
        shown
    }
    return clean(plain)
}

/** O título do primeiro embed que tem um (ou a descrição, sem título), limpo como o texto; sem nenhum dos dois, "Embed". */
private fun embedLabel(embeds: List<EmbedDto>, texts: NotificationTexts): String =
    embeds.firstNotNullOfOrNull { embed -> listOf(embed.title, embed.description).firstNotNullOfOrNull(::embedText) } ?: texts.labels.embed

private fun embedText(text: String?): String? = text?.let { ellipsize(clean(it), MAX_TEXT) }?.takeIf { it.isNotEmpty() }

/**
 * O texto que o servidor montou para um push, como está, limpo como o texto de uma mensagem (uma linha, sem controle, cortado
 * em [MAX_TEXT]), para o app sem sessão: sem os nomes da conta não há como desfazer a marcação nem as menções. [fallback] se não sobra nada.
 * Um spoiler vira [Markdown.SPOILER_MASK], como em [notificationText]; o servidor corta o texto em 512 caracteres, então um `||`
 * sem par esconde até o fim.
 */
fun notificationPreview(text: String?, fallback: String): String =
    text?.let { ellipsize(clean(Markdown.maskSpoilers(it, cut = true)), MAX_TEXT) }?.takeIf { it.isNotEmpty() } ?: fallback

/** O nome de quem escreveu, limpo como o texto, ou [fallback] se não sobra nada. */
fun notificationName(name: String?, fallback: String): String =
    name?.let(::cleanName)?.takeIf { it.isNotEmpty() } ?: fallback

private fun cleanName(name: String): String = ellipsize(clean(name), MAX_NAME)

/** Sem controle, sem as marcas que invertem o sentido da leitura, e com cada trecho de espaço virando um espaço. */
private fun clean(text: String): String =
    text.filterNot { it.isISOControl() && !it.isWhitespace() || it in BIDI_CONTROLS }.replace(whitespace, " ").trim()

private val BIDI_CONTROLS = ('‪'..'‮') + ('⁦'..'⁩') + '‎' + '‏' + '؜'

private fun ellipsize(text: String, max: Int): String {
    if (text.length <= max) return text
    // Não corta no meio de um par substituto: sobraria meio emoji.
    val end = if (text[max - 1].isHighSurrogate()) max - 1 else max
    return text.substring(0, end).trimEnd() + "…"
}
