package chat.papo.mobile.chat

/**
 * Trecho de texto de uma mensagem já interpretado. [everyone] marca um `@everyone`, que o Markdown reconhece em
 * qualquer lugar do texto fora de código e de link, como o servidor; quem mostra decide se ele sai em destaque
 * (só vale quando o autor pode usá-lo) ou como texto comum (ver [Markdown.withoutEveryone]).
 */
data class TextSpan(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val strike: Boolean = false,
    val code: Boolean = false,
    val quote: Boolean = false,
    val link: String? = null,
    val mentionUserId: String? = null,
    val everyone: Boolean = false,
    /**
     * Número do spoiler (`||texto||`) a que o trecho pertence, na ordem em que eles aparecem na mensagem (0, 1, 2...); nulo
     * fora de spoiler. Os trechos do mesmo spoiler levam o mesmo número, e quem mostra os esconde juntos até o toque.
     */
    val spoiler: Int? = null,
)

/**
 * Os marcadores que o leitor usa, só por dentro, para onde um spoiler abre e fecha: não-caracteres do Unicode, reservados
 * para uso interno, que não aparecem em texto de verdade (um que viesse na mensagem é trocado antes, ver [Markdown]).
 */
private const val SPOILER_OPEN = '﷐'
private const val SPOILER_CLOSE = '﷑'

/**
 * Se o texto do link esconde o destino: `[banco](https://outro.example)` mostra "banco" e leva a outro lugar. Um endereço
 * solto mostra o próprio destino, com ou sem o `https://` (o `www.` ganha o esquema ao virar link), e não esconde nada.
 */
fun TextSpan.hidesDestination(): Boolean {
    val destination = link ?: return false
    return text != destination && text != destination.removePrefix("https://")
}

/** Bloco de uma mensagem: texto corrido, item de lista ou régua horizontal. */
sealed interface MarkdownBlock {
    /** Linhas de texto separadas por `\n`, como [Markdown.parse] as devolve; sem spans é uma linha em branco. */
    data class Paragraph(val spans: List<TextSpan>) : MarkdownBlock

    /**
     * Item de lista. [level] vai de 0 a [Markdown.MAX_LIST_LEVEL] (níveis mais fundos ficam no último) e
     * [marker] é o que aparece antes do texto: `•`, `3.`, `☐`. Linhas de continuação vêm em [spans], separadas por `\n`.
     */
    data class ListItem(val level: Int, val marker: String, val spans: List<TextSpan>) : MarkdownBlock

    /** Régua horizontal (`---`, `***`, `___`, `- - -`). */
    data object Rule : MarkdownBlock
}

/**
 * Subconjunto do Markdown que o cliente web do Papo mostra (marked + GFM):
 * negrito, itálico, riscado, código em linha e em bloco, títulos, citações,
 * links, menções, listas (com tarefas), réguas e títulos com sublinhado.
 * Tabelas ficam como texto. O que não fecha vira texto literal, como no Markdown.
 *
 * Além disso, os spoilers: `||texto||` (que pode ter outro Markdown e várias linhas) e o rótulo `spoiler:` seguido de espaço,
 * que esconde tudo o que vem depois dele até o fim: sem ênfase só no começo da mensagem, com ênfase (`**spoiler:**`, como a
 * ponte do Discord escreve) também depois de um espaço. O spoiler não é do Markdown do servidor: é só como o app mostra o texto,
 * que continua o mesmo no servidor, na cópia e na edição ([TextSpan.spoiler]).
 */
object Markdown {
    /** Níveis de lista mostrados com recuo (0, 1 e 2). */
    const val MAX_LIST_LEVEL = 2

    /**
     * O que fica no lugar de um spoiler onde o texto aparece fora da mensagem (prévias, notificações, busca): um tamanho só,
     * para não dizer quanto o spoiler escondia.
     */
    const val SPOILER_MASK = "▇▇▇"

