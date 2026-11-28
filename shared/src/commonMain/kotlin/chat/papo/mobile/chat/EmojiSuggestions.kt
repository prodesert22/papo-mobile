package chat.papo.mobile.chat

/** Uma sugestão do `:atalho`: o que mostrar e o que vai para o texto. */
class EmojiSuggestion(
    val label: String,
    val insert: String,
    val ref: EmojiRef,
    val unicode: UnicodeEmoji? = null,
    val server: ServerEmoji? = null,
)

/** Quantas sugestões o `:atalho` mostra, e quantas delas podem ser do servidor. */
private const val MAX_SUGGESTIONS = 6
private const val MAX_SERVER_SUGGESTIONS = 3

/** Até 6 sugestões para `:texto`: primeiro os emojis do servidor que começam assim, depois os Unicode. */
fun emojiSuggestions(text: String, catalog: UnicodeEmojiCatalog?, server: ServerEmojis): List<EmojiSuggestion> {
    val fromServer = server.list.filter { it.name.startsWith(text, ignoreCase = true) }.take(MAX_SERVER_SUGGESTIONS).map {
        EmojiSuggestion(":${it.name}:", ":${it.name}:", EmojiRef.Custom(it.id), server = it)
    }
    val fromUnicode = catalog?.suggest(text, MAX_SUGGESTIONS - fromServer.size).orEmpty().map {
        EmojiSuggestion(":${it.shortcodes.firstOrNull() ?: it.name}:", it.char, EmojiRef.Unicode(it.char), unicode = it)
    }
    return fromServer + fromUnicode
}

/**
 * O que vai para o texto quando [ref] é escolhido: o próprio emoji, ou `:nome:` para um do servidor. Nulo se o servidor
 * já não tem esse emoji.
 */
fun emojiInsertText(ref: EmojiRef, server: ServerEmojis): String? = when (ref) {
    is EmojiRef.Unicode -> ref.char
    is EmojiRef.Custom -> server.byId[ref.id]?.let { ":${it.name}:" }
}
