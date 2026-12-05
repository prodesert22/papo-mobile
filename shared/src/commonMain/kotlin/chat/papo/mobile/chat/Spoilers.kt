package chat.papo.mobile.chat

import chat.papo.mobile.data.api.AttachmentDto
import chat.papo.mobile.data.api.EmbedDto

/**
 * O embed pode ser a prévia de um link que só aparece dentro de spoilers que ainda estão escondidos ([hidden], de
 * [Markdown.hiddenLinks]): a prévia mostraria o que o spoiler cobre, então espera até ele ser mostrado. O endereço de uma
 * prévia de link (`source_type` `link`) é o que a página declara (`og:url`) ou o normalizado do cache do servidor, não o que
 * foi digitado (`youtu.be/x` vira `www.youtube.com/watch?v=x`): então, com algum link escondido, ela só aparece se bate com
 * um link à vista ([shown], de [Markdown.linksIn]). Um embed que a mensagem mandou (`custom`) só espera se o endereço é o
 * de um link escondido. Compara sem diferença de maiúsculas no esquema e no servidor, sem o `www.` e sem a barra do fim.
 */
fun EmbedDto.previewsHiddenLink(hidden: Set<String>, shown: Collection<String>): Boolean {
    if (hidden.isEmpty()) return false
    val address = url?.let(::comparableUrl)
    if (address != null && hidden.any { comparableUrl(it) == address }) return true
    return sourceType == "link" && (address == null || shown.none { comparableUrl(it) == address })
}

/** [url] para comparar com outro: esquema e servidor em minúsculas, sem o `www.` e sem a barra do fim. */
internal fun comparableUrl(url: String): String {
    val trimmed = url.trimEnd('/')
    val scheme = trimmed.indexOf("://")
    if (scheme < 0) return trimmed
    val hostEnd = trimmed.indexOfAny(charArrayOf('/', '?', '#'), scheme + 3).let { if (it < 0) trimmed.length else it }
    val host = trimmed.substring(scheme + 3, hostEnd).lowercase().removePrefix("www.")
    return trimmed.substring(0, scheme).lowercase() + "://" + host + trimmed.substring(hostEnd)
}

/**
 * O nome do anexo numa prévia de texto (resposta, última mensagem, busca): o [AttachmentDto.displayName], ou, num spoiler, a
 * máscara ([Markdown.SPOILER_MASK]), porque o nome também diz o que o anexo esconde.
 */
fun AttachmentDto.previewName(): String = if (isSpoiler) Markdown.SPOILER_MASK else displayName