    private val bullets = listOf("•", "◦", "▪")
    private val mention = Regex("""^@mention\(<@([0-9a-fA-F-]{36})>\)""")
    // Os marcadores de spoiler (ver [withSpoilerMarks]) nunca fazem parte de um endereço.
    private val url = Regex("""^https?://[^\s<>"﷐﷑]+""")
    private val wwwUrl = Regex("""^www\.[^\s<>"﷐﷑]+""", RegexOption.IGNORE_CASE)
    private val namedLink = Regex("""^\[([^\]\n]+)]\((https?://[^\s)]+)\)""")
    private val heading = Regex("""^#{1,6}\s+""")
    private val fence = Regex("""```[^\n`]*\n?([\s\S]*?)```""")
    private val itemStart = Regex("""^([ \t]*)([*+-]|\d{1,9}[.)])([ \t]+)(\S[\s\S]*)$""")
    private val taskStart = Regex("""^\[([ xX])\][ \t]+(\S[\s\S]*)$""")
    private val rule = Regex("""^ {0,3}(?:(?:-[ \t]*){3,}|(?:_[ \t]*){3,}|(?:\*[ \t]*){3,})$""")
    private val setextUnderline = Regex("""^ {0,3}(?:=+|-+)[ \t]*$""")

    /**
     * O texto sem a estrutura de blocos: listas e réguas ficam como o autor digitou. [cut] é para o texto que o servidor
     * corta (o da caixa de notificações, do `new_notification` e do push, ver [withSpoilerMarks]).
     */
    fun parse(content: String, cut: Boolean = false): List<TextSpan> {
        val marked = withSpoilerMarks(content, cut)
        val paragraph = Scanner(structured = false).scan(logicalLines(marked)).firstOrNull() as? MarkdownBlock.Paragraph
        val spans = paragraph?.spans.orEmpty()
        return if (marked == content) spans else SpoilerAssigner().assignSpans(spans)
    }

    /** A mensagem em blocos, na ordem em que aparecem. */
    fun blocks(content: String): List<MarkdownBlock> {
        if (content.isEmpty()) return emptyList()
        val marked = withSpoilerMarks(content)
        val blocks = Scanner(structured = true).scan(logicalLines(marked))
        return if (marked == content) blocks else SpoilerAssigner().assignBlocks(blocks)
    }

    /**
     * Os destinos dos links de [content], na ordem em que aparecem e sem repetir: o endereço de cada `[texto](url)` (não o
     * texto), e o de cada endereço solto, com o `https://` que o `www.` ganha. Código, em linha ou em bloco, não tem link.
     * Um link dentro de um spoiler só conta depois de o spoiler ser mostrado ([revealed], pelo número de [TextSpan.spoiler]):
     * a lista de destinos não pode entregar o que o spoiler esconde.
     */
    fun linksIn(content: String, revealed: Set<Int> = emptySet()): List<String> =
        parse(content).filter { it.spoiler == null || it.spoiler in revealed }.mapNotNull { it.link }.distinct()

    /**
     * Os destinos que aparecem em [content] só dentro de spoilers ainda escondidos ([revealed] são os já mostrados): um
     * link que também aparece fora de um spoiler, ou dentro de um mostrado, não entra. Quem desenha a prévia de um link
     * a segura até o spoiler ser mostrado.
     */
    fun hiddenLinks(content: String, revealed: Set<Int>): Set<String> {
        val spans = parse(content)
        val shown = spans.filter { it.spoiler == null || it.spoiler in revealed }.mapNotNull { it.link }.toSet()
        return spans.filter { it.spoiler != null && it.spoiler !in revealed }.mapNotNull { it.link }.filterNot { it in shown }.toSet()
    }

    /**
     * [content] com cada spoiler trocado por [mask]: o texto de uma prévia, de uma notificação ou de um resultado de busca,
     * que não pode mostrar o que o spoiler esconde. O resto fica como foi escrito (a marcação e as menções também). [cut] é
     * para o texto que o servidor corta ([withSpoilerMarks]).
     */
    fun maskSpoilers(content: String, mask: String = SPOILER_MASK, cut: Boolean = false): String {
        val marked = withSpoilerMarks(content, cut)
        if (marked == content) return content
        val out = StringBuilder(marked.length)
        var depth = 0
        for (c in marked) {
            when {
                c == SPOILER_OPEN -> if (depth++ == 0) out.append(mask)
                c == SPOILER_CLOSE -> if (depth > 0) depth--
                depth == 0 -> out.append(c)
            }
        }
        return out.toString()
    }

