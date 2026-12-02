package chat.papo.mobile.chat

import chat.papo.mobile.account.ServerUrl
import chat.papo.mobile.media.ImageKind
import chat.papo.mobile.media.sniffImage
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentLength
import io.ktor.http.contentType
import io.ktor.utils.io.readRemaining
import kotlinx.io.readByteArray

/** A busca de uma imagem externa falhou de um jeito que pode passar (rede, limite de pedidos, erro do servidor); [status] é o da resposta, se houve. */
class ExternalImageException(val status: Int?, cause: Throwable? = null) : Exception("A busca da imagem externa falhou", cause)

/**
 * O cliente HTTP das imagens de avatar sem conta: as de fora do servidor da conta ([externalAvatarUrl], [fetch]) e as rotas
 * públicas de avatar de um servidor Papo que um push sem sessão pede ([fetchServerAvatar]). Não é o `PapoClient`: nada de conta,
 * cookie ou sessão passa por aqui (regras 4 e 16). O limite de pedidos do servidor Papo não conta as CDNs; os pedidos ao servidor
 * só saem com o app bloqueado, sem sessão nem outro pedido ao mesmo servidor, e quem os faz ([PushAuthorAvatars]) os espaça
 * (regra 15). Por isso o grafo do app, que o fecha em [close], tem um só para todas as contas: ele não guarda estado de nenhuma.
 * O [engine] continua de quem o deu.
 *
 * O pedido leva só `Accept` e um `User-Agent` genérico: sem `Cookie` (o cliente não tem armazenamento de cookies), sem
 * `Referer`, nada da conta, do servidor dela ou do aparelho. Não segue redirecionamentos (a resposta 3xx vale como "sem imagem",
 * então um endereço da lista não leva a outro servidor), tem tempos limites e um teto de [MAX_IMAGE_BYTES] para a imagem, que é
 * conferido no `Content-Length` e outra vez na leitura (a resposta pode mentir ou não ter o cabeçalho).
 */
class ExternalAvatarClient(engine: HttpClientEngine) {
    private val http = HttpClient(engine) {
        expectSuccess = false
        followRedirects = false
        install(HttpTimeout) {
            connectTimeoutMillis = CONNECT_TIMEOUT_MILLIS
            socketTimeoutMillis = SOCKET_TIMEOUT_MILLIS
            requestTimeoutMillis = REQUEST_TIMEOUT_MILLIS
        }
    }

    /**
     * Os bytes da imagem de [url], que tem de ser o resultado de [externalAvatarUrl] (qualquer outro endereço dá nulo sem pedido
     * nenhum). Nulo também quando a resposta diz de modo duradouro que não há imagem utilizável: um 3xx ou 4xx (fora o 408 e o
     * 429), um tipo que não é imagem que o app decodifica, ou uma imagem maior que o teto. Falha de rede, tempo esgotado, 408, 429
     * e 5xx lançam [ExternalImageException] ou a exceção da rede: quem chama decide quando perguntar de novo, nunca em laço.
     */
    suspend fun fetch(url: String): ByteArray? {
        if (externalAvatarUrl(url) != url) return null
        return get(url)
    }

    /**
     * A imagem de [source] na rota pública (sem cookie) do servidor [server]: `/users/{id}/avatar` ou `/webhooks/{id}/avatar`,
     * com o id no formato dos do servidor; uma imagem de CDN vai por [fetch]. Responde como [fetch]: nulo se não há imagem
     * utilizável (o 404 de quem não tem foto), e lança se a busca falhou de um jeito que pode passar.
     */
    suspend fun fetchServerAvatar(server: ServerUrl, source: AvatarSource): ByteArray? {
        val path = when (source) {
            is AvatarSource.User -> source.userId.takeIf { NotificationOpen.isSafeId(it) }?.let { "/users/$it/avatar" }
            is AvatarSource.Webhook -> source.webhookId.takeIf { NotificationOpen.isSafeId(it) }?.let { "/webhooks/$it/avatar" }
            is AvatarSource.External -> return fetch(source.url)
        } ?: return null
        return get(server.endpoint(path))
    }

    private suspend fun get(url: String): ByteArray? {
        return http.prepareGet(url) {
            header(HttpHeaders.Accept, ACCEPT)
            header(HttpHeaders.UserAgent, USER_AGENT)
        }.execute { response ->
            val status = response.status.value
            when {
                status in 200..299 -> readImage(response)
                status in 300..499 && status != STATUS_TIMEOUT && status != STATUS_TOO_MANY -> null
                else -> throw ExternalImageException(status)
            }
        }
    }

    fun close() = http.close()

    private suspend fun readImage(response: HttpResponse): ByteArray? {
        val type = response.contentType()?.withoutParameters()
        if (type == null || type !in IMAGE_TYPES) return null
        if ((response.contentLength() ?: 0L) > MAX_IMAGE_BYTES) return null
        val bytes = response.bodyAsChannel().readRemaining(MAX_IMAGE_BYTES + 1L).readByteArray()
        if (bytes.size > MAX_IMAGE_BYTES) return null
        // O tipo declarado não basta: o que decide é o cabeçalho dos bytes, como no resto do app.
        return bytes.takeIf { sniffImage(it) in DECODABLE }
    }

    companion object {
        /** O teto de uma imagem de avatar; um avatar do Discord tem poucas dezenas de KiB. */
        const val MAX_IMAGE_BYTES = 1024 * 1024

        private const val CONNECT_TIMEOUT_MILLIS = 10_000L
        private const val SOCKET_TIMEOUT_MILLIS = 15_000L
        private const val REQUEST_TIMEOUT_MILLIS = 20_000L
        private const val STATUS_TIMEOUT = 408
        private const val STATUS_TOO_MANY = 429

        /** Genérico de propósito: só o nome do app, sem versão, conta ou servidor. */
        private const val USER_AGENT = "Papo-Mobile"
        private const val ACCEPT = "image/png, image/jpeg, image/webp, image/gif"

        private val IMAGE_TYPES = setOf(ContentType.Image.PNG, ContentType.Image.JPEG, ContentType("image", "webp"), ContentType.Image.GIF)
        private val DECODABLE = setOf(ImageKind.Png, ImageKind.Apng, ImageKind.Jpeg, ImageKind.Webp, ImageKind.WebpAnimated, ImageKind.Gif)
    }
}
