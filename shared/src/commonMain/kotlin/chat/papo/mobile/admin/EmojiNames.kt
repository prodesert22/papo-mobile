package chat.papo.mobile.admin

/** O maior nome de emoji que o servidor aceita, em caracteres. */
const val EMOJI_NAME_MAX = 32

/** Por que um nome não serve para um emoji. */
enum class EmojiNameProblem {
    Empty,
    TooLong,

    /** Tem algo fora de letras, algarismos e `_`. */
    InvalidCharacters,
}

/**
 * Se [name] serve de nome de emoji: `[A-Za-z0-9_]{1,32}`, null se serve. O servidor só confere o tamanho, mas `:nome:` só vira
 * emoji, no app e no web, com esses caracteres; um nome fora disso seria criado e nunca reconhecido nas mensagens. Letras são
 * só as ASCII, então acento e espaço não passam. [name] é conferido como veio: quem chama tira os espaços das pontas.
 */
fun emojiNameProblem(name: String): EmojiNameProblem? = when {
    name.isEmpty() -> EmojiNameProblem.Empty
    name.length > EMOJI_NAME_MAX -> EmojiNameProblem.TooLong
    !name.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' } -> EmojiNameProblem.InvalidCharacters
    else -> null
}

/**
 * Se o emoji de nome [name] aparece na busca por [query]: o texto em qualquer parte do nome, sem diferenciar maiúsculas. Os
 * dois-pontos em volta não contam (quem busca `:gato:` procura `gato`), e uma busca vazia mostra todos.
 */
fun emojiNameMatches(name: String, query: String): Boolean {
    val wanted = query.trim().trim(':').trim()
    return wanted.isEmpty() || name.contains(wanted, ignoreCase = true)
}
