package chat.papo.mobile

import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.account.ServerUrl
import chat.papo.mobile.chat.AccessStore
import chat.papo.mobile.chat.PermissionSnapshot
import chat.papo.mobile.data.api.MemoryCookieStore
import chat.papo.mobile.data.api.PapoClient
import chat.papo.mobile.data.db.account.AccountDb
import chat.papo.mobile.data.ws.WsClient
import chat.papo.mobile.data.ws.WsEvent
import chat.papo.mobile.data.ws.WsState
import chat.papo.mobile.ui.chat.ChatViewModel
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.http.isSuccess
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.locks.LockSupport
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * O que a tela de uma conversa faz quando o tempo real conecta de novo: busca o fim do histórico por conta própria,
 * sem esperar a sincronização das listas, e deixa em paz a conversa que não pode (ou não deve) ser buscada. O tempo
 * real é o [FakeRealtime], e quem decide quando a conexão cai é o teste; o motor HTTP responde em outra thread, então
 * os testes esperam o efeito ou o pedido chegar ao motor, e quem confere que algo não foi pedido espera antes um
 * pedido de controle, que sai depois dos outros.
 *
 * O relógio virtual anda sozinho enquanto o teste espera uma resposta do motor. Isso é o que se quer para a espera
 * entre as tentativas de conexão, mas desfaria a espera de [ChatViewModel] pelos canais (10 s) antes de o teste olhar
 * o que ela fez: quem precisa do tempo parado espera com [pumpUntil], que não suspende.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelCatchUpTest {
    private val requests = CopyOnWriteArrayList<String>()
    private val realtime = FakeRealtime()

    /** Quantas mensagens o servidor tem em cada canal: `<canal>-m1` a `<canal>-m<total>`. */
    @Volatile private var onServer = 2

    /** Os ids que o servidor já apagou: somem das páginas, e o `message_delete` é do que o app não viu. */
    @Volatile private var deletedOnServer = emptySet<String>()

    @Volatile private var messagesStatus = HttpStatusCode.OK

    @Volatile private var channelsBody = channels(channel("c1"), channel("c2"))

    /** Segura a resposta de `GET /channels`; o pedido já conta em [requests] enquanto espera. */
    @Volatile private var channelsGate: CompletableDeferred<Unit>? = null

    /** Segura a resposta de `GET /channels/{id}/messages`. */
    @Volatile private var messagesGate: CompletableDeferred<Unit>? = null

    private fun MockRequestHandleScope.json(text: String, status: HttpStatusCode = HttpStatusCode.OK): HttpResponseData =
        respond(text, status, headersOf(HttpHeaders.ContentType, if (status.value >= 400) "application/problem+json" else "application/json"))

    private val engine = MockEngine { request ->
        val path = request.url.encodedPath
        requests += "${request.method.value} $path"
        when {
            path == "/server" -> json("""{"id":"s","name":"papo","owner_id":"boss"}""")
            path == "/roles" -> json("""{"roles":[{"id":"$MOD","name":"Mod","permissions":{}}]}""")
            path == "/channels" -> {
                channelsGate?.await()
                json(channelsBody)
            }
            path == "/dms" -> json("""{"dms":[]}""")
            path == "/users" -> json("""{"users":[{"id":"me","username":"me","created_at":"2026-01-01T00:00:00Z","roles":[]}],"has_more":false}""")
            path.endsWith("/messages") && request.method == HttpMethod.Get -> {
                messagesGate?.await()
                if (messagesStatus.isSuccess()) {
                    json(history(path.substringAfter("/channels/").substringBefore("/"), onServer, deletedOnServer))
                } else {
                    json("""{"type":"t","title":"Erro","status":${messagesStatus.value}}""", messagesStatus)
                }
            }
            path.endsWith("/pinned") -> json("""{"channel_id":"c1","pinned":[]}""")
            else -> respond("", HttpStatusCode.NoContent)
        }
    }

    private class Account(val session: AccountSession, val db: AccountDb, val ws: WsClient) {
        val chat get() = session.chat
    }

    /**
     * A conta sobre o [realtime] falso. [stored] são as permissões que uma sessão anterior deixou no banco, como o app
     * as restaura ao abrir. O tempo real não manda heartbeat nem dá a conexão por muda: com o relógio virtual correndo
     * enquanto o teste espera o motor HTTP, 70 s de silêncio passariam em instantes e derrubariam a conexão sozinhos.
     */
    private fun TestScope.account(stored: PermissionSnapshot? = null): Account {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val client = PapoClient(engine, ServerUrl("https://papo.test"), MemoryCookieStore("jwt"))
        val resources = TestResources.inMemory(dispatcher)
        val db = AccountDb(resources.driver)
        stored?.let { db.metaQueries.put(AccessStore.KEY, AccessStore.encode(it)) }
        val ws = WsClient(
            scope = backgroundScope,
            connector = realtime.connector,
            hasSession = { realtime.session },
            heartbeatInterval = Duration.INFINITE,
            silenceTimeout = Duration.INFINITE,
            backoff = { it.seconds },
            clock = testScheduler.timeSource,
        )
        return Account(AccountSession("conta", "me", client, backgroundScope, resources, dispatcher, ws = ws), db, ws)
    }

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun count(request: String) = requests.count { it == request }

    private fun fetches(channelId: String) = count("GET /channels/$channelId/messages")

    /** Liga o tempo real da conta e espera a primeira sincronização inteira: as permissões já são as do servidor. */
    private suspend fun connect(account: Account) {
        account.chat.start()
        account.chat.synced.first { it }
    }

    /** A conexão cai, o cliente reconecta (a espera é virtual) e a tela já viu a conexão nova. */
    private suspend fun TestScope.reconnect(account: Account) {
        val before = account.chat.connections.value
        realtime.link.drop()
        account.chat.connections.first { it > before }
        runCurrent()
    }

    /** A conversa [channelId] aberta, com a primeira busca feita e as mensagens do servidor na tela. */
    private suspend fun open(account: Account, channelId: String): ChatViewModel =
        ChatViewModel(account.session, channelId).also { vm ->
            vm.state.first { it.loadedOnce }
            vm.messages.first { it.isNotEmpty() }
        }

    /** Um pedido que sai depois dos já feitos, para conferir que algo não foi pedido; só com [messagesStatus] sem erro. */
    private suspend fun TestScope.flush(account: Account) {
        runCurrent()
        account.chat.refreshLatest("controle")
    }

    /**
     * Espera, sem suspender, até [condition] valer, deixando o escalonador do teste trabalhar. Como não suspende, o
     * relógio virtual não anda: é para olhar o que um temporizador do código ainda não disparou.
     */
    private fun TestScope.pumpUntil(timeout: Duration = 10.seconds, condition: () -> Boolean) {
        val deadline = System.nanoTime() + timeout.inWholeNanoseconds
        while (!condition()) {
            check(System.nanoTime() < deadline) { "a condição não valeu em $timeout" }
            runCurrent()
            LockSupport.parkNanos(1_000_000)
        }
        runCurrent()
    }

    private fun ChatViewModel.ids() = messages.value.map { it.id }.toSet()

    // Conexão nova

    @Test
    fun abrirAConversaComOTempoRealJaConectadoPedeAsMensagensUmaSoVez() = runTest {
        val account = account()
        connect(account)

        val vm = open(account, "c1")
        flush(account)

        assertEquals(1, account.chat.connections.value)
        assertEquals(1, fetches("c1"))
        assertEquals(setOf("c1-m1", "c1-m2"), vm.ids())
    }

    @Test
    fun umaNovaConexaoFazAConversaAbertaBuscarDeNovoEMostraAMensagemQueChegouNoMeio() = runTest {
        val account = account()
        connect(account)
        val vm = open(account, "c1")

        onServer = 3 // chegou enquanto o tempo real estava fora do ar
        reconnect(account)
        vm.messages.first { list -> list.any { it.id == "c1-m3" } }
        flush(account)

        assertEquals(2, account.chat.connections.value)
        assertEquals(2, fetches("c1"))
        assertEquals(setOf("c1-m1", "c1-m2", "c1-m3"), vm.ids())
    }

    @Test
    fun umaMensagemApagadaComOTempoRealForaSomeDaTelaNaConexaoNovaEQuemARespondiaSabe() = runTest {
        onServer = 3
        val account = account()
        connect(account)
        val vm = open(account, "c1")
        assertEquals(setOf("c1-m1", "c1-m2", "c1-m3"), vm.ids())

        deletedOnServer = setOf("c1-m2") // apagada enquanto o tempo real estava fora do ar: o evento não chegou
        reconnect(account)
        vm.messages.first { list -> list.none { it.id == "c1-m2" } }
        vm.state.first { "c1-m2" in it.missingReplies }
        flush(account)

        assertEquals(setOf("c1-m1", "c1-m3"), vm.ids())
    }

    @Test
    fun religarOTempoRealDepoisDeDesligarFazAConversaBuscarDeNovoEAoFicarVisivelJaBuscaSemEle() = runTest {
        val account = account()
        connect(account)
        val vm = open(account, "c1")

        account.ws.stop() // o app foi para o segundo plano
        account.chat.connection.first { it == WsState.Disconnected }
        onServer = 3
        vm.onVisible() // voltou à frente: o REST não espera pelo tempo real
        TestResources.waitUntil { fetches("c1") >= 2 }
        vm.messages.first { list -> list.any { it.id == "c1-m3" } }

        onServer = 4
        account.ws.start()
        account.chat.connections.first { it >= 2 }
        vm.messages.first { list -> list.any { it.id == "c1-m4" } }
        flush(account)

        assertEquals(3, fetches("c1")) // abrir, ficar visível e a conexão nova
    }

    @Test
    fun duasConversasVivasBuscamDeNovoNaNovaConexaoMesmoComUmaEstacionada() = runTest {
        val account = account()
        connect(account)
        val ativa = open(account, "c1")
        val estacionada = open(account, "c2")
        estacionada.onHidden()
        assertEquals(1, fetches("c1"))
        assertEquals(1, fetches("c2"))

        onServer = 3
        reconnect(account)
        ativa.messages.first { list -> list.any { it.id == "c1-m3" } }
        estacionada.messages.first { list -> list.any { it.id == "c2-m3" } }
        flush(account)

        assertEquals(2, fetches("c1"))
        assertEquals(2, fetches("c2"))
    }

    @Test
    fun umaConexaoQueChegaComAPrimeiraBuscaEmCursoBuscaDeNovoSemEsperarPorEla() = runTest {
        val gate = CompletableDeferred<Unit>()
        messagesGate = gate
        val account = account()
        val vm = ChatViewModel(account.session, "c1") // a busca sai antes de o tempo real conectar
        TestResources.waitUntil { fetches("c1") >= 1 }

        account.chat.start()
        TestResources.waitUntil { fetches("c1") >= 2 } // a conexão nova cobre o que a busca em curso pode ter perdido
        gate.complete(Unit)
        vm.state.first { it.loadedOnce }
        vm.messages.first { it.isNotEmpty() }
        messagesGate = null
        flush(account)

        assertEquals(2, fetches("c1"))
    }

    // Conversas que a nova conexão não busca

    @Test
    fun aConversaQueDeixouDeSerLidaNaoEPedidaNaNovaConexao() = runTest {
        val account = account()
        connect(account)
        val vm = open(account, "c2")
        channelsBody = channels(channel("c1"), channel("c2", entries = entries(MOD, read = true)))
        account.chat.handle(WsEvent.ChannelUpdated("c2", "c2", 1, null, null))
        vm.access.first { it.readDenied }
        assertEquals(1, fetches("c2"))

        reconnect(account)
        flush(account)

        assertEquals(2, account.chat.connections.value)
        assertEquals(1, fetches("c2"))
        assertTrue(vm.access.value.readDenied)
    }

    @Test
    fun aConversaAbertaSemLeituraNaoEPedidaNemNaNovaConexao() = runTest {
        channelsBody = channels(channel("c1"), channel("c2", entries = entries(MOD, read = true)))
        val account = account()
        connect(account)
        val vm = ChatViewModel(account.session, "c2")
        assertTrue(vm.access.value.readDenied)

        reconnect(account)
        flush(account)

        assertEquals(0, fetches("c2"))
        assertFalse(vm.state.value.loadedOnce)
    }

    @Test
    fun aConversaLendoUmTrechoAntigoNaoEBuscadaNaNovaConexao() = runTest {
        val account = account()
        connect(account)
        val vm = open(account, "c1")
        account.db.metaQueries.put("detached:c1", "1")
        account.chat.detached.first { "c1" in it }

        reconnect(account)
        flush(account)

        assertEquals(1, fetches("c1"))
        assertTrue("c1" in account.chat.detached.value) // nada voltou ao fim do histórico
        assertNull(vm.state.value.loadProblem)
    }

    // Falha

    @Test
    fun aBuscaDaNovaConexaoQueFalhaMostraOProblemaMantemOCacheETentaNaConexaoSeguinte() = runTest {
        val account = account()
        connect(account)
        val vm = open(account, "c1")
        assertNull(vm.state.value.loadProblem)

        messagesStatus = HttpStatusCode.InternalServerError
        reconnect(account)
        vm.state.first { it.loadProblem != null }

        assertNotNull(vm.state.value.loadProblem)
        assertEquals(setOf("c1-m1", "c1-m2"), vm.ids()) // o que estava guardado segue na tela
        assertEquals(2, fetches("c1"))

        messagesStatus = HttpStatusCode.OK
        onServer = 3
        reconnect(account)
        vm.state.first { it.loadProblem == null }
        vm.messages.first { list -> list.any { it.id == "c1-m3" } }
        flush(account)

        assertEquals(3, fetches("c1"))
    }

    // Ao ficar visível

    @Test
    fun aoFicarVisivelSemTempoRealBuscaAsMensagensUmaVez() = runTest {
        realtime.failure = { IOException("sem rede") } // o servidor não deixa conectar
        val account = account()
        account.chat.start()
        val vm = open(account, "c1")
        assertEquals(0, account.chat.connections.value)
        assertEquals(1, fetches("c1"))

        onServer = 3
        vm.onVisible()
        vm.messages.first { list -> list.any { it.id == "c1-m3" } }
        flush(account)

        assertEquals(2, fetches("c1"))
        assertEquals("c1", account.chat.viewingChannel.value)
    }

    /** A busca adiantada de quem voltou para a tela não avisa se falhar: o tempo real, ao voltar, busca de novo e avisa. */
    @Test
    fun aBuscaAoFicarVisivelQueFalhaNaoMostraAviso() = runTest {
        realtime.failure = { IOException("sem rede") }
        val account = account()
        account.chat.start()
        val vm = open(account, "c1")
        assertEquals(1, fetches("c1"))

        messagesStatus = HttpStatusCode.TooManyRequests
        vm.onVisible()
        TestResources.waitUntil { fetches("c1") == 2 }
        messagesStatus = HttpStatusCode.OK
        flush(account)

        assertNull(vm.state.value.loadProblem)
        assertEquals(setOf("c1-m1", "c1-m2"), vm.ids())
    }

    @Test
    fun aoFicarVisivelComOTempoRealDePeNaoBusca() = runTest {
        val account = account()
        connect(account)
        val vm = open(account, "c1")
        assertEquals(WsState.Connected, account.chat.connection.value)

        vm.onVisible()
        flush(account)

        assertEquals(1, fetches("c1"))
    }

    @Test
    fun aoFicarVisivelComAPrimeiraCargaEmCursoNaoPedeDeNovo() = runTest {
        val gate = CompletableDeferred<Unit>()
        messagesGate = gate
        val account = account() // o tempo real nunca liga: só a carga em curso importa
        val vm = ChatViewModel(account.session, "c1")
        TestResources.waitUntil { fetches("c1") >= 1 }

        vm.onVisible()
        runCurrent()
        gate.complete(Unit)
        vm.state.first { it.loadedOnce }
        messagesGate = null
        flush(account)

        assertEquals(1, fetches("c1"))
        vm.onVisible() // já carregada e sem tempo real: agora busca
        TestResources.waitUntil { fetches("c1") >= 2 }
    }

    // Primeira conexão da sessão

    @Test
    fun naPrimeiraConexaoABuscaEsperaOsCanaisENaoPedeUmCanalQueAsPermissoesNegam() = runTest {
        // O que a sessão anterior deixou: o servidor tem dono, `me` não tem cargo e os dois canais eram abertos.
        val stored = PermissionSnapshot(
            ownerId = "boss",
            ownerKnown = true,
            roles = emptyMap(),
            userRoles = mapOf("me" to emptySet()),
            usersComplete = true,
            grants = mapOf("c1" to emptyList(), "c2" to emptyList()),
        )
        val account = account(stored)
        pumpUntil { account.session.permissions.snapshot.value.usersComplete } // restaurado do banco
        val vm = ChatViewModel(account.session, "c2") // aberto com as permissões velhas: a primeira busca sai
        pumpUntil { vm.state.value.loadedOnce }
        assertEquals(1, fetches("c2"))

        // Agora o servidor nega a leitura de c2, mas a lista de canais demora.
        val gate = CompletableDeferred<Unit>()
        channelsGate = gate
        channelsBody = channels(channel("c1"), channel("c2", entries = entries(MOD, read = true)))
        account.chat.start()
        pumpUntil { count("GET /channels") >= 1 && account.chat.connections.value == 1 }
        assertFalse(account.chat.channelsSynced.value)
        assertFalse(vm.access.value.readDenied) // ainda vale o que o aparelho sabia
        assertEquals(1, fetches("c2")) // a busca da conexão espera os canais

        gate.complete(Unit)
        pumpUntil { account.chat.synced.value }
        assertTrue(vm.access.value.readDenied)
        flush(account)

        assertEquals(1, fetches("c2"))
    }

    @Test
    fun seOsCanaisDemoramMaisQueOLimiteABuscaSegueSemEles() = runTest {
        val gate = CompletableDeferred<Unit>()
        channelsGate = gate
        val account = account()
        val vm = ChatViewModel(account.session, "c1")
        pumpUntil { vm.state.value.loadedOnce }
        assertEquals(1, fetches("c1"))

        account.chat.start()
        pumpUntil { count("GET /channels") >= 1 && account.chat.connections.value == 1 }
        assertEquals(1, fetches("c1")) // esperando os canais

        advanceTimeBy(11.seconds) // passa o limite de espera da primeira conexão
        pumpUntil { fetches("c1") >= 2 }
        assertFalse(account.chat.channelsSynced.value)

        gate.complete(Unit)
        account.chat.synced.first { it }
        flush(account)

        assertEquals(2, fetches("c1"))
    }

    private companion object {
        const val MOD = "mod"

        fun message(channelId: String, n: Int) =
            """{"id":"$channelId-m$n","channel_id":"$channelId","author_id":"u2","content":"msg $n","created_at":"2026-01-01T00:00:%02dZ"}""".format(n)

        fun history(channelId: String, total: Int, deleted: Set<String> = emptySet()) =
            """{"messages":[${(total downTo 1).filter { "$channelId-m$it" !in deleted }.joinToString(",") { message(channelId, it) }}],"has_more":false}"""

        fun entries(role: String, read: Boolean = false) =
            """[{"role_id":"$role","role_name":"$role","permissions":{"read_channel":$read}}]"""

        fun channel(id: String, entries: String = "[]") =
            """{"id":"$id","name":"$id","type":"text","position":1,"permissions":$entries}"""

        fun channels(vararg items: String) = """{"channels":[${items.joinToString(",")}]}"""
    }
}
