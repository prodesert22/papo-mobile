package chat.papo.mobile.admin

import chat.papo.mobile.chat.Channel
import chat.papo.mobile.chat.ChannelType
import chat.papo.mobile.chat.codePointLength
import chat.papo.mobile.data.api.CreatedWebhookDto
import chat.papo.mobile.data.api.WebhookDto
import chat.papo.mobile.media.ImageRefusal
import chat.papo.mobile.media.ReducedImage

/** O nome de um webhook tem até 80 caracteres (`POST /webhooks`). */
const val WEBHOOK_NAME_MAX = 80

/** O nome de exibição (`display_name`) tem até 100 caracteres (`PATCH /webhooks/{id}`). */
const val WEBHOOK_DISPLAY_NAME_MAX = 100

enum class WebhookNameProblem { Empty, TooLong }

/** O que há de errado com o [name] de um webhook novo, depois de tirar os espaços das pontas; nulo se serve. */
fun webhookNameProblem(name: String): WebhookNameProblem? {
    val trimmed = name.trim()
    return when {
        trimmed.isEmpty() -> WebhookNameProblem.Empty
        codePointLength(trimmed) > WEBHOOK_NAME_MAX -> WebhookNameProblem.TooLong
        else -> null
    }
}

/**
 * Os canais em que dá para criar um webhook, na ordem do servidor: o de texto e o de voz. Categoria não, porque o servidor
 * a recusa com 403 (que o app leria como falta de permissão).
 */
fun webhookChannels(channels: List<Channel>): List<Channel> =
    channels.filter { it.type != ChannelType.Category }.sortedBy { it.position }

/** O formulário de "Novo webhook": o nome e o canal em que ele fala. */
data class NewWebhookForm(val name: String = "", val channelId: String? = null) {
    /** O nome como vai ao servidor: sem os espaços das pontas. */
    val trimmedName: String get() = name.trim()

    val nameProblem: WebhookNameProblem? get() = webhookNameProblem(name)

    /** Dá para enviar: nome válido e um canal escolhido. Que o canal ainda exista quem confere é o servidor (404). */
    val canCreate: Boolean get() = nameProblem == null && channelId != null
}

/** A imagem do avatar de um webhook, já reduzida: [format] é o valor de `avatar_format` que o servidor espera. */
class PreparedAvatar(val image: ReducedImage, val format: String)

/** O que a edição faz com o avatar do webhook. */
sealed interface AvatarDraft {
    /** Mantém o avatar atual (o campo não vai no pedido). */
    data object Keep : AvatarDraft

    data object Remove : AvatarDraft

    class Picked(val avatar: PreparedAvatar) : AvatarDraft
}

/**
 * O formulário de edição de [webhook]: só o nome de exibição e o avatar mudam (o canal e o nome do webhook não, o servidor não
 * tem rota para isso). Só o que mudou vai no pedido.
 */
data class WebhookEditForm(
    val webhook: WebhookDto,
    val displayName: String = webhook.displayName.orEmpty(),
    val avatar: AvatarDraft = AvatarDraft.Keep,
    val preparing: Boolean = false,
    /** Por que a última imagem escolhida não serviu; a anterior, se havia, continua valendo. */
    val refusal: ImageRefusal? = null,
) {
    val displayNameTooLong: Boolean get() = codePointLength(displayName.trim()) > WEBHOOK_DISPLAY_NAME_MAX

    /** O `display_name` a enviar (`""` volta ao nome do webhook), ou nulo se não mudou. */
    val displayNameChange: String? get() = displayName.trim().takeIf { it != webhook.displayName.orEmpty() }

    val hasChanges: Boolean get() = displayNameChange != null || avatar != AvatarDraft.Keep

    val canSave: Boolean get() = !preparing && !displayNameTooLong && hasChanges
}

/** O webhook que a lista mostra para o que a criação devolveu (sem o token: ele fica só no diálogo). */
fun CreatedWebhookDto.toListed(): WebhookDto = WebhookDto(
    id = id,
    channelId = channelId,
    name = name,
    displayName = displayName,
    createdBy = createdBy,
    createdAt = createdAt,
)