    /**
     * Onde [content] é texto literal e um `:nome:` não vira emoji: código em bloco e em linha, links nomeados e endereços
     * soltos. Usa o mesmo leitor de [blocks] (a cerca de três crases e [inline]); só marca os trechos, em unidades
     * UTF-16 de [content], em vez de montar os spans. O compositor usa isso para mostrar como imagem o mesmo
     * que a mensagem vai mostrar.
     */
    fun literalRanges(content: String): List<IntRange> {
        val out = ArrayList<IntRange>()
        fun lines(from: Int, to: Int) {
            var start = from
            while (start <= to) {
                val end = content.indexOf('\n', start).let { if (it < 0 || it > to) to else it }
                inline(content.substring(start, end), TextSpan(""), ArrayList(), out, start)
                start = end + 1
            }
        }
        var cursor = 0
        for (block in fence.findAll(content)) {
            lines(cursor, block.range.first)
            out += block.range
            cursor = block.range.last + 1
        }
        lines(cursor, content.length)
        return out
    }

    /**
     * Os [spans] com o `@everyone` de volta como texto comum, fundido ao vizinho de mesmo estilo: o que se vê
     * quando o autor não pode usá-lo, igual a antes de o Markdown o reconhecer.
     */
    fun withoutEveryone(spans: List<TextSpan>): List<TextSpan> =
        if (spans.none { it.everyone }) spans else merge(spans.map { if (it.everyone) it.copy(everyone = false) else it })

    /** Parte de uma linha: texto ou um bloco de código entre crases triplas. */
    private sealed interface Piece {
        class Text(val text: String) : Piece
        class Code(val text: String) : Piece
    }

    /**
     * Linhas do texto como o autor as escreveu. Um bloco de código cercado cabe numa linha só, mesmo
     * com várias linhas dentro, e a quebra logo depois da cerca de fechamento encerra a linha dele.
     */
    private fun logicalLines(content: String): List<List<Piece>> {
        val lines = ArrayList<List<Piece>>()
        var current = ArrayList<Piece>()
        fun text(segment: String) {
            segment.split('\n').forEachIndexed { index, part ->
                if (index > 0) {
                    lines += current
                    current = ArrayList()
                }
                if (part.isNotEmpty()) current += Piece.Text(part)
            }
        }
        var cursor = 0
        for (block in fence.findAll(content)) {
            text(content.substring(cursor, block.range.first))
            current += Piece.Code(block.groupValues[1].trimEnd('\n'))
            cursor = block.range.last + 1
            if (content.getOrNull(cursor) == '\n') {
                lines += current
                current = ArrayList()
                cursor++
            }
        }
        text(content.substring(cursor))
        lines += current
        return lines
    }

    /** Estilo da linha (título ou citação) mais o conteúdo em linha. */
    private fun lineSpans(raw: String, base: TextSpan = TextSpan("")): List<TextSpan> {
        var line = raw
        var style = base
        val title = heading.find(line)
        when {
            title != null -> {
                line = line.substring(title.range.last + 1)
                style = style.copy(bold = true)
            }
            line.startsWith("> ") || line == ">" -> {
                line = line.removePrefix(">").removePrefix(" ")
                style = style.copy(quote = true, italic = true)
            }
        }
        val out = ArrayList<TextSpan>()
        inline(line, style, out)
        return out
    }

    private fun isTitleOrQuote(line: String) = heading.containsMatchIn(line) || line.startsWith("> ") || line == ">"

    /** Colunas ocupadas por espaços e tabulações (tabulação vai até o próximo múltiplo de 4). */
    private fun columns(whitespace: String): Int {
        var column = 0
        for (c in whitespace) column += if (c == '\t') 4 - column % 4 else 1
        return column
    }

    /**
     * Lê as linhas e monta os blocos. Com [structured] falso só há um parágrafo: nada de lista,
     * régua nem título com sublinhado.
     *
     * Regras iguais às do marked no cliente web: uma linha em branco encerra a lista; o aninhamento
     * segue a coluna em que o texto do item começa; só lista que começa em 1 interrompe um parágrafo;
     * linha comum logo depois de um item continua o item.
     */
    private class Scanner(private val structured: Boolean) {
        /** Linha do texto corrido; [raw] só existe para linha comum, a única que um sublinhado transforma em título. */
        private class Line(val spans: List<TextSpan>, val raw: String? = null)

        /** Lista aberta: coluna onde o texto do último item dela começa, o tipo e o próximo número. */
        private class Frame(var offset: Int, val ordered: Boolean, val delimiter: Char, var next: Int)

        private class PendingItem(val level: Int, val marker: String, val spans: MutableList<TextSpan>)

        private val blocks = ArrayList<MarkdownBlock>()
        private val region = ArrayList<Line>()
        private val frames = ArrayList<Frame>()
        private var item: PendingItem? = null

