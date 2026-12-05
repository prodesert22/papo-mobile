package chat.papo.mobile.media

import chat.papo.mobile.data.api.AttachmentDto
import chat.papo.mobile.data.api.EmbedDto

/**
 * Nomes, no cache de mídia da conta, da mídia que pertence a mensagens. Todos começam por [MESSAGE_MEDIA_PREFIX]: o
 * [MediaCache] guarda esses nomes numa área à parte, que a retenção de mensagens varre sem tocar em avatares, emojis,
 * banners nem avatares de webhook. Quem pede ou guarda mídia de mensagem usa estas funções, nunca um texto solto: assim
 * a interface e a lista do que se mantém ([messageMediaKeys]) não podem divergir.
 */
internal const val MESSAGE_MEDIA_PREFIX = "msg/"

/** A miniatura de um anexo de imagem; também é a capa que o servidor gera para um vídeo. */
fun attachmentThumbKey(attachmentId: String): String = "${MESSAGE_MEDIA_PREFIX}att-thumb/$attachmentId"

/** O original de um anexo de imagem, como o visualizador o busca. Vídeos não passam por aqui: tocam por streaming. */
fun attachmentOriginalKey(attachmentId: String): String = "${MESSAGE_MEDIA_PREFIX}att/$attachmentId"

/** Onde a capa de [attachmentId] fica no cache cifrado da conta: nunca é buscada nem extraída duas vezes. */
fun posterKey(attachmentId: String): String = "${MESSAGE_MEDIA_PREFIX}att-poster/$attachmentId"

/** A miniatura que o app gerou para um anexo de imagem que o servidor deixou sem uma ([LocalThumbnails]). */
fun attachmentLocalThumbKey(attachmentId: String): String = "${MESSAGE_MEDIA_PREFIX}att-local-thumb/$attachmentId"

/** Nome da imagem do embed no cache cifrado da conta: a `thumbnail` ou, sem ela, a `image`. */
internal fun embedImageKey(embedId: String) = "${MESSAGE_MEDIA_PREFIX}embed/$embedId"

/** Nome do ícone do autor do embed no cache cifrado da conta. */
internal fun embedAuthorKey(embedId: String) = "${MESSAGE_MEDIA_PREFIX}embed-author/$embedId"

/** Todos os nomes de mídia que as mensagens com estes [attachments] e [embeds] podem ter no cache. */
internal fun messageMediaKeys(attachments: List<AttachmentDto>, embeds: List<EmbedDto>): Set<String> {
    val keys = HashSet<String>()
    for (attachment in attachments) {
        keys += attachmentThumbKey(attachment.id)
        keys += attachmentOriginalKey(attachment.id)
        keys += posterKey(attachment.id)
        keys += attachmentLocalThumbKey(attachment.id)
        keys += attachmentTurnKey(attachment.id)
    }
    for (embed in embeds) {
        keys += embedImageKey(embed.id)
        keys += embedAuthorKey(embed.id)
    }
    return keys
}

/** Como a conversa mostra um anexo de imagem. */
enum class ImagePreview {
    /** A miniatura que o servidor gerou. */
    Thumbnail,

    /** O original, reduzido no aparelho: o servidor não gerou miniatura. */
    Original,

    /** O quadro da imagem sem a imagem; o toque abre o visualizador, que baixa o original. */
    OnTap,

    /** Não é uma imagem que o aparelho mostra: vira o cartão de arquivo. */
    None,
}

/** Os formatos de imagem que o aparelho decodifica. Os outros (TIFF, ícones) ficam no cartão de arquivo; o SVG tem regra própria ([isSvg]). */
private val DECODABLE_IMAGES = setOf("image/jpeg", "image/jpg", "image/png", "image/webp", "image/gif", "image/heic", "image/heif", "image/avif", "image/bmp")

/** O tipo sem parâmetros e em minúsculas (`image/JPEG; q=1` vira `image/jpeg`). */
private fun baseMime(mime: String): String = mime.substringBefore(';').trim().lowercase()

/** Até que tamanho a lista baixa o original de uma imagem que o servidor deixou sem miniatura. */
const val LIST_ORIGINAL_MAX_BYTES = 8L * 1024 * 1024

/**
 * Como a conversa mostra o anexo de imagem [attachment]. O servidor gera a miniatura quando a imagem chega, mas é o melhor
 * que ele consegue: com a fila cheia, sem tempo para decodificar uma foto grande ou com a geração desligada, a imagem fica
 * sem miniatura. Então o original, se o aparelho o decodifica e não passa de [LIST_ORIGINAL_MAX_BYTES], aparece reduzido;
 * maior que isso (ou de tamanho desconhecido), aparece o quadro e o toque abre o visualizador.
 */
