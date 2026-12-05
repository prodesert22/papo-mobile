package chat.papo.mobile.data.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class UserSummaryDto(
    val id: String,
    val username: String = "",
    val nickname: String? = null,
    val banned: Boolean = false,
    val status: String? = null,
    @SerialName("status_message") val statusMessage: String? = null,
    val typing: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    val roles: List<RoleSummaryDto> = emptyList(),
)

@Serializable
data class UsersPage(val users: List<UserSummaryDto> = emptyList(), @SerialName("has_more") val hasMore: Boolean = false)

@Serializable
data class UserProfileDto(
    val id: String,
    val username: String = "",
    val nickname: String? = null,
    @SerialName("avatar_blob") val avatarBlob: String? = null,
    @SerialName("banner_media") val bannerMedia: String? = null,
    val description: String? = null,
    val status: String? = null,
    @SerialName("status_message") val statusMessage: String? = null,
    /** Frase de digitação personalizada, ou null. */
    val typing: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    val roles: List<RoleSummaryDto> = emptyList(),
)

/** Corpo de `PUT /users/{id}`: os três campos são obrigatórios; [typing] nulo não muda o valor atual. */
@Serializable
data class UpdateProfileRequest(
    val nickname: String,
    val status: String,
    val description: String,
    val typing: String? = null,
)

/**
 * Corpo de `PUT /channels/{id}` (exige `manage_channels`): [name] é obrigatório, de 1 a 32 caracteres; [topic] nulo fica
 * fora do corpo e mantém a descrição atual, `""` a apaga (até 512 caracteres; categoria não tem descrição).
 */
@Serializable
data class UpdateChannelRequest(val name: String, val topic: String? = null)

@Serializable
data class UpdateAvatarRequest(val avatar: String, @SerialName("avatar_format") val avatarFormat: String)

/** [banner] vazio, com [bannerFormat] vazio, remove o banner. */
@Serializable
data class UpdateBannerRequest(val banner: String, @SerialName("banner_format") val bannerFormat: String)

/** [status] `away`, `busy` ou nulo (disponível). Nulo sai como `{}`: o servidor lê o campo ausente como nulo. */
@Serializable
data class UpdateStatusRequest(val status: String?)

@Serializable
data class BlocksResponse(val users: List<UserSummaryDto> = emptyList())

@Serializable
data class ChangePasswordRequest(val password: String)

@Serializable
data class ChannelLastMessageDto(
    val id: String? = null,
    val content: String? = null,
    @SerialName("author_id") val authorId: String? = null,
    @SerialName("author_username") val authorUsername: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
)

@Serializable
data class ChannelDto(
    val id: String,
    val name: String = "",
    val type: String = "text",
    val position: Int = 0,
    val topic: String? = null,
    @SerialName("parent_id") val parentId: String? = null,
    @SerialName("last_message") val lastMessage: ChannelLastMessageDto? = null,
    @SerialName("last_read_message") val lastReadMessage: String? = null,
    @SerialName("notification_settings") val notificationSettings: String? = null,
    /** Entradas por cargo (`GET /channels`); lista vazia é canal aberto, sem restrição. */
    val permissions: List<ChannelPermissionEntryDto> = emptyList(),
)

@Serializable
data class ChannelsResponse(val channels: List<ChannelDto> = emptyList())

/**
 * O que um cargo pode fazer em um canal (`ChannelPermissions`). Como no servidor, flag ausente vale
 * `false`: uma entrada existente que não cita `connect_voice` não dá voz.
 */
@Serializable
data class ChannelPermissionsDto(
    @SerialName("read_channel") val readChannel: Boolean = false,
    @SerialName("send_messages") val sendMessages: Boolean = false,
    @SerialName("delete_messages") val deleteMessages: Boolean = false,
    @SerialName("connect_voice") val connectVoice: Boolean = false,
)

/** Uma entrada de `ChannelDto.permissions`: o cargo e o que ele pode fazer no canal (`ChannelPermissionEntry`). */
@Serializable
data class ChannelPermissionEntryDto(
    @SerialName("role_id") val roleId: String,
    @SerialName("role_name") val roleName: String = "",
    val permissions: ChannelPermissionsDto = ChannelPermissionsDto(),
)

/** Flags de um cargo no servidor (`RolePermissions`); flag ausente vale `false`, como no servidor. */
@Serializable
data class RolePermissionsDto(
    @SerialName("manage_server") val manageServer: Boolean = false,
    @SerialName("manage_channels") val manageChannels: Boolean = false,
    @SerialName("manage_roles") val manageRoles: Boolean = false,
    @SerialName("manage_webhooks") val manageWebhooks: Boolean = false,
    @SerialName("ban_members") val banMembers: Boolean = false,
    @SerialName("pin_message") val pinMessage: Boolean = false,
    @SerialName("everyone_message") val everyoneMessage: Boolean = false,
    @SerialName("send_attachment") val sendAttachment: Boolean = false,
)

