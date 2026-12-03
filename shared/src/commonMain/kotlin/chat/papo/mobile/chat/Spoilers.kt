package chat.papo.mobile.chat

import chat.papo.mobile.data.api.AttachmentDto
import chat.papo.mobile.data.api.EmbedDto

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