fun imagePreview(attachment: AttachmentDto): ImagePreview {
    val mime = baseMime(attachment.mimeType)
    // O servidor não guarda SVG como imagem (o tipo sai da detecção pelo conteúdo: `text/xml`, `text/plain`), nem gera miniatura:
    // o app o reconhece pelo nome e desenha o original, se for pequeno.
    if (isSvg(attachment)) return if (attachment.sizeBytes in 1..SVG_MAX_BYTES) ImagePreview.Original else ImagePreview.None
    return when {
        !mime.startsWith("image/") -> ImagePreview.None
        attachment.thumbnailId != null -> ImagePreview.Thumbnail
        mime !in DECODABLE_IMAGES -> ImagePreview.None
        attachment.sizeBytes in 1..LIST_ORIGINAL_MAX_BYTES -> ImagePreview.Original
        else -> ImagePreview.OnTap
    }
}

/** Até que tamanho a lista baixa o GIF original para animá-lo quando a miniatura do servidor veio parada. */
const val LIST_GIF_MAX_BYTES = 8L * 1024 * 1024

/**
 * Se a lista deve desenhar o original do [attachment] em vez da miniatura: o anexo é um GIF, a miniatura não pode
 * animar ([thumbnailMayAnimate] falso) e o original tem tamanho conhecido de até [LIST_GIF_MAX_BYTES]. O servidor gera
 * miniatura animada de um GIF, mas a troca por uma imagem parada (o primeiro quadro, em WebP) quando o GIF tem quadros
 * ou área demais; sem isto o GIF ficaria parado na conversa e só animaria na tela cheia.
 */
fun listUsesOriginalGif(attachment: AttachmentDto, thumbnailMayAnimate: Boolean): Boolean =
    !thumbnailMayAnimate &&
        attachment.mimeType.equals("image/gif", ignoreCase = true) &&
        attachment.sizeBytes in 1..LIST_GIF_MAX_BYTES

/** O maior SVG que o app desenha; maior que isso fica no cartão de arquivo, para o desenho não pesar. */
const val SVG_MAX_BYTES = 1L * 1024 * 1024

/** Os tipos com que um SVG chega do servidor: o certo, ou o que a detecção pelo conteúdo dá a um XML ou texto. */
private val SVG_MIMES = setOf("image/svg+xml", "text/xml", "application/xml", "text/plain", "application/octet-stream")

/**
 * O anexo é um SVG: o nome termina em `.svg` e o tipo é um dos que um SVG recebe. Quem desenha confere de novo pelos bytes
 * ([looksLikeSvg]): um arquivo com o nome trocado não vira imagem.
 */
fun isSvg(attachment: AttachmentDto): Boolean =
    attachment.fileName.lowercase().endsWith(".svg") && baseMime(attachment.mimeType) in SVG_MIMES

/**
 * Os bytes começam como um documento SVG: depois de uma marca BOM, espaços, a declaração `<?xml ...?>`, comentários ou
 * `<!DOCTYPE>`, o primeiro elemento é `<svg`. Lê só o começo.
 */
fun looksLikeSvg(bytes: ByteArray): Boolean {
    var text = bytes.copyOf(minOf(bytes.size, SVG_SNIFF_BYTES)).decodeToString().removePrefix("\uFEFF")
    while (true) {
        text = text.trimStart()
        text = when {
            text.startsWith("<?") -> text.substringAfter("?>", missingDelimiterValue = "")
            text.startsWith("<!--") -> text.substringAfter("-->", missingDelimiterValue = "")
            text.startsWith("<!") -> text.substringAfter(">", missingDelimiterValue = "")
            else -> return text.startsWith("<svg", ignoreCase = true) && text.length > 4 && !text[4].isLetterOrDigit()
        }
    }
}

private const val SVG_SNIFF_BYTES = 4096

/**
 * O documento SVG [text] pode ser desenhado sem risco de prender o aparelho: elementos que repetem outros (`<use>`) e os que
 * se desenham várias vezes (`<pattern>`, `<marker>`, `<symbol>`) multiplicam o trabalho a cada nível, então ficam limitados
 * a [SVG_MAX_REUSE] no total; imagens embutidas no SVG (`<image>` com `data:`, `<feImage>`, que podem ser enormes depois de
 * decodificadas) não são aceitas; e o documento tem no máximo [SVG_MAX_ELEMENTS] elementos.
 */
fun svgWithinLimits(text: String): Boolean {
    val lower = text.lowercase()
    fun count(tag: String): Int = Regex("<$tag[\\s/>]").findAll(lower).count()
    // Uma imagem embutida (`data:`) seria decodificada inteira; uma de fora nunca é buscada (não há quem resolva endereços).
    if (Regex("<image[^>]*data:").containsMatchIn(lower) || count("feimage") > 0) return false
    if (count("use") + count("pattern") + count("marker") + count("symbol") > SVG_MAX_REUSE) return false
    return lower.count { it == '<' } <= SVG_MAX_ELEMENTS
}

private const val SVG_MAX_REUSE = 16
private const val SVG_MAX_ELEMENTS = 20_000
