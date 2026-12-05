package chat.papo.mobile.chat

import kotlin.math.max
import kotlin.math.min

/**
 * O que a barra de formatação do compositor aplica ao trecho selecionado: só o que o [Markdown] já mostra (o subconjunto do
 * cliente web). Cada formato liga e desliga ([toggleFormat]).
 */
enum class MarkdownFormat {
    /** `||texto||`. */
    Spoiler,

    /** `**texto**`. */
    Bold,

    /** `*texto*`. */
    Italic,

    /** `~~texto~~`. */
    Strike,

    /** `` `texto` ``, código em linha. */
    Code,

    /** Três crases em linhas próprias, antes e depois do trecho. */
    CodeBlock,

    /** `> ` no começo de cada linha. */
    Quote,

    /** `[texto](endereço)`. */
    Link,

    /** `- ` no começo de cada linha. */
    Bullets,

    /** `1. `, `2. `... no começo de cada linha. */
    Numbers,
}

/** O novo texto do compositor depois de [toggleFormat] e a seleção dele, que continua sobre o mesmo trecho de antes. */
data class FormatEdit(val text: String, val selectionStart: Int, val selectionEnd: Int)

/** A seleção de [start] até [end] (sem incluir o fim) não está vazia e cabe em [text]. */
private fun validSelection(text: String, start: Int, end: Int) = start >= 0 && end <= text.length && start < end

/**
 * O trecho de [start] até [end] de [text] já tem o [format]? É o que [toggleFormat] tira em vez de pôr, e o que a barra mostra
 * como ligado. Os marcadores podem estar dentro da seleção ou colados fora dela; num formato de linha (citação, listas) vale
 * quando todas as linhas com texto da seleção têm o prefixo. Seleção vazia ou fora do texto não tem formato.
 */
fun isFormatted(format: MarkdownFormat, text: String, start: Int, end: Int): Boolean {
    if (!validSelection(text, start, end)) return false
    return when (format) {
        MarkdownFormat.Spoiler -> wrapped(text, start, end, "||") != null
        MarkdownFormat.Strike -> wrapped(text, start, end, "~~") != null
        MarkdownFormat.Code -> wrapped(text, start, end, "`") != null
        MarkdownFormat.Bold -> stars(text, start, end).level >= BOLD_STARS
        MarkdownFormat.Italic -> stars(text, start, end).level % 2 == 1
        MarkdownFormat.CodeBlock -> fenceAround(text, start, end) != null
        MarkdownFormat.Link -> linkAround(text, start, end) != null
        MarkdownFormat.Quote -> lineScan(text, start, end, QUOTE)?.present == true
        MarkdownFormat.Bullets -> lineScan(text, start, end, BULLETS)?.present == true
        MarkdownFormat.Numbers -> lineScan(text, start, end, NUMBERS)?.present == true
    }
}

/**
 * Liga ou desliga o [format] no trecho de [start] até [end] de [text] (posições do texto como o autor o vê): se já está assim
 * ([isFormatted]) tira, senão põe, e a seleção volta sobre o mesmo texto de dentro. Devolve nulo quando não há o que mudar
 * (seleção vazia, fora do texto ou só de linhas em branco num formato de linha).
 */
fun toggleFormat(format: MarkdownFormat, text: String, start: Int, end: Int): FormatEdit? {
    if (!validSelection(text, start, end)) return null
    return when (format) {
        MarkdownFormat.Spoiler -> toggleWrap(text, start, end, "||")
        MarkdownFormat.Strike -> toggleWrap(text, start, end, "~~")
        MarkdownFormat.Code -> toggleWrap(text, start, end, "`")
        MarkdownFormat.Bold -> toggleStars(text, start, end, BOLD_STARS)
        MarkdownFormat.Italic -> toggleStars(text, start, end, ITALIC_STARS)
        MarkdownFormat.CodeBlock -> toggleFence(text, start, end)
        MarkdownFormat.Link -> toggleLink(text, start, end)
        MarkdownFormat.Quote -> toggleLines(text, start, end, QUOTE)
        MarkdownFormat.Bullets -> toggleLines(text, start, end, BULLETS)
        MarkdownFormat.Numbers -> toggleLines(text, start, end, NUMBERS)
    }
}