        fun scan(lines: List<List<Piece>>): List<MarkdownBlock> {
            lines.forEach { line(it) }
            endList()
            // O fim da última linha não é uma linha em branco a mais.
            if (blocks.isNotEmpty() && region.lastOrNull()?.let { it.raw == null && it.spans.isEmpty() } == true) {
                region.removeAt(region.lastIndex)
            }
            flushRegion()
            return blocks
        }

        private fun line(pieces: List<Piece>) {
            val only = pieces.singleOrNull()
            val raw = when {
                pieces.isEmpty() -> ""
                only is Piece.Text -> only.text
                else -> null
            }
            when {
                raw == null -> {
                    endList()
                    region += Line(pieces.flatMap { codeLineSpans(it) })
                }
                raw.isBlank() -> {
                    endList()
                    region += Line(if (raw.isEmpty()) emptyList() else lineSpans(raw))
                }
                else -> text(raw)
            }
        }

        private fun codeLineSpans(piece: Piece): List<TextSpan> = when (piece) {
            is Piece.Text -> lineSpans(piece.text)
            is Piece.Code -> listOf(TextSpan(piece.text, code = true))
        }

        private fun text(raw: String) {
            if (structured && (setext(raw) || startRule(raw) || startItem(raw))) return
            if (isTitleOrQuote(raw)) {
                endList()
                region += Line(lineSpans(raw))
                return
            }
            val open = item
            if (open != null) {
                open.spans += TextSpan("\n")
                inline(raw.trim(), TextSpan(""), open.spans)
            } else {
                region += Line(lineSpans(raw), raw)
            }
        }

        /** `texto` seguido de `---` ou `===`: as linhas comuns de cima viram título (negrito). */
        private fun setext(raw: String): Boolean {
            if (frames.isNotEmpty() || !setextUnderline.matches(raw)) return false
            val paragraph = region.takeLastWhile { it.raw != null }
            // Como no marked: um parágrafo com uma linha de aparência de item não vira título.
            if (paragraph.isEmpty() || paragraph.any { itemStart.matches(it.raw.orEmpty()) }) return false
            repeat(paragraph.size) { region.removeAt(region.lastIndex) }
            for (line in paragraph) region += Line(lineSpans(line.raw.orEmpty(), TextSpan("", bold = true)))
            return true
        }

        private fun startRule(raw: String): Boolean {
            if (!rule.matches(raw)) return false
            endList()
            flushRegion()
            blocks += MarkdownBlock.Rule
            return true
        }

        private fun startItem(raw: String): Boolean {
            val match = itemStart.matchEntire(raw) ?: return false
            val (space, marker, gap, content) = match.destructured
            val indent = columns(space)
            val ordered = marker.length > 1
            val number = if (ordered) marker.dropLast(1).toInt() else 0
            if (frames.isEmpty() && !canStartList(indent, ordered, number)) return false

            flushItem()
            flushRegion()
            val frame = enter(indent, textColumn(space, marker, gap), ordered, marker.last(), number)
            val level = minOf(frames.lastIndex, MAX_LIST_LEVEL)
            val task = taskStart.matchEntire(content)
            val label = markerLabel(task?.groupValues?.get(1), ordered, frame.next, level)
            frame.next++
            val spans = ArrayList<TextSpan>()
            inline((task?.groupValues?.get(2) ?: content).trimEnd(), TextSpan(""), spans)
            item = PendingItem(level, label, spans)
            return true
        }

        /** Coluna onde o texto do item começa; com 5 espaços ou mais depois do marcador, só o primeiro conta. */
        private fun textColumn(space: String, marker: String, gap: String): Int {
            val before = columns(space + marker)
            val width = columns(space + marker + gap) - before
            return before + if (width in 1..4) width else 1
        }

        /** O que aparece no lugar do marcador: caixa de tarefa (`checkbox` é o ` `, `x` ou `X` entre colchetes), número ou bolinha do nível. */
        private fun markerLabel(checkbox: String?, ordered: Boolean, number: Int, level: Int): String = when {
            checkbox != null -> if (checkbox == " ") "☐" else "☑"
            ordered -> "$number."
            else -> bullets[level]
        }

        /** Primeiro item de uma lista: até 3 espaços de recuo e, se o parágrafo de cima está aberto, só o número 1. */
        private fun canStartList(indent: Int, ordered: Boolean, number: Int): Boolean {
            if (indent > 3) return false
            val afterParagraph = region.lastOrNull()?.raw != null
            return !(afterParagraph && ordered && number != 1)
        }

