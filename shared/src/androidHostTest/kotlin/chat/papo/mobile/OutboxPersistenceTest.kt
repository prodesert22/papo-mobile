package chat.papo.mobile

import chat.papo.mobile.chat.Outbox
import chat.papo.mobile.chat.OutboxStore
import chat.papo.mobile.chat.PendingMessage
import chat.papo.mobile.chat.PendingStatus
import chat.papo.mobile.chat.SendFailure
import chat.papo.mobile.data.db.account.AccountDb
import chat.papo.mobile.data.api.ApiException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val BEFORE = Instant.parse("2026-03-01T11:00:00Z")
private val NOW = Instant.parse("2026-03-01T12:00:00Z")

/** Um dispatcher que só executa o que o teste manda: deixa o teste parar uma gravação no meio. */
private class ManualDispatcher : CoroutineDispatcher() {
    private val queue = ArrayDeque<Runnable>()

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        queue.addLast(block)
    }

    fun runAll() {
        while (queue.isNotEmpty()) queue.removeFirst().run()
    }
}

/** Entrega falsa: guarda o que o disco dizia, por [readDisk], no instante em que cada envio começou. */
private class Deliveries(private val readDisk: () -> List<PendingMessage>) {
    class Call(val message: PendingMessage, val onDisk: List<PendingMessage>) {
        val result = CompletableDeferred<Unit>()
    }

    val calls = mutableListOf<Call>()
    val contents get() = calls.map { it.message.content }

