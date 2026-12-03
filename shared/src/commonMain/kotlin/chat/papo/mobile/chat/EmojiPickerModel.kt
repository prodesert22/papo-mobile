package chat.papo.mobile.chat


/** Seções do seletor, na ordem em que aparecem. */
enum class PickerSection {
    Favorites, Recent, Server, ServerResults, UnicodeResults,
    Smileys, People, Animals, Food, Travel, Activities, Objects, Symbols, Flags, Hidden;

    companion object {
        /** A seção de um grupo do catálogo Unicode (0 a 8). */
        fun ofGroup(group: Int): PickerSection = entries[Smileys.ordinal + group]
    }
}

/** Uma célula da grade do seletor. [key] é única na grade inteira, mesmo com o mesmo emoji em duas seções. */
sealed interface PickerCell {
    val key: String

    data class Header(val section: PickerSection) : PickerCell {
        override val key get() = "h:${section.name}"
    }

    /** [favorite] e [hidden] dizem como a pessoa marcou o emoji; a [key] não depende deles. */
    data class Unicode(
        val section: PickerSection,
        val emoji: UnicodeEmoji,
        val favorite: Boolean = false,
        val hidden: Boolean = false,
    ) : PickerCell {
        override val key get() = "u:${section.name}:${emoji.char}"
    }

    data class Server(
        val section: PickerSection,
        val emoji: ServerEmoji,
        val favorite: Boolean = false,
        val hidden: Boolean = false,
    ) : PickerCell {
        override val key get() = "s:${section.name}:${emoji.id}"
    }

    /** Lugar reservado enquanto a primeira leitura dos emojis do servidor não termina. */
    data class Placeholder(val section: PickerSection, val index: Int) : PickerCell {
        override val key get() = "p:${section.name}:$index"
    }
}

/** Monta o conteúdo do seletor de emoji. Só dados: a tela apenas desenha o resultado. */
object EmojiPickerModel {
    /** Quantos resultados Unicode uma busca mostra, no máximo. */
    const val MAX_RESULTS = 240

    /** Lugares reservados para os emojis do servidor durante a primeira leitura (duas fileiras). */
    const val SERVER_PLACEHOLDERS = 16

    /** As reações de sempre, que completam a fileira rápida de quem ainda usou poucas. */
    val DEFAULT_REACTIONS = listOf("👍", "\u2764\uFE0F", "😂", "😮", "😢", "🙏")

    /**
     * Fileira de reações rápidas: os emojis usados há pouco (os do servidor só se ainda
     * existem) e, para completar [limit], os padrões. Os que a pessoa ocultou ([marks]) não entram.
     */
    fun quickReactions(recents: List<EmojiRef>, server: ServerEmojis, limit: Int = 6, marks: EmojiMarks = EmojiMarks.None): List<EmojiRef> {
        val picked = LinkedHashSet<EmojiRef>()
        for (ref in recents) {
            if (ref is EmojiRef.Custom && ref.id !in server.byId) continue
            if (marks.isHidden(ref)) continue
            picked += ref
            if (picked.size == limit) return picked.toList()
        }
        for (char in DEFAULT_REACTIONS) {
            val ref = EmojiRef.Unicode(char)
            if (marks.isHidden(ref)) continue
            picked += ref
            if (picked.size == limit) break
        }
        return picked.toList()
    }

    fun cells(
        query: String,
        unicode: UnicodeEmojiCatalog,
        server: ServerEmojis,
        recents: List<EmojiRef>,
        marks: EmojiMarks = EmojiMarks.None,
    ): List<PickerCell> =
        if (query.isBlank()) browse(unicode, server, recents, marks) else search(query, unicode, server, marks)

