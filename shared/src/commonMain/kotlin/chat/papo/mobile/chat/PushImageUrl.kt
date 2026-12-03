package chat.papo.mobile.chat

import chat.papo.mobile.account.ServerUrl

/**
 * A imagem de quem escreveu que um push sem sessão pode pedir, já conferida por [pushAvatarRequest]. [url] é remontado só com as
 * partes conferidas, nunca o texto recebido, e é também o nome dela na memória de [PushAuthorAvatars].
 */
sealed interface PushAvatarRequest {
    val url: String

    /** A rota pública (sem cookie) de imagem do próprio servidor [server]. */
    class Own internal constructor(val server: ServerUrl, override val url: String) : PushAvatarRequest {
        override fun equals(other: Any?): Boolean = other is Own && other.url == url

        override fun hashCode(): Int = url.hashCode()
    }

    /** Uma CDN da lista fixa ([externalAvatarUrl]): a imagem do autor externo de um webhook. */
    class External internal constructor(override val url: String) : PushAvatarRequest {
        override fun equals(other: Any?): Boolean = other is External && other.url == url

        override fun hashCode(): Int = url.hashCode()
    }
}

/** A versão que o servidor põe na imagem de um usuário (`?v=`, o começo do sha dela). */
private val AVATAR_VERSION = Regex("[0-9a-f]{1,64}")

/**
 * A imagem de quem escreveu [push] que pode ser pedida sem sessão, ou nulo. O endereço vem no push e não é confiável: um servidor
 * não pode fazer o aparelho buscar um endereço qualquer. Vale só:
 *  - exatamente `server_url` + `/users/<author_id>/avatar` (com `?v=<hex>` opcional) ou `server_url` + `/webhooks/<webhook_id>/avatar`,
 *    com os ids do mesmo push. `server_url` em `https` vale sempre; em `http`, só se for o servidor de uma conta do aparelho
 *    ([knownServer]), onde a pessoa já aceitou o aviso de conexão sem criptografia (regra 16);
 *  - num webhook, uma CDN da lista fixa ([externalAvatarUrl]).
 */
suspend fun pushAvatarRequest(push: PushNotification, knownServer: suspend (String) -> Boolean): PushAvatarRequest? {
    val url = push.authorAvatarUrl ?: return null
    if (push.webhookId != null) externalAvatarUrl(url)?.let { return PushAvatarRequest.External(it) }
    val server = push.serverUrl?.let { ServerUrl.parse(it) as? ServerUrl.Parsed.Ok }?.url?.takeIf { it.value == push.serverUrl } ?: return null
    if (!url.startsWith(server.value + "/")) return null
    val path = url.substring(server.value.length)
    val expected = when {
        push.webhookId != null -> "/webhooks/${push.webhookId}/avatar"
        push.authorId != null -> "/users/${push.authorId}/avatar"
        else -> return null
    }
    val version = when {
        path == expected -> null
        push.authorId != null && path.startsWith("$expected?v=") -> path.substring(expected.length + 3).takeIf(AVATAR_VERSION::matches) ?: return null
        else -> return null
    }
    if (!server.isSecure && !knownServer(server.value)) return null
    return PushAvatarRequest.Own(server, server.endpoint(expected) + (version?.let { "?v=$it" } ?: ""))
}