        /**
         * A lista do item novo. O item fica dentro do item aberto de um nível enquanto o recuo alcançar a coluna
         * onde o texto dele começa; senão é irmão do item daquele nível, se o tipo da lista é o mesmo, ou abre
         * uma lista nova nesse nível (trocar `-` por `*`, ou `.` por `)`, começa outra lista, e a numeração volta).
         */
        private fun enter(indent: Int, offset: Int, ordered: Boolean, delimiter: Char, number: Int): Frame {
            var depth = 0
            while (depth < frames.size && indent >= frames[depth].offset) depth++
            while (frames.size > depth + 1) frames.removeAt(frames.lastIndex)
            val same = frames.getOrNull(depth)
            if (same != null && same.ordered == ordered && same.delimiter == delimiter) {
                same.offset = offset
                return same
            }
            val fresh = Frame(offset, ordered, delimiter, number)
            if (same != null) frames[depth] = fresh else frames += fresh
            return fresh
        }

        private fun flushItem() {
            item?.let { blocks += MarkdownBlock.ListItem(it.level, it.marker, merge(it.spans)) }
            item = null
        }

        /** Uma linha em branco, um título, uma citação, um código ou uma régua fecham a lista. */
        private fun endList() {
            flushItem()
            frames.clear()
        }

        private fun flushRegion() {
            if (region.isEmpty()) return
            val spans = ArrayList<TextSpan>()
            region.forEachIndexed { index, line ->
                if (index > 0) spans += TextSpan("\n")
                spans += line.spans
            }
            blocks += MarkdownBlock.Paragraph(merge(spans))
            region.clear()
        }
    }

    // Spoilers. A leitura por linha não enxerga um spoiler que passa de uma linha para outra, nem o que ele cobre em volta
    // (negrito que abre dentro e fecha fora). Por isso o texto todo é lido antes: cada `||` que abre e fecha um spoiler vira um
    // marcador de um caractere só (um não-caractere do Unicode, que não existe em texto de verdade), e o leitor de linhas
    // os deixa passar como qualquer letra. Os marcadores viram o número do spoiler nos trechos no fim ([SpoilerAssigner]).

    private const val SPOILER_LABEL = "spoiler:"

    /**
     * O rótulo `spoiler:` que esconde o resto da mensagem, em maiúsculas ou minúsculas, com ou sem ênfase em volta
     * (`**spoiler:**`, `*spoiler:*`, `__spoiler:__`: é assim que a ponte do Discord escreve o `||texto||` de lá), seguido de
     * espaço e de algo mais. O grupo 1 é a ênfase, se há. Acha também o rótulo sem ênfase depois de um espaço, mas ele só vale
     * no começo da mensagem ([labelEdits]): no meio de uma frase ("sem spoiler: o filme é ótimo") é só texto.
     */
    private val spoilerLabel = Regex("""(?<!\S)(?:(\*\*|__|\*|_)$SPOILER_LABEL\1|$SPOILER_LABEL)\s+(?=\S)""", RegexOption.IGNORE_CASE)

    /** O que o `\` protege: os de antes mais o `|`, que deixa escrever um `||` literal (`\|\|`). */
    private const val ESCAPABLE = "\\`*_~[]()>#@|"

    /** Uma troca no texto: [length] caracteres a partir de [at] viram [with] (com [length] zero, só o põe ali). */
    private class MarkEdit(val at: Int, val length: Int, val with: Char)

    /**
     * [content] com os spoilers marcados por [SPOILER_OPEN] e [SPOILER_CLOSE]: cada par de `||` (ver [spoilerPairs]) e, se há
     * um rótulo `spoiler:` ([spoilerLabel]), o resto da mensagem depois dele. Nada muda sem spoiler. O rótulo some, como no
     * Discord, e o marcador do fim vem antes do espaço que sobra no final. Quem chama compara com o original para
     * saber se há o que atribuir.
     *
     * Com [cut], o texto é um que o servidor corta em 512 caracteres sem avisar (a linha da caixa de notificações, o
     * `new_notification` e o push): o `||` do fim de um spoiler pode ter ficado de fora, então um `||` sem par esconde até o fim.
     */
    private fun withSpoilerMarks(content: String, cut: Boolean = false): String {
        // Um marcador que já viesse no texto seria lido como spoiler: vira o caractere de substituição.
        val safe = if (SPOILER_OPEN in content || SPOILER_CLOSE in content) {
            content.replace(SPOILER_OPEN, '�').replace(SPOILER_CLOSE, '�')
        } else {
            content
        }
        val pipes = "||" in safe
        if (!pipes && !safe.contains(SPOILER_LABEL, ignoreCase = true)) return safe
        val literal = literalMask(safe)
        val pairs = if (pipes) spoilerPairs(safe, literal, cut) else emptyList()
        val edits = ArrayList<MarkEdit>()
        for (pair in pairs) {
            edits += MarkEdit(pair.first, 2, SPOILER_OPEN)
            // Um par sem o `||` do fim (só com [cut]) fecha no fim do texto.
            edits += MarkEdit(pair.last, if (pair.last < safe.length) 2 else 0, SPOILER_CLOSE)
        }
        labelEdits(safe, literal, pairs, edits)
        if (edits.isEmpty()) return safe
        edits.sortWith(compareBy({ it.at }, { it.length }))
        val out = StringBuilder(safe.length + edits.size)
        var copied = 0
        for (edit in edits) {
            out.append(safe, copied, edit.at).append(edit.with)
            copied = edit.at + edit.length
        }
        return out.append(safe, copied, safe.length).toString()
    }

