package chat.papo.mobile

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import chat.papo.mobile.account.ServerUrl
import chat.papo.mobile.chat.ChatStore
import chat.papo.mobile.chat.OutboxStore
import chat.papo.mobile.chat.PendingMessage
import chat.papo.mobile.chat.PendingStatus
import chat.papo.mobile.chat.SendFailure
import chat.papo.mobile.data.api.ChatApi
import chat.papo.mobile.data.api.MemoryCookieStore
import chat.papo.mobile.data.api.OutgoingFile
import chat.papo.mobile.data.api.PapoClient
import chat.papo.mobile.data.db.account.AccountDb
import chat.papo.mobile.data.ws.WsClient
import chat.papo.mobile.data.ws.WsEvent
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

/**
 * A fila de envio de ponta a ponta no [chat.papo.mobile.chat.ChatStore]: pedidos HTTP de verdade (motor
 * simulado, que responde em outra thread) e o banco em memória. O que o motor faz com cada POST muda por teste.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatStoreOutboxTest {
    private class Post(val content: String?, val replyTo: String?, val number: Int)

    private val requests = CopyOnWriteArrayList<String>()
    private val posts = AtomicInteger()
    private val inFlight = AtomicInteger()
    private val mostInFlight = AtomicInteger()

    /** Conteúdo de cada POST, na ordem em que o motor o começou a tratar. */
    private val started = Channel<String>(Channel.UNLIMITED)
    private val gates = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val replies = CopyOnWriteArrayList<String?>()
    private var readBody = true
    private var historyPage = """{"messages":[],"has_more":false}"""

    /** O que a leitura do fim do histórico (sem cursor) devolve, se não for [historyPage]: um servidor que ainda tem as mensagens antigas. */
    private var latestPage: String? = null
    private var behavior: suspend MockRequestHandleScope.(Post) -> HttpResponseData = { created(it.content.orEmpty(), "s${it.number}") }

    private fun MockRequestHandleScope.created(content: String, id: String, at: String = "2026-01-01T00:00:10Z") = respond(
        """{"id":"$id","channel_id":"c1","author_id":"u1","content":"$content","created_at":"$at"}""",
        HttpStatusCode.Created,
        headersOf(HttpHeaders.ContentType, "application/json"),
    )

    private fun MockRequestHandleScope.problem(status: HttpStatusCode, detail: String) = respond(
        """{"type":"t","title":"Erro","status":${status.value},"detail":"$detail"}""",
        status,
        headersOf(HttpHeaders.ContentType, "application/problem+json"),
    )

    private fun String.field(name: String): String? =
        Regex("""name="?$name"?[^\r\n]*\r\n(?:[^\r\n]+\r\n)*\r\n([^\r]*)""").find(this)?.groupValues?.get(1)

    private val engine = MockEngine { request ->
        val path = request.url.encodedPath
        requests += "${request.method.value} $path"
        when (path) {
            "/messages" -> {
                val number = posts.incrementAndGet()
                // Ler o corpo é o que faz o progresso do envio andar até o fim.
                val body = if (readBody) request.body.toByteArray().decodeToString() else ""
                val now = inFlight.incrementAndGet()
                mostInFlight.updateAndGet { maxOf(it, now) }
                try {
                    started.trySend(body.field("content").orEmpty())
                    replies += body.field("reply_to")
                    behavior(Post(body.field("content"), body.field("reply_to"), number))
                } finally {
                    inFlight.decrementAndGet()
                }
            }
            "/channels/c1/messages" -> {
                val page = latestPage.takeIf { request.url.parameters["since"] == null } ?: historyPage
                respond(page, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            }
            else -> respond("", HttpStatusCode.NoContent)
        }
    }

    /** Faz o motor segurar a resposta do POST com este conteúdo até o teste soltar. */
    private fun hold(content: String): CompletableDeferred<Unit> = CompletableDeferred<Unit>().also { gates[content] = it }

    private fun holdAll() {
        behavior = { post ->
            gates[post.content]?.await()
            created(post.content.orEmpty(), "s${post.number}")
        }
    }

    private fun file() = bytesFile("a.bin", "application/octet-stream", byteArrayOf(1, 2, 3))

    @Test
    fun umCanalEnviaUmaPorVezNaOrdemEmQueAsMensagensForamMandadas() = runTest {
        val chat = TestResources.session(engine, this, open = listOf("c1")).chat
        val gateA = hold("a")
        val gateB = hold("b")
        hold("c").complete(Unit)
        holdAll()

        chat.enqueue("c1", "a", null, emptyList())
        chat.enqueue("c1", "b", null, emptyList())
        chat.enqueue("c1", "c", null, emptyList())
        assertEquals("a", started.receive())
        assertEquals(listOf(PendingStatus.Sending, PendingStatus.Queued, PendingStatus.Queued), chat.outbox.value.map { it.status })

        gateA.complete(Unit)
        assertEquals("b", started.receive())
        gateB.complete(Unit)
        assertEquals("c", started.receive())
        chat.outbox.first { it.isEmpty() }

        assertEquals(1, mostInFlight.get()) // nunca duas ao mesmo tempo no canal
        assertEquals(3, chat.messages("c1", 10).first().map { it.id }.toSet().size)
    }

    @Test
    fun umRateLimitFazExatamenteUmPostERetentativaSoPeloUsuario() = runTest {
        val chat = TestResources.session(engine, this, open = listOf("c1")).chat
        behavior = { problem(HttpStatusCode.TooManyRequests, "Limite de requisições excedido") }

        val a = chat.enqueue("c1", "a", null, emptyList())
        chat.enqueue("c1", "b", null, emptyList())
        chat.outbox.first { it.firstOrNull()?.status is PendingStatus.Failed }

        // Nem o passar do tempo reenvia sozinho; a segunda mensagem do canal também espera.
        advanceTimeBy(1.hours)
        runCurrent()
        assertEquals(1, posts.get())
        assertEquals(listOf(PendingStatus.Failed(SendFailure.RateLimited), PendingStatus.Queued), chat.outbox.value.map { it.status })

        assertTrue(chat.retry(a))
        chat.outbox.first { it.firstOrNull()?.status is PendingStatus.Failed }
        assertEquals(2, posts.get()) // o segundo pedido é o do usuário; nada de b ainda
    }

    @Test
    fun retirarDaFilaUmaMensagemEmEsperaNaoFazPedido() = runTest {
        val chat = TestResources.session(engine, this, open = listOf("c1")).chat
        val gate = hold("a")
        holdAll()

        chat.enqueue("c1", "a", null, emptyList())
        val b = chat.enqueue("c1", "b", null, emptyList())
        assertEquals("a", started.receive())

        chat.withdraw(b)
        gate.complete(Unit)
        chat.outbox.first { it.isEmpty() }
        runCurrent()

        assertEquals(1, posts.get()) // só a foi ao servidor
        assertEquals(listOf("a"), chat.messages("c1", 10).first().map { it.content })
    }

    @Test
    fun cancelarEmVooAntesDosBytesDescartaAMensagemEFechaOPedido() = runTest {
        val chat = TestResources.session(engine, this, open = listOf("c1")).chat
        readBody = false // o servidor ainda não leu nada do que foi enviado
        val closed = CompletableDeferred<Unit>()
        behavior = {
            try {
                awaitCancellation()
            } finally {
                closed.complete(Unit)
            }
        }

        val id = chat.enqueue("c1", "", null, listOf(file()))
        started.receive()
        chat.withdraw(id)
        chat.outbox.first { it.isEmpty() }
        closed.await() // o pedido em andamento foi mesmo cancelado

        assertEquals(1, posts.get())
        assertTrue(chat.messages("c1", 10).first().isEmpty())
    }

    @Test
    fun cancelarEmVooDepoisDeTodosOsBytesDeixaIncertaEPausaOCanal() = runTest {
        val chat = TestResources.session(engine, this, open = listOf("c1")).chat
        val closed = CompletableDeferred<Unit>()
        behavior = {
            try {
                awaitCancellation()
            } finally {
                closed.complete(Unit)
            }
        }

        val id = chat.enqueue("c1", "x", null, listOf(file()))
        started.receive()
        chat.outbox.first { it.firstOrNull()?.progress == 1f } // o corpo inteiro já foi entregue
        chat.enqueue("c1", "depois", null, emptyList())

        chat.withdraw(id)
        closed.await()
        chat.outbox.first { it.firstOrNull()?.status == PendingStatus.Uncertain }
        advanceTimeBy(1.hours)
        runCurrent()

        assertEquals(1, posts.get()) // a que veio depois não passa na frente da incerta
        assertEquals(PendingStatus.Queued, chat.outbox.value[1].status)
    }

    @Test
    fun eventoDoWebSocketAntesDaRespostaNaoDuplicaAMensagem() = runTest {
        val chat = TestResources.session(engine, this, open = listOf("c1")).chat
        val gate = hold("oi")
        hold("depois").complete(Unit)
        holdAll()

        chat.enqueue("c1", "oi", null, emptyList())
        assertEquals("oi", started.receive())
        // O servidor já criou a mensagem e avisou o app pelo WebSocket; a resposta do POST ainda não chegou.
        chat.handle(WsEvent.MessageCreated("s1", "c1", "u1", content = "oi", createdAt = "2026-01-01T00:00:10Z"))

        assertTrue(chat.outbox.value.isEmpty()) // a entrada saiu da fila: a mensagem de verdade a substitui
        assertEquals(listOf("s1"), chat.messages("c1", 10).first().map { it.id })

        // A resposta chega depois: a mensagem continua uma só. Mandar outra garante que o POST de "oi" já terminou.
        gate.complete(Unit)
        chat.enqueue("c1", "depois", null, emptyList())
        chat.outbox.first { it.isEmpty() }
        assertEquals(listOf("s2", "s1"), chat.messages("c1", 10).first().map { it.id })
    }

    @Test
    fun ecoTardioDeUmaMensagemJaConfirmadaNaoTiraAIgualQueAindaEstaSaindo() = runTest {
        val chat = TestResources.session(engine, this, open = listOf("c1")).chat
        val second = CompletableDeferred<Unit>()
        behavior = { post ->
            if (post.number == 2) second.await() // a primeira é respondida na hora; a segunda espera o teste
            created("oi", "s${post.number}")
        }

        chat.enqueue("c1", "oi", null, emptyList())
        chat.enqueue("c1", "oi", null, emptyList())
        started.receive()
        started.receive() // a primeira já foi respondida e guardada; a segunda saiu e espera
        chat.handle(WsEvent.MessageCreated("s1", "c1", "u1", content = "oi", createdAt = "2026-01-01T00:00:10Z"))

        // O eco é da primeira, que o banco já tinha: a segunda continua sendo mostrada como em saída.
        assertEquals(listOf(PendingStatus.Sending), chat.outbox.value.map { it.status })
        second.complete(Unit)
        chat.outbox.first { it.isEmpty() }
        assertEquals(setOf("s1", "s2"), chat.messages("c1", 10).first().map { it.id }.toSet())
    }

    @Test
    fun mensagemDeOutraPessoaComOMesmoTextoNaoTiraANossa() = runTest {
        val chat = TestResources.session(engine, this, open = listOf("c1")).chat
        val gate = hold("oi")
        holdAll()

        chat.enqueue("c1", "oi", null, emptyList())
        started.receive()
        chat.handle(WsEvent.MessageCreated("x1", "c1", "u2", content = "oi", createdAt = "2026-01-01T00:00:09Z"))
        // Sem autor (webhook) também não é nossa.
        chat.handle(WsEvent.MessageCreated("w1", "c1", null, content = "oi", createdAt = "2026-01-01T00:00:09Z"))
        assertEquals(1, chat.outbox.value.size)

        gate.complete(Unit)
        chat.outbox.first { it.isEmpty() }
        assertEquals(setOf("x1", "w1", "s1"), chat.messages("c1", 10).first().map { it.id }.toSet())
    }

    @Test
    fun reenviarUmaMensagemQueFalhouLevaOMesmoTextoEAResposta() = runTest {
        val chat = TestResources.session(engine, this, open = listOf("c1")).chat
        behavior = { post ->
            if (post.number == 1) problem(HttpStatusCode.Forbidden, "Sem permissão") else created(post.content.orEmpty(), "s${post.number}")
        }

        val id = chat.enqueue("c1", "de novo", "m1", emptyList())
        chat.outbox.first { it.firstOrNull()?.status is PendingStatus.Failed }
        assertEquals(PendingStatus.Failed(SendFailure.Rejected, "Sem permissão"), chat.outbox.value.single().status)

        assertTrue(chat.retry(id))
        chat.outbox.first { it.isEmpty() }

        assertEquals(2, posts.get())
        val stored = chat.messages("c1", 10).first().single()
        assertEquals("de novo", stored.content)
        assertEquals(listOf<String?>("m1", "m1"), replies) // a resposta em andamento foi nos dois pedidos
    }

    @Test
    fun respostaDeErroDoServidorFicaIncertaEReenviarPedeConfirmacao() = runTest {
        val chat = TestResources.session(engine, this, open = listOf("c1")).chat
        behavior = { post ->
            if (post.number == 1) problem(HttpStatusCode.BadGateway, "indisponível") else created(post.content.orEmpty(), "s${post.number}")
        }

        val id = chat.enqueue("c1", "talvez", null, emptyList())
        chat.outbox.first { it.firstOrNull()?.status == PendingStatus.Uncertain }

        assertFalse(chat.retry(id)) // pode duplicar: precisa da confirmação do usuário
        runCurrent()
        assertEquals(1, posts.get())

        assertTrue(chat.retry(id, confirmedDuplicate = true))
        chat.outbox.first { it.isEmpty() }
        assertEquals(2, posts.get())
    }

    @Test
    fun semConexaoANaoEnviadaAindaEPodeSerReenviadaSemConfirmar() = runTest {
        val chat = TestResources.session(engine, this, open = listOf("c1")).chat
        readBody = false
        behavior = { throw java.net.ConnectException("Failed to connect") }

        val id = chat.enqueue("c1", "sem rede", null, emptyList())
        chat.outbox.first { it.firstOrNull()?.status is PendingStatus.Failed }
        assertEquals(PendingStatus.Failed(SendFailure.NotSent), chat.outbox.value.single().status)

        readBody = true
        behavior = { created(it.content.orEmpty(), "s1") }
        assertTrue(chat.retry(id))
        chat.outbox.first { it.isEmpty() }
    }

    @Test
    fun arquivoQueNaoAbreFalhaSemChegarAoServidorENaoVoltaSozinho() = runTest {
        val chat = TestResources.session(engine, this, open = listOf("c1")).chat
        var available = false
        val photo = OutgoingFile(
            "foto.jpg", "image/jpeg", 3,
            open = { if (available) ByteReadChannel(byteArrayOf(1, 2, 3)) else throw java.io.FileNotFoundException("sumiu") },
        )

        val id = chat.enqueue("c1", "olha", null, listOf(photo))
        chat.outbox.first { it.firstOrNull()?.status is PendingStatus.Failed }

        // Nada foi criado (o corpo parou no meio) e nada é repetido por conta própria: só o usuário reenvia.
        assertEquals(PendingStatus.Failed(SendFailure.FileUnavailable, "foto.jpg"), chat.outbox.value.single().status)
        assertNull(chat.outbox.value.single().progress)
        runCurrent()
        assertEquals(1, posts.get())

        available = true // o provedor voltou
        assertTrue(chat.retry(id))
        chat.outbox.first { it.isEmpty() }
        assertEquals(2, posts.get())
        assertEquals("olha", chat.messages("c1", 10).first().single().content)
    }

    @Test
    fun corpoRecusadoPorTamanhoNaoCriouAMensagemEFicaComMotivoProprio() = runTest {
        val chat = TestResources.session(engine, this, open = listOf("c1")).chat
        behavior = { problem(HttpStatusCode.PayloadTooLarge, "corpo da requisição excede o tamanho máximo permitido") }

        chat.enqueue("c1", "muito", null, listOf(file()))
        chat.outbox.first { it.firstOrNull()?.status is PendingStatus.Failed }

        assertEquals(PendingStatus.Failed(SendFailure.TooLarge), chat.outbox.value.single().status)
        runCurrent()
        assertEquals(1, posts.get()) // sem repetição automática, nem de um 413
    }

    @Test
    fun conexaoCortadaDepoisDeEnviarOCorpoFicaIncerta() = runTest {
        val chat = TestResources.session(engine, this, open = listOf("c1")).chat
        behavior = { throw java.io.IOException("reset") }

        chat.enqueue("c1", "x", null, listOf(file()))
        chat.outbox.first { it.firstOrNull()?.status is PendingStatus.Uncertain }
        assertNull(chat.outbox.value.single().progress)
    }

    @Test
    fun paginaDoHistoricoComAMensagemIncertaAConfirmaSemDuplicar() = runTest {
        val chat = TestResources.session(engine, this, open = listOf("c1")).chat
        behavior = { problem(HttpStatusCode.GatewayTimeout, "demorou") }
        chat.enqueue("c1", "oi", null, emptyList())
        chat.outbox.first { it.firstOrNull()?.status == PendingStatus.Uncertain }

        // Uma mensagem igual, mas antiga, não é a que ficou incerta.
        historyPage = page("antiga", "oi", "2020-01-01T00:00:00Z")
        chat.refreshLatest("c1")
        assertEquals(1, chat.outbox.value.size)

        // A nova, minha e igual, é: ela entra na conversa e sai da fila.
        historyPage = page("criada", "oi", Clock.System.now().toString())
        chat.refreshLatest("c1")
        assertTrue(chat.outbox.value.isEmpty())
        assertEquals(1, chat.messages("c1", 10).first().count { it.id == "criada" })
    }

    /** Um [chat.papo.mobile.chat.ChatStore] com o banco à mão, para marcar um canal como lendo um trecho antigo. */
    private fun TestScope.storeWithDb(): Pair<ChatStore, AccountDb> {
        val client = PapoClient(engine, ServerUrl("https://papo.test"), MemoryCookieStore("jwt"))
        val db = AccountDb(TestResources.driver())
        val store = ChatStore(
            myUserId = "u1",
            db = db,
            api = ChatApi(client),
            ws = WsClient(client, backgroundScope),
            scope = backgroundScope,
            io = StandardTestDispatcher(testScheduler),
        )
        store.conversationOpened("c1") // só conversa aberta guarda mensagens do tempo real
        return store to db
    }

    @Test
    fun lendoUmTrechoAntigoOEventoNaoEntraNemConfirmaAAindaSaindo() = runTest {
        val (chat, db) = storeWithDb()
        chat.handle(WsEvent.MessageCreated("m1", "c1", "u2", content = "velha", createdAt = "2026-01-01T00:00:01Z"))
        db.metaQueries.put("detached:c1", "1") // o usuário lê em volta de uma mensagem antiga
        val gate = hold("oi")
        holdAll()
        historyPage = page("s1", "oi", Clock.System.now().toString())
        // O fim do histórico no servidor tem as duas: a leitura que traz o canal de volta ao fim não apaga a antiga.
        latestPage = pageOf(historyPage, OLD_MESSAGE)

        chat.enqueue("c1", "oi", null, emptyList())
        started.receive()
        chat.handle(WsEvent.MessageCreated("s1", "c1", "u1", content = "oi", createdAt = "2026-01-01T00:00:10Z"))

        // Entre o trecho antigo e a mensagem nova há um buraco: ela não entra, e a entrada segue à vista até o POST responder.
        assertEquals(listOf("m1"), chat.messages("c1", 10).first().map { it.id })
        assertEquals(1, chat.outbox.value.size)

        // A resposta leva o canal de volta ao fim da conversa, onde a mensagem entrou.
        gate.complete(Unit)
        chat.outbox.first { it.isEmpty() }
        assertEquals(listOf("s1", "m1"), chat.messages("c1", 10).first().map { it.id })
        assertFalse(chat.isDetached("c1"))
    }

    @Test
    fun carregarAsMaisNovasDoTrechoAntigoConfirmaAMensagemIncerta() = runTest {
        val (chat, db) = storeWithDb()
        chat.handle(WsEvent.MessageCreated("m1", "c1", "u2", content = "velha", createdAt = "2026-01-01T00:00:01Z"))
        db.metaQueries.put("detached:c1", "1")
        behavior = { problem(HttpStatusCode.GatewayTimeout, "demorou") }
        chat.enqueue("c1", "oi", null, emptyList())
        chat.outbox.first { it.firstOrNull()?.status == PendingStatus.Uncertain }

        historyPage = page("criada", "oi", Clock.System.now().toString())
        latestPage = pageOf(historyPage, OLD_MESSAGE) // a leitura do fim, depois de alcançá-lo, ainda tem a antiga
        assertEquals(1, chat.loadNewer("c1"))

        assertTrue(chat.outbox.value.isEmpty())
        assertEquals(listOf("criada", "m1"), chat.messages("c1", 10).first().map { it.id })
    }

    @Test
    fun guardadaPeloBancoAMensagemSeLeSemIrAoServidor() = runTest {
        val chat = TestResources.session(engine, this, open = listOf("c1")).chat
        chat.handle(WsEvent.MessageCreated("m1", "c1", "u2", content = "guardada", createdAt = "2026-01-01T00:00:01Z"))

        assertEquals("guardada", chat.storedMessage("c1", "m1")?.content)
        assertNull(chat.storedMessage("c2", "m1")) // de outro canal
        assertNull(chat.storedMessage("c1", "nao-existe"))
        assertTrue(requests.isEmpty())
    }

    /** Um escopo de sessão que o teste pode cancelar: é o que o bloqueio faz ao fechar a sessão. */
    private fun TestScope.sessionScope() = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))

    /** Abre uma sessão sobre [db]: ao reabrir o mesmo banco, a fila que a anterior deixou nele volta. */
    private fun TestScope.openSession(db: AccountDb, scope: CoroutineScope): ChatStore {
        val client = PapoClient(engine, ServerUrl("https://papo.test"), MemoryCookieStore("jwt"))
        return ChatStore(
            myUserId = "u1",
            db = db,
            api = ChatApi(client),
            ws = WsClient(client, scope),
            scope = scope,
            io = StandardTestDispatcher(testScheduler),
        ).also { it.conversationOpened("c1") }
    }

    private fun AccountDb.storedOutbox() = OutboxStore.decode(metaQueries.get(OutboxStore.KEY).executeAsOneOrNull())

    @Test
    fun mensagemQueEstavaSaindoQuandoASessaoFechouVoltaIncertaENaoSaiDeNovo() = runTest {
        val db = AccountDb(TestResources.driver())
        val closing = sessionScope()
        val before = openSession(db, closing)
        holdAll()
        val gate = hold("oi") // a resposta nunca chega: o bloqueio fecha a sessão no meio do envio
        before.enqueue("c1", "oi", null, emptyList())
        started.receive()
        assertEquals(listOf<PendingStatus>(PendingStatus.Sending), db.storedOutbox().map { it.status }) // já no disco antes da resposta
        closing.cancel()

        val after = openSession(db, backgroundScope)
        after.outbox.first { it.isNotEmpty() }
        advanceTimeBy(1.hours)
        runCurrent()
        assertEquals(listOf<PendingStatus>(PendingStatus.Uncertain), after.outbox.value.map { it.status })
        assertEquals(1, posts.get()) // nada saiu sozinho

        // O histórico traz a mensagem: ela foi criada, então a entrada some, do vídeo e do disco, sem outro envio.
        historyPage = page("criada", "oi", Clock.System.now().toString())
        after.refreshLatest("c1")
        runCurrent()
        assertTrue(after.outbox.value.isEmpty())
        assertTrue(db.storedOutbox().isEmpty())
        assertEquals(1, posts.get())
        gate.complete(Unit)
    }

    @Test
    fun aMensagemQueEsperavaNaFilaSaiUmaVezSoDepoisQueAIncertaEResolvida() = runTest {
        val db = AccountDb(TestResources.driver())
        val closing = sessionScope()
        val before = openSession(db, closing)
        holdAll()
        val gate = hold("a")
        before.enqueue("c1", "a", null, emptyList())
        before.enqueue("c1", "b", null, emptyList())
        started.receive()
        closing.cancel()

        val after = openSession(db, backgroundScope)
        after.outbox.first { it.size == 2 }
        advanceTimeBy(1.hours)
        runCurrent()
        // A incerta segura a de trás, como numa sessão só.
        assertEquals(listOf(PendingStatus.Uncertain, PendingStatus.Queued), after.outbox.value.map { it.status })
        assertEquals(1, posts.get())

        historyPage = page("criada", "a", Clock.System.now().toString())
        after.refreshLatest("c1")
        assertEquals("b", started.receive())
        after.outbox.first { it.isEmpty() }
        advanceTimeBy(1.hours)
        runCurrent()

        assertEquals(2, posts.get()) // a e b, cada uma uma vez
        assertTrue(db.storedOutbox().isEmpty())
        gate.complete(Unit)
    }

    @Test
    fun mensagemQueNuncaSaiuSaiUmaVezSoAoReabrirEOSucessoLimpaODisco() = runTest {
        val db = AccountDb(TestResources.driver())
        val at = Clock.System.now()
        db.metaQueries.put(
            OutboxStore.KEY,
            OutboxStore.encode(listOf(PendingMessage("local-antiga", "c1", "x", null, emptyList(), at, PendingStatus.Queued))),
        )

        val chat = openSession(db, backgroundScope)
        assertEquals("x", started.receive())
        chat.outbox.first { it.isEmpty() }
        runCurrent()

        assertEquals(1, posts.get())
        assertEquals(listOf("x"), chat.messages("c1", 10).first().map { it.content })
        assertTrue(db.storedOutbox().isEmpty())

        // Uma terceira sessão não tem o que reenviar.
        val again = openSession(db, sessionScope())
        runCurrent()
        advanceTimeBy(1.hours)
        runCurrent()
        assertTrue(again.outbox.value.isEmpty())
        assertEquals(1, posts.get())
    }

    @Test
    fun mensagemRecusadaVoltaRecusadaComOTextoDoServidorENaoSaiSozinha() = runTest {
        val db = AccountDb(TestResources.driver())
        val closing = sessionScope()
        val before = openSession(db, closing)
        behavior = { problem(HttpStatusCode.UnprocessableEntity, "não pode") }
        before.enqueue("c1", "oi", null, emptyList())
        before.outbox.first { it.firstOrNull()?.status is PendingStatus.Failed }
        runCurrent() // a gravação do estado novo
        closing.cancel()

        val after = openSession(db, backgroundScope)
        after.outbox.first { it.isNotEmpty() }
        advanceTimeBy(1.hours)
        runCurrent()

        assertEquals(listOf<PendingStatus>(PendingStatus.Failed(SendFailure.Rejected, "não pode")), after.outbox.value.map { it.status })
        assertEquals(1, posts.get())
    }

    @Test
    fun mensagemComAnexoFicaSoNaMemoriaEOTextoDeQuemNaoTemSegueNoDisco() = runTest {
        val db = AccountDb(TestResources.driver())
        val chat = openSession(db, backgroundScope)
        holdAll()
        val gate = hold("com arquivo")
        chat.enqueue("c1", "com arquivo", null, listOf(file()))
        chat.enqueue("c1", "só texto", null, emptyList()) // espera atrás da primeira
        started.receive()
        runCurrent()

        assertEquals(2, chat.outbox.value.size)
        assertEquals(listOf("só texto"), db.storedOutbox().map { it.content })
        assertTrue("com arquivo" !in db.metaQueries.get(OutboxStore.KEY).executeAsOne())
        gate.complete(Unit)
    }

    /**
     * O fechamento do bloqueio como é no app: threads de verdade, um banco em arquivo e, ao fechar a sessão,
     * `scope.cancel()` e o banco fechado logo em seguida; a sessão nova abre o mesmo arquivo no mesmo processo.
     */
    @Test
    fun fecharASessaoNoMesmoProcessoDevolveAMensagemQueEstavaSaindo() = runTest {
        val file = java.io.File.createTempFile("outbox", ".db").also { it.deleteOnExit() }
        fun open(create: Boolean) = JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}").also { if (create) AccountDb.Schema.create(it) }
        fun session(driver: JdbcSqliteDriver, scope: CoroutineScope): ChatStore {
            val client = PapoClient(engine, ServerUrl("https://papo.test"), MemoryCookieStore("jwt"))
            return ChatStore("u1", AccountDb(driver), ChatApi(client), WsClient(client, scope), scope, Dispatchers.IO)
        }
        withContext(Dispatchers.Default) {
            holdAll()
            val gate = hold("oi") // sem rede: o envio fica pendurado
            val closing = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val firstDriver = open(create = true)
            session(firstDriver, closing).enqueue("c1", "oi", null, emptyList())
            withTimeout(10.seconds) { started.receive() }

            closing.cancel() // AccountSession.close()
            firstDriver.close()

            val reopened = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val secondDriver = open(create = false)
            val after = session(secondDriver, reopened)
            withTimeout(10.seconds) { after.outbox.first { it.isNotEmpty() } }

            assertEquals(listOf<PendingStatus>(PendingStatus.Uncertain), after.outbox.value.map { it.status })
            assertEquals(1, posts.get())
            gate.complete(Unit)
            reopened.cancel()
            secondDriver.close()
        }
    }

    private fun page(id: String, content: String, at: String) =
        """{"messages":[{"id":"$id","channel_id":"c1","author_id":"u1","content":"$content","created_at":"$at"}],"has_more":false}"""

    /** A página [first] (de [page]) com a mensagem [more], já escrita em JSON, depois das dela: uma mais antiga. */
    private fun pageOf(first: String, more: String) = first.replace("""],"has_more":false}""", ",$more],\"has_more\":false}")

    private companion object {
        /** A mensagem `m1` que os testes guardam do tempo real, como o servidor a devolve. */
        const val OLD_MESSAGE = """{"id":"m1","channel_id":"c1","author_id":"u2","content":"velha","created_at":"2026-01-01T00:00:01Z"}"""
    }
}