    suspend fun deliver(message: PendingMessage, onProgress: (Long, Long?) -> Unit) {
        val call = Call(message, readDisk())
        calls += call
        call.result.await()
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class OutboxPersistenceTest {
    private val meta = AccountDb(TestResources.driver()).metaQueries

    private fun onDisk() = OutboxStore.decode(meta.get(OutboxStore.KEY).executeAsOneOrNull())

    private fun message(
        id: String,
        status: PendingStatus,
        content: String = "msg $id",
        channel: String = "c1",
        at: Instant = BEFORE,
    ) = PendingMessage(id, channel, content, null, emptyList(), at, status)

    private fun seed(vararg messages: PendingMessage) = meta.put(OutboxStore.KEY, OutboxStore.encode(messages.toList()))

    /** Uma sessão do app sobre o mesmo banco: uma fila nova, que lê o que a anterior deixou no disco. */
    private fun TestScope.session(io: CoroutineDispatcher = StandardTestDispatcher(testScheduler)): Pair<Outbox, Deliveries> {
        val deliveries = Deliveries(::onDisk)
        val outbox = Outbox(backgroundScope, now = { NOW }, store = OutboxStore(meta, backgroundScope, io), deliver = deliveries::deliver)
        backgroundScope.launch { outbox.restore() }
        return outbox to deliveries
    }

    /** Deixa o [io] manual e o teste se revezarem até não haver mais o que rodar. */
    private fun TestScope.drain(io: ManualDispatcher) {
        repeat(5) {
            runCurrent()
            io.runAll()
        }
        runCurrent()
    }

    private fun Outbox.statuses() = pending.value.associate { it.localId to it.status }

    @Test
    fun cadaEstadoVoltaComAsRegrasDaReabertura() = runTest {
        seed(
            message("fila", PendingStatus.Queued, channel = "c1"),
            message("saindo", PendingStatus.Sending, channel = "c2"),
            message("falhou", PendingStatus.Failed(SendFailure.Rejected, "sem permissão"), channel = "c3"),
            message("incerta", PendingStatus.Uncertain, channel = "c4"),
        )
        val (outbox, deliveries) = session()
        runCurrent()

        assertEquals(
            mapOf(
                "fila" to PendingStatus.Sending, // nunca saiu: sai agora
                "saindo" to PendingStatus.Uncertain, // pode ter chegado: espera o usuário
                "falhou" to PendingStatus.Failed(SendFailure.Rejected, "sem permissão"),
                "incerta" to PendingStatus.Uncertain,
            ),
            outbox.statuses(),
        )
        assertEquals(listOf("msg fila"), deliveries.contents) // só a da fila saiu
        // E o disco já conta o que a fila diz agora.
        assertEquals(outbox.pending.value.map { it.localId to it.status }, onDisk().map { it.localId to it.status })
    }

    @Test
    fun oQueEstavaSaindoNuncaSaiSozinhoNemQuandoOCanalAnda() = runTest {
        seed(message("saindo", PendingStatus.Sending), message("atras", PendingStatus.Queued))
        val (outbox, deliveries) = session()
        runCurrent()

        // A incerta segura a fila do canal: a que vinha atrás espera, como numa sessão só.
        assertEquals(mapOf("saindo" to PendingStatus.Uncertain, "atras" to PendingStatus.Queued), outbox.statuses())
        assertTrue(deliveries.calls.isEmpty())

        // O histórico a confirmou: a fila segue e a de trás sai uma vez só.
        assertTrue(outbox.confirm("c1", "msg saindo", null, 0, createdAt = NOW))
        runCurrent()
        assertEquals(listOf("msg atras"), deliveries.contents)
    }

    @Test
    fun oQueEstavaNaFilaSaiUmaVezEOSucessoApagaDoDisco() = runTest {
        seed(message("fila", PendingStatus.Queued))
        val (outbox, deliveries) = session()
        runCurrent()
        assertEquals(1, deliveries.calls.size)
        // Antes do primeiro byte o disco já diz que ela está saindo.
        assertEquals(listOf<PendingStatus>(PendingStatus.Sending), deliveries.calls.single().onDisk.map { it.status })

        deliveries.calls.single().result.complete(Unit)
        runCurrent()

        assertTrue(outbox.pending.value.isEmpty())
        assertNull(meta.get(OutboxStore.KEY).executeAsOneOrNull())
        assertEquals(1, deliveries.calls.size)
    }

    @Test
    fun oDiscoDizSaindoAntesDeCadaEnvioInclusiveNoReenvioManual() = runTest {
        val (outbox, deliveries) = session()
        runCurrent()
        val id = outbox.enqueue("c1", "oi", null, emptyList())
        runCurrent()
        assertEquals(PendingStatus.Sending, deliveries.calls[0].onDisk.single().status)

        deliveries.calls[0].result.completeExceptionally(ApiException(422, "Erro", "não", null))
        runCurrent()
        assertEquals(PendingStatus.Failed(SendFailure.Rejected, "não"), onDisk().single().status)

        assertTrue(outbox.retry(id))
        runCurrent()
        assertEquals(PendingStatus.Sending, deliveries.calls[1].onDisk.single().status)
    }

    @Test
    fun reabrirSemConfirmarNuncaReenviaOQueEstavaSaindo() = runTest {
        val first = Deliveries(::onDisk)
        val outbox = Outbox(backgroundScope, now = { NOW }, store = OutboxStore(meta, backgroundScope, StandardTestDispatcher(testScheduler)), deliver = first::deliver)
        backgroundScope.launch { outbox.restore() }
        runCurrent()
        outbox.enqueue("c1", "a", null, emptyList())
        outbox.enqueue("c1", "b", null, emptyList())
        runCurrent()
        assertEquals(listOf("a"), first.contents) // a saindo, b esperando
        // O processo morre aqui: o disco tem a saindo e b na fila.
        assertEquals(listOf<PendingStatus>(PendingStatus.Sending, PendingStatus.Queued), onDisk().map { it.status })

        val (second, secondDeliveries) = session()
        runCurrent()
        assertEquals(listOf<PendingStatus>(PendingStatus.Uncertain, PendingStatus.Queued), second.pending.value.map { it.status })
        assertTrue(secondDeliveries.calls.isEmpty())

        // Outra sessão logo em seguida lê o mesmo que a segunda gravou.
        val (third, thirdDeliveries) = session()
        runCurrent()
        assertEquals(listOf<PendingStatus>(PendingStatus.Uncertain, PendingStatus.Queued), third.pending.value.map { it.status })
        assertTrue(thirdDeliveries.calls.isEmpty())
    }

    @Test
    fun confirmadaPeloHistoricoSaiDoDisco() = runTest {
        seed(message("incerta", PendingStatus.Uncertain))
        val (outbox, _) = session()
        runCurrent()
        assertEquals(1, onDisk().size)

        assertTrue(outbox.confirm("c1", "msg incerta", null, 0, createdAt = NOW))
        runCurrent()

        assertNull(meta.get(OutboxStore.KEY).executeAsOneOrNull())
    }

    @Test
    fun retiradaPeloUsuarioSaiDoDisco() = runTest {
        seed(message("falhou", PendingStatus.Failed(SendFailure.NotSent)))
        val (outbox, _) = session()
        runCurrent()

        outbox.withdraw("falhou")
        runCurrent()

        assertTrue(outbox.pending.value.isEmpty())
        assertNull(meta.get(OutboxStore.KEY).executeAsOneOrNull())
    }

    @Test
    fun oUsuarioPodeReenviarUmaFalhaQueVoltouDoDisco() = runTest {
        seed(message("falhou", PendingStatus.Failed(SendFailure.RateLimited)))
        val (outbox, deliveries) = session()
        runCurrent()
        assertTrue(deliveries.calls.isEmpty()) // um 429 não se repete sozinho, nem depois de reabrir

        assertTrue(outbox.retry("falhou"))
        runCurrent()
        assertEquals(listOf("msg falhou"), deliveries.contents)
    }

    @Test
    fun idsLocaisNaoSeRepetemEntreSessoes() = runTest {
        val ids = mutableSetOf<String>()
        repeat(3) {
            val (outbox, _) = session()
            runCurrent()
            // As de antes continuam à vista: a nova não pode ter o id de nenhuma delas.
            ids += outbox.enqueue("c1", "oi", null, emptyList())
            runCurrent()
            val shown = outbox.pending.value.map { it.localId }
            assertEquals(shown.size, shown.toSet().size)
            assertTrue(shown.all { it.startsWith("local-") })
        }
        assertEquals(3, ids.size)
    }

    @Test
    fun anexosNaoVaoAoDiscoENemOTextoDeQuemTem() = runTest {
        val (outbox, deliveries) = session()
        runCurrent()
        val file = bytesFile("a.bin", "application/octet-stream", byteArrayOf(1, 2, 3))
        outbox.enqueue("c1", "só com anexo na memória", null, listOf(file))
        outbox.enqueue("c2", "só texto", null, emptyList())
        runCurrent()

        assertEquals(2, outbox.pending.value.size)
        assertEquals(listOf("só texto"), onDisk().map { it.content })
        assertEquals(2, deliveries.calls.size)

        // Só a que tem anexo, sozinha: não há linha nenhuma.
        deliveries.calls[1].result.complete(Unit)
        runCurrent()
        assertNull(meta.get(OutboxStore.KEY).executeAsOneOrNull())
    }

    @Test
    fun oQueFoiMandadoEnquantoALeituraAndavaFicaDepoisDoQueEstavaNoDisco() = runTest {
        seed(message("velha", PendingStatus.Queued))
        val deliveries = Deliveries(::onDisk)
        val outbox = Outbox(backgroundScope, now = { NOW }, store = OutboxStore(meta, backgroundScope, StandardTestDispatcher(testScheduler)), deliver = deliveries::deliver)

        // Antes de o disco ser lido: nada pode sair, e a nova não pode passar à frente da velha.
        outbox.enqueue("c1", "nova", null, emptyList())
        runCurrent()
        assertTrue(deliveries.calls.isEmpty())

        backgroundScope.launch { outbox.restore() }
        runCurrent()
        assertEquals(listOf("msg velha"), deliveries.contents)
        assertEquals(listOf("msg velha", "nova"), outbox.pending.value.map { it.content })
        // O disco só foi escrito depois da leitura: não perdeu a velha nem a nova.
        assertEquals(listOf("msg velha" to PendingStatus.Sending, "nova" to PendingStatus.Queued), onDisk().map { it.content to it.status })

        deliveries.calls[0].result.complete(Unit)
        runCurrent()
        assertEquals(listOf("msg velha", "nova"), deliveries.contents)
    }

    @Test
    fun valorEstragadoNoDiscoComecaComAFilaVaziaESegueFuncionando() = runTest {
        meta.put(OutboxStore.KEY, "{isto não é uma fila")
        val (outbox, deliveries) = session()
        runCurrent()
        assertTrue(outbox.pending.value.isEmpty())

        outbox.enqueue("c1", "oi", null, emptyList())
        runCurrent()

        assertEquals(listOf("oi"), deliveries.contents)
        assertEquals(listOf("oi"), onDisk().map { it.content }) // o lixo foi trocado pela fila de verdade
    }

    @Test
    fun semFilaNoDiscoNaoHaNada() = runTest {
        val (outbox, deliveries) = session()
        runCurrent()

        assertTrue(outbox.pending.value.isEmpty())
        assertTrue(deliveries.calls.isEmpty())
        assertNull(meta.get(OutboxStore.KEY).executeAsOneOrNull())
    }

    @Test
    fun retiradaEnquantoODiscoGravaOSaindoNaoEnviaNada() = runTest {
        val io = ManualDispatcher()
        val (outbox, deliveries) = session(io)
        drain(io) // a leitura do disco e a gravação da fila vazia

        val id = outbox.enqueue("c1", "oi", null, emptyList())
        runCurrent() // o envio parou esperando o disco gravar "saindo"
        assertEquals(PendingStatus.Sending, outbox.pending.value.single().status)
        assertTrue(deliveries.calls.isEmpty())

        outbox.withdraw(id)
        drain(io)

        assertTrue(deliveries.calls.isEmpty()) // retirada antes de sair: nada foi para o servidor
        assertTrue(outbox.pending.value.isEmpty())
        assertNull(meta.get(OutboxStore.KEY).executeAsOneOrNull())
    }

    @Test
    fun flushAntesDeFecharGravaOQueAindaEsperavaOBancoEAReaberturaAAcha() = runTest {
        val io = ManualDispatcher()
        val closing = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val deliveries = Deliveries(::onDisk)
        val outbox = Outbox(closing, now = { NOW }, store = OutboxStore(meta, closing, io), deliver = deliveries::deliver)
        closing.launch { outbox.restore() }
        drain(io)

        // A tela já mostra "Enviando…", mas nenhuma gravação chegou ao banco: o dispatcher de E/S ainda não andou.
        outbox.enqueue("c1", "oi", null, emptyList())
        runCurrent()
        assertEquals(PendingStatus.Sending, outbox.pending.value.single().status)
        assertNull(meta.get(OutboxStore.KEY).executeAsOneOrNull())

        // O fechamento cancela as gravações que esperavam (o pior caso: elas nem começaram) e a fila grava o que tem.
        closing.cancel()
        val flushing = backgroundScope.launch { outbox.flush() }
        drain(io)
        flushing.join()
        assertTrue(deliveries.calls.isEmpty()) // nada saiu: o envio também foi cancelado antes de começar

        val (reopened, again) = session()
        runCurrent()
        assertEquals(listOf<PendingStatus>(PendingStatus.Uncertain), reopened.pending.value.map { it.status })
        assertEquals("oi", reopened.pending.value.single().content)
        assertTrue(again.calls.isEmpty())
    }

    @Test
    fun flushSemNadaEsperandoNaoMudaODisco() = runTest {
        seed(message("falhou", PendingStatus.Failed(SendFailure.NotSent)))
        val (outbox, _) = session()
        runCurrent()

        outbox.flush()

        assertEquals(listOf("falhou"), onDisk().map { it.localId })
    }

    @Test
    fun flushSemArmazenamentoNaoFazNada() = runTest {
        Outbox(backgroundScope, now = { NOW }, deliver = Deliveries(::onDisk)::deliver).flush()
    }

    @Test
    fun bancoQueNaoLeSegueSoComAMemoriaEAindaEnvia() = runTest {
        val driver = TestResources.driver()
        val brokenMeta = AccountDb(driver).metaQueries
        driver.close()
        val deliveries = Deliveries(::onDisk)
        val outbox = Outbox(backgroundScope, now = { NOW }, store = OutboxStore(brokenMeta, backgroundScope, StandardTestDispatcher(testScheduler)), deliver = deliveries::deliver)
        backgroundScope.launch { outbox.restore() }
        runCurrent()

        outbox.enqueue("c1", "oi", null, emptyList())
        runCurrent()

        assertEquals(listOf("oi"), deliveries.contents)
        assertEquals(PendingStatus.Sending, outbox.pending.value.single().status)
    }
}
