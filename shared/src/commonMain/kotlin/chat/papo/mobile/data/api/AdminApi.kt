package chat.papo.mobile.data.api

import chat.papo.mobile.chat.ChannelType
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.client.plugins.timeout
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.json.JsonObject
import kotlin.io.encoding.Base64

/**
 * As rotas de administração do servidor. Todas passam pelo [PapoClient] da conta, que cuida da sessão e do ritmo dos
 * pedidos; cada chamada é um pedido só e nenhuma é repetida aqui (regra 15: um 429 nunca repete uma mudança). Quem
 * chama traduz as falhas com `runAdmin`.
 *
 * Os dois segredos que passam por aqui, o token de um webhook novo e o link de redefinição de senha, só são lidos da
 * resposta: não vão a log, a mensagem de erro nem a armazenamento. [selfUserId] é a conta da sessão.
 */
class AdminApi(private val client: PapoClient, private val selfUserId: String) {
    private val http get() = client.http
    private fun path(p: String) = client.server.endpoint(p)

    // Emojis (`manage_server` para criar; excluir: quem criou, o dono ou `manage_server`)

    /** Cria o emoji [name] (1 a 32 caracteres) com [image], já reduzida, no [format] `GIF`, `JPEG`, `PNG` ou `WEBP`. 409: nome em uso ou limite de 500. */
    suspend fun createEmoji(name: String, format: String, image: ByteArray): EmojiDto =
        http.post {
            url(path("/emojis"))
            json(CreateEmojiRequest(name, format, Base64.encode(image)))
            largeBody()
        }.bodyOrThrow()

    suspend fun deleteEmoji(emojiId: String) = http.delete { url(path("/emojis/$emojiId")) }.requireSuccess()

    // Membros

    /** Dá o cargo ao usuário (`manage_roles`). Idempotente. 404: usuário ou cargo não existe. */
    suspend fun assignRole(userId: String, roleId: String): UserRoleDto =
        http.post {
            url(path("/users/$userId/roles"))
            json(AssignRoleRequest(roleId))
        }.bodyOrThrow()

    /** Tira o cargo do usuário (`manage_roles`). 404 também quando ele não o tinha. */
    suspend fun removeRole(userId: String, roleId: String) =
        http.delete { url(path("/users/$userId/roles/$roleId")) }.requireSuccess()

    /**
     * Bane ([banned] true) ou desbane (dono ou `manage_server`). Banir revoga as sessões do usuário e de toda conta que usou o
     * mesmo último endereço de rede, e impede o login de quem sai por esse endereço. 409 `conflict` para o dono.
     */
    suspend fun setBanned(userId: String, banned: Boolean) =
        http.put {
            url(path("/users/$userId/ban"))
            json(BanUserRequest(banned))
        }.requireSuccess()

    /**
     * Gera o link de redefinição de senha de outra pessoa: só o dono pode, vale 24 horas, serve uma vez e um novo invalida o
     * anterior. Para si mesmo o servidor não gera link (só marca a própria conta para trocar a senha), então isso é recusado
     * aqui. O link é segredo.
     */
    suspend fun passwordResetLink(userId: String): PasswordResetLink {
        require(userId != selfUserId) { "o servidor não gera link de redefinição para a própria conta" }
        return http.post { url(path("/users/$userId/reset")) }.secretBodyOrThrow()
    }

    // Canais (`manage_channels`)

    /** Cria o canal. 404: categoria ou cargo não existe. 409: nome em uso ou limite de 500 canais. */
    suspend fun createChannel(
        name: String,
        type: ChannelType,
        topic: String? = null,
        parentId: String? = null,
        accessRoles: List<String>? = null,
    ): ChannelDto =
        http.post {
            url(path("/channels"))
            json(CreateChannelRequest(name, type.wire, topic, parentId, accessRoles))
        }.bodyOrThrow()

    /** Exclui o canal. Os canais de uma categoria excluída ficam sem categoria, e as posições não são compactadas. */
    suspend fun deleteChannel(channelId: String) = http.delete { url(path("/channels/$channelId")) }.requireSuccess()

