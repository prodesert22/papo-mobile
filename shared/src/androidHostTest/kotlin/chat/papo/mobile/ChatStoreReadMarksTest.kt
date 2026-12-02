package chat.papo.mobile

import chat.papo.mobile.data.ws.WsEvent
import chat.papo.mobile.account.ServerUrl
import chat.papo.mobile.chat.ChatStore
import chat.papo.mobile.chat.MessagePosition
import chat.papo.mobile.chat.ReadMark
import chat.papo.mobile.data.api.ApiException
import chat.papo.mobile.data.api.ChatApi
import chat.papo.mobile.data.api.MemoryCookieStore
import chat.papo.mobile.data.api.PapoClient
import chat.papo.mobile.data.db.account.AccountDb
import chat.papo.mobile.data.ws.WsClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** O que o `ChatStore` avisa depois de ler um canal, e onde ele diz que as mensagens guardadas estão. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatStoreReadMarksTest {
    private class Fixture(scope: TestScope, val server: PagedChannel, engine: HttpClientEngine = server.engine) {
        private val dispatcher = StandardTestDispatcher(scope.testScheduler)
        private val client = PapoClient(engine, ServerUrl("https://papo.test"), MemoryCookieStore("jwt"))
        val db = AccountDb(TestResources.driver())
        val store = ChatStore(
            myUserId = "u1",
            db = db,
            api = ChatApi(client),
            ws = WsClient(client, scope.backgroundScope),
            scope = scope.backgroundScope,
            io = dispatcher,
        )
        val marks = mutableListOf<ReadMark>()

        init {
            scope.backgroundScope.launch { store.readMarks.collect { marks += it } }
            scope.testScheduler.runCurrent()
        }

        fun reads() = server.requests.filter { it.startsWith("PUT /channels/c1/read") }
    }

    @Test
    fun lerOCanalAvisaDepoisDoPutComOInstanteDaMensagemGuardada() = runTest {
        val f = Fixture(this, PagedChannel(100))
        f.store.refreshLatest("c1")

        f.store.markRead("c1", "m100")
        runCurrent()

        assertEquals(1, f.reads().size)
        assertEquals(listOf(ReadMark("c1", "m100", f.server.ts(100))), f.marks)
    }

    @Test
    fun mensagemQueOAparelhoNaoTemVaiSemInstante() = runTest {
        val f = Fixture(this, PagedChannel(100))

        f.store.markRead("c1", "m7")
        runCurrent()

        assertEquals(listOf(ReadMark("c1", "m7", null)), f.marks)
    }

    @Test
    fun canalJaLidoAteAMensagemNaoFazPedidoNemAvisa() = runTest {
        val f = Fixture(this, PagedChannel(100))
        f.db.chatQueries.upsertChannel("c1", "geral", "text", 0, null, null, "m100", null, null, null, "m100", null)

        f.store.markRead("c1", "m100")
        runCurrent()

        assertEquals(0, f.reads().size)
        assertEquals(emptyList(), f.marks)
    }

    @Test
    fun aPropriaMensagemLidaVaiAoServidorUmaVez() = runTest {
        val f = Fixture(this, PagedChannel(100))
        f.db.chatQueries.upsertChannel("c1", "geral", "text", 0, null, null, "m100", null, null, null, "m100", null)
        // A mensagem que a própria conta mandou chega e o aparelho já a dá por lida, mas o servidor não avança a leitura sozinho.
        f.store.handle(WsEvent.MessageCreated("m101", "c1", "u1", content = "minha", createdAt = "2026-01-01T00:00:00Z"))
        runCurrent()

        f.store.markRead("c1", "m101")
        runCurrent()
        assertEquals(1, f.reads().size)

        // Confirmada, a mesma leitura não volta ao servidor.
        f.store.markRead("c1", "m101")
        runCurrent()
        assertEquals(1, f.reads().size)
    }

    @Test
    fun leituraQueFalhouVaiDeNovoNaProximaVez() = runTest {
        var failures = 1
        val engine = MockEngine {
            if (failures-- > 0) {
                respond(
                    """{"type":"t","title":"Erro","status":500}""", HttpStatusCode.InternalServerError,
                    headersOf(HttpHeaders.ContentType, "application/problem+json"),
                )
            } else {
                respond("", HttpStatusCode.NoContent)
            }
        }
        val f = Fixture(this, PagedChannel(10), engine)

        assertFailsWith<ApiException> { f.store.markRead("c1", "m10") }
        // O aparelho já gravou a leitura, mas o servidor não a tem: a próxima tentativa não é pulada.
        f.store.markRead("c1", "m10")
        runCurrent()

        assertEquals(2, engine.requestHistory.size)
        assertEquals(listOf(ReadMark("c1", "m10", null)), f.marks)
    }

    @Test
    fun marcarOCanalComoLidoUsaAUltimaMensagemEOInstanteDaLista() = runTest {
        val f = Fixture(this, PagedChannel(100))
        // A lista conhece a última mensagem e o instante dela; o aparelho não guardou mensagem nenhuma do canal.
        f.db.chatQueries.upsertChannel("c1", "geral", "text", 0, null, null, "m100", "2026-01-01T00:01:40Z", null, null, "m90", null)

        f.store.markChannelRead("c1")
        runCurrent()

        assertEquals(1, f.reads().size)
        assertEquals(listOf(ReadMark("c1", "m100", "2026-01-01T00:01:40Z")), f.marks)
        assertEquals("m100", f.db.chatQueries.selectChannel("c1").executeAsOne().last_read_message)
    }

    @Test
    fun marcarComoLidoPrefereOInstanteDaMensagemGuardada() = runTest {
        val f = Fixture(this, PagedChannel(100))
        f.store.refreshLatest("c1")

        f.store.markRead("c1", "m100", knownCreatedAt = "2000-01-01T00:00:00Z")
        runCurrent()

        assertEquals(listOf(ReadMark("c1", "m100", f.server.ts(100))), f.marks)
    }

    @Test
    fun marcarOServidorComoLidoMarcaCanaisEConversasDiretasUmPedidoCada() = runTest {
        val f = Fixture(this, PagedChannel(100))
        f.db.chatQueries.upsertChannel("c1", "geral", "text", 0, null, null, "m100", "2026-01-01T00:01:40Z", null, null, "m90", null)
        f.db.chatQueries.upsertChannel("c2", "vazio", "text", 1, null, null, null, null, null, null, null, null)
        f.db.chatQueries.upsertDm("d1", "u2", "2026-01-01T00:00:00Z", "m7", "2026-01-01T00:00:07Z", null, null, null, 2)

        // Sem mensagem (c2) ou desconhecida: nada a marcar, e o resto segue.
        f.store.markAllRead(listOf("c1", "c2", "desconhecido", "d1"))
        runCurrent()

        assertEquals(
            listOf("PUT /channels/c1/read", "PUT /channels/d1/read"),
            f.server.requests.filter { it.startsWith("PUT ") }.map { it.substringBefore('?') },
        )
        assertEquals(
            listOf(ReadMark("c1", "m100", "2026-01-01T00:01:40Z"), ReadMark("d1", "m7", "2026-01-01T00:00:07Z")),
            f.marks,
        )
        val dm = f.db.chatQueries.selectDm("d1").executeAsOne()
        assertEquals("m7", dm.last_read_message)
        assertEquals(0L, dm.unread_count)
    }

    @Test
    fun marcarOServidorComoLidoPedeAtéAConversaQueSóTemMençãoJáLidaNoAparelho() = runTest {
        val f = Fixture(this, PagedChannel(100))
        // Lida até a última mensagem no aparelho, mas a caixa ainda conta uma menção dela: só o pedido a tira no servidor.
        f.db.chatQueries.upsertChannel("c1", "geral", "text", 0, null, null, "m100", "2026-01-01T00:01:40Z", null, null, "m100", null)

        f.store.markAllRead(listOf("c1"))
        runCurrent()

        assertEquals(listOf("PUT /channels/c1/read"), f.server.requests.filter { it.startsWith("PUT ") }.map { it.substringBefore('?') })
        assertEquals(listOf(ReadMark("c1", "m100", "2026-01-01T00:01:40Z")), f.marks)

        // O canal sozinho (o toque longo na lista) continua sem pedido quando já está lido.
        f.store.markChannelRead("c1")
        runCurrent()
        assertEquals(1, f.server.requests.count { it.startsWith("PUT ") })
    }

    @Test
    fun marcarOServidorComoLidoParaNaPrimeiraFalhaSemRepetir() = runTest {
        val engine = MockEngine { request ->
            if (request.url.encodedPath == "/channels/c2/read") {
                respond(
                    """{"type":"t","title":"Muitos pedidos","status":429}""", HttpStatusCode.TooManyRequests,
                    headersOf(HttpHeaders.ContentType, "application/problem+json"),
                )
            } else {
                respond("", HttpStatusCode.NoContent)
            }
        }
        val f = Fixture(this, PagedChannel(10), engine)
        f.db.chatQueries.upsertChannel("c1", "geral", "text", 0, null, null, "m10", null, null, null, null, null)
        f.db.chatQueries.upsertChannel("c2", "outro", "text", 1, null, null, "x5", null, null, null, null, null)
        f.db.chatQueries.upsertChannel("c3", "mais um", "text", 2, null, null, "y3", null, null, null, null, null)

        assertFailsWith<ApiException> { f.store.markAllRead(listOf("c1", "c2", "c3")) }

        assertEquals(listOf("/channels/c1/read", "/channels/c2/read"), engine.requestHistory.map { it.url.encodedPath })
        assertEquals(listOf("c1"), f.marks.map { it.channelId })
    }

    @Test
    fun canalSemMensagemNaoTemOQueMarcar() = runTest {
        val f = Fixture(this, PagedChannel(100))
        f.db.chatQueries.upsertChannel("c1", "geral", "text", 0, null, null, null, null, null, null, null, null)

        f.store.markChannelRead("c1")
        f.store.markChannelRead("desconhecido")
        runCurrent()

        assertEquals(0, f.reads().size)
        assertEquals(emptyList(), f.marks)
    }

    @Test
    fun pedidoRecusadoSobeSemAvisar() = runTest {
        val engine = MockEngine {
            respond(
                """{"type":"t","title":"Proibido","status":403}""", HttpStatusCode.Forbidden,
                headersOf(HttpHeaders.ContentType, "application/problem+json"),
            )
        }
        val f = Fixture(this, PagedChannel(10), engine)

        assertFailsWith<ApiException> { f.store.markRead("c1", "m10") }
        runCurrent()

        assertEquals(emptyList(), f.marks)
        assertEquals(1, engine.requestHistory.size)
    }

    @Test
    fun aPosicaoDasMensagensGuardadasEOInstanteEOId() = runTest {
        val f = Fixture(this, PagedChannel(100))
        f.store.refreshLatest("c1") // m100..m61

        val positions = f.store.storedPositions(listOf("m100", "m61", "m60", "nenhuma"))

        assertEquals(setOf("m100", "m61"), positions.keys)
        assertEquals(MessagePosition(1_767_225_600_000_000L + 100 * 1_000_000L, "m100"), positions["m100"])
        assertTrue(positions.getValue("m61") < positions.getValue("m100"))
    }

    @Test
    fun semIdsNaoHaConsulta() = runTest {
        val f = Fixture(this, PagedChannel(10))
        assertEquals(emptyMap(), f.store.storedPositions(emptyList()))
    }
}
