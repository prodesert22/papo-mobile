package chat.papo.mobile

import chat.papo.mobile.chat.EmbedForm
import chat.papo.mobile.chat.EmbedFormMedia
import chat.papo.mobile.chat.Outbox
import chat.papo.mobile.chat.OutboxStore
import chat.papo.mobile.chat.PendingMessage
import chat.papo.mobile.chat.PendingStatus
import chat.papo.mobile.chat.toOutgoing
import chat.papo.mobile.data.api.EmbedInput
import chat.papo.mobile.data.api.OutgoingEmbed
import chat.papo.mobile.data.api.OutgoingFile
import chat.papo.mobile.data.db.account.AccountDb
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val NOW = Instant.parse("2026-03-01T12:00:00Z")

/** A fila de envio com embeds: o que vai ao disco, o que volta, a confirmação e o envio. */
@OptIn(ExperimentalCoroutinesApi::class)
class OutboxEmbedTest {
    private val meta = AccountDb(TestResources.driver()).metaQueries

    private fun onDisk() = OutboxStore.decode(meta.get(OutboxStore.KEY).executeAsOneOrNull())

    private val links = OutgoingEmbed(EmbedInput(title = "Olá", description = "texto"))

    private fun withPicture(size: Long? = 3) = EmbedForm(
        title = "foto",
        image = EmbedFormMedia(file = OutgoingFile("f.png", "image/png", size, open = { ByteReadChannel(byteArrayOf(1, 2, 3)) })),
    ).toOutgoing()!!

    private class Sent(val message: PendingMessage, val result: CompletableDeferred<Unit> = CompletableDeferred())

    private fun TestScope.session(): Pair<Outbox, MutableList<Sent>> {
        val calls = mutableListOf<Sent>()
        val outbox = Outbox(
            backgroundScope,
            now = { NOW },
            store = OutboxStore(meta, backgroundScope, StandardTestDispatcher(testScheduler)),
            deliver = { message, _ -> Sent(message).also { calls += it }.result.await() },
        )
        backgroundScope.launch { outbox.restore() }
        runCurrent()
        return outbox to calls
    }

    @Test
    fun mensagemSoDeEmbedComEnderecosVaiAoDiscoEVoltaIgual() = runTest {
        val (outbox, calls) = session()
        outbox.enqueue("c1", "", null, emptyList(), listOf(links))
        runCurrent()

        val saved = onDisk().single()
        assertEquals("", saved.content)
        assertEquals(listOf(links.input), saved.embeds.map { it.input })
        assertTrue(saved.uploads.isEmpty())
        assertEquals(PendingStatus.Sending, saved.status) // o disco já diz "saindo" antes do primeiro byte
        assertEquals(1, calls.size)
        assertEquals(listOf(links.input), calls.single().message.embeds.map { it.input })
    }

    @Test
    fun oEmbedGuardadoVoltaNaProximaSessaoComOTextoJuntoEComoIncertoSeEstavaSaindo() = runTest {
        val (first, _) = session()
        first.enqueue("c1", "veja", "m0", emptyList(), listOf(links))
        runCurrent()

        val (second, calls) = session()

        val restored = second.pending.value.single()
        assertEquals("veja", restored.content)
        assertEquals("m0", restored.replyToId)
        assertEquals(listOf(links.input), restored.embeds.map { it.input })
        assertEquals(PendingStatus.Uncertain, restored.status) // estava saindo: pode ter chegado
        assertTrue(calls.isEmpty())
    }

    @Test
    fun embedQueCitaArquivoDaGaleriaNuncaVaiAoDiscoNemOTextoSozinho() = runTest {
        val (outbox, calls) = session()
        outbox.enqueue("c1", "texto", null, emptyList(), listOf(withPicture()))
        outbox.enqueue("c2", "outro", null, emptyList(), listOf(links))
        runCurrent()

        // A mensagem com arquivo fica de fora inteira; a outra segue.
        assertEquals(listOf("outro"), onDisk().map { it.content })
        assertEquals(2, calls.size) // canais diferentes: as duas saem
    }