/** Cargo com as flags (`Role`, de `GET /roles`); `RoleSummaryDto` é a visão reduzida dentro dos usuários. */
@Serializable
data class RoleDto(
    val id: String,
    val name: String = "",
    val color: String? = null,
    val permissions: RolePermissionsDto = RolePermissionsDto(),
)

@Serializable
data class RolesResponse(val roles: List<RoleDto> = emptyList())

@Serializable
data class DirectConversationDto(
    val id: String,
    val user: UserSummaryDto,
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("last_message") val lastMessage: ChannelLastMessageDto? = null,
    @SerialName("last_read_message") val lastReadMessage: String? = null,
    @SerialName("unread_count") val unreadCount: Int = 0,
)

@Serializable
data class DmsResponse(val dms: List<DirectConversationDto> = emptyList())

@Serializable
data class OpenDmRequest(@SerialName("user_id") val userId: String)

@Serializable
data class AttachmentDto(
    val id: String,
    @SerialName("mime_type") val mimeType: String = "",
    @SerialName("original_file_name") val fileName: String = "",
    @SerialName("size_bytes") val sizeBytes: Long = 0,
    val width: Int? = null,
    val height: Int? = null,
    @SerialName("thumbnail_id") val thumbnailId: String? = null,
    @SerialName("thumbnail_width") val thumbnailWidth: Int? = null,
    @SerialName("thumbnail_height") val thumbnailHeight: Int? = null,
    @SerialName("moderation_status") val moderationStatus: String? = null,
    /** O remetente marcou o anexo como spoiler; um servidor mais antigo não manda o campo (falso), ver [isSpoiler]. */
    val spoiler: Boolean = false,
) {
    val isImage get() = mimeType.startsWith("image/")
    /**
     * É um vídeo: o servidor diz `video/`, ou não soube o tipo e o nome é de um vídeo. O servidor deduz o tipo pelo conteúdo, e
     * a detecção dele dá `application/octet-stream` a alguns MP4 (os do Twitter, por exemplo); o player reconhece o formato
     * pelos bytes, então basta o app saber que é vídeo.
     */
    val isVideo get() = isVideoAttachment(mimeType, fileName)
    val isSensitive get() = moderationStatus == "sensitive"

    /**
     * É spoiler: o servidor o marcou ([spoiler]) ou o nome começa com [SPOILER_PREFIX], como o Discord marca o anexo que se envia
     * como spoiler, que é o que um servidor sem o campo ainda entrega.
     */
    val isSpoiler get() = spoiler || fileName.startsWith(SPOILER_PREFIX)

    /** O nome do arquivo como a pessoa o vê (e como é salvo): sem o [SPOILER_PREFIX]. */
    val displayName get() = fileName.removePrefix(SPOILER_PREFIX).ifEmpty { fileName }
}

/** O começo do nome de um anexo que é spoiler, como no Discord; maiúsculas e minúsculas contam. */
const val SPOILER_PREFIX = "SPOILER_"

/** [name] com o [SPOILER_PREFIX], sem repeti-lo se já tem. */
fun spoilerFileName(name: String): String = if (name.startsWith(SPOILER_PREFIX)) name else SPOILER_PREFIX + name

@Serializable
data class ReactionSummaryDto(
    @SerialName("emoji_id") val emojiId: String? = null,
    val unicode: String? = null,
    val count: Int = 0,
)

@Serializable
data class UserReactionDto(
    val id: String? = null,
    @SerialName("emoji_id") val emojiId: String? = null,
    val unicode: String? = null,
)

@Serializable
data class ReactionRequest(@SerialName("emoji_id") val emojiId: String? = null, val unicode: String? = null)

@Serializable
data class ExternalAuthorDto(
    val name: String = "",
    @SerialName("avatar_url") val avatarUrl: String? = null,
)

@Serializable
data class EmbedMediaDto(
    val url: String? = null,
    @SerialName("mime_type") val mimeType: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    @SerialName("size_bytes") val sizeBytes: Long? = null,
)

/** Autor declarado pelo site (oEmbed) ou pelo embed customizado; o ícone vem em `author_image_data` de `GET /embeds/{id}`. */
@Serializable
data class EmbedAuthorDto(
    val name: String? = null,
    val url: String? = null,
    val media: EmbedMediaDto? = null,
)