    /**
     * Muda a posição (global, a partir de 1) e, se [parent] pede, a categoria. 409 `channel-position-conflict` se
     * [oldPosition] já não é a atual; 400 se [newPosition] passa do total de canais (as posições têm buracos depois de uma
     * exclusão) ou se uma categoria é posta dentro de outra.
     */
    suspend fun changeChannelPosition(channelId: String, oldPosition: Int, newPosition: Int, parent: ChannelParent = ChannelParent.Keep): ChannelDto =
        http.put {
            url(path("/channels/$channelId/change_position"))
            json(ChangeChannelPositionRequest(oldPosition, newPosition, parent.wire))
        }.bodyOrThrow()

    /** As entradas por cargo do canal, com as flags como o servidor mandou (para editar sem perder chave desconhecida). */
    suspend fun channelPermissions(channelId: String): List<AdminChannelEntryDto> =
        http.get { url(path("/channels/$channelId/permissions")) }.bodyOrThrow<AdminChannelPermissionsResponse>().permissions

    /**
     * Troca a entrada inteira de [roleId] no canal por [permissions]: o `PUT` substitui, então leve todas as chaves, as que
     * o app não conhece inclusive. A primeira entrada de um canal o fecha para quem não tem o cargo. Devolve o que o servidor guardou.
     */
    suspend fun setChannelPermissions(channelId: String, roleId: String, permissions: JsonObject): JsonObject =
        http.put {
            url(path("/channels/$channelId/permissions/$roleId"))
            json(UpdateChannelPermissionsRequest(permissions))
        }.bodyOrThrow<UpdateChannelPermissionsResponse>().permissions

    /** Tira a entrada do cargo no canal (não exclui o cargo). Idempotente; 404 se o canal ou o cargo não existe. */
    suspend fun removeChannelRole(channelId: String, roleId: String) =
        http.delete { url(path("/channels/$channelId/role/$roleId")) }.requireSuccess()

    // Cargos (`manage_roles`)

    /** Os cargos com as permissões como o servidor mandou. */
    suspend fun roles(): List<AdminRoleDto> =
        http.get { url(path("/roles")) }.bodyOrThrow<AdminRolesResponse>().roles

    /** Cria o cargo, já com os [users] se vierem. 404: algum usuário não existe (o cargo não é criado). 409 `role-name-taken`. */
    suspend fun createRole(name: String, color: String?, permissions: JsonObject, users: List<String>? = null): AdminRoleDto =
        http.post {
            url(path("/roles"))
            json(CreateRoleRequest(name, color, permissions, users))
        }.bodyOrThrow()

    /** Troca o cargo inteiro: nome, cor (nula tira a cor) e permissões vão sempre. 409 `role-name-taken`. */
    suspend fun updateRole(roleId: String, name: String, color: String?, permissions: JsonObject): AdminRoleDto =
        http.put {
            url(path("/roles/$roleId"))
            json(UpdateRoleRequest(name, color, permissions))
        }.bodyOrThrow()

    /** Exclui o cargo, que sai das permissões dos canais e dos membros (os membros não recebem `role_remove`). */
    suspend fun deleteRole(roleId: String) = http.delete { url(path("/roles/$roleId")) }.requireSuccess()

    // Webhooks (`manage_webhooks`)

    /** Os webhooks ativos, de todos os canais. */
    suspend fun webhooks(): List<WebhookDto> =
        http.get { url(path("/webhooks")) }.bodyOrThrow<WebhooksResponse>().webhooks

    /**
     * Cria um webhook no canal de texto ou de voz [channelId] (nome de até 80 caracteres). O token vem só nesta resposta. Em
     * categoria o servidor responde 403, que aqui não é falta de permissão.
     */
    suspend fun createWebhook(channelId: String, name: String): CreatedWebhookDto =
        http.post {
            url(path("/webhooks"))
            json(CreateWebhookRequest(channelId, name))
        }.secretBodyOrThrow()

    /**
     * Muda o nome de exibição ([displayName] `""` volta ao nome do webhook; nulo mantém) e o avatar ([avatar]). Webhook já
     * revogado responde 404.
     */
    suspend fun updateWebhook(webhookId: String, displayName: String? = null, avatar: ImageChange = ImageChange.Keep): WebhookDto =
        http.patch {
            url(path("/webhooks/$webhookId"))
            json(
                when (avatar) {
                    ImageChange.Keep -> UpdateWebhookRequest(displayName)
                    ImageChange.Remove -> UpdateWebhookRequest(displayName, avatar = "")
                    is ImageChange.Replace -> UpdateWebhookRequest(displayName, avatar.base64, avatar.format)
                },
            )
            largeBody()
        }.bodyOrThrow()