// --- Marcadores iguais dos dois lados (`||`, `~~`, `` ` ``)

/** Onde começam os [marker] da esquerda e da direita que cercam uma seleção. */
private class Wrap(val left: Int, val right: Int)

/**
 * Os [marker] que cercam [start] até [end]: o da esquerda dentro da seleção (ela começa por ele) ou colado antes dela, e o da
 * direita do mesmo jeito; cada lado pode ser de um jeito. Dentro da seleção os dois lados não podem ser os mesmos caracteres
 * (`|||` não tem dois pares). Fora da seleção o marcador pode estar depois de marcadores de outros formatos colados nela
 * ([INLINE_MARKS]): em `||**x**||`, com `x` selecionado, o spoiler é o `||` de fora. Um marcador de um caractere que faz parte
 * de uma sequência maior (as três crases de um bloco de código) não conta. Nulo se falta um dos lados.
 */
private fun wrapped(text: String, start: Int, end: Int, marker: String): Wrap? {
    val m = marker.length
    val leftInside = text.startsWith(marker, start) && start + m <= end
    val left = if (leftInside) start else markerBefore(text, start, marker) ?: return null
    val rightInside = end - m >= max(left + m, start) && text.startsWith(marker, end - m)
    val right = if (rightInside) end - m else markerAfter(text, end, marker) ?: return null
    if (m == 1 && (partOfRun(text, left, marker[0]) || partOfRun(text, right, marker[0]))) return null
    return Wrap(left, right)
}

/** Os caracteres dos marcadores de formato em linha: negrito e itálico, riscado, spoiler e código. */
private const val INLINE_MARKS = "*~|`"

/** Onde começa o [marker] mais perto de [start] na sequência de marcadores ([INLINE_MARKS]) colada antes dele. */
private fun markerBefore(text: String, start: Int, marker: String): Int? {
    var from = start
    while (from > 0 && text[from - 1] in INLINE_MARKS) from--
    val at = text.lastIndexOf(marker, start - marker.length)
    return at.takeIf { it >= from }
}

/** Onde começa o [marker] mais perto de [end] na sequência de marcadores ([INLINE_MARKS]) colada depois dele. */
private fun markerAfter(text: String, end: Int, marker: String): Int? {
    var to = end
    while (to < text.length && text[to] in INLINE_MARKS) to++
    val at = text.indexOf(marker, end)
    return at.takeIf { it >= 0 && it + marker.length <= to }
}

/** O caractere [c] em [at] tem outro igual colado, antes ou depois: faz parte de uma sequência. */
private fun partOfRun(text: String, at: Int, c: Char) = text.getOrNull(at - 1) == c || text.getOrNull(at + 1) == c

private fun toggleWrap(text: String, start: Int, end: Int, marker: String): FormatEdit {
    val m = marker.length
    val wrap = wrapped(text, start, end, marker)
        ?: return FormatEdit(
            text.substring(0, start) + marker + text.substring(start, end) + marker + text.substring(end),
            start + m,
            end + m,
        )
    val out = text.substring(0, wrap.left) + text.substring(wrap.left + m, wrap.right) + text.substring(wrap.right + m)
    // A seleção continua sobre o mesmo texto: cada posição recua o que foi tirado antes dela.
    fun shifted(at: Int) = at - (if (wrap.left < at) m else 0) - (if (wrap.right < at) m else 0)
    return FormatEdit(out, shifted(start), shifted(end))
}

// --- Negrito e itálico: os dois usam `*`, e `***` é os dois

private const val BOLD_STARS = 2
private const val ITALIC_STARS = 1

/**
 * Os asteriscos que ficam junto da seleção: [leftOut] colados antes dela e [leftIn] no começo dela, [rightIn] no fim dela e
 * [rightOut] colados depois. A sequência da esquerda ([leftOut] + [leftIn]) e a da direita são a ênfase do texto de dentro.
 */
