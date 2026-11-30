package chat.papo.mobile.data.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/*
 * Corpos e respostas da administração do servidor, lidos do `openapi.yml` e conferidos com os handlers do backend.
 *
 * Regra dos pedidos: o `PapoJson` não envia o valor padrão de um campo (`encodeDefaults` desligado) e não envia nulo
 * (`explicitNulls` desligado). Um campo que o servidor exige NÃO tem valor padrão aqui: com ele, `ban_state: false` ou um
 * `old_position` igual ao padrão sumiria do JSON e o servidor responderia 400. Só têm padrão (nulo) os campos em que
 * "ausente" é um comando do contrato, como "manter o que está" no PATCH.
 */

/** Corpo de `POST /emojis`. [format] é GIF, JPEG, PNG ou WEBP e precisa bater com os bytes de [imageBlob] (base64). */
@Serializable
data class CreateEmojiRequest(
    val name: String,
    val format: String,
    @SerialName("image_blob") val imageBlob: String,
)

/** Corpo de `POST /users/{id}/roles`. */
@Serializable
data class AssignRoleRequest(@SerialName("role_id") val roleId: String)

/** A atribuição de um cargo (`UserRole`). */
@Serializable
data class UserRoleDto(
    @SerialName("user_id") val userId: String,
    @SerialName("role_id") val roleId: String,
    @SerialName("assigned_at") val assignedAt: String? = null,
)

/** Corpo de `PUT /users/{id}/ban`. O `user_id` do corpo é opcional e o da rota é o que vale, então não vai. */
@Serializable
data class BanUserRequest(@SerialName("ban_state") val banState: Boolean)

/**
 * O link de redefinição de senha de outra pessoa (`POST /users/{id}/reset`). [resetUrl] é um segredo de uso único: fica
 * fora de log, de mensagem de erro e de armazenamento, e some do estado ao fechar o diálogo que o mostra.
 */
@Serializable
class PasswordResetLink(
    @SerialName("reset_url") val resetUrl: String,
    @SerialName("expires_at") val expiresAt: String,
) {
    override fun toString(): String = "PasswordResetLink(resetUrl=***, expiresAt=$expiresAt)"
}

/** Corpo de `POST /channels`. [type] é `text`, `voice` ou `category`; categoria não leva [topic] nem [parentId]. */
@Serializable
data class CreateChannelRequest(
    val name: String,
    val type: String,
    val topic: String? = null,
    /** A categoria em que o canal nasce; ausente, ele nasce sem categoria. */
    @SerialName("parent_id") val parentId: String? = null,
    /** Cargos que já nascem com ler, enviar e voz; ausente, o canal nasce aberto. */
    @SerialName("access_roles") val accessRoles: List<String>? = null,
)

/**
 * Corpo de `PUT /channels/{id}/change_position`. As posições são globais, a partir de 1, e [oldPosition] tem de ser a
 * atual (senão 409). [parentId] ausente mantém a categoria, `""` tira o canal da categoria e um id o coloca nela.
 */
@Serializable
data class ChangeChannelPositionRequest(
    @SerialName("old_position") val oldPosition: Int,
    @SerialName("new_position") val newPosition: Int,
    @SerialName("parent_id") val parentId: String? = null,
)

/** O que `change_position` faz com a categoria do canal. */
sealed interface ChannelParent {
    /** Mantém a categoria atual (o campo não vai no pedido). */
    data object Keep : ChannelParent

    /** Tira o canal da categoria (`parent_id: ""`). */
    data object Root : ChannelParent

    /** Coloca o canal na categoria [id]. */
    data class Category(val id: String) : ChannelParent {
        init {
            // Um id vazio no corpo tiraria o canal da categoria: quem quer isso usa [Root].
            require(id.isNotEmpty()) { "id da categoria vazio" }
        }
    }
}

/** Corpo de `PUT /channels/{id}/permissions/{role_id}`: a entrada inteira do cargo no canal (troca total). */
@Serializable
data class UpdateChannelPermissionsRequest(val permissions: JsonObject)

/**
 * A entrada de um cargo em um canal, lida de `GET /channels/{id}/permissions` com [permissions] como o servidor mandou:
 * quem edita troca só as chaves que conhece e devolve as outras, porque o `PUT` substitui a entrada inteira.
 */
@Serializable
data class AdminChannelEntryDto(
    @SerialName("role_id") val roleId: String,
    @SerialName("role_name") val roleName: String = "",
    val permissions: JsonObject = JsonObject(emptyMap()),
)

/** Resposta de `GET /channels/{id}/permissions`. */
@Serializable
data class AdminChannelPermissionsResponse(
    @SerialName("channel_id") val channelId: String? = null,
    val permissions: List<AdminChannelEntryDto> = emptyList(),
)

/** Resposta de `PUT /channels/{id}/permissions/{role_id}`: o que o servidor passou a guardar. */
@Serializable
data class UpdateChannelPermissionsResponse(
    @SerialName("channel_id") val channelId: String? = null,
    @SerialName("role_id") val roleId: String? = null,
    val permissions: JsonObject = JsonObject(emptyMap()),
)

/**
 * Um cargo lido para edição (`GET /roles`), com [permissions] como o servidor mandou. `PUT /roles/{id}` troca tudo
 * (sem `color` a cor some, sem `permissions` tudo vira falso), então a edição parte destas chaves e as devolve.
 */
@Serializable
data class AdminRoleDto(
    val id: String,
    val name: String = "",
    val color: String? = null,
    val permissions: JsonObject = JsonObject(emptyMap()),
)