    /**
     * Junta em [edits] a abertura e o fim do spoiler do primeiro rótulo `spoiler:` que vale: fora de código, de link e de endereço
     * e do que o `\` protege ([literal]), e fora de um spoiler de `||` ([pairs]), onde ele é só texto. Sem ênfase, só no começo
     * da mensagem. Os `||` depois dele ficam
     * dentro do spoiler dele, que é um só. Com uma quebra no espaço do rótulo, o spoiler abre antes dela: o marcador no começo
     * da linha de baixo faria a primeira linha de uma lista deixar de ser item.
     */
    private fun labelEdits(text: String, literal: BooleanArray, pairs: List<IntRange>, edits: MutableList<MarkEdit>) {
        val label = spoilerLabel.findAll(text).firstOrNull { match ->
            val at = match.range.first
            val emphasized = match.groups[1] != null
            !literal[at] && pairs.none { at > it.first && at < it.last } && (emphasized || text.substring(0, at).isBlank())
        } ?: return
        val labelEnd = label.range.first + (label.groups[1]?.value.orEmpty().length * 2) + SPOILER_LABEL.length
        val opens = if ('\n' in text.substring(labelEnd, label.range.last + 1)) labelEnd else label.range.last + 1
        // Como no Discord, o rótulo não aparece: ele (com a ênfase e o espaço depois) vira a abertura do spoiler.
        edits += MarkEdit(label.range.first, opens - label.range.first, SPOILER_OPEN)
        edits += MarkEdit(text.trimEnd().length, 0, SPOILER_CLOSE)
    }

    /**
     * Onde [text] é literal para os spoilers: código, link e endereço (onde `||` é texto, como no [literalRanges]) e o que o
     * `\` protege.
     */
    private fun literalMask(text: String): BooleanArray {
        val literal = BooleanArray(text.length)
        for (range in literalRanges(text)) for (k in range) literal[k] = true
        var i = 0
        while (i < text.length) {
            if (!literal[i] && text[i] == '\\' && text.getOrNull(i + 1)?.let { it in ESCAPABLE } == true) {
                literal[i] = true
                literal[i + 1] = true
                i += 2
            } else {
                i++
            }
        }
        return literal
    }

    /**
     * Os pares de `||` de [text] que cercam algo que não é só espaço, cada um de onde abre até onde fecha (a posição dos
     * dois `||`). Fora do que é [literal]. Um `||` que não fecha, ou que fecha sobre nada (`||||`), fica como texto; com [cut]
     * ([withSpoilerMarks]), o que não fecha vai até o fim, que fica no lugar do `||` do fim.
     */
    private fun spoilerPairs(text: String, literal: BooleanArray, cut: Boolean): List<IntRange> {
        fun pipesAt(at: Int) = text.startsWith("||", at) && !literal[at] && !literal[at + 1]
        val pairs = ArrayList<IntRange>()
        var i = 0
        while (i < text.length) {
            if (!pipesAt(i)) {
                i++
                continue
            }
            var close = i + 2
            while (close < text.length && !pipesAt(close)) close++
            if (close >= text.length) {
                if (cut && text.substring(i + 2).isNotBlank()) pairs += i..text.length
                break
            }
            if (text.substring(i + 2, close).isBlank()) {
                i = close
                continue
            }
            pairs += i..close
            i = close + 2
        }
        return pairs
    }