    @Test
    fun oProgressoDoEnvioContaOsArquivosDoEmbed() = runTest {
        val (outbox, _) = session()
        outbox.enqueue("c1", "", null, emptyList(), listOf(withPicture(size = 3)))
        outbox.enqueue("c2", "", null, emptyList(), listOf(links))
        outbox.enqueue("c3", "", null, emptyList(), listOf(withPicture(size = null)))
        runCurrent()

        val byChannel = outbox.pending.value.associateBy { it.channelId }
        assertEquals(0f, byChannel.getValue("c1").progress) // tamanho conhecido: a barra começa em zero
        assertNull(byChannel.getValue("c2").progress) // sem arquivo não há o que medir
        assertNull(byChannel.getValue("c3").progress) // tamanho desconhecido: barra indeterminada
    }

    @Test
    fun aMensagemSoDeEmbedEConfirmadaPeloEcoSemTextoESeuAnexoDeEmbedNaoContaComoAnexo() = runTest {
        val (outbox, _) = session()
        outbox.enqueue("c1", "", null, emptyList(), listOf(withPicture()))
        runCurrent()

        // O servidor não devolve o arquivo que o embed cita como anexo da mensagem.
        assertTrue(outbox.confirm("c1", null, null, attachmentCount = 0))
        assertTrue(outbox.pending.value.isEmpty())
    }

    @Test
    fun umAnexoAMaisNoEcoNaoConfirmaAMensagemDeEmbed() = runTest {
        val (outbox, _) = session()
        outbox.enqueue("c1", "", null, emptyList(), listOf(withPicture()))
        runCurrent()

        assertEquals(false, outbox.confirm("c1", null, null, attachmentCount = 1))
        assertEquals(1, outbox.pending.value.size)
    }

    // ---- o que o disco aceita ao ler ----

    private fun stored(embeds: String?, content: String = "", state: String = "queued"): String {
        val field = embeds?.let { ""","embeds":${kotlinx.serialization.json.JsonPrimitive(it)}""" }.orEmpty()
        return """[{"id":"a","channel":"c1","content":"$content","at":"2026-03-01T11:00:00Z","state":"$state"$field}]"""
    }

    @Test
    fun entradaSemTextoMasComEmbedValeEEntradaSemNadaNao() {
        assertEquals(1, OutboxStore.decode(stored("""[{"title":"t"}]""")).size)
        assertTrue(OutboxStore.decode(stored(null)).isEmpty()) // sem texto, sem anexo e sem embed: não existe
        assertTrue(OutboxStore.decode(stored("[]")).isEmpty())
    }

    @Test
    fun entradaComEmbedQueCitaArquivoOuComJsonEstragadoOuDemaisECaiFora() {
        assertTrue(OutboxStore.decode(stored("""[{"title":"t","image":{"attachment_name":"embed-image.png"}}]""")).isEmpty())
        assertTrue(OutboxStore.decode(stored("""[{"title":"t","thumbnail":{"attachment_name":"x.png"}}]""")).isEmpty())
        assertTrue(OutboxStore.decode(stored("não é json")).isEmpty())
        assertTrue(OutboxStore.decode(stored("""{"title":"t"}""")).isEmpty()) // um objeto, não uma lista
        assertTrue(OutboxStore.decode(stored(List(11) { """{"title":"t"}""" }.joinToString(",", "[", "]"))).isEmpty())
        assertEquals(10, OutboxStore.decode(stored(List(10) { """{"title":"t"}""" }.joinToString(",", "[", "]"))).single().embeds.size)
    }

    @Test
    fun filaGravadaAntesDosEmbedsContinuaLendo() {
        val old = """[{"id":"a","channel":"c1","content":"oi","at":"2026-03-01T11:00:00Z","state":"queued"}]"""
        val message = OutboxStore.decode(old).single()
        assertEquals("oi", message.content)
        assertTrue(message.embeds.isEmpty())
    }

    @Test
    fun oEmbedSobreviveAoCodificarEDecodificar() {
        val message = PendingMessage("a", "c1", "", null, emptyList(), NOW, PendingStatus.Queued, embeds = listOf(links))
        assertEquals(listOf(links.input), OutboxStore.decode(OutboxStore.encode(listOf(message))).single().embeds.map { it.input })
    }
}
