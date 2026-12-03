package chat.papo.mobile.chat

import chat.papo.mobile.data.api.AttachmentDto
import chat.papo.mobile.data.api.EmbedDto
import chat.papo.mobile.media.ImageKind
import chat.papo.mobile.media.ImagePreview
import chat.papo.mobile.media.ModerationView
import chat.papo.mobile.media.imagePreview
import chat.papo.mobile.media.isAudioAttachment
import chat.papo.mobile.media.isRecordedAudioName
import chat.papo.mobile.media.moderationView
import chat.papo.mobile.media.sniffImage

/** No texto de um [CountedLabel] e de [AttachmentLabels.mixed], o lugar da quantidade: quem lê o `strings.xml` a passa no lugar de `%1$d`. */
const val COUNT_MARK = "{n}"

/** Em [AttachmentLabels.fileNamed], o lugar do nome do arquivo (no `strings.xml`, `%1$s`). */
const val NAME_MARK = "{name}"

/** O texto de um tipo de anexo no singular ([one]) e no plural ([many], com [COUNT_MARK]). */
data class CountedLabel(val one: String, val many: String) {
    fun of(count: Int): String = if (count == 1) one else many.replace(COUNT_MARK, count.toString())
}

/**
 * Como a notificação descreve uma mensagem sem texto, no estilo do WhatsApp ("📷 Foto", "🎤 Mensagem de voz"). Vêm do arquivo de
 * strings (regra 10): quem os monta é o [AppGraph][chat.papo.mobile.AppGraph].
 */
data class AttachmentLabels(
    val photo: CountedLabel,
    val gif: CountedLabel,
    val video: CountedLabel,
    val voice: CountedLabel,
    val audio: CountedLabel,
    val file: CountedLabel,
    /** Um só arquivo que não é imagem, vídeo nem áudio, com o nome dele no lugar de [NAME_MARK]. */
    val fileNamed: String,
    /** Anexos de tipos diferentes, ou que o servidor marcou como sensíveis ou bloqueou, ou o remetente como spoiler: só a quantidade ([COUNT_MARK]). */
    val mixed: String,
    /** Um embed sem título nem descrição. */
    val embed: String,
    /** Quando o app só sabe que a mensagem veio sem texto (push sem sessão): o servidor não diz o que ela tem. */
    val unknownContent: String,
)

/** O que o app distingue de um anexo para dizer o que ele é; o resto (sensível, bloqueado, spoiler) é só "anexo". */
enum class AttachmentKind { Photo, Gif, Video, Voice, Audio, File, Generic }

/**
 * O tipo de [attachment] como a conversa o trata (a mesma ordem: imagem, áudio, vídeo, arquivo). Um anexo sensível ou bloqueado
 * é [AttachmentKind.Generic], e o de spoiler ([AttachmentDto.isSpoiler]) também: a notificação não diz o que ele é, nem mostra
 * imagem nem nome de arquivo (regra 6). Uma gravação
 * de voz é a que tem o nome de gravação do app e do web ([isRecordedAudioName]); qualquer outro áudio é [AttachmentKind.Audio].
 */
fun attachmentKindOf(attachment: AttachmentDto): AttachmentKind {
    if (attachment.isSpoiler || moderationView(attachment.moderationStatus) != ModerationView.Normal) return AttachmentKind.Generic
    val mime = attachment.mimeType.substringBefore(';').trim().lowercase()
    return when {
        imagePreview(attachment) != ImagePreview.None -> if (mime == "image/gif") AttachmentKind.Gif else AttachmentKind.Photo
        isRecordedAudioName(attachment.displayName) -> AttachmentKind.Voice
        isAudioAttachment(attachment.mimeType, attachment.displayName) -> AttachmentKind.Audio
        mime.startsWith("video/") -> AttachmentKind.Video
        else -> AttachmentKind.File
    }
}

/**
 * O que a notificação diz de [attachments] (nunca vazia, com ao menos um anexo): "📷 Foto", "📷 3 fotos", "🎤 Mensagem de voz",
 * "📄 nome.pdf"; anexos de tipos diferentes viram "📎 N anexos", e um só anexo sensível ou bloqueado, "Anexo". O nome só entra
 * quando é um único arquivo comum, limpo como qualquer nome vindo de fora ([notificationName]).
 */