/** Rodapé do embed. O servidor não serve o ícone (`GET /embeds/{id}` só devolve a imagem e o ícone do autor). */
@Serializable
data class EmbedFooterDto(
    val text: String? = null,
    val icon: EmbedMediaDto? = null,
)

@Serializable
data class EmbedFieldDto(
    val position: Int = 0,
    val name: String = "",
    val value: String = "",
    val inline: Boolean = false,
)

/**
 * Embed de mensagem (`Embed` na OpenAPI). Todos os campos novos têm padrão: as linhas antigas do banco, gravadas antes de
 * eles existirem, continuam decodificando, e só os ganham quando a mensagem é relida ou chega `message_embeds_update`.
 */
@Serializable
data class EmbedDto(
    val id: String,
    @SerialName("source_type") val sourceType: String? = null,
    /** `opengraph`, `oembed`, `gif` ou `manual`; outro valor é tratado como um embed comum. */
    @SerialName("fetch_method") val fetchMethod: String? = null,
    val provider: String? = null,
    @SerialName("site_name") val siteName: String? = null,
    val url: String? = null,
    val title: String? = null,
    val description: String? = null,
    /** `#RRGGBB` do embed customizado; qualquer outra forma é ignorada. */
    val color: String? = null,
    val author: EmbedAuthorDto? = null,
    val thumbnail: EmbedMediaDto? = null,
    val image: EmbedMediaDto? = null,
    val video: EmbedMediaDto? = null,
    val footer: EmbedFooterDto? = null,
    val fields: List<EmbedFieldDto> = emptyList(),
    /** Obsoleto: as respostas atuais não o emitem (o iframe do YouTube vem em [video]). */
    @SerialName("embed_url") val embedUrl: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("fetched_at") val fetchedAt: String? = null,
)

/** Resposta de `GET /embeds/{id}`: a imagem do embed (thumbnail, ou a image sem thumbnail) e o ícone do autor, em base64. */
@Serializable
data class EmbedWithImageDto(
    @SerialName("image_data") val imageData: String? = null,
    @SerialName("author_image_data") val authorImageData: String? = null,
)

@Serializable
data class MessageDto(
    val id: String,
    @SerialName("channel_id") val channelId: String,
    @SerialName("author_id") val authorId: String? = null,
    val content: String? = null,
    @SerialName("created_at") val createdAt: String,
    @SerialName("edited_at") val editedAt: String? = null,
    @SerialName("reply_to") val replyTo: String? = null,
    @SerialName("webhook_id") val webhookId: String? = null,
    @SerialName("external_author") val externalAuthor: ExternalAuthorDto? = null,
    val attachments: List<AttachmentDto> = emptyList(),
    val embeds: List<EmbedDto> = emptyList(),
    val reactions: List<ReactionSummaryDto> = emptyList(),
    @SerialName("user_reactions") val userReactions: List<UserReactionDto> = emptyList(),
)

@Serializable
data class MessageListResponse(
    val messages: List<MessageDto> = emptyList(),
    @SerialName("has_more") val hasMore: Boolean = false,
)

@Serializable
data class PinnedMessagesResponse(val pinned: List<MessageDto> = emptyList())

@Serializable
data class UpdateMessageRequest(val content: String)

@Serializable
data class MarkReadRequest(@SerialName("message_id") val messageId: String)

@Serializable
data class EmojiDto(
    val id: String,
    val name: String = "",
    val format: String? = null,
    @SerialName("image_blob") val imageBlob: String? = null,
    /** Quem criou o emoji; nulo se a conta dela já não existe. Só quem criou, o dono e `manage_server` o excluem. */
    @SerialName("created_by") val createdBy: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
)

@Serializable
data class EmojisPage(val emojis: List<EmojiDto> = emptyList(), @SerialName("has_more") val hasMore: Boolean = false)

/**
 * Corpo de `POST /search`. O servidor exige ao menos um filtro além de [order];
 * campo nulo não vai no JSON. [containsAttachment] `false` pede mensagens sem anexo.
 */
@Serializable
data class SearchRequest(
    val text: String? = null,
    val author: String? = null,
    @SerialName("channel_id") val channelId: String? = null,
    val mention: String? = null,
    val has: String? = null,
    val order: String? = null,
    @SerialName("date_start") val dateStart: String? = null,
    @SerialName("date_end") val dateEnd: String? = null,
    @SerialName("contains_attachment") val containsAttachment: Boolean? = null,
)

