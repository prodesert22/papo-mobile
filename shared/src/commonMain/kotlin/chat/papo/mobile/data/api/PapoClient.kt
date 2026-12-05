package chat.papo.mobile.data.api

import chat.papo.mobile.account.ServerUrl
import chat.papo.mobile.core.DiagnosticLog
import chat.papo.mobile.core.log
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpSend
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.plugin
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.post
import io.ktor.client.request.url
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.fromHttpToGmtDate
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import io.ktor.util.AttributeKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

val PapoJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    coerceInputValues = true
    isLenient = true
}

/** Onde fica o valor do cookie `Auth` de uma conta. */
interface AuthCookieStore {
    fun get(): String?
    suspend fun set(cookie: String?)
}

class MemoryCookieStore(private var value: String? = null) : AuthCookieStore {
    override fun get(): String? = value
    override suspend fun set(cookie: String?) {
        value = cookie
    }
}

/** Erro devolvido pelo backend (RFC 7807). */
class ApiException(
    val status: Int,
    val title: String?,
    val detail: String?,
    val type: String?,
) : Exception(detail ?: title ?: "HTTP $status") {
    val isUnauthorized get() = status == 401
    val isForbidden get() = status == 403
    val isNotFound get() = status == 404
    val isConflict get() = status == 409
}

@Serializable
private data class ProblemDetails(
    val type: String? = null,
    val title: String? = null,
    val status: Int? = null,
    val detail: String? = null,
)

/** Requisições marcadas com este atributo não disparam `/auth/refresh` ao receber 401. */
internal val NoAuthRetry = AttributeKey<Unit>("PapoNoAuthRetry")

/**
 * Cliente HTTP de um servidor. A sessão do backend vive só no cookie HttpOnly
 * `Auth`: este cliente o captura de `Set-Cookie`, reenvia em toda requisição e,
 * ao receber 401, renova a sessão em `/auth/refresh` uma única vez e repete.
 */
