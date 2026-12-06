package chat.papo.mobile.chat

import kotlinx.serialization.json.booleanOrNull
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.Mutex
import chat.papo.mobile.data.api.PapoJson
import chat.papo.mobile.media.ImageKind
import chat.papo.mobile.media.sniffImage
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.prepareGet
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.URLBuilder
import io.ktor.http.Url
import io.ktor.http.appendPathSegments
import io.ktor.http.contentLength
import io.ktor.http.contentType
import io.ktor.http.takeFrom
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.io.readByteArray
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** O que o seletor busca na KLIPY: GIFs ou figurinhas. [path] é o segmento da API e do link da página do item. */
enum class KlipyKind(val path: String) { Gifs("gifs"), Stickers("stickers") }

/**
 * Um GIF ou uma figurinha da KLIPY. [previewUrl] é a versão pequena para a grade do seletor (sempre de um host `klipy.com` em
 * https, ver [isKlipyMediaUrl]); [width] e [height] são as dela, para a grade reservar o espaço antes de a imagem chegar.
 */
data class KlipyItem(
    val kind: KlipyKind,
    val slug: String,
    val title: String,
    val previewUrl: String,
    val width: Int,
    val height: Int,
) {
    /**
     * O link que vai na mensagem: a página do item na KLIPY. O servidor Papo já reconhece esse endereço e gera o embed animado
     * dele (sem chave), então quem lê a mensagem em qualquer cliente vê o GIF, e ninguém além de quem enviou fala com a KLIPY.
     */
    val link: String get() = "https://klipy.com/${kind.path}/$slug"
}

/** Uma página de resultados; [hasNext] diz se há mais depois dela. */
data class KlipyPage(val items: List<KlipyItem>, val hasNext: Boolean)

/**
 * A busca na KLIPY falhou; [status] é o da resposta, se houve. Nunca leva a causa nem o endereço: a chave da API vai no
 * caminho da URL, e as exceções do Ktor e da rede repetem a URL na mensagem (regra 5).
 */
class KlipyException(val status: Int?) : Exception(if (status == null) "A busca na KLIPY falhou" else "A busca na KLIPY falhou (HTTP $status)")

/**
 * O cliente da API da KLIPY, a busca de GIFs e figurinhas do seletor da gaveta de emoji. Decisão do mantenedor: a chave da API
 * vem da compilação ([chat.papo.mobile.core.BuildInfo.klipyApiKey]) ou da própria pessoa ([setUserKey], guardada cifrada por
 * [KlipyKeyStore]), que vale no lugar da outra enquanto está aqui, e o aparelho fala direto com a KLIPY, sem passar pelo
 * servidor Papo; por isso não é o `PapoClient` e nada de conta, cookie, servidor ou usuário passa por aqui (regra 4). A KLIPY
 * vê o IP do aparelho e o termo buscado, e só quando a pessoa abre a aba de GIFs ou figurinhas.
 *
 * Sem parâmetros de anúncio (`ad-*`) e sem identificador do aparelho: os itens de anúncio que vierem mesmo assim são
 * descartados. O `customer_id` que o registro de envio ([share]) exige é um UUID sorteado a cada processo e guardado só em
 * memória, igual para todas as contas, então não liga contas entre si nem sobrevive ao fim do app.
 *
 * Não segue redirecionamentos, tem tempos limites e um teto de bytes por resposta. Um só no grafo do app, que o fecha em
 * [close]; o [engine] continua de quem o deu. Sem chave válida, [enabled] é falso e nada sai.
 */
class KlipyClient(engine: HttpClientEngine, apiKey: String) {
    private val buildKey = cleanKlipyKey(apiKey)
    private val userKey = MutableStateFlow<String?>(null)
    private val key: String? get() = userKey.value ?: buildKey

    /** Se a compilação trouxe uma chave: sem ela, só a da pessoa liga as abas. */
    val hasBuildKey: Boolean get() = buildKey != null

    private val _available = MutableStateFlow(buildKey != null)

    /** Se há uma chave (a da pessoa ou a da compilação): sem ela as abas de GIFs e figurinhas não aparecem. */
    val available: StateFlow<Boolean> = _available.asStateFlow()

    val enabled: Boolean get() = key != null

    /**
     * A chave da pessoa, que vale no lugar da da compilação; nulo volta à da compilação. Só a guarda na memória: quem a grava
     * (cifrada) e a tira ao fechar a sessão é o [KlipyKeyStore]. Uma chave fora do formato é ignorada.
     */
    fun setUserKey(raw: String?) {
        userKey.value = raw?.let(::cleanKlipyKey)
        _available.value = key != null
    }

