package chat.papo.mobile.chat

import chat.papo.mobile.data.api.EmbedAuthorDto
import chat.papo.mobile.data.api.EmbedAuthorInput
import chat.papo.mobile.data.api.EmbedDto
import chat.papo.mobile.data.api.EmbedFieldDto
import chat.papo.mobile.data.api.EmbedFieldInput
import chat.papo.mobile.data.api.EmbedFooterDto
import chat.papo.mobile.data.api.EmbedFooterInput
import chat.papo.mobile.data.api.EmbedInput
import chat.papo.mobile.data.api.EmbedMediaDto
import chat.papo.mobile.data.api.EmbedMediaInput
import chat.papo.mobile.data.api.OutgoingEmbed
import chat.papo.mobile.data.api.OutgoingFile
import chat.papo.mobile.data.api.renamed

// Limites do embed customizado. A OpenAPI (`EmbedInput`) os dá, e o backend (`services/embeds.go`, `embeds_custom.go`) os
// confere: contam pontos de código, depois de a mensagem chegar inteira. O app confere antes de enfileirar.

/** Embeds por mensagem, somando os de link que o servidor extrai do texto. O app manda um só. */
const val MAX_EMBEDS_PER_MESSAGE = 10
const val MAX_EMBED_TITLE = 256
const val MAX_EMBED_DESCRIPTION = 4192
const val MAX_EMBED_FIELDS = 25
const val MAX_EMBED_FIELD_NAME = 256
const val MAX_EMBED_FIELD_VALUE = 1024
const val MAX_EMBED_AUTHOR = 256

/** O servidor não dá limite próprio ao `site_name`: usa o do nome do autor. */
const val MAX_EMBED_SITE_NAME = 256
const val MAX_EMBED_FOOTER = 2048

/** A soma do título, da descrição, do nome do autor, do rodapé e dos campos (nomes e valores); o `site_name` não entra. */
const val MAX_EMBED_TOTAL_TEXT = 6000
const val MAX_EMBED_URL = 2048

/** Os tipos de vídeo que o servidor aceita; o `mime_type` é obrigatório no vídeo. */
val EMBED_VIDEO_TYPES = listOf("video/mp4", "video/webm", "video/ogg")

/** Os tipos de imagem que o servidor processa (`isProcessableImage`); a galeria do embed só vale com eles. */
val EMBED_IMAGE_TYPES = listOf("image/jpeg", "image/png", "image/webp", "image/gif")

/** As cores da paleta do editor, em `#RRGGBB`. */
val EMBED_COLORS = listOf("#E53935", "#FB8C00", "#FDD835", "#43A047", "#00ACC1", "#1E88E5", "#8E24AA", "#757575")

/** O id do embed que a prévia desenha: nunca é pedido ao servidor. */
const val PREVIEW_EMBED_ID = "preview"

/** Um campo do formulário. [id] é estável (não muda ao reordenar) e só serve para a tela e para apontar um problema. */
data class EmbedFormField(val id: Int, val name: String = "", val value: String = "", val inline: Boolean = false)

/** Uma imagem do embed: a [file] escolhida na galeria, que vale mais, ou o endereço [url] que o servidor baixa. */
data class EmbedFormMedia(val url: String = "", val file: OutgoingFile? = null) {
    val isSet: Boolean get() = file != null || url.isNotBlank()
}

/** Tudo o que se preenche no editor de embed, como texto digitado: a validação e o envio partem daqui. */
data class EmbedForm(
    val title: String = "",
    val url: String = "",
    val description: String = "",
    val color: String = "",
    val siteName: String = "",
    val authorName: String = "",
    val authorUrl: String = "",
    val authorIconUrl: String = "",
    val fields: List<EmbedFormField> = emptyList(),
    val image: EmbedFormMedia = EmbedFormMedia(),
    val thumbnail: EmbedFormMedia = EmbedFormMedia(),
    val videoUrl: String = "",
    val videoType: String = "",
    val footer: String = "",
)

/** Onde um problema aparece na tela. */
sealed interface EmbedSpot {
    data object Title : EmbedSpot
    data object Url : EmbedSpot
    data object Description : EmbedSpot
    data object Color : EmbedSpot
    data object SiteName : EmbedSpot
    data object AuthorName : EmbedSpot
    data object AuthorUrl : EmbedSpot
    data object AuthorIcon : EmbedSpot
    data object Footer : EmbedSpot
    data object Image : EmbedSpot
    data object Thumbnail : EmbedSpot
    data object VideoUrl : EmbedSpot
    data object VideoType : EmbedSpot

