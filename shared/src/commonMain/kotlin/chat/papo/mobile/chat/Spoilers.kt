package chat.papo.mobile.chat

import chat.papo.mobile.data.api.AttachmentDto
import chat.papo.mobile.data.api.EmbedDto

/** O que cerca um spoiler no texto da mensagem: `||texto||`. */
private const val SPOILER_PIPES = "||"

/**
 * O resultado de [toggleSpoiler]: o novo [text] do compositor e a seleção dele, que continua sobre o mesmo trecho de antes
 * (sem os `||`, ou dentro deles).
 */
data class SpoilerEdit(val text: String, val selectionStart: Int, val selectionEnd: Int)

/**
 * Se [toggleSpoiler] vai tirar o spoiler da seleção em vez de pôr: ela já está entre `||` (dentro dela ou logo fora). O botão
 * do compositor mostra o ícone de acordo.
 */
fun isSpoilered(text: String, start: Int, end: Int): Boolean = spoilerPipes(text, start, end) != null

/**
 * Liga ou desliga o spoiler do trecho selecionado do compositor, de [start] até [end] (sem incluir [end], `start < end`, em
 * posições do texto como o autor o vê). Já entre `||` (os dois de cada lado, dentro da seleção ou colados fora dela, e
 * cada lado pode ser de um jeito), tira os dois; senão cerca a seleção com `||`. A seleção volta sobre o mesmo trecho.
 * Seleção vazia, ou fora do texto, não muda nada (devolve nulo).
 */
fun toggleSpoiler(text: String, start: Int, end: Int): SpoilerEdit? {
    if (start < 0 || end > text.length || start >= end) return null
    val pipes = spoilerPipes(text, start, end)
        ?: return SpoilerEdit(
            text.substring(0, start) + SPOILER_PIPES + text.substring(start, end) + SPOILER_PIPES + text.substring(end),
            start + SPOILER_PIPES.length,
            end + SPOILER_PIPES.length,
        )
    val out = StringBuilder(text.length)
    out.append(text, 0, pipes.leftAt).append(text, pipes.leftAt + SPOILER_PIPES.length, pipes.rightAt)
    out.append(text, pipes.rightAt + SPOILER_PIPES.length, text.length)
    val innerStart = pipes.leftAt
    return SpoilerEdit(out.toString(), innerStart, innerStart + pipes.innerEnd - pipes.innerStart)
}

/** Onde estão os `||` da esquerda e da direita de uma seleção, e o texto entre eles (de [innerStart] até [innerEnd], no texto de antes). */
private class SpoilerPipes(val leftAt: Int, val rightAt: Int, val innerStart: Int, val innerEnd: Int)

private fun spoilerPipes(text: String, start: Int, end: Int): SpoilerPipes? {
    if (start < 0 || end > text.length || start >= end) return null
    val length = SPOILER_PIPES.length
    // Dentro da seleção, os dois lados não podem ser os mesmos caracteres (`|||` não tem dois pares).
    val leftInside = text.startsWith(SPOILER_PIPES, start) && start + length <= end
    val leftOutside = start >= length && text.startsWith(SPOILER_PIPES, start - length)
    val left = if (leftInside) start else if (leftOutside) start - length else return null
    val leftEnd = left + length
    val rightInside = end - length >= leftEnd.coerceAtLeast(start) && text.startsWith(SPOILER_PIPES, end - length)
    val rightOutside = text.startsWith(SPOILER_PIPES, end)
    val right = if (rightInside) end - length else if (rightOutside) end else return null
    return SpoilerPipes(left, right, leftEnd, right)
}

/**
 * O embed é a prévia de um link que só aparece dentro de spoilers que ainda estão escondidos ([hidden], de
 * [Markdown.hiddenLinks]): a prévia mostraria o que o spoiler cobre, então espera até ele ser mostrado. Compara o endereço
 * sem a barra do fim.
 */
fun EmbedDto.previewsHiddenLink(hidden: Set<String>): Boolean {
    if (hidden.isEmpty()) return false
    val address = url?.trimEnd('/') ?: return false
    return hidden.any { it.trimEnd('/') == address }
}

/**
 * O nome do anexo numa prévia de texto (resposta, última mensagem, busca): o [AttachmentDto.displayName], ou, num spoiler, a
 * máscara ([Markdown.SPOILER_MASK]), porque o nome também diz o que o anexo esconde.
 */
fun AttachmentDto.previewName(): String = if (isSpoiler) Markdown.SPOILER_MASK else displayName