    /**
     * Confere [candidate] com um pedido pequeno (um item em alta), lido como em [page]: aceita só quando a KLIPY responde 2xx
     * com `result: true`. Recusada quando ela diz que não (401 ou 403, ou 2xx com `result: false`); qualquer outra coisa
     * (rede, limite, erro dela, um 404 de um caminho que mudou, uma resposta que não se lê) é "não deu para saber". Não muda a
     * chave em uso. Como em toda a classe, nada da chave sai numa mensagem de erro.
     */
    suspend fun check(candidate: String): KlipyKeyCheck {
        val key = cleanKlipyKey(candidate) ?: return KlipyKeyCheck.Invalid
        return try {
            call {
                http.prepareGet {
                    endpoint(key, KlipyKind.Gifs.path, "trending")
                    parameter("page", 1)
                    parameter("per_page", 1)
                    header(HttpHeaders.Accept, "application/json")
                    header(HttpHeaders.UserAgent, USER_AGENT)
                }.execute { response ->
                    when (response.status.value) {
                        401, 403 -> KlipyKeyCheck.Invalid
                        in 200..299 -> {
                            val body = readCapped(response, MAX_JSON_BYTES)?.decodeToString()
                            val result = body?.let { klipyResult(it) }
                            when (result) {
                                true -> KlipyKeyCheck.Valid
                                false -> KlipyKeyCheck.Invalid
                                null -> KlipyKeyCheck.Unreachable
                            }
                        }
                        else -> KlipyKeyCheck.Unreachable
                    }
                }
            }
        } catch (e: KlipyException) {
            KlipyKeyCheck.Unreachable
        }
    }

    @OptIn(ExperimentalUuidApi::class)
    private val customerId = Uuid.random().toString()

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
     * A página [page] (a primeira é 1) dos itens de [kind]: os em alta quando [query] está em branco, senão a busca por ele.
     * [locale] é o código do idioma do app (`pt`, `en`, `es`), que a KLIPY usa para escolher o que está em alta. Lança
     * [KlipyException] em qualquer falha.
     */
    suspend fun page(kind: KlipyKind, query: String, page: Int, locale: String): KlipyPage {
        val key = key ?: throw KlipyException(null)
        val q = query.trim()
        val bytes = call {
            http.prepareGet {
                endpoint(key, kind.path, if (q.isEmpty()) "trending" else "search")
                if (q.isNotEmpty()) parameter("q", q.take(MAX_QUERY_CHARS))
                parameter("page", page)
                parameter("per_page", PER_PAGE)
                parameter("locale", locale)
                header(HttpHeaders.Accept, "application/json")
                header(HttpHeaders.UserAgent, USER_AGENT)
            }.execute { response ->
                val status = response.status.value
                if (status !in 200..299) throw KlipyException(status)
                readCapped(response, MAX_JSON_BYTES) ?: throw KlipyException(status)
            }
        }
        return parseKlipyPage(kind, bytes.decodeToString())
    }

    /**
     * Conta para a KLIPY que [item] foi enviado (o "share trigger" que ela pede a quem integra a API, e que melhora o que
     * aparece em alta). Uma falha aqui não interessa a ninguém: quem chama ignora a [KlipyException].
     */
    suspend fun share(item: KlipyItem) {
        val key = key ?: return
        if (!isKlipySlug(item.slug)) return
        call {
            http.preparePost {
                endpoint(key, item.kind.path, "share", item.slug)
                header(HttpHeaders.UserAgent, USER_AGENT)
                header(HttpHeaders.ContentType, "application/json")
                setBody(JsonObject(mapOf("customer_id" to JsonPrimitive(customerId))).toString())
            }.execute { response ->
                if (response.status.value !in 200..299) throw KlipyException(response.status.value)
            }
        }
    }