    /** A lista de campos como um todo. */
    data object Fields : EmbedSpot
    data class FieldName(val id: Int) : EmbedSpot
    data class FieldValue(val id: Int) : EmbedSpot

    /** O embed todo: a soma do texto, ou o embed vazio. */
    data object Whole : EmbedSpot
}

/** O que está errado num ponto do formulário. */
sealed interface EmbedProblem {
    /** Passa de [limit] caracteres (pontos de código). */
    data class TooLong(val limit: Int) : EmbedProblem

    /** Não é um endereço `http` ou `https` que o servidor aceita: com servidor, sem usuário e sem porta que não seja a padrão. */
    data object BadUrl : EmbedProblem

    /** É um endereço `http`, e o servidor só baixa por `https`. */
    data object NotHttps : EmbedProblem

    data object BadColor : EmbedProblem

    /** Falta o nome do autor: o cartão só mostra o autor com nome. */
    data object NeedsName : EmbedProblem

    /** Só o nome ou só o valor do campo está preenchido. */
    data object FieldIncomplete : EmbedProblem

    data object NeedsVideoType : EmbedProblem

    /** A imagem escolhida não é JPEG, PNG, WebP nem GIF. */
    data object BadImageType : EmbedProblem

    /** O provedor perdeu o arquivo escolhido. */
    data object Unavailable : EmbedProblem

    data class TooManyFields(val limit: Int) : EmbedProblem

    /** A soma do texto passa de [limit]. */
    data class TotalTooLong(val limit: Int) : EmbedProblem

    /** Os arquivos do embed e os do compositor, juntos, passam dos limites de uma mensagem. */
    data class Attachments(val problem: AttachmentProblem) : EmbedProblem

    /** Nada que apareça no cartão: o servidor aceitaria, mas a mensagem sairia vazia. */
    data object Empty : EmbedProblem
}

data class EmbedIssue(val spot: EmbedSpot, val problem: EmbedProblem)

/**
 * Os problemas do formulário, na ordem em que a tela os mostra; vazio quando o embed pode sair. [otherFiles] são os
 * anexos do compositor: os arquivos que o embed cita saem junto deles, e contam nos mesmos limites da mensagem.
 */
fun EmbedForm.validate(otherFiles: List<OutgoingFile> = emptyList()): List<EmbedIssue> {
    val issues = ArrayList<EmbedIssue>()
    textIssues(issues)
    linkIssues(issues)
    fieldIssues(issues)
    mediaIssues(issues, otherFiles)
    if (!hasContent()) issues += EmbedIssue(EmbedSpot.Whole, EmbedProblem.Empty)
    if (totalText() > MAX_EMBED_TOTAL_TEXT) issues += EmbedIssue(EmbedSpot.Whole, EmbedProblem.TotalTooLong(MAX_EMBED_TOTAL_TEXT))
    return issues
}

/**
 * O embed pronto para o envio, ou null se [validate] acha problema. Os arquivos escolhidos na galeria saem renomeados
 * (`embed-image.png`, `embed-thumbnail.jpg`) e o JSON os cita por esse nome; um nome que já está em [takenNames] (os
 * anexos do compositor) ganha um número, porque o servidor exige um arquivo só por nome. Texto só de espaços é como vazio.
 */
fun EmbedForm.toOutgoing(takenNames: Set<String> = emptySet(), otherFiles: List<OutgoingFile> = emptyList()): OutgoingEmbed? {
    if (validate(otherFiles).isNotEmpty()) return null
    val taken = takenNames.toMutableSet()
    val files = ArrayList<OutgoingFile>()
    fun media(role: String, media: EmbedFormMedia): EmbedMediaInput? {
        val file = media.file
        if (file != null) {
            val named = file.renamed(embedFileName(role, file, taken))
            taken += named.name
            files += named
            return EmbedMediaInput(attachmentName = named.name)
        }
        return webLink(media.url)?.let { EmbedMediaInput(url = it) }
    }
    val author = authorName.clean()?.let { EmbedAuthorInput(name = it, url = webLink(authorUrl), iconUrl = webLink(authorIconUrl)) }
    val input = EmbedInput(
        title = title.clean(),
        description = description.clean(),
        url = webLink(url),
        color = normalizedColor(color),
        siteName = siteName.clean(),
        author = author,
        footer = footer.clean()?.let { EmbedFooterInput(it) },
        image = media("image", image),
        thumbnail = media("thumbnail", thumbnail),
        video = webLink(videoUrl)?.let { EmbedMediaInput(url = it, mimeType = videoType) },
        fields = fields.filter { it.isComplete() }.map { EmbedFieldInput(it.name.trim(), it.value.trim(), it.inline) },
    )
    return OutgoingEmbed(input, files)
}