class PapoClient(
    engine: HttpClientEngine,
    val server: ServerUrl,
    val cookies: AuthCookieStore,
    private val onSessionExpired: suspend () -> Unit = {},
    /** Diagnóstico da renovação da sessão; só o código HTTP e se o cookie mudou, nunca o valor dele (regra 5). */
    private val log: DiagnosticLog? = null,
    /** Depois de uma renovação que falhou sem encerrar a sessão (429, 5xx), quanto esperar antes de pedir outra. */
    private val refreshCooldown: Duration = 5.seconds,
    /** O ritmo dos pedidos a este servidor, o mesmo para todas as contas dele; null deixa cada pedido sair na hora. */
    private val pacer: ServerRequestPacer? = null,
    /** O relógio do aparelho, em segundos desde 1970; só para saber se o token já pede renovação. */
    private val deviceNow: () -> Long = { Clock.System.now().epochSeconds },
    private val clock: TimeSource = TimeSource.Monotonic,
) {
    private val refreshMutex = Mutex()

    /** Quando a última renovação falhou sem encerrar a sessão (429, 5xx, rede); só com [refreshMutex]. */
    private var refreshFailedAt: TimeMark? = null

    /**
     * A última renovação terminou sem que se saiba se o servidor trocou o token (a rede caiu, ou ele respondeu com um
     * erro dele): o erro fica aqui até uma renovação dar certo ou ser recusada com certeza. Só com [refreshMutex].
     */
    private var refreshUncertain: Exception? = null

    /** Quanto o relógio do servidor está à frente do aparelho, em segundos, pelo `Date` da última resposta; null antes dela. */
    private var serverAhead: Long? = null

    /** O token que já veio da renovação pedindo outra: não é renovado de novo antes da hora, para não virar um laço. */
    private var renewedButDue: String? = null

    val http: HttpClient = HttpClient(engine) {
        expectSuccess = false
        // Sem seguir redirecionamentos: o pedido redirecionado passaria de novo pelo interceptador abaixo e levaria o cookie da
        // conta ao endereço do `Location`, qualquer que fosse o host. A API do Papo não redireciona; um 3xx vira erro comum.
        followRedirects = false
        install(ContentNegotiation) { json(PapoJson) }
        install(WebSockets)
        install(HttpTimeout) {
            connectTimeoutMillis = 15_000
            socketTimeoutMillis = 30_000
        }
    }

    init {
        http.plugin(HttpSend).intercept { request ->
            // Todo pedido espera a vez, inclusive o handshake do WebSocket, a renovação e a repetição depois dela.
            pacer?.acquire()
            if (!request.attributes.contains(NoAuthRetry)) {
                // Uma renovação em curso vai trocar o cookie: quem ainda não saiu espera por ela, em vez de sair com o
                // cookie velho, levar um 401 certo e repetir. A própria renovação não espera (já tem a trava).
                if (refreshMutex.isLocked) refreshMutex.withLock { }
                // O token está para vencer, ou já venceu: renova antes de mandar qualquer coisa com ele.
                cookies.get()?.let { if (renewalDue(it)) refresh(it, ahead = true) }
            }
            val sent = cookies.get()
            request.applyCookie(sent)
            var call = execute(request)
            capture(call.response)

            val retry = call.response.status == HttpStatusCode.Unauthorized &&
                sent != null && !request.attributes.contains(NoAuthRetry)
            if (retry && refresh(sent)) {
                runCatching { call.response.bodyAsText() }
                request.applyCookie(cookies.get())
                pacer?.acquire()
                call = execute(request)
                capture(call.response)
            }
            call
        }
    }

    fun close() = http.close()

    /** Valor do header `Cookie` para conexões fora deste cliente (WebSocket, player de mídia). */
    fun cookieHeader(): String? = cookies.get()?.let { "$COOKIE_NAME=$it" }

    private fun HttpRequestBuilder.applyCookie(value: String?) {
        if (value != null) headers[HttpHeaders.Cookie] = "$COOKIE_NAME=$value" else headers.remove(HttpHeaders.Cookie)
    }

    /**
     * [cookie] já pede renovação ([SessionTimes.renewAt])? O instante é o do servidor: o relógio do aparelho é corrigido
     * pelo `Date` da última resposta, e antes dela vale como está. Um cookie que não é um JWT nunca pede.
     */
    private fun renewalDue(cookie: String): Boolean {
        if (cookie == renewedButDue) return false
        val times = timesOf(cookie) ?: return false
        return deviceNow() + (serverAhead ?: 0) >= times.renewAt
    }

    /** O último cookie lido e os instantes dele: todo pedido pergunta, e o cookie muda uma vez por dia. */
    private var lastTimes: Pair<String, SessionTimes?>? = null

    private fun timesOf(cookie: String): SessionTimes? {
        lastTimes?.let { (known, times) -> if (known == cookie) return times }
        return sessionTimes(cookie).also { lastTimes = cookie to it }
    }

    private suspend fun capture(response: HttpResponse) {
        response.headers[HttpHeaders.Date]?.let { date ->
            runCatching { date.fromHttpToGmtDate().timestamp / 1000 }.getOrNull()?.let { serverAhead = it - deviceNow() }
        }
        val headers = response.headers.getAll(HttpHeaders.SetCookie) ?: return
        for (raw in headers) {
            val cookie = parseAuthCookie(raw) ?: continue
            cookies.set(cookie.value.takeUnless { cookie.expired })
        }
    }

    /**
     * Renova a sessão em `/auth/refresh`. Devolve true quando há um cookie novo no lugar de [staleCookie].
     *
     * Com [ahead] a renovação vem antes da hora, com o token ainda válido para o servidor, e isso pede um cuidado: o
     * servidor trata como reuso um token válido reapresentado mais de um minuto depois de trocado, e revoga todas as
     * sessões da conta. Por isso, quando não se sabe se a troca aconteceu (a resposta se perdeu, ou o servidor
     * respondeu com um erro dele), o erro sobe e o pedido que esperava não sai com o token velho. A renovação seguinte
     * resolve: para um token já trocado o servidor devolve o que ficou no lugar dele. Um 429 é diferente: o servidor
     * recusou antes de trocar, e o pedido segue com o token que tem.
     */
    private suspend fun refresh(staleCookie: String, ahead: Boolean = false): Boolean = refreshMutex.withLock {
        val current = cookies.get() ?: return@withLock false
        if (current != staleCookie) return@withLock true // outra requisição já renovou
        // A renovação acabou de falhar por um motivo passageiro: os outros pedidos não a repetem um a um, o que só
        // gastaria o limite de `/auth` (regra 15). Quem levou 401 fica com ele e tenta mais tarde.
        if (refreshFailedAt?.let { it.elapsedNow() < refreshCooldown } == true) {
            if (ahead) refreshUncertain?.let { throw it }
            return@withLock false
        }
        val label = if (ahead) "refresh (ahead of expiry)" else "refresh"

        val response = try {
            http.post {
                url(server.endpoint("/auth/refresh"))
                attributes.put(NoAuthRetry, Unit)
            }
        } catch (e: CancellationException) {
            // Quem pedia desistiu. Se o servidor chegou a trocar o token, a renovação seguinte recebe o novo.
            throw e
        } catch (e: Exception) {
            refreshFailedAt = clock.markNow()
            refreshUncertain = e
            log.log { "$label: failed (${e::class.simpleName})" }
            throw e
        }
        when {
            response.status.isSuccess() -> {
                runCatching { response.bodyAsText() }
                refreshFailedAt = null
                refreshUncertain = null
                val now = cookies.get()
                val renewed = now != null && now != staleCookie
                // Um token recém-renovado que já pede renovação é o relógio do aparelho muito fora, ou o servidor que
                // não trocou: este não é renovado de novo antes da hora.
                renewedButDue = now?.takeIf { renewalDue(it) }
                log.log { "$label: http ${response.status.value}, cookie renewed=$renewed" }
                renewed
            }
            response.status == HttpStatusCode.Unauthorized -> {
                runCatching { response.bodyAsText() }
                refreshUncertain = null
                log.log { "$label: http 401, session ended" }
                cookies.set(null)
                onSessionExpired()
                false
            }
            response.status == HttpStatusCode.TooManyRequests -> {
                // O limite recusou antes de a renovação rodar: a sessão continua como estava.
                runCatching { response.bodyAsText() }
                refreshFailedAt = clock.markNow()
                refreshUncertain = null
                log.log { "$label: http 429, session kept" }
                false
            }
            else -> {
                // Erro do servidor: não diz nada sobre a sessão, e não dá para saber se o token foi trocado.
                val error = response.toApiException()
                refreshFailedAt = clock.markNow()
                refreshUncertain = error
                log.log { "$label: http ${response.status.value}, session kept" }
                if (ahead) throw error
                false
            }
        }
    }

    companion object {
        const val COOKIE_NAME = "Auth"
    }
}

