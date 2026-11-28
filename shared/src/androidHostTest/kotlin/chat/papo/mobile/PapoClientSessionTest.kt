package chat.papo.mobile

import chat.papo.mobile.account.ServerUrl
import chat.papo.mobile.data.api.ApiException
import chat.papo.mobile.data.api.AuthApi
import chat.papo.mobile.data.api.ChatApi
import chat.papo.mobile.data.api.MemoryCookieStore
import chat.papo.mobile.data.api.PapoClient
import chat.papo.mobile.data.api.ServerRequestPacer
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.encoding.Base64
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * A renovação da sessão quando o servidor está limitando os pedidos, e o handshake do tempo real com o token vencido:
 * o caminho que deixava o app sem tempo real até ser reaberto.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PapoClientSessionTest {
    private val server = ServerUrl("https://papo.test")
    private val whoami = """{"id":"u1","username":"ana"}"""
    private val unauthorized = """{"title":"Token inválido ou expirado","status":401}"""
    private val limited = """{"title":"Limite de requisições excedido","status":429}"""
    private val clients = ArrayList<PapoClient>()

    /** O que chegou ao servidor: caminho e cookie. */
    private val seen = CopyOnWriteArrayList<String>()

    @AfterTest
    fun tearDown() = clients.forEach { it.close() }

    private fun MockRequestHandleScope.json(body: String, status: HttpStatusCode = HttpStatusCode.OK, cookie: String? = null): HttpResponseData {
        val contentType = if (status.value >= 400) "application/problem+json" else "application/json"
        val headers = if (cookie != null) {
            headersOf(HttpHeaders.ContentType to listOf(contentType), HttpHeaders.SetCookie to listOf(cookie))
        } else {
            headersOf(HttpHeaders.ContentType, contentType)
        }
        return respond(body, status, headers)
    }

    /**
     * O servidor recusa o handshake de um token vencido com 401. Esse 401 passa pela renovação como o de qualquer pedido,
     * e o handshake é repetido com o cookie novo: o tempo real não precisa conferir a sessão por `/auth/whoami`.
     */
    @Test
    fun handshakeDoTempoRealCom401RenovaASessaoERepete() = runTest {
        val engine = MockEngine { request ->
            val cookie = request.headers[HttpHeaders.Cookie]
            seen += "${request.url.encodedPath} $cookie"
            when {
                request.url.encodedPath == "/auth/refresh" -> json("{}", cookie = "Auth=novo; Path=/")
                cookie == "Auth=novo" -> json("{}", HttpStatusCode.ServiceUnavailable) // o motor falso não abre WebSocket
                else -> json(unauthorized, HttpStatusCode.Unauthorized)
            }
        }
        val cookies = MemoryCookieStore("velho")
        val client = PapoClient(engine, server, cookies).also(clients::add)

        assertFailsWith<Exception> { client.http.webSocketSession(server.webSocketUrl) }

        assertEquals(listOf("/ws Auth=velho", "/auth/refresh Auth=velho", "/ws Auth=novo"), seen)
        assertEquals("novo", cookies.get())
    }

    /**
     * Vários pedidos levam 401 juntos e a renovação responde 429: só um pedido de renovação sai, e não um por pedido, que
     * é o que mantinha o limite de `/auth` estourado. A sessão continua como estava.
     */
    @Test
    fun renovacaoLimitadaNaoERepetidaPorCadaPedidoQueLevou401() = runTest {
        val refreshes = AtomicInteger()
        val engine = MockEngine { request ->
            if (request.url.encodedPath == "/auth/refresh") {
                refreshes.incrementAndGet()
                json(limited, HttpStatusCode.TooManyRequests)
            } else {
                json(unauthorized, HttpStatusCode.Unauthorized)
            }
        }
        val cookies = MemoryCookieStore("velho")
        val api = AuthApi(PapoClient(engine, server, cookies, clock = testScheduler.timeSource).also(clients::add))

        val failures = List(8) { async { assertFailsWith<ApiException> { api.whoami() }.status } }.awaitAll()

        assertEquals(List(8) { 401 }, failures)
        assertEquals(1, refreshes.get())
        assertEquals("velho", cookies.get())
    }

    @Test
    fun passadaAEsperaARenovacaoETentadaDeNovo() = runTest {
        var limiting = true
        val refreshes = AtomicInteger()
        val engine = MockEngine { request ->
            val cookie = request.headers[HttpHeaders.Cookie]
            when {
                request.url.encodedPath == "/auth/refresh" -> {
                    refreshes.incrementAndGet()
                    if (limiting) json(limited, HttpStatusCode.TooManyRequests) else json("{}", cookie = "Auth=novo; Path=/")
                }
                cookie == "Auth=novo" -> json(whoami)
                else -> json(unauthorized, HttpStatusCode.Unauthorized)
            }
        }
        val cookies = MemoryCookieStore("velho")
        val api = AuthApi(PapoClient(engine, server, cookies, clock = testScheduler.timeSource).also(clients::add))
        assertFailsWith<ApiException> { api.whoami() }
        limiting = false

        // Dentro da espera (5 s) nem pergunta: o 401 volta direto.
        advanceTimeBy(4.seconds)
        assertEquals(401, assertFailsWith<ApiException> { api.whoami() }.status)
        assertEquals(1, refreshes.get())

        advanceTimeBy(1.seconds)
        assertEquals("u1", api.whoami().id)
        assertEquals(2, refreshes.get())
        assertEquals("novo", cookies.get())
    }

    /** Com a renovação em curso, o pedido que ainda não saiu espera por ela e sai com o cookie novo, sem levar um 401. */
    @Test
    fun pedidoNovoEsperaARenovacaoEmCurso() = runTest {
        val refreshing = CompletableDeferred<Unit>()
        val finishRefresh = CompletableDeferred<Unit>()
        val engine = MockEngine { request ->
            val cookie = request.headers[HttpHeaders.Cookie]
            seen += "${request.url.encodedPath} $cookie"
            when {
                request.url.encodedPath == "/auth/refresh" -> {
                    refreshing.complete(Unit)
                    finishRefresh.await()
                    json("{}", cookie = "Auth=novo; Path=/")
                }
                cookie == "Auth=novo" -> json(whoami)
                else -> json(unauthorized, HttpStatusCode.Unauthorized)
            }
        }
        val client = PapoClient(engine, server, MemoryCookieStore("velho")).also(clients::add)
        val api = AuthApi(client)

        val first = async { api.whoami().id }
        refreshing.await()
        val second = async { ChatApi(client).channels() }
        // O segundo pedido não pode ter saído: daria tempo de sobra para chegar ao motor falso.
        TestResources.waitUntil { seen.size >= 2 }
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { kotlinx.coroutines.delay(100) }
        assertEquals(listOf("/auth/whoami Auth=velho", "/auth/refresh Auth=velho"), seen.toList())

        finishRefresh.complete(Unit)
        assertEquals("u1", first.await())
        runCatching { second.await() }

        assertTrue(seen.none { it == "/channels Auth=velho" }, seen.toString())
        assertTrue("/channels Auth=novo" in seen, seen.toString())
    }

    // Renovação antes de o token vencer

    /** Um JWT de mentira com `iat` e `exp`; [mark] só diferencia um token do outro. */
    private fun token(issuedAt: Long, expiresAt: Long, mark: String = "a"): String {
        val body = """{"sub":"u1","jti":"$mark","iat":$issuedAt,"exp":$expiresAt}"""
        return "cabecalho." + Base64.UrlSafe.encode(body.encodeToByteArray()).trimEnd('=') + ".assinatura-$mark"
    }

    private val day = 24 * 3600L
    private val hour = 3600L

    /** Um servidor que troca o token a cada renovação e atende `/auth/whoami` com qualquer cookie. */
    private fun renewingEngine(newToken: () -> String, refresh: (suspend MockRequestHandleScope.() -> HttpResponseData)? = null) =
        MockEngine { request ->
            seen += "${request.url.encodedPath} ${if (request.headers[HttpHeaders.Cookie] == "Auth=$old") "velho" else "novo"}"
            when (request.url.encodedPath) {
                "/auth/refresh" -> refresh?.invoke(this) ?: json("{}", cookie = "Auth=${newToken()}; Path=/")
                else -> json(whoami)
            }
        }

    /** O token que a conta tem no começo do teste: emitido no instante 0, válido por 24 h. */
    private val old = token(0, 24 * 3600L)

    private fun api(engine: MockEngine, cookies: MemoryCookieStore, clock: kotlin.time.TimeSource, now: () -> Long) =
        AuthApi(PapoClient(engine, server, cookies, clock = clock, deviceNow = now).also(clients::add))

    @Test
    fun tokenLongeDeVencerNaoERenovado() = runTest {
        val cookies = MemoryCookieStore(old)
        val api = api(renewingEngine({ token(19 * hour, 43 * hour, "b") }), cookies, testScheduler.timeSource) { 19 * hour }

        api.whoami()

        assertEquals(listOf("/auth/whoami velho"), seen)
        assertEquals(old, cookies.get())
    }

    /** Quatro horas antes de vencer o token é trocado, e antes de o pedido sair: o servidor nem vê o token velho. */
    @Test
    fun tokenPertoDeVencerERenovadoAntesDoPedido() = runTest {
        val fresh = token(20 * hour, 44 * hour, "b")
        val cookies = MemoryCookieStore(old)
        val api = api(renewingEngine({ fresh }), cookies, testScheduler.timeSource) { 20 * hour }

        api.whoami()
        api.whoami()

        assertEquals(listOf("/auth/refresh velho", "/auth/whoami novo", "/auth/whoami novo"), seen)
        assertEquals(fresh, cookies.get())
    }

    /** Com o token já vencido (o app ficou dias fechado) é a mesma coisa: nenhum pedido sai para levar 401. */
    @Test
    fun tokenVencidoERenovadoAntesDoPedidoSemLevar401() = runTest {
        val fresh = token(3 * day, 4 * day, "b")
        val cookies = MemoryCookieStore(old)
        val api = api(renewingEngine({ fresh }), cookies, testScheduler.timeSource) { 3 * day }

        List(6) { async { api.whoami() } }.awaitAll()

        assertEquals(1, seen.count { it == "/auth/refresh velho" })
        assertEquals(6, seen.count { it == "/auth/whoami novo" })
        assertTrue(seen.none { it == "/auth/whoami velho" }, seen.toString())
    }

    /** O limite recusou a renovação antes de ela rodar: o token ainda vale, e o pedido segue com ele. */
    @Test
    fun renovacaoAntecipadaLimitadaDeixaOPedidoSeguirComOTokenQueTem() = runTest {
        val cookies = MemoryCookieStore(old)
        val engine = renewingEngine({ error("não renova") }) { json(limited, HttpStatusCode.TooManyRequests) }
        val api = api(engine, cookies, testScheduler.timeSource) { 21 * hour }

        api.whoami()
        api.whoami()

        // Uma renovação só: a segunda cai na espera de 5 s.
        assertEquals(listOf("/auth/refresh velho", "/auth/whoami velho", "/auth/whoami velho"), seen)
        assertEquals(old, cookies.get())
    }

    /**
     * A resposta da renovação antecipada se perdeu: o servidor pode ter trocado o token, e um token válido reapresentado
     * depois de trocado faz o servidor revogar todas as sessões. O pedido não sai com o token velho; a renovação
     * seguinte recebe o token que ficou no lugar dele.
     */
    @Test
    fun renovacaoAntecipadaSemRespostaNaoMandaOTokenVelho() = runTest {
        var down = true
        val fresh = token(21 * hour, 45 * hour, "b")
        val cookies = MemoryCookieStore(old)
        val engine = renewingEngine({ fresh }) {
            if (down) throw IOException("Connection reset") else json("{}", cookie = "Auth=$fresh; Path=/")
        }
        val api = api(engine, cookies, testScheduler.timeSource) { 21 * hour }

        assertFailsWith<IOException> { api.whoami() }
        // Dentro da espera nem pergunta de novo, e continua sem mandar o token velho.
        assertFailsWith<IOException> { api.whoami() }
        assertEquals(listOf("/auth/refresh velho"), seen)

        down = false
        advanceTimeBy(5.seconds)
        api.whoami()

        assertEquals(listOf("/auth/refresh velho", "/auth/refresh velho", "/auth/whoami novo"), seen)
        assertEquals(fresh, cookies.get())
    }

    @Test
    fun renovacaoAntecipadaComErroDoServidorNaoMandaOTokenVelho() = runTest {
        val cookies = MemoryCookieStore(old)
        val engine = renewingEngine({ error("não renova") }) { json("{}", HttpStatusCode.InternalServerError) }
        val api = api(engine, cookies, testScheduler.timeSource) { 21 * hour }

        assertEquals(500, assertFailsWith<ApiException> { api.whoami() }.status)

        assertEquals(listOf("/auth/refresh velho"), seen)
        assertEquals(old, cookies.get())
    }

    /** Pedido público (não mexe na sessão) não dispara a renovação. */
    @Test
    fun pedidoPublicoNaoRenova() = runTest {
        val cookies = MemoryCookieStore(old)
        val engine = MockEngine { request ->
            seen += request.url.encodedPath
            json("""{"id":"s1","name":"Servidor","public":true}""")
        }
        val api = api(engine, cookies, testScheduler.timeSource) { 23 * hour }

        api.server()

        assertEquals(listOf("/server"), seen)
    }

    /**
     * O relógio do aparelho está dez dias adiantado: o token parece vencido e é renovado uma vez. A resposta traz a hora
     * do servidor, e com ela o token novo não pede renovação: não vira uma renovação por pedido.
     */
    @Test
    fun relogioDoAparelhoAdiantadoNaoViraUmaRenovacaoPorPedido() = runTest {
        val fresh = token(hour, 25 * hour, "b")
        val cookies = MemoryCookieStore(old)
        val engine = MockEngine { request ->
            seen += "${request.url.encodedPath} ${if (request.headers[HttpHeaders.Cookie] == "Auth=$old") "velho" else "novo"}"
            // A hora do servidor: 1 h depois do instante 0.
            val date = HttpHeaders.Date to listOf("Thu, 01 Jan 1970 01:00:00 GMT")
            val type = HttpHeaders.ContentType to listOf("application/json")
            if (request.url.encodedPath == "/auth/refresh") {
                respond("{}", HttpStatusCode.OK, headersOf(type, date, HttpHeaders.SetCookie to listOf("Auth=$fresh; Path=/")))
            } else {
                respond(whoami, HttpStatusCode.OK, headersOf(type, date))
            }
        }
        val api = api(engine, cookies, testScheduler.timeSource) { 10 * day }

        repeat(4) { api.whoami() }

        assertEquals(1, seen.count { it.startsWith("/auth/refresh") })
        assertEquals(4, seen.count { it == "/auth/whoami novo" })
    }

    /** Sem a hora do servidor e com o relógio adiantado, o token novo também parece vencido: é renovado uma vez só. */
    @Test
    fun tokenNovoQueJaPedeRenovacaoNaoERenovadoDeNovo() = runTest {
        var issued = 0
        val cookies = MemoryCookieStore(old)
        val api = api(renewingEngine({ token(hour, 25 * hour, "n${issued++}") }), cookies, testScheduler.timeSource) { 10 * day }

        repeat(4) { api.whoami() }

        assertEquals(1, seen.count { it.startsWith("/auth/refresh") })
        assertEquals(4, seen.count { it == "/auth/whoami novo" })
    }

    /** Todo pedido espera a vez no ritmo do servidor: com a rajada gasta, o seguinte só sai quando a ficha volta. */
    @Test
    fun osPedidosSaemNoRitmoDoServidor() = runTest {
        val engine = MockEngine { json(whoami) }
        val pacer = ServerRequestPacer(burst = 2, perSecond = 1, clock = testScheduler.timeSource)
        val api = AuthApi(PapoClient(engine, server, MemoryCookieStore("jwt"), pacer = pacer).also(clients::add))

        api.whoami()
        api.whoami()
        assertEquals(0L, currentTime)
        api.whoami()
        assertEquals(1000L, currentTime)
    }

    /** A repetição depois da renovação e a própria renovação também contam no ritmo: são pedidos como os outros. */
    @Test
    fun aRenovacaoEARepeticaoTambemEsperamAVez() = runTest {
        val engine = MockEngine { request ->
            val cookie = request.headers[HttpHeaders.Cookie]
            when {
                request.url.encodedPath == "/auth/refresh" -> json("{}", cookie = "Auth=novo; Path=/")
                cookie == "Auth=novo" -> json(whoami)
                else -> json(unauthorized, HttpStatusCode.Unauthorized)
            }
        }
        val pacer = ServerRequestPacer(burst = 1, perSecond = 1, clock = testScheduler.timeSource)
        val api = AuthApi(PapoClient(engine, server, MemoryCookieStore("velho"), pacer = pacer).also(clients::add))

        // O pedido (na hora), a renovação (1 s) e a repetição (2 s).
        assertEquals("u1", api.whoami().id)
        assertEquals(2000L, currentTime)
    }
}