    /**
     * Os bytes da miniatura de um item ([KlipyItem.previewUrl]). Nulo, sem pedido nenhum, quando o endereço não é de mídia da
     * KLIPY ([isKlipyMediaUrl]); nulo também quando a resposta não é uma imagem que o app decodifica ou passa do teto. Falhas
     * que podem passar lançam [KlipyException].
     */
    suspend fun preview(url: String): ByteArray? {
        if (!isKlipyMediaUrl(url)) return null
        previewLock.withLock { previews.remove(url)?.let { previews[url] = it; return it } }
        val bytes = fetchPreview(url) ?: return null
        previewLock.withLock {
            previews[url] = bytes
            previewBytes += bytes.size
            val oldest = previews.keys.iterator()
            while (previewBytes > MAX_CACHED_PREVIEW_BYTES && oldest.hasNext()) {
                val key = oldest.next()
                previewBytes -= previews[key]?.size ?: 0
                oldest.remove()
            }
        }
        return bytes
    }

    /** As miniaturas já baixadas, da mais antiga à mais nova (o LRU de [preview]); só na memória, somem com o processo. */
    private val previews = LinkedHashMap<String, ByteArray>()
    private var previewBytes = 0L
    private val previewLock = Mutex()

    private suspend fun fetchPreview(url: String): ByteArray? {
        return call {
            http.prepareGet(url) {
                header(HttpHeaders.Accept, ACCEPT_IMAGE)
                header(HttpHeaders.UserAgent, USER_AGENT)
            }.execute { response ->
                val status = response.status.value
                when {
                    status in 200..299 -> readImage(response)
                    status in 300..499 && status != STATUS_TIMEOUT && status != STATUS_TOO_MANY -> null
                    else -> throw KlipyException(status)
                }
            }
        }
    }

    fun close() = http.close()

    private fun HttpRequestBuilder.endpoint(key: String, vararg segments: String) {
        url.takeFrom(URLBuilder(API_BASE).appendPathSegments(key).appendPathSegments(*segments))
    }

    /** Roda [block] trocando qualquer falha (menos o cancelamento) por uma [KlipyException] sem causa nem URL. */
    private suspend fun <T> call(block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: KlipyException) {
        throw e
    } catch (_: Exception) {
        throw KlipyException(null)
    }

    private suspend fun readImage(response: HttpResponse): ByteArray? {
        val type = response.contentType()?.withoutParameters()
        if (type == null || type !in IMAGE_TYPES) return null
        val bytes = readCapped(response, MAX_IMAGE_BYTES) ?: return null
        // O tipo declarado não basta: o que decide é o cabeçalho dos bytes, como no resto do app.
        return bytes.takeIf { sniffImage(it) in DECODABLE }
    }

    private suspend fun readCapped(response: HttpResponse, max: Int): ByteArray? {
        if ((response.contentLength() ?: 0L) > max) return null
        val bytes = response.bodyAsChannel().readRemaining(max + 1L).readByteArray()
        return bytes.takeIf { it.size <= max }
    }

    companion object {
        /** Itens por página: o bastante para encher a gaveta duas vezes sem gastar o limite de pedidos da chave. */
        const val PER_PAGE = 24

        /** Quanto de miniaturas fica na memória entre uma aba e outra; o que passa sai pelo mais antigo. */
        const val MAX_CACHED_PREVIEW_BYTES = 16L * 1024 * 1024

        /** O teto de uma miniatura da grade; as versões `xs`/`sm` da KLIPY ficam em dezenas ou poucas centenas de KiB. */
        const val MAX_IMAGE_BYTES = 2 * 1024 * 1024

        private const val MAX_JSON_BYTES = 1024 * 1024
        private const val MAX_QUERY_CHARS = 100
        private const val API_BASE = "https://api.klipy.com/api/v1"
        private const val CONNECT_TIMEOUT_MILLIS = 10_000L
        private const val SOCKET_TIMEOUT_MILLIS = 15_000L
        private const val REQUEST_TIMEOUT_MILLIS = 20_000L
        private const val STATUS_TIMEOUT = 408
        private const val STATUS_TOO_MANY = 429

        /** Genérico de propósito: só o nome do app, sem versão, conta ou servidor. */
        private const val USER_AGENT = "Papo-Mobile"
        private const val ACCEPT_IMAGE = "image/webp, image/gif, image/png, image/jpeg"

        private val IMAGE_TYPES = setOf(ContentType.Image.PNG, ContentType.Image.JPEG, ContentType("image", "webp"), ContentType.Image.GIF)
        private val DECODABLE = setOf(ImageKind.Png, ImageKind.Apng, ImageKind.Jpeg, ImageKind.Webp, ImageKind.WebpAnimated, ImageKind.Gif)

    }
}

/** O que a KLIPY disse de uma chave ([KlipyClient.check]). */
enum class KlipyKeyCheck { Valid, Invalid, Unreachable }