fun attachmentLabel(attachments: List<AttachmentDto>, texts: NotificationTexts): String {
    val labels = texts.labels
    val kinds = attachments.map(::attachmentKindOf)
    val kind = kinds.firstOrNull() ?: return texts.attachment
    val count = kinds.size
    if (kinds.any { it != kind }) return labels.mixed.replace(COUNT_MARK, count.toString())
    return when (kind) {
        AttachmentKind.Photo -> labels.photo.of(count)
        AttachmentKind.Gif -> labels.gif.of(count)
        AttachmentKind.Video -> labels.video.of(count)
        AttachmentKind.Voice -> labels.voice.of(count)
        AttachmentKind.Audio -> labels.audio.of(count)
        AttachmentKind.File -> if (count == 1) fileLabel(attachments.single(), labels) else labels.file.of(count)
        AttachmentKind.Generic -> if (count == 1) texts.attachment else labels.mixed.replace(COUNT_MARK, count.toString())
    }
}

private fun fileLabel(attachment: AttachmentDto, labels: AttachmentLabels): String {
    val name = notificationName(attachment.displayName, "")
    return if (name.isEmpty()) labels.file.one else labels.fileNamed.replace(NAME_MARK, name)
}

/**
 * O anexo de que a notificação mostra a miniatura: o primeiro que é foto, GIF ou vídeo e que o servidor gerou miniatura
 * (`thumbnail_id`; para um vídeo é a capa). Nunca um anexo sensível, bloqueado ou de spoiler, e nunca o original: sem miniatura a notificação
 * fica só com o texto. Nulo se nenhum serve.
 */
fun previewAttachment(attachments: List<AttachmentDto>): AttachmentDto? = attachments.firstOrNull {
    it.thumbnailId != null && attachmentKindOf(it) in PREVIEW_KINDS
}

private val PREVIEW_KINDS = setOf(AttachmentKind.Photo, AttachmentKind.Gif, AttachmentKind.Video)

/**
 * O que uma mensagem tem, para a notificação a descrever: o texto, os anexos e os embeds (que chegam depois, no `message_embeds_update`).
 * Lida do servidor para um push, também quem a escreveu ([author]): o push de um servidor antigo não diz, e um canal em "todas" não
 * tem linha na caixa que diga.
 */
data class MessageParts(
    val content: String?,
    val attachments: List<AttachmentDto>,
    val embeds: List<EmbedDto>,
    val author: MessageAuthor? = null,
)

/** Quem escreveu uma mensagem: o usuário, ou o webhook com o nome e o `avatar_url` do autor externo. */
data class MessageAuthor(val authorId: String?, val webhookId: String?, val externalName: String?, val externalAvatarUrl: String?) {
    /** A chave de [authorKeyOf]; nula sem usuário nem webhook. */
    val key: String? get() = authorKeyOf(authorId, webhookId, externalName)

    /** De onde vem a imagem, pela regra de sempre ([avatarSourceOf]). */
    val source: AvatarSource? get() = avatarSourceOf(authorId, webhookId, externalAvatarUrl)
}

/** O mais que a miniatura de uma notificação pode ter: a miniatura do servidor passa de longe disso; um GIF animado enorme não vale a memória. */
const val MAX_NOTIFICATION_IMAGE_BYTES = 1024 * 1024

/**
 * A miniatura de um anexo para a notificação: os bytes como o servidor os deu e o tipo, lido dos próprios bytes (não do que o
 * servidor diz). Só vive na memória e vai para a notificação; nunca vai para o disco (regra 8). Compara pelo conteúdo.
 */
class NotificationImage(val bytes: ByteArray, val mimeType: String) {
    override fun equals(other: Any?): Boolean = other is NotificationImage && mimeType == other.mimeType && bytes.contentEquals(other.bytes)

    override fun hashCode(): Int = 31 * mimeType.hashCode() + bytes.contentHashCode()
}

/** [bytes] como imagem de notificação, ou nulo se estão vazios, passam de [MAX_NOTIFICATION_IMAGE_BYTES] ou não são um formato de imagem conhecido. */
fun notificationImageOf(bytes: ByteArray): NotificationImage? {
    if (bytes.isEmpty() || bytes.size > MAX_NOTIFICATION_IMAGE_BYTES) return null
    val mime = when (sniffImage(bytes)) {
        ImageKind.Jpeg -> "image/jpeg"
        ImageKind.Png, ImageKind.Apng -> "image/png"
        ImageKind.Webp, ImageKind.WebpAnimated -> "image/webp"
        ImageKind.Gif -> "image/gif"
        ImageKind.Heif -> "image/heif"
        ImageKind.Unknown -> return null
    }
    return NotificationImage(bytes, mime)
}