    /** Revoga o webhook: o token deixa de valer e as mensagens já enviadas ficam. Revogar de novo responde 404. */
    suspend fun deleteWebhook(webhookId: String) = http.delete { url(path("/webhooks/$webhookId")) }.requireSuccess()

    /** O endereço em que o webhook recebe mensagens, para mostrar junto do token (`POST`, com `Authorization: Bearer <token>`). */
    fun webhookUrl(webhookId: String): String = path("/webhooks/$webhookId/messages")

    // Auditoria (`manage_server`)

    suspend fun auditLogs(query: AuditQuery = AuditQuery()): AuditLogPage =
        http.get {
            url(path("/admin/audit-logs"))
            query.action.takeUnless { it.isNullOrBlank() }?.let { parameter("action", it) }
            query.actorId.takeUnless { it.isNullOrBlank() }?.let { parameter("actor_id", it) }
            query.entityType.takeUnless { it.isNullOrBlank() }?.let { parameter("entity_type", it) }
            query.since.takeUnless { it.isNullOrBlank() }?.let { parameter("since", it) }
            query.until.takeUnless { it.isNullOrBlank() }?.let { parameter("until", it) }
            query.lastId.takeUnless { it.isNullOrBlank() }?.let { parameter("last_id", it) }
            if (query.ascending) parameter("order", "asc")
        }.bodyOrThrow()

    // Servidor (dono ou `manage_server`)

    /**
     * Muda só o que veio: nome, ícone, visibilidade ([public]) e senha ([password]). Trocar a senha, tornar o servidor
     * privado ou torná-lo público revoga as sessões de todos, a desta conta inclusive (o servidor compara a senha guardada
     * antes e depois). Um servidor que passa a privado exige [password]. Devolve o servidor como ficou.
     */
    suspend fun patchServer(name: String? = null, icon: ImageChange = ImageChange.Keep, public: Boolean? = null, password: String? = null): ServerDto {
        require(name != null || icon != ImageChange.Keep || public != null || password != null) { "nada para mudar no servidor" }
        val request = when (icon) {
            ImageChange.Keep -> PatchServerRequest(name, password = password, public = public)
            ImageChange.Remove -> PatchServerRequest(name, iconBlob = "", password = password, public = public)
            is ImageChange.Replace -> PatchServerRequest(name, icon.base64, icon.format, password, public)
        }
        return http.patch {
            url(path("/server"))
            json(request)
            largeBody()
        }.bodyOrThrow()
    }

    private inline fun <reified T> HttpRequestBuilder.json(body: T) {
        contentType(ContentType.Application.Json)
        setBody(body)
    }

    /** Corpo com uma imagem em base64: pode passar de 1 MB, então o tempo é o mesmo do avatar do perfil. */
    private fun HttpRequestBuilder.largeBody() {
        timeout { requestTimeoutMillis = 2 * 60_000; socketTimeoutMillis = 60_000 }
    }
}

/** O valor de `type` no corpo de `POST /channels`. */
private val ChannelType.wire: String
    get() = when (this) {
        ChannelType.Text -> "text"
        ChannelType.Voice -> "voice"
        ChannelType.Category -> "category"
    }

private val ChannelParent.wire: String?
    get() = when (this) {
        ChannelParent.Keep -> null
        ChannelParent.Root -> ""
        is ChannelParent.Category -> id
    }

/**
 * Lê a resposta de uma rota que devolve um segredo. Uma resposta que não decodifica vira um erro sem causa e sem o texto
 * do corpo: a mensagem de erro do decodificador cita um trecho do JSON, e o segredo não pode ir parar em log nem em tela.
 */
private suspend inline fun <reified T> HttpResponse.secretBodyOrThrow(): T {
    if (!status.isSuccess()) throw toApiException()
    val text = bodyAsText()
    return try {
        PapoJson.decodeFromString<T>(text)
    } catch (_: IllegalArgumentException) {
        throw IllegalStateException("resposta inesperada do servidor")
    }
}