/** A chave sem espaços em volta, se tem o formato das chaves da KLIPY (letras e números ASCII, `-` e `_`); senão nulo. */
fun cleanKlipyKey(raw: String): String? =
    raw.trim().takeIf { it.isNotEmpty() && it.length <= MAX_KEY_CHARS && it.all(::isKeyChar) }

private fun isKeyChar(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '-' || c == '_'

private const val MAX_KEY_CHARS = 200

private val SLUG = Regex("^[A-Za-z0-9_-]{1,200}$")

/** Um slug que pode ir no link e no caminho da API: a mesma regra com que o servidor Papo lê o link da página da KLIPY. */
fun isKlipySlug(slug: String): Boolean = SLUG.matches(slug)

/** Se [url] é mídia da KLIPY: https, na porta padrão, num subdomínio de `klipy.com` (não a própria página nem a API). */
fun isKlipyMediaUrl(url: String): Boolean {
    val parsed = runCatching { Url(url) }.getOrNull() ?: return false
    if (parsed.protocol.name != "https" || parsed.port != 443 || parsed.user != null) return false
    val host = parsed.host.lowercase()
    return host.endsWith(".klipy.com") && host != "www.klipy.com" && host != "api.klipy.com"
}

@Serializable
private data class KlipyResponseDto(val result: Boolean = false, val data: KlipyDataDto? = null)

@Serializable
private data class KlipyDataDto(val data: List<JsonObject> = emptyList(), @SerialName("has_next") val hasNext: Boolean = false)

@Serializable
private data class KlipyItemDto(
    val slug: String = "",
    val title: String = "",
    val type: String = "",
    val file: Map<String, Map<String, KlipyFileDto>> = emptyMap(),
)

@Serializable
private data class KlipyFileDto(val url: String = "", val width: Int = 0, val height: Int = 0)

/**
 * A versão e o formato da miniatura, do preferido ao último recurso. A `sm` (cerca de 220 px, centenas de KiB em WebP) enche
 * uma coluna sem borrar; a `xs` (cerca de 90 px) só entra sem ela. O WebP é bem menor que o GIF da mesma versão.
 */
private val PREVIEW_CHOICES = listOf("sm" to "webp", "xs" to "webp", "md" to "webp", "sm" to "gif", "xs" to "gif")

/**
 * Lê uma resposta de trending/search. Descarta anúncios, itens de outro tipo (clipes), sem slug válido ou sem uma miniatura
 * em [PREVIEW_CHOICES] com endereço de mídia da KLIPY e tamanho. Lança [KlipyException] se o corpo não é a
 * resposta esperada ou ela diz que falhou.
 */
/** O `result` de uma resposta da KLIPY; nulo quando ela não se lê como uma. */
internal fun klipyResult(body: String): Boolean? = try {
    val json = PapoJson.parseToJsonElement(body) as? JsonObject
    (json?.get("result") as? JsonPrimitive)?.booleanOrNull
} catch (_: Exception) {
    null
}

internal fun parseKlipyPage(kind: KlipyKind, body: String): KlipyPage {
    val response = try {
        PapoJson.decodeFromString(KlipyResponseDto.serializer(), body)
    } catch (_: Exception) {
        throw KlipyException(null)
    }
    if (!response.result) throw KlipyException(null)
    val data = response.data ?: return KlipyPage(emptyList(), hasNext = false)
    val expected = if (kind == KlipyKind.Gifs) "gif" else "sticker"
    val items = data.data.mapNotNull { raw ->
        val item = runCatching { PapoJson.decodeFromJsonElement(KlipyItemDto.serializer(), raw) }.getOrNull() ?: return@mapNotNull null
        // Sem tipo, vale o da aba; anúncios e clipes ficam de fora.
        if (item.type.isNotEmpty() && item.type != expected) return@mapNotNull null
        if (!isKlipySlug(item.slug)) return@mapNotNull null
        val preview = PREVIEW_CHOICES.firstNotNullOfOrNull { (tier, format) ->
            item.file[tier]?.get(format)?.takeIf { it.width > 0 && it.height > 0 && isKlipyMediaUrl(it.url) }
        } ?: return@mapNotNull null
        KlipyItem(kind, item.slug, item.title.take(MAX_TITLE_CHARS), preview.url, preview.width, preview.height)
    }.distinctBy { it.slug }
    return KlipyPage(items, data.hasNext)
}

private const val MAX_TITLE_CHARS = 200