    /**
     * Dá o número do spoiler aos trechos entre um [SPOILER_OPEN] e o [SPOILER_CLOSE] dele, na ordem do texto, e tira os
     * marcadores (um trecho que os tem é cortado neles). Um spoiler dentro de outro (o do rótulo `spoiler:` com `||` no
     * resto) vale como um só, o de fora. Uma instância por mensagem: o número segue de um bloco para o outro.
     *
     * Um spoiler que abre numa linha sem mais nada (o rótulo `spoiler:` seguido de quebra, ver [labelEdits]) não deixa uma
     * linha vazia: a quebra logo depois da abertura sai, e um parágrafo que só tinha marcadores some.
     */
    private class SpoilerAssigner {
        private var depth = 0
        private var next = 0
        private var current = 0

        /** Nada visível desde o começo da linha. */
        private var lineStart = true

        /** O spoiler acabou de abrir no começo de uma linha: uma quebra logo depois sai. */
        private var dropBreak = false

        fun assignBlocks(blocks: List<MarkdownBlock>): List<MarkdownBlock> = blocks.mapNotNull { block ->
            lineStart = true
            dropBreak = false
            when (block) {
                is MarkdownBlock.Paragraph -> {
                    val spans = assignSpans(block.spans)
                    if (spans.isEmpty() && block.spans.isNotEmpty()) null else block.copy(spans = spans)
                }
                is MarkdownBlock.ListItem -> block.copy(spans = assignSpans(block.spans))
                MarkdownBlock.Rule -> block
            }
        }

        fun assignSpans(spans: List<TextSpan>): List<TextSpan> {
            val out = ArrayList<TextSpan>()
            for (span in spans) {
                var from = 0
                for (at in span.text.indices) {
                    val c = span.text[at]
                    if (dropBreak) {
                        dropBreak = false
                        if (c == '\n') {
                            add(out, span, from, at)
                            from = at + 1
                            continue
                        }
                    }
                    if (c != SPOILER_OPEN && c != SPOILER_CLOSE) {
                        lineStart = c == '\n'
                        continue
                    }
                    add(out, span, from, at)
                    if (c == SPOILER_CLOSE) {
                        if (depth > 0) depth--
                    } else if (depth++ == 0) {
                        current = next++
                        dropBreak = lineStart
                    }
                    from = at + 1
                }
                add(out, span, from, span.text.length)
            }
            return merge(out)
        }

        private fun add(out: MutableList<TextSpan>, span: TextSpan, from: Int, to: Int) {
            if (to > from) out += span.copy(text = span.text.substring(from, to), spoiler = if (depth > 0) current else null)
        }
    }

    private val delimiters = listOf("***", "___", "**", "__", "~~", "*", "_")