internal data class AuthCookie(val value: String, val expired: Boolean)

/** Extrai o cookie `Auth` de um header `Set-Cookie`; null se for outro cookie. */
internal fun parseAuthCookie(header: String): AuthCookie? {
    val parts = header.split(';')
    val first = parts.first().trim()
    val eq = first.indexOf('=')
    if (eq <= 0 || first.substring(0, eq).trim() != PapoClient.COOKIE_NAME) return null
    val value = first.substring(eq + 1).trim().removeSurrounding("\"")
    val maxAge = parts.drop(1)
        .map { it.trim() }
        .firstOrNull { it.startsWith("max-age=", ignoreCase = true) }
        ?.substringAfter('=')?.trim()?.toLongOrNull()
    return AuthCookie(value, expired = value.isEmpty() || (maxAge != null && maxAge <= 0))
}

suspend fun HttpResponse.toApiException(): ApiException {
    val text = runCatching { bodyAsText() }.getOrNull().orEmpty()
    val problem = runCatching { PapoJson.decodeFromString<ProblemDetails>(text) }.getOrNull()
    return ApiException(status.value, problem?.title, problem?.detail, problem?.type)
}

suspend inline fun <reified T> HttpResponse.bodyOrThrow(): T {
    if (!status.isSuccess()) throw toApiException()
    return body()
}

suspend fun HttpResponse.requireSuccess() {
    if (!status.isSuccess()) throw toApiException()
    runCatching { bodyAsText() }
}