/** Resultado de busca: só o corpo da mensagem, sem anexos, embeds nem reações. */
@Serializable
data class SearchResultDto(
    val id: String,
    @SerialName("channel_id") val channelId: String,
    @SerialName("channel_name") val channelName: String? = null,
    @SerialName("author_id") val authorId: String? = null,
    @SerialName("author_username") val authorUsername: String? = null,
    val content: String? = null,
    @SerialName("webhook_id") val webhookId: String? = null,
    @SerialName("external_author") val externalAuthor: ExternalAuthorDto? = null,
    @SerialName("created_at") val createdAt: String,
    val score: Double? = null,
)

@Serializable
data class SearchResponse(
    val results: List<SearchResultDto> = emptyList(),
    @SerialName("has_more") val hasMore: Boolean = false,
)

/**
 * Uma linha da caixa de notificações (`Notification`). [messageContent] vem truncado a 512 caracteres e, como a linha
 * junta a mensagem, traz o conteúdo atual dela. [createdAt] é o da notificação, um pouco depois do da mensagem.
 */
@Serializable
data class NotificationDto(
    val id: String,
    @SerialName("message_id") val messageId: String,
    @SerialName("channel_id") val channelId: String,
    @SerialName("author_id") val authorId: String? = null,
    @SerialName("webhook_id") val webhookId: String? = null,
    @SerialName("external_author") val externalAuthor: ExternalAuthorDto? = null,
    @SerialName("message_content") val messageContent: String = "",
    val read: Boolean = false,
    @SerialName("created_at") val createdAt: String,
)

/** Uma página de `GET /users/{id}/notifications`; [hasMore] vale para a direção pedida. */
@Serializable
data class NotificationListDto(
    val notifications: List<NotificationDto> = emptyList(),
    @SerialName("has_more") val hasMore: Boolean = false,
)

/** Corpo de `PUT /users/{id}/read_notification`: de 1 a 1000 ids. */
@Serializable
data class MarkNotificationsReadRequest(@SerialName("notification_ids") val notificationIds: List<String>)

@Serializable
data class MarkNotificationsReadResponse(val updated: Int = 0)

/** Corpo de `POST /channels/{id}/user/{id}/settings`: o nível de notificação (`all`, `only_mentions` ou `off`) do usuário no canal. */
@Serializable
data class UpdateChannelUserSettingRequest(@SerialName("notification_settings") val notificationSettings: String)

/** A resposta do mesmo pedido (`ChannelUserSetting`): o que o servidor passou a guardar. */
@Serializable
data class ChannelUserSettingDto(
    @SerialName("user_id") val userId: String? = null,
    @SerialName("channel_id") val channelId: String? = null,
    @SerialName("notification_settings") val notificationSettings: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
)

@Serializable
data class IceServerDto(val urls: List<String> = emptyList(), val username: String? = null, val credential: String? = null)

@Serializable
data class IceServersResponse(@SerialName("ice_servers") val iceServers: List<IceServerDto> = emptyList())

/**
 * Uma reação de alguém (`MessageReactionUser`). [createdAt] fica como o servidor mandou: junto de [id] é o cursor da
 * página seguinte, e o servidor compara o instante, não o texto.
 */
@Serializable
data class ReactionUserDto(
    val id: String,
    @SerialName("user_id") val userId: String,
    @SerialName("created_at") val createdAt: String,
)

/** Quem reagiu com um emoji (`MessageReactionGroup`). [count] é o número de [users] na página, não o total do emoji. */
@Serializable
data class ReactionGroupDto(
    @SerialName("emoji_id") val emojiId: String? = null,
    val unicode: String? = null,
    val count: Int = 0,
    val users: List<ReactionUserDto> = emptyList(),
)

/** Uma página de `GET /channels/{id}/messages/{id}/reactions` (`MessageReactionList`). */
@Serializable
data class ReactionListDto(
    @SerialName("message_id") val messageId: String,
    val reactions: List<ReactionGroupDto> = emptyList(),
    @SerialName("has_more") val hasMore: Boolean = false,
)

/** Os tipos que o servidor dá quando não reconhece o conteúdo. */
private val GENERIC_MIMES = setOf("", "application/octet-stream", "binary/octet-stream")

/** As extensões de vídeo que o Android toca. */
private val VIDEO_EXTENSIONS = setOf("mp4", "m4v", "mov", "webm", "mkv", "3gp")

/** Ver [AttachmentDto.isVideo]. */
fun isVideoAttachment(mimeType: String, fileName: String): Boolean {
    val mime = mimeType.substringBefore(';').trim().lowercase()
    if (mime.startsWith("video/")) return true
    return mime in GENERIC_MIMES && fileName.substringAfterLast('.', "").lowercase() in VIDEO_EXTENSIONS
}