    private fun browse(unicode: UnicodeEmojiCatalog, server: ServerEmojis, recents: List<EmojiRef>, marks: EmojiMarks): List<PickerCell> {
        val out = ArrayList<PickerCell>()

        // Favoritos e recentes só entram se o emoji ainda existe (do servidor) ou o aparelho sabe desenhá-lo, e não está oculto.
        addSection(out, PickerSection.Favorites, marks.favorites.filterNot(marks::isHidden), unicode, server, marks)
        addSection(out, PickerSection.Recent, recents.filterNot(marks::isHidden), unicode, server, marks)
        // A lista do servidor só entra inteira: na primeira leitura ela cresce página a página,
        // e mostrá-la assim faria a grade se rearrumar embaixo do dedo. Até lá, lugares reservados.
        val serverList = usableServerList(server).filterNot { marks.isHidden(EmojiRef.Custom(it.id)) }
        when {
            serverList.isNotEmpty() -> {
                out += PickerCell.Header(PickerSection.Server)
                serverList.mapTo(out) { serverCell(PickerSection.Server, it, marks) }
            }
            !server.complete && !server.failed -> {
                out += PickerCell.Header(PickerSection.Server)
                repeat(SERVER_PLACEHOLDERS) { out += PickerCell.Placeholder(PickerSection.Server, it) }
            }
        }
        for ((group, emojis) in unicode.groups.withIndex()) {
            val shown = emojis.filterNot { marks.isHidden(EmojiRef.Unicode(it.char)) }
            if (shown.isEmpty()) continue
            val section = PickerSection.ofGroup(group)
            out += PickerCell.Header(section)
            shown.mapTo(out) { unicodeCell(section, it, marks) }
        }
        // Os ocultos ficam num lugar só, no fim, para a pessoa poder mostrá-los de novo.
        addSection(out, PickerSection.Hidden, marks.hidden, unicode, server, marks)
        return out
    }

    /** Uma seção com o cabeçalho e os emojis de [refs], na ordem dada; sem nenhum que exista, nada entra. */
    private fun addSection(
        out: MutableList<PickerCell>,
        section: PickerSection,
        refs: List<EmojiRef>,
        unicode: UnicodeEmojiCatalog,
        server: ServerEmojis,
        marks: EmojiMarks,
    ) {
        val cells = refs.mapNotNull { ref ->
            when (ref) {
                is EmojiRef.Unicode -> unicode.forChar(ref.char)?.let { unicodeCell(section, it, marks) }
                is EmojiRef.Custom -> server.byId[ref.id]?.let { serverCell(section, it, marks) }
            }
        }
        if (cells.isEmpty()) return
        out += PickerCell.Header(section)
        out += cells
    }

    private fun unicodeCell(section: PickerSection, emoji: UnicodeEmoji, marks: EmojiMarks): PickerCell.Unicode {
        val ref = EmojiRef.Unicode(emoji.char)
        return PickerCell.Unicode(section, emoji, favorite = marks.isFavorite(ref), hidden = marks.isHidden(ref))
    }

    private fun serverCell(section: PickerSection, emoji: ServerEmoji, marks: EmojiMarks): PickerCell.Server {
        val ref = EmojiRef.Custom(emoji.id)
        return PickerCell.Server(section, emoji, favorite = marks.isFavorite(ref), hidden = marks.isHidden(ref))
    }

    /** A lista do servidor que pode aparecer: inteira, ou o que chegou antes de uma falha. */
    private fun usableServerList(server: ServerEmojis): List<ServerEmoji> =
        if (server.complete || server.failed) server.list else emptyList()

    /** A busca acha também os ocultos: quem digitou o nome quer aquele emoji, e assim pode mostrá-lo de novo. */
    private fun search(query: String, unicode: UnicodeEmojiCatalog, server: ServerEmojis, marks: EmojiMarks): List<PickerCell> {
        val out = ArrayList<PickerCell>()
        val key = foldForSearch(query).trim().trim(':')
        if (key.isEmpty()) return out

        val named = usableServerList(server)
            .filter { key in foldForSearch(it.name) }
            // Quem começa com o texto vem antes de quem só contém; dentro de cada grupo, a ordem alfabética da lista.
            .sortedBy { if (foldForSearch(it.name).startsWith(key)) 0 else 1 }
        if (named.isNotEmpty()) {
            out += PickerCell.Header(PickerSection.ServerResults)
            named.mapTo(out) { serverCell(PickerSection.ServerResults, it, marks) }
        }
        val found = unicode.search(query, MAX_RESULTS)
        if (found.isNotEmpty()) {
            out += PickerCell.Header(PickerSection.UnicodeResults)
            found.mapTo(out) { unicodeCell(PickerSection.UnicodeResults, it, marks) }
        }
        return out
    }
}