/**
 * O embed como o servidor o devolveria depois de enviado, para o cartão da mensagem desenhar a prévia. Mostra o que está
 * digitado, mesmo com problema: um endereço que o servidor recusaria só não aparece. Nada aqui é pedido a ninguém: as
 * imagens por endereço viram só um [EmbedMediaDto] com a URL, e quem desenha decide o que pôr no lugar.
 */
fun EmbedForm.previewEmbed(): EmbedDto = EmbedDto(
    id = PREVIEW_EMBED_ID,
    sourceType = "custom",
    fetchMethod = "manual",
    siteName = siteName.clean(),
    url = webLink(url),
    title = title.clean(),
    description = description.clean(),
    color = normalizedColor(color),
    author = authorName.clean()?.let {
        EmbedAuthorDto(it, webLink(authorUrl), webLink(authorIconUrl, httpsOnly = true)?.let { icon -> EmbedMediaDto(url = icon) })
    },
    thumbnail = previewMedia(thumbnail),
    image = previewMedia(image),
    video = webLink(videoUrl, httpsOnly = true)?.let { EmbedMediaDto(url = it, mimeType = videoType.ifEmpty { null }) },
    footer = footer.clean()?.let { EmbedFooterDto(it) },
    fields = fields.filter { it.name.isNotBlank() || it.value.isNotBlank() }
        .mapIndexed { position, it -> EmbedFieldDto(position, it.name.trim(), it.value.trim(), it.inline) },
)

/**
 * A imagem que o servidor serve do embed: a miniatura e, sem ela, a imagem (o cartão só mostra uma; ver
 * [embedMediaAspect]). Null sem nenhuma que apareça.
 */
fun EmbedForm.servedMedia(): EmbedFormMedia? = listOf(thumbnail, image).firstOrNull { previewMedia(it) != null }

/** O servidor do endereço [url] (sem porta, em minúsculas), para dizer de onde a imagem virá; null se não é um endereço web. */
fun embedUrlHost(url: String): String? = parseWebUrl(url.trim())?.host?.lowercase()

/** Soma o que o servidor conta nos 6000 caracteres do embed (ver [MAX_EMBED_TOTAL_TEXT]). */
fun EmbedForm.totalText(): Int =
    codePointLength(title.trim()) + codePointLength(description.trim()) + codePointLength(authorName.trim()) +
        codePointLength(footer.trim()) + fields.sumOf { codePointLength(it.name.trim()) + codePointLength(it.value.trim()) }

/** O embed tem algo que o cartão desenha: texto, campo, imagem ou vídeo. Só um endereço, uma cor ou o nome do site não bastam. */
private fun EmbedForm.hasContent(): Boolean =
    title.isNotBlank() || description.isNotBlank() || authorName.isNotBlank() || footer.isNotBlank() ||
        fields.any { it.isComplete() } || image.isSet || thumbnail.isSet || videoUrl.isNotBlank()

/** Põe [field] no fim, se ainda cabe (ver [MAX_EMBED_FIELDS]). */
fun EmbedForm.withField(field: EmbedFormField): EmbedForm =
    if (fields.size >= MAX_EMBED_FIELDS) this else copy(fields = fields + field)

fun EmbedForm.withoutField(id: Int): EmbedForm = copy(fields = fields.filterNot { it.id == id })

fun EmbedForm.withFieldChanged(id: Int, change: (EmbedFormField) -> EmbedFormField): EmbedForm =
    copy(fields = fields.map { if (it.id == id) change(it) else it })

/** Troca o campo [id] de lugar com o vizinho [by] posições adiante (negativo, atrás); no limite da lista não faz nada. */
fun EmbedForm.withFieldMoved(id: Int, by: Int): EmbedForm {
    val from = fields.indexOfFirst { it.id == id }
    val to = from + by
    if (from < 0 || to !in fields.indices) return this
    val moved = fields.toMutableList()
    moved.add(to, moved.removeAt(from))
    return copy(fields = moved)
}