private class Stars(
    val leftOut: Int,
    val leftIn: Int,
    val rightIn: Int,
    val rightOut: Int,
    /** Marcadores de outros formatos (`||`, `~~`, `` ` ``) entre a seleção e os asteriscos de fora, à esquerda e à direita. */
    val leftGap: Int = 0,
    val rightGap: Int = 0,
) {
    /** Quantos asteriscos cada lado tem a menos: 1 é itálico, 2 é negrito e 3 os dois (`***`). */
    val level: Int get() = min(leftOut + leftIn, rightIn + rightOut)
}

private fun stars(text: String, start: Int, end: Int): Stars {
    val selected = text.substring(start, end)
    val leftIn = selected.takeWhile { it == '*' }.length
    // Uma seleção só de asteriscos não tem um lado de dentro à direita.
    val rightIn = if (leftIn == selected.length) 0 else selected.takeLastWhile { it == '*' }.length
    // Sem asteriscos na ponta da seleção, os de fora podem vir depois de outros marcadores: `**||x||**`.
    val leftGap = if (leftIn == 0) gapBefore(text, start) else 0
    val rightGap = if (rightIn == 0) gapAfter(text, end) else 0
    var leftOut = 0
    while (start - leftGap - 1 - leftOut >= 0 && text[start - leftGap - 1 - leftOut] == '*') leftOut++
    var rightOut = 0
    while (end + rightGap + rightOut < text.length && text[end + rightGap + rightOut] == '*') rightOut++
    return Stars(leftOut, leftIn, rightIn, rightOut, leftGap, rightGap)
}

/** Quantos marcadores que não são asteriscos (`|`, `~`, `` ` ``) estão colados antes de [start]. */
private fun gapBefore(text: String, start: Int): Int {
    var n = 0
    while (start - 1 - n >= 0 && text[start - 1 - n] in OTHER_MARKS) n++
    return n
}

/** Quantos marcadores que não são asteriscos (`|`, `~`, `` ` ``) estão colados depois de [end]. */
private fun gapAfter(text: String, end: Int): Int {
    var n = 0
    while (end + n < text.length && text[end + n] in OTHER_MARKS) n++
    return n
}

private const val OTHER_MARKS = "~|`"

/**
 * Põe ou tira [width] asteriscos (2 do negrito, 1 do itálico) dos dois lados do texto de dentro, que é a seleção sem os
 * asteriscos das pontas. O negrito está ligado com 2 ou mais asteriscos de cada lado; o itálico, com um número ímpar. Assim `**x**`
 * em itálico vira `***x***`, e o negrito de `***x***` deixa `*x*`.
 */
private fun toggleStars(text: String, start: Int, end: Int, width: Int): FormatEdit {
    val stars = stars(text, start, end)
    val coreStart = start + stars.leftIn
    val coreEnd = end - stars.rightIn
    val present = if (width == BOLD_STARS) stars.level >= BOLD_STARS else stars.level % 2 == 1
    if (!present) {
        val mark = "*".repeat(width)
        val out = text.substring(0, coreStart) + mark + text.substring(coreStart, coreEnd) + mark + text.substring(coreEnd)
        return FormatEdit(out, coreStart + width, coreEnd + width)
    }
    // Tira do começo da sequência da esquerda e do fim da da direita: o texto sobra igual, e o de dentro não se mexe.
    val leftFrom = start - stars.leftGap - stars.leftOut
    val rightTo = end + stars.rightGap + stars.rightOut
    val out = text.substring(0, leftFrom) + text.substring(leftFrom + width, coreStart) + text.substring(coreStart, coreEnd) +
        text.substring(coreEnd, rightTo - width) + text.substring(rightTo)
    return FormatEdit(out, coreStart - width, coreEnd - width)
}

// --- Bloco de código

private val fenceHead = Regex("^```[^\\n`]*\\n")
private val fenceLine = Regex("^```[^\\n`]*$")
private const val FENCE_TAIL = "\n```"

/** As duas faixas do texto que são a cerca de um bloco de código: a de abertura e a de fechamento, a tirar. */
private class Fence(val openFrom: Int, val openTo: Int, val closeFrom: Int, val closeTo: Int)

/**
 * A cerca que cerca [start] até [end]: dentro da seleção (ela começa pela linha das três crases e termina pelas três crases
 * de uma linha própria) ou nas linhas coladas fora dela. As crases da abertura podem trazer o nome da linguagem.
 */
