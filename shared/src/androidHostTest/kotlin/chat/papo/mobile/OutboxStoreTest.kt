package chat.papo.mobile

import chat.papo.mobile.chat.OutboxStore
import chat.papo.mobile.chat.PendingMessage
import chat.papo.mobile.chat.PendingStatus
import chat.papo.mobile.chat.SendFailure
import chat.papo.mobile.data.db.account.AccountDb
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class OutboxStoreTest {
    private val at = Instant.parse("2026-03-01T12:00:00.123Z")
    private val driver = TestResources.driver()
    private val meta = AccountDb(driver).metaQueries

    private fun TestScope.store() = OutboxStore(meta, backgroundScope, StandardTestDispatcher(testScheduler))

    private fun message(
        id: String,
        status: PendingStatus = PendingStatus.Queued,
        content: String = "oi $id",
        channel: String = "c1",
        replyTo: String? = null,
    ) = PendingMessage(id, channel, content, replyTo, emptyList(), at, status)

    private fun raw() = meta.get(OutboxStore.KEY).executeAsOneOrNull()

    private fun entry(state: String, id: String = "a", at: String = "2026-03-01T12:00:00Z", content: String = "oi", extra: String = "") =
        """{"id":"$id","channel":"c1","content":"$content","at":"$at","state":"$state"$extra}"""

    @Test
    fun cadaEstadoVoltaComoFoiGravadoComTodosOsCampos() = runTest {
        val store = store()
        val all = listOf(
            message("q"),
            message("s", PendingStatus.Sending, replyTo = "m1"),
            message("f", PendingStatus.Failed(SendFailure.Rejected, "sem permissão")),
            message("n", PendingStatus.Failed(SendFailure.NotSent)),
            message("u", PendingStatus.Uncertain, channel = "c2"),
        )
        store.save(all)
        runCurrent()

        assertEquals(all, store.load())
        assertEquals(all, OutboxStore.decode(raw()))
    }

    @Test
    fun todoMotivoDeFalhaSobreviveAoDisco() = runTest {
        val store = store()
        val all = SendFailure.entries.mapIndexed { i, reason -> message("f$i", PendingStatus.Failed(reason, if (reason == SendFailure.Rejected) "porque" else null)) }
        store.save(all)
        runCurrent()

        assertEquals(all, store.load())
    }

    @Test
    fun mensagemComAnexoFicaInteiraDeFora() = runTest {
        val store = store()
        val withFile = message("anexo", content = "texto com arquivo").copy(files = listOf(bytesFile("a.bin", "application/octet-stream", byteArrayOf(1))))
        store.save(listOf(message("antes"), withFile, message("depois")))
        runCurrent()

        assertEquals(listOf("antes", "depois"), store.load().map { it.localId })
        assertTrue("texto com arquivo" !in raw()!!, "nem o texto da mensagem com anexo vai ao disco")
    }

    @Test
    fun soAsCemMaisNovasFicamNoDisco() = runTest {
        val store = store()
        store.save((1..105).map { message("m$it") })
        runCurrent()

        val stored = store.load()
        assertEquals(OutboxStore.MAX_STORED, stored.size)
        assertEquals("m6", stored.first().localId)
        assertEquals("m105", stored.last().localId)
    }

    @Test
    fun exatamenteOLimiteNaoCortaNada() = runTest {
        val store = store()
        store.save((1..OutboxStore.MAX_STORED).map { message("m$it") })
        runCurrent()

        assertEquals("m1", store.load().first().localId)
    }

    @Test
    fun filaVaziaApagaALinha() = runTest {
        val store = store()
        store.save(listOf(message("a")))
        runCurrent()
        assertTrue(raw() != null)

        store.save(emptyList())
        runCurrent()
        assertNull(raw())
        assertEquals(emptyList(), store.load())
    }

    @Test
    fun semLinhaNaoHaFila() = runTest {
        assertEquals(emptyList(), store().load())
    }

    @Test
    fun valorEstragadoDaFilaVazia() {
        for (value in listOf("", "{nope", "not json", "{}", """{"id":"a"}""", """[{"id":"a"}]""", """[1,2]""", "null")) {
            assertEquals(emptyList(), OutboxStore.decode(value), value)
        }
        assertEquals(emptyList(), OutboxStore.decode(null))
    }

    @Test
    fun valorEstragadoNoBancoNaoQuebraACarga() = runTest {
        meta.put(OutboxStore.KEY, "{nope")
        assertEquals(emptyList(), store().load())
    }

    @Test
    fun entradaEstragadaCaiSozinhaEAsOutrasFicam() {
        val list = "[" + listOf(
            entry("queued", id = "boa1"),
            entry("voando", id = "estado"), // estado que não existe
            entry("queued", id = "hora", at = "ontem"),
            entry("queued", id = "vazia", content = "   "),
            entry("queued", id = "grande", content = "x".repeat(2 * 8192 + 1)),
            entry("queued", id = "x".repeat(129)),
            entry("queued", id = "", content = "sem id"),
            entry("queued", id = "resp", extra = ",\"replyTo\":\"\""), // resposta a um id vazio
            entry("uncertain", id = "boa2"),
        ).joinToString(",") + "]"

        assertEquals(listOf("boa1", "boa2"), OutboxStore.decode(list).map { it.localId })
    }

    @Test
    fun idRepetidoFicaUmaVezSo() {
        val list = "[" + listOf(entry("queued", id = "a", content = "um"), entry("uncertain", id = "a", content = "dois")).joinToString(",") + "]"

        assertEquals(listOf("um"), OutboxStore.decode(list).map { it.content })
    }

    @Test
    fun falhaComMotivoDesconhecidoVoltaIncertaParaNuncaVirarReenvio() {
        val list = "[" + entry("failed", extra = ",\"reason\":\"FuturoMotivo\"") + "]"

        assertEquals(listOf<PendingStatus>(PendingStatus.Uncertain), OutboxStore.decode(list).map { it.status })
    }

    @Test
    fun camposDesconhecidosDeOutraVersaoSaoIgnorados() {
        val list = "[" + entry("queued", extra = ",\"novo\":42") + "]"

        assertEquals(listOf("a"), OutboxStore.decode(list).map { it.localId })
    }

    @Test
    fun aHoraDoEnvioNaoPerdePrecisao() {
        val decoded = OutboxStore.decode(OutboxStore.encode(listOf(message("a"))))

        assertEquals(at, decoded.single().enqueuedAt)
    }

    @Test
    fun oQueChegaNoMeioDaGravacaoTomaOLugarDoQueEsperava() = runTest {
        val store = store()
        store.save(listOf(message("a")))
        store.save(listOf(message("a"), message("b")))
        runCurrent()

        assertEquals(listOf("a", "b"), store.load().map { it.localId })
    }

    @Test
    fun valorIgualAoUltimoNaoVaiDeNovoAoBanco() = runTest {
        val store = store()
        val list = listOf(message("a"))
        store.save(list)
        runCurrent()
        meta.remove(OutboxStore.KEY)

        store.save(list) // o mesmo valor: nada mudou, então nada é gravado
        runCurrent()
        assertNull(raw())

        store.save(list + message("b"))
        runCurrent()
        assertEquals(listOf("a", "b"), store.load().map { it.localId })
    }

    @Test
    fun flushEsperaOBancoTerOValor() = runTest {
        val store = store()
        store.save(listOf(message("a")))
        assertNull(raw()) // a gravação roda no dispatcher de E/S, que ainda não andou

        store.flush()

        assertEquals(listOf("a"), OutboxStore.decode(raw()).map { it.localId })
    }

    @Test
    fun bancoQueFalhaNaoQuebraAGravacao() = runTest {
        val store = store()
        driver.close()

        store.save(listOf(message("a")))
        runCurrent()
        store.flush() // sem exceção: o envio não pode depender de a fila ter chegado ao disco
    }
}