@Serializable
data class AdminRolesResponse(val roles: List<AdminRoleDto> = emptyList())

/**
 * Corpo de `POST /roles`. [color] é `#RRGGBB` ou nulo (sem cor; nulo sai do JSON, que é como o servidor lê "sem cor").
 * [users] já cria o cargo com esses membros; ausente, ele nasce sem ninguém.
 */
@Serializable
data class CreateRoleRequest(
    val name: String,
    val color: String?,
    val permissions: JsonObject,
    val users: List<String>? = null,
)

/** Corpo de `PUT /roles/{id}`: troca total. Nenhum campo tem padrão: nome, cor e permissões sempre vão. */
@Serializable
data class UpdateRoleRequest(
    val name: String,
    val color: String?,
    val permissions: JsonObject,
)

/** Um webhook ativo (`Webhook`). O token só existe na resposta da criação, em [CreatedWebhookDto]. */
@Serializable
data class WebhookDto(
    val id: String,
    @SerialName("channel_id") val channelId: String,
    val name: String = "",
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("created_by") val createdBy: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("revoked_at") val revokedAt: String? = null,
)

@Serializable
data class WebhooksResponse(val webhooks: List<WebhookDto> = emptyList())

/** Corpo de `POST /webhooks`. [name] tem até 80 caracteres. */
@Serializable
data class CreateWebhookRequest(
    @SerialName("channel_id") val channelId: String,
    val name: String,
)

/**
 * A resposta de `POST /webhooks`: o webhook e o [token] em texto puro, que o servidor só mostra agora (guarda o hash). O
 * token é segredo: fica fora de log, de mensagem de erro e de armazenamento, e some do estado ao fechar o diálogo.
 */
@Serializable
class CreatedWebhookDto(
    val id: String,
    @SerialName("channel_id") val channelId: String,
    val name: String = "",
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("created_by") val createdBy: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    val token: String,
) {
    override fun toString(): String = "CreatedWebhookDto(id=$id, channelId=$channelId, token=***)"
}

/**
 * Corpo de `PATCH /webhooks/{id}`. Campo ausente mantém o valor; [displayName] `""` volta a usar o nome do webhook;
 * [avatar] `""` remove o avatar. [avatarFormat] acompanha um [avatar] novo.
 */
@Serializable
data class UpdateWebhookRequest(
    @SerialName("display_name") val displayName: String? = null,
    val avatar: String? = null,
    @SerialName("avatar_format") val avatarFormat: String? = null,
)

/**
 * Corpo de `PATCH /server`: só o que mudou. [iconBlob] `""` remove o ícone. [password] é segredo (e a senha do
 * servidor, não a da conta): `toString` não a mostra.
 */
@Serializable
data class PatchServerRequest(
    val name: String? = null,
    @SerialName("icon_blob") val iconBlob: String? = null,
    @SerialName("icon_format") val iconFormat: String? = null,
    val password: String? = null,
    val public: Boolean? = null,
) {
    override fun toString(): String =
        "PatchServerRequest(name=$name, iconBlob=${iconBlob?.let { "<${it.length} chars>" }}, iconFormat=$iconFormat, " +
            "password=${if (password == null) null else "***"}, public=$public)"
}

/** O que o pedido faz com uma imagem que o servidor guarda (avatar de webhook, ícone do servidor). */
sealed interface ImageChange {
    /** Mantém a imagem atual (o campo não vai no pedido). */
    data object Keep : ImageChange

    /** Remove a imagem. */
    data object Remove : ImageChange

    /** Troca a imagem por [base64] (a imagem já reduzida) no [format] `GIF`, `JPEG`, `PNG` ou `WEBP`. */
    class Replace(val base64: String, val format: String) : ImageChange {
        init {
            require(base64.isNotEmpty() && format.isNotEmpty()) { "imagem ou formato vazio" }
        }
    }
}

/** Uma linha da auditoria (`AuditLogEntry`). A resposta não traz o id de quem agiu, só o nome dele naquele momento. */
@Serializable
data class AuditLogEntryDto(
    val id: String,
    @SerialName("actor_username") val actorUsername: String = "",
    val action: String = "",
    @SerialName("entity_type") val entityType: String = "",
    @SerialName("target_user_id") val targetUserId: String? = null,
    val metadata: JsonObject = JsonObject(emptyMap()),
    @SerialName("created_at") val createdAt: String = "",
)

/** Uma página de `GET /admin/audit-logs`: até 100 linhas. */
@Serializable
data class AuditLogPage(
    val logs: List<AuditLogEntryDto> = emptyList(),
    @SerialName("has_more") val hasMore: Boolean = false,
)

/**
 * Os filtros e o cursor de `GET /admin/audit-logs`; campo nulo ou em branco não filtra. [since] e [until] são
 * instantes RFC 3339 e **filtram** `created_at` (>= e <=); o cursor da página seguinte é só o [lastId] da última linha:
 * mandá-lo com `since`, como as outras listas fazem, restringiria a página ao instante da última linha. Um [lastId] que
 * o servidor não conhece devolve uma lista vazia, sem erro.
 */
data class AuditQuery(
    val action: String? = null,
    val actorId: String? = null,
    val entityType: String? = null,
    val since: String? = null,
    val until: String? = null,
    val lastId: String? = null,
    /** Do mais antigo ao mais novo; o padrão do servidor é do mais novo ao mais antigo. */
    val ascending: Boolean = false,
)