private fun fenceAround(text: String, start: Int, end: Int): Fence? {
    val selected = text.substring(start, end)
    val head = fenceHead.find(selected)
    if (head != null && selected.length >= head.value.length + FENCE_TAIL.length && selected.endsWith(FENCE_TAIL)) {
        return Fence(start, start + head.value.length, end - FENCE_TAIL.length, end)
    }
    if (start == 0 || text[start - 1] != '\n') return null
    val openFrom = text.lastIndexOf('\n', start - 2) + 1
    if (!fenceLine.matches(text.substring(openFrom, start - 1))) return null
    val afterClose = end + FENCE_TAIL.length
    if (!text.startsWith(FENCE_TAIL, end) || (afterClose < text.length && text[afterClose] != '\n')) return null
    return Fence(openFrom, start, end, afterClose)
}

/**
 * Cerca a seleção com três crases em linhas próprias (uma quebra a mais antes e depois quando a seleção está no meio de uma
 * linha) ou, se já está cercada, tira as linhas das crases.
 */
private fun toggleFence(text: String, start: Int, end: Int): FormatEdit {
    val fence = fenceAround(text, start, end)
    if (fence != null) {
        val inner = text.substring(fence.openTo, fence.closeFrom)
        val out = text.substring(0, fence.openFrom) + inner + text.substring(fence.closeTo)
        return FormatEdit(out, fence.openFrom, fence.openFrom + inner.length)
    }
    val before = if (start > 0 && text[start - 1] != '\n') "\n" else ""
    val after = if (end < text.length && text[end] != '\n') "\n" else ""
    val opening = "$before```\n"
    val out = text.substring(0, start) + opening + text.substring(start, end) + FENCE_TAIL + after + text.substring(end)
    return FormatEdit(out, start + opening.length, end + opening.length)
}

// --- Link

private val wholeLink = Regex("^\\[([^\\]\\n]*)]\\(([^\\s)]*)\\)$")
private val urlOnly = Regex("^https?://\\S+$")
private val linkTail = Regex("^\\]\\([^\\s)]*\\)")
private const val LINK_PLACEHOLDER = "https://"

/** O que tirar de um link para ficar só com o texto dele: a faixa do `[` e a do `](endereço)`, e o texto de dentro. */
private class LinkParts(val from: Int, val textFrom: Int, val textTo: Int, val to: Int)

/** O link que [start] até [end] é por inteiro (`[texto](endereço)` selecionado) ou o texto de um, com o `[` colado antes e o `](endereço)` depois. */
private fun linkAround(text: String, start: Int, end: Int): LinkParts? {
    val whole = wholeLink.matchEntire(text.substring(start, end))
    if (whole != null) {
        // O texto começa logo depois do `[` do começo (a expressão é ancorada): a faixa sai do tamanho dele. `MatchGroup.range`
        // só existe na JVM.
        val label = whole.groupValues[1]
        return LinkParts(start, start + 1, start + 1 + label.length, end)
    }
    if (start == 0 || text[start - 1] != '[') return null
    val tail = linkTail.find(text.substring(end)) ?: return null
    return LinkParts(start - 1, start, end, end + tail.value.length)
}

/**
 * Faz da seleção o texto de um link, `[texto](https://)`, com o `https://` selecionado para a pessoa digitar ou colar o
 * endereço. Se a seleção já é um endereço `http` ou `https`, vira `[](endereço)` com o cursor dentro dos colchetes. Se já é um
 * link, tira o link e deixa o texto.
 */
private fun toggleLink(text: String, start: Int, end: Int): FormatEdit {
    val link = linkAround(text, start, end)
    if (link != null) {
        val label = text.substring(link.textFrom, link.textTo)
        return FormatEdit(text.substring(0, link.from) + label + text.substring(link.to), link.from, link.from + label.length)
    }
    val selected = text.substring(start, end)
    if (urlOnly.matches(selected)) {
        return FormatEdit(text.substring(0, start) + "[](" + selected + ")" + text.substring(end), start + 1, start + 1)
    }
    val addressAt = start + 1 + selected.length + 2
    val out = text.substring(0, start) + "[" + selected + "](" + LINK_PLACEHOLDER + ")" + text.substring(end)
    return FormatEdit(out, addressAt, addressAt + LINK_PLACEHOLDER.length)
}

