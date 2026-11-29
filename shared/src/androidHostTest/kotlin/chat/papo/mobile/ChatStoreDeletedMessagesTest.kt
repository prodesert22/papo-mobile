package chat.papo.mobile

import chat.papo.mobile.account.ServerUrl
import chat.papo.mobile.chat.ChatStore
import chat.papo.mobile.chat.Located
import chat.papo.mobile.data.api.ChatApi
import chat.papo.mobile.data.api.ExternalAuthorDto
import chat.papo.mobile.data.api.MemoryCookieStore
import chat.papo.mobile.data.api.PapoClient
import chat.papo.mobile.data.db.account.AccountDb
import chat.papo.mobile.data.ws.WsClient
import chat.papo.mobile.data.ws.WsEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Mensagem apagada no servidor que continuava no histórico guardado: o servidor só avisa quem está conectado, então o
 * que se apagou com o tempo real fora do ar só sai do aparelho quando uma leitura do histórico prova que ela não existe
 * mais. A leitura prova só a faixa que cobre: da mais antiga que trouxe (se há mais atrás) até a mais nova, ou até o
 * cursor.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatStoreDeletedMessagesTest {
    private class Fixture(scope: TestScope, val server: PagedChannel) {
        private val dispatcher = StandardTestDispatcher(scope.testScheduler)
        private val client = PapoClient(server.engine, ServerUrl("https://papo.test"), MemoryCookieStore("jwt"))
        val store = ChatStore(
            myUserId = "u1",
            db = AccountDb(TestResources.driver()),
            api = ChatApi(client),
            ws = WsClient(client, scope.backgroundScope),
            scope = scope.backgroundScope,
            io = dispatcher,
        )

        // Só as conversas abertas guardam as mensagens que chegam pelo tempo real.
        init {
            store.conversationOpened("c1")
        }

        /** As mensagens guardadas do canal, da mais nova à mais antiga. */
        suspend fun ids(): List<String> = store.messages("c1", 5000).first().map { it.id }

        fun live(n: Int, authorId: String? = "u2") =
            WsEvent.MessageCreated("m$n", "c1", authorId, content = "msg $n", createdAt = server.ts(n))
    }

    private fun ids(range: IntProgression) = range.map { "m$it" }

    @Test
    fun eventoDeMensagemDeWebhookApagadaTiraDoHistorico() = runTest {
        val f = Fixture(this, PagedChannel(0))
        f.store.handle(f.live(1))
        f.store.handle(
            WsEvent.MessageCreated(
                "m2", "c1", authorId = null, webhookId = "w1", externalAuthor = ExternalAuthorDto(name = "Robô"),
                content = "alerta", createdAt = f.server.ts(2),
            ),
        )
        assertEquals(ids(2 downTo 1), f.ids())

        f.store.handle(WsEvent.MessageDeleted("m2", "c1"))

        assertEquals(ids(1..1), f.ids())
    }

    @Test
    fun mensagemApagadaComOTempoRealForaSomeNaLeituraDoFimDoHistorico() = runTest {
        val f = Fixture(this, PagedChannel(100))
        f.store.refreshLatest("c1")
        assertEquals(ids(100 downTo 61), f.ids())

        f.server.deleted += 95 // o evento não chegou: o app estava fora do ar
        f.store.refreshLatest("c1")

        assertEquals(ids(100 downTo 60) - "m95", f.ids()) // a página nova, de 40, também traz m60
    }

    @Test
    fun mensagemDeWebhookApagadaComOTempoRealForaSomeNaLeitura() = runTest {
        val f = Fixture(this, PagedChannel(100).apply { webhooks += 90 })
        f.store.refreshLatest("c1")
        assertTrue("m90" in f.ids())

        f.server.deleted += 90
        f.store.refreshLatest("c1")

        assertTrue("m90" !in f.ids())
    }

    @Test
    fun aMaisNovaApagadaSaiMesmoSemNenhumaOutraMaisNovaNaPagina() = runTest {
        val f = Fixture(this, PagedChannel(100))
        f.store.refreshLatest("c1")

        f.server.deleted += 100
        f.store.refreshLatest("c1")

        assertEquals(ids(99 downTo 60), f.ids())
    }

    @Test
    fun soSaiOQueEstaDentroDaFaixaQueALeituraCobre() = runTest {
        val f = Fixture(this, PagedChannel(100))
        f.store.refreshLatest("c1") // m100..m61
        f.store.loadOlder("c1") // m60..m21
        f.store.loadOlder("c1") // m20..m1
        assertEquals(ids(100 downTo 1), f.ids())

        // A página de 40 que o servidor devolve agora vai de m100 a m59 (sem m70 e m61) e há mais atrás dela: a faixa
        // lida termina em m59. m58 está guardada e fora da resposta, mas fora da faixa; m40 foi apagada, também fora dela.
        f.server.deleted += listOf(70, 61, 40)
        f.store.refreshLatest("c1")

        assertEquals(ids(100 downTo 1) - listOf("m70", "m61"), f.ids())
    }

    @Test
    fun paginaMenorQueOLimiteCobreOCanalAteOComeco() = runTest {
        val f = Fixture(this, PagedChannel(10))
        f.store.refreshLatest("c1")
        f.store.handle(f.live(0)) // mais antiga que tudo o que o servidor tem: foi apagada com o tempo real fora do ar
        assertEquals(ids(10 downTo 0), f.ids())

        f.server.deleted += 3
        f.store.refreshLatest("c1")

        // A resposta não tem mais páginas atrás: nada de antes de m1 existe no servidor, e m0 sai junto com m3.
        assertEquals(ids(10 downTo 1) - "m3", f.ids())
    }

    @Test
    fun respostaVaziaSemMaisEsvaziaOCanal() = runTest {
        val f = Fixture(this, PagedChannel(3))
        f.store.refreshLatest("c1")
        assertEquals(3, f.ids().size)

        f.server.deleted += listOf(1, 2, 3)
        f.store.refreshLatest("c1")

        assertTrue(f.ids().isEmpty())
    }

    @Test
    fun mensagemQueChegouEnquantoALeituraEstavaEmCursoNaoSomeComEla() = runTest {
        val f = Fixture(this, PagedChannel(100))
        f.store.refreshLatest("c1")
        f.server.latestArrived.receive() // o aviso da primeira leitura
        f.server.holdLatest = CompletableDeferred()

        val read = async { f.store.refreshLatest("c1") }
        f.server.latestArrived.receive() // a resposta já está decidida e não tem a m101
        f.store.handle(f.live(101))
        f.server.holdLatest!!.complete(Unit)
        read.await()

        assertEquals("m101", f.ids().first())
    }

    @Test
    fun mensagemQueChegouSemLeituraEmCursoSeApagadaSomeNaProxima() = runTest {
        val f = Fixture(this, PagedChannel(100))
        f.store.refreshLatest("c1")
        f.store.handle(f.live(101)) // o servidor não a tem: foi apagada com o tempo real fora do ar

        f.store.refreshLatest("c1")

        assertEquals(ids(100 downTo 61), f.ids())
    }

    @Test
    fun mensagemPendenteNaFilaDeEnvioNaoEMexidaPelaLeitura() = runTest {
        val f = Fixture(this, PagedChannel(10))
        f.store.enqueue("c1", "ainda não saiu", null, emptyList())
        runCurrent()

        f.store.refreshLatest("c1")

        assertEquals(listOf("ainda não saiu"), f.store.outbox.value.map { it.content })
    }

    @Test
    fun acharUmaMensagemAntigaTiraDoTrechoLidoAsQueOServidorApagou() = runTest {
        val f = Fixture(this, PagedChannel(150))
        f.store.refreshLatest("c1") // m150..m111
        f.server.deleted += 120

        // m50 não está guardada: a leitura da vizinhança (m150 em diante e o que vem antes de m51) encosta no trecho guardado.
        assertTrue(f.store.locate("c1", "m50", f.server.ts(50)) is Located.Found)

        val stored = f.ids()
        assertTrue("m120" !in stored)
        assertEquals(ids(150 downTo 11) - "m120", stored)
    }

    @Test
    fun aPreviaDoCanalEOEventoSeguemAMensagemApagadaPelaLeitura() = runTest {
        val f = Fixture(this, PagedChannel(5))
        val seen = mutableListOf<WsEvent.MessageDeleted>()
        backgroundScope.launch { f.store.reconciledDeletions.collect { seen += it } }
        f.store.handle(WsEvent.ChannelCreated("c1", "papo", "text", 1, null, null))
        f.store.refreshLatest("c1")
        f.store.handle(f.live(5)) // já guardada: só passa a ser a prévia do canal
        runCurrent()
        assertEquals("m5", f.store.channels.value.single().lastMessageId)

        f.server.deleted += 5
        f.store.refreshLatest("c1")
        runCurrent()

        assertEquals("m4", f.store.channels.value.single().lastMessageId)
        assertEquals(listOf(WsEvent.MessageDeleted("m5", "c1")), seen)
    }

    @Test
    fun mensagemApagadaSaiDasFixadasPeloEventoEPelaLeitura() = runTest {
        val f = Fixture(this, PagedChannel(10).apply { pinned += listOf(8, 9) })
        f.store.refreshLatest("c1")
        f.store.loadPinned("c1")
        assertEquals(setOf("m8", "m9"), f.store.pinned.value["c1"])

        f.store.handle(WsEvent.MessageDeleted("m8", "c1"))
        assertEquals(setOf("m9"), f.store.pinned.value["c1"])

        f.server.deleted += 9
        f.store.refreshLatest("c1")
        assertEquals(emptySet(), f.store.pinned.value["c1"])
    }

    @Test
    fun mensagemNaoApagadaNaoGeraEvento() = runTest {
        val f = Fixture(this, PagedChannel(5))
        val seen = mutableListOf<WsEvent.MessageDeleted>()
        backgroundScope.launch { f.store.reconciledDeletions.collect { seen += it } }
        runCurrent()

        f.store.refreshLatest("c1")
        f.store.refreshLatest("c1")
        runCurrent()

        assertTrue(seen.isEmpty())
    }
}