    /**
     * Lê o texto de uma linha em spans. Com [literals], anota também onde ficam o código e os links, em unidades
     * UTF-16 do texto de origem, que começa em [base] ([literalRanges]).
     */
    private fun inline(text: String, style: TextSpan, out: MutableList<TextSpan>, literals: MutableList<IntRange>? = null, base: Int = 0) {
        val plain = StringBuilder()
        fun flush() {
            if (plain.isNotEmpty()) {
                out += style.copy(text = plain.toString())
                plain.clear()
            }
        }
        var i = 0
        while (i < text.length) {
            val rest = text.substring(i)
            val c = text[i]

            if (c == '\\' && i + 1 < text.length && text[i + 1] in ESCAPABLE) {
                plain.append(text[i + 1])
                i += 2
                continue
            }
            if (c == '`') {
                val close = text.indexOf('`', i + 1)
                if (close > i + 1) {
                    flush()
                    out += style.copy(text = text.substring(i + 1, close), code = true)
                    literals?.add(base + i..base + close)
                    i = close + 1
                    continue
                }
            }
            if (c == '@') {
                val m = mention.find(rest)
                if (m != null) {
                    flush()
                    out += style.copy(text = m.value, mentionUserId = m.groupValues[1])
                    i += m.value.length
                    continue
                }
                if (everyoneAt(text, i)) {
                    flush()
                    out += style.copy(text = text.substring(i, i + EVERYONE_MENTION.length), everyone = true)
                    i += EVERYONE_MENTION.length
                    continue
                }
            }
            if (c == '[') {
                val m = namedLink.find(rest)
                if (m != null) {
                    flush()
                    out += style.copy(text = m.groupValues[1], link = m.groupValues[2])
                    literals?.add(base + i until base + i + m.value.length)
                    i += m.value.length
                    continue
                }
            }
            if (c == 'h') {
                val m = url.find(rest)
                if (m != null && (i == 0 || !text[i - 1].isLetterOrDigit())) {
                    val address = withoutTrailingPunctuation(m.value)
                    flush()
                    out += style.copy(text = address, link = address)
                    literals?.add(base + i until base + i + address.length)
                    i += address.length
                    continue
                }
            }
            if (c == 'w' || c == 'W') {
                val m = wwwUrl.find(rest)
                if (m != null && wwwStartsLink(text, i)) {
                    val address = withoutTrailingPunctuation(m.value)
                    flush()
                    out += style.copy(text = address, link = "https://$address")
                    literals?.add(base + i until base + i + address.length)
                    i += address.length
                    continue
                }
            }
            val delimiter = delimiters.firstOrNull { rest.startsWith(it) }
            if (delimiter != null) {
                val close = closing(text, i + delimiter.length, delimiter)
                // `_` no meio de uma palavra (snake_case) não é ênfase.
                val wordBound = delimiter[0] != '_' || i == 0 || !text[i - 1].isLetterOrDigit()
                if (close > i + delimiter.length && wordBound && !text[i + delimiter.length].isWhitespace()) {
                    flush()
                    val inner = when (delimiter) {
                        "***", "___" -> style.copy(bold = true, italic = true)
                        "**", "__" -> style.copy(bold = true)
                        "~~" -> style.copy(strike = true)
                        else -> style.copy(italic = true)
                    }
                    inline(text.substring(i + delimiter.length, close), inner, out, literals, base + i + delimiter.length)
                    i = close + delimiter.length
                    continue
                }
                plain.append(delimiter)
                i += delimiter.length
                continue
            }
            plain.append(c)
            i++
        }
        flush()
    }

    /** O endereço sem a pontuação da frase que vem colada no fim dele. */
    private fun withoutTrailingPunctuation(address: String) = address.trimEnd('.', ',', ')', '!', '?', ';', ':', '*', '_', '~', '|')

    /**
     * Se o `www.` em [at] começa um link, pelas bordas do cliente de terminal: não no meio de uma palavra nem de um
     * endereço maior (depois de letra, dígito, caractere fora do ASCII ou de `/ . - _ @ :`, como em `a@www.x.com`), e com
     * uma letra ou dígito (ou caractere fora do ASCII) logo depois do ponto, o começo do nome do site.
     */
    private fun wwwStartsLink(text: String, at: Int): Boolean {
        // Um marcador de spoiler antes (`||www.x.test||`) não conta: é só o `||` que o originou.
        val before = text.getOrNull(at - 1)?.takeUnless { it == SPOILER_OPEN || it == SPOILER_CLOSE }
        if (before != null && (before.isAsciiAlphanumeric() || before.code >= NON_ASCII || before in "/.-_@:")) return false
        val host = text[at + "www.".length]
        return host.isAsciiAlphanumeric() || host.code >= NON_ASCII
    }

    private fun Char.isAsciiAlphanumeric() = this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9'

    private const val NON_ASCII = 0x80

    /** Posição do fechamento de [delimiter] a partir de [from], ou -1. */
    private fun closing(text: String, from: Int, delimiter: String): Int {
        var i = from
        while (i < text.length) {
            val at = text.indexOf(delimiter, i)
            if (at < 0) return -1
            val escaped = at > 0 && text[at - 1] == '\\'
            val afterSpace = at > 0 && text[at - 1].isWhitespace()
            // Para `*` e `_` simples, o fechamento não pode ser parte de um delimitador maior.
            val partOfLonger = delimiter.length == 1 && text.getOrNull(at + 1) == delimiter[0]
            val midWord = delimiter[0] == '_' && text.getOrNull(at + delimiter.length)?.isLetterOrDigit() == true
            if (!escaped && !afterSpace && !partOfLonger && !midWord) return at
            i = at + if (partOfLonger) 2 else 1
        }
        return -1
    }

    private fun merge(spans: List<TextSpan>): List<TextSpan> {
        val out = ArrayList<TextSpan>()
        for (span in spans) {
            if (span.text.isEmpty()) continue
            val last = out.lastOrNull()
            if (last != null && last.link == null && last.mentionUserId == null && !last.everyone && last.copy(text = "") == span.copy(text = "")) {
                out[out.lastIndex] = last.copy(text = last.text + span.text)
            } else {
                out += span
            }
        }
        return out
    }
}