private fun EmbedFormField.isComplete() = name.isNotBlank() && value.isNotBlank()

private fun String.clean(): String? = trim().takeIf { it.isNotEmpty() }

private fun EmbedForm.textIssues(issues: MutableList<EmbedIssue>) {
    issues.limit(EmbedSpot.Title, title, MAX_EMBED_TITLE)
    issues.limit(EmbedSpot.Description, description, MAX_EMBED_DESCRIPTION)
    issues.limit(EmbedSpot.SiteName, siteName, MAX_EMBED_SITE_NAME)
    issues.limit(EmbedSpot.AuthorName, authorName, MAX_EMBED_AUTHOR)
    issues.limit(EmbedSpot.Footer, footer, MAX_EMBED_FOOTER)
    if (color.isNotBlank() && normalizedColor(color) == null) issues += EmbedIssue(EmbedSpot.Color, EmbedProblem.BadColor)
    // O cartão só mostra o autor com nome; sem ele o link e o ícone digitados se perderiam sem aviso.
    if (authorName.isBlank() && (authorUrl.isNotBlank() || authorIconUrl.isNotBlank())) {
        issues += EmbedIssue(EmbedSpot.AuthorName, EmbedProblem.NeedsName)
    }
}

private fun EmbedForm.linkIssues(issues: MutableList<EmbedIssue>) {
    issues.link(EmbedSpot.Url, url, httpsOnly = false)
    issues.link(EmbedSpot.AuthorUrl, authorUrl, httpsOnly = false)
    issues.link(EmbedSpot.AuthorIcon, authorIconUrl, httpsOnly = true)
    issues.link(EmbedSpot.VideoUrl, videoUrl, httpsOnly = true)
    if (videoUrl.isNotBlank() && videoType !in EMBED_VIDEO_TYPES) issues += EmbedIssue(EmbedSpot.VideoType, EmbedProblem.NeedsVideoType)
}

private fun EmbedForm.fieldIssues(issues: MutableList<EmbedIssue>) {
    if (fields.size > MAX_EMBED_FIELDS) issues += EmbedIssue(EmbedSpot.Fields, EmbedProblem.TooManyFields(MAX_EMBED_FIELDS))
    for (field in fields) {
        issues.limit(EmbedSpot.FieldName(field.id), field.name, MAX_EMBED_FIELD_NAME)
        issues.limit(EmbedSpot.FieldValue(field.id), field.value, MAX_EMBED_FIELD_VALUE)
        // Um campo em branco por inteiro some ao enviar; com só um dos lados o servidor mostraria um campo manco.
        if (field.name.isBlank() != field.value.isBlank()) {
            val empty = if (field.name.isBlank()) EmbedSpot.FieldName(field.id) else EmbedSpot.FieldValue(field.id)
            issues += EmbedIssue(empty, EmbedProblem.FieldIncomplete)
        }
    }
}

private fun EmbedForm.mediaIssues(issues: MutableList<EmbedIssue>, otherFiles: List<OutgoingFile>) {
    issues.media(EmbedSpot.Image, image)
    issues.media(EmbedSpot.Thumbnail, thumbnail)
    val picked = listOfNotNull(image.file, thumbnail.file)
    if (picked.isEmpty()) return
    checkLimits(otherFiles + picked)?.let { issues += EmbedIssue(EmbedSpot.Image, EmbedProblem.Attachments(it)) }
}

private fun MutableList<EmbedIssue>.media(spot: EmbedSpot, media: EmbedFormMedia) {
    val file = media.file
    when {
        file == null -> link(spot, media.url, httpsOnly = true)
        file.unavailable -> add(EmbedIssue(spot, EmbedProblem.Unavailable))
        file.mimeType.substringBefore(';').trim().lowercase() !in EMBED_IMAGE_TYPES -> add(EmbedIssue(spot, EmbedProblem.BadImageType))
    }
}

private fun MutableList<EmbedIssue>.limit(spot: EmbedSpot, text: String, max: Int) {
    if (codePointLength(text.trim()) > max) add(EmbedIssue(spot, EmbedProblem.TooLong(max)))
}