// --- Prefixos de linha: citação e listas

/**
 * Um prefixo de linha. [own] reconhece o dele no começo da linha e [other] o da outra lista, que ele troca ao pôr o seu; [make]
 * dá o prefixo da linha de número [number] (de 1, contando só as linhas com texto); [numbered] diz que os que já estão
 * são refeitos na ordem.
 */
private class LinePrefix(val own: Regex, val other: Regex?, val numbered: Boolean, val make: (number: Int) -> String)

private val QUOTE = LinePrefix(Regex("^(?:> |>$)"), null, false) { "> " }
private val BULLETS = LinePrefix(Regex("^[-*+] "), Regex("^\\d{1,9}[.)] "), false) { "- " }
private val NUMBERS = LinePrefix(Regex("^\\d{1,9}[.)] "), Regex("^[-*+] "), true) { "$it. " }

/** Uma linha do texto: onde ela começa e o que tem. */
private data class TextLine(val at: Int, val line: String)

/** A troca no começo de uma linha: [removed] caracteres a partir de [at] viram [inserted]. */
private class LineEdit(val at: Int, val removed: Int, val inserted: String)

/** As linhas que [start] até [end] tocam, as que têm texto, e se todas elas já têm o prefixo. */
private class LineScan(val from: Int, val to: Int, val content: List<TextLine>, val present: Boolean)

/**
 * As linhas inteiras de [text] que a seleção toca: da que tem o [start] à que tem o fim dela (uma seleção que termina logo depois
 * de uma quebra não toca a linha de baixo). Nulo se nenhuma tem texto.
 */
private fun lineScan(text: String, start: Int, end: Int, kind: LinePrefix): LineScan? {
    val from = text.lastIndexOf('\n', start - 1) + 1
    val anchor = if (end > start && text[end - 1] == '\n') end - 1 else end
    val to = text.indexOf('\n', anchor).let { if (it < 0) text.length else it }
    var at = from
    val content = ArrayList<TextLine>()
    for (line in text.substring(from, to).split('\n')) {
        if (line.isNotBlank()) content += TextLine(at, line)
        at += line.length + 1
    }
    if (content.isEmpty()) return null
    return LineScan(from, to, content, content.all { kind.own.find(it.line) != null })
}

private fun Regex?.lengthAt(line: String): Int = this?.find(line)?.value?.length ?: 0

/**
 * Põe o prefixo em cada linha com texto que a seleção toca, ou o tira de todas se todas já o têm. Linhas em branco ficam como
 * estão. A citação e a lista com marcadores deixam como estão as linhas que já têm o prefixo; a numerada refaz os números
 * em ordem; cada lista troca o marcador da outra.
 */
private fun toggleLines(text: String, start: Int, end: Int, kind: LinePrefix): FormatEdit? {
    val scan = lineScan(text, start, end, kind) ?: return null
    val edits = ArrayList<LineEdit>()
    var number = 1
    for ((at, line) in scan.content) {
        val own = kind.own.lengthAt(line)
        when {
            scan.present -> edits += LineEdit(at, own, "")
            kind.numbered -> edits += LineEdit(at, max(own, kind.other.lengthAt(line)), kind.make(number++))
            own == 0 -> edits += LineEdit(at, kind.other.lengthAt(line), kind.make(1))
        }
    }
    val out = StringBuilder(text.length + edits.size * 4)
    var copied = 0
    for (edit in edits) {
        out.append(text, copied, edit.at).append(edit.inserted)
        copied = edit.at + edit.removed
    }
    out.append(text, copied, text.length)
    return FormatEdit(out.toString(), shifted(edits, start), shifted(edits, end))
}

/** [position] do texto de antes, no texto depois das [edits]; o que cai dentro de um prefixo trocado fica logo depois do novo. */
private fun shifted(edits: List<LineEdit>, position: Int): Int {
    var delta = 0
    for (edit in edits) {
        when {
            position < edit.at -> break
            position >= edit.at + edit.removed -> delta += edit.inserted.length - edit.removed
            else -> return edit.at + delta + edit.inserted.length
        }
    }
    return position + delta
}