private fun MutableList<EmbedIssue>.link(spot: EmbedSpot, text: String, httpsOnly: Boolean) {
    val value = text.trim()
    if (value.isEmpty()) return
    linkProblem(value, httpsOnly)?.let { add(EmbedIssue(spot, it)) }
}

/** `#RRGGBB` em maiúsculas, aceitando o `#` de menos; null se [text] não é uma cor ou está vazio. */
fun normalizedColor(text: String): String? {
    val digits = text.trim().removePrefix("#")
    if (digits.length != HEX_COLOR_DIGITS || !digits.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
    return "#" + digits.uppercase()
}

private const val HEX_COLOR_DIGITS = 6

/** A prévia só desenha uma imagem que o servidor baixaria ou um arquivo que já foi escolhido. */
private fun previewMedia(media: EmbedFormMedia): EmbedMediaDto? =
    if (media.file != null) EmbedMediaDto() else webLink(media.url, httpsOnly = true)?.let { EmbedMediaDto(url = it) }

/** O endereço de [text] como vai ao servidor (esquema em minúsculas), ou null se vazio ou recusado por [linkProblem]. */
private fun webLink(text: String, httpsOnly: Boolean = false): String? {
    val value = text.trim()
    if (value.isEmpty() || linkProblem(value, httpsOnly) != null) return null
    return safeLink(value)
}

/**
 * Por que o servidor recusaria [url] (já sem espaços nas pontas) como endereço de embed; null se aceitaria. Ele só aceita
 * `http` e `https` com servidor, sem usuário e sem porta que não seja a do esquema (`NormalizeURL`), com até 2048 pontos
 * de código; com [httpsOnly] (imagens, ícone e vídeo, que ele baixa) só `https`.
 */
internal fun linkProblem(url: String, httpsOnly: Boolean): EmbedProblem? {
    if (codePointLength(url) > MAX_EMBED_URL) return EmbedProblem.TooLong(MAX_EMBED_URL)
    val parts = parseWebUrl(url) ?: return EmbedProblem.BadUrl
    return if (httpsOnly && parts.scheme != "https") EmbedProblem.NotHttps else null
}

private class WebUrl(val scheme: String, val host: String)

private fun parseWebUrl(text: String): WebUrl? {
    val link = safeLink(text) ?: return null
    val schemeEnd = link.indexOf("://")
    val scheme = link.substring(0, schemeEnd)
    val authority = link.substring(schemeEnd + 3).takeWhile { it != '/' && it != '?' && it != '#' }
    if ('@' in authority) return null
    val host: String
    val port: String
    if (authority.startsWith("[")) {
        val close = authority.indexOf(']')
        if (close < 0) return null
        host = authority.substring(0, close + 1)
        val rest = authority.substring(close + 1)
        if (rest.isNotEmpty() && !rest.startsWith(":")) return null
        port = rest.removePrefix(":")
    } else {
        val colon = authority.lastIndexOf(':')
        host = if (colon < 0) authority else authority.substring(0, colon)
        port = if (colon < 0) "" else authority.substring(colon + 1)
    }
    if (host.isEmpty()) return null
    val defaultPort = if (scheme == "https") "443" else "80"
    if (port.isNotEmpty() && port != defaultPort) return null
    return WebUrl(scheme, host)
}

/**
 * O nome com que um arquivo de embed sai: `embed-<papel>.<extensão>`, com a extensão do nome escolhido (ou a do tipo) e um
 * número se o nome já está em [taken]. O servidor liga o JSON ao arquivo por esse nome e o exige sem pasta, sem controles e
 * único na mensagem, então só sobram letras, números, `-` e `.`.
 */
internal fun embedFileName(role: String, file: OutgoingFile, taken: Set<String>): String {
    val fromName = file.name.substringAfterLast('.', "").filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }.lowercase().take(MAX_EXTENSION)
    val extension = fromName.ifEmpty { typeExtension(file.mimeType) }
    var candidate = "embed-$role.$extension"
    var number = 2
    while (candidate in taken) candidate = "embed-$role-${number++}.$extension"
    return candidate
}

private const val MAX_EXTENSION = 5

private fun typeExtension(mimeType: String): String = when (mimeType.substringBefore(';').trim().lowercase()) {
    "image/jpeg" -> "jpg"
    "image/png" -> "png"
    "image/webp" -> "webp"
    "image/gif" -> "gif"
    else -> "img"
}
