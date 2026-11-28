package chat.papo.mobile

import chat.papo.mobile.data.ws.WsClient
import chat.papo.mobile.data.ws.WsCommand
import chat.papo.mobile.data.ws.WsEvent
import chat.papo.mobile.data.ws.WsState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * O laço do tempo real: liga, desliga, tenta de novo com espera crescente e só para de vez quando a sessão acaba. A
 * conexão é de mentira ([FakeRealtime]) e o relógio é o virtual do teste, que também mede quanto cada conexão durou.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WsClientTest {
    private val fake = FakeRealtime()

    /** As falhas seguidas que o cliente informou ao pedir cada espera. */
    private val waitsAsked = ArrayList<Int>()

    private fun TestScope.client(backoff: (Int) -> Duration = { it.seconds }): WsClient =
        fake.client(backgroundScope, testScheduler.timeSource) { failures ->
            waitsAsked += failures
            backoff(failures)
        }

    /** Deixa passar [time] do relógio virtual e roda o que ficou pronto. */
    private fun TestScope.pass(time: Duration) {
        advanceTimeBy(time)
        runCurrent()
    }

    @Test
    fun ligarConectaEContaAConexao() = runTest {
        val ws = client()
        runCurrent()
        assertEquals(WsState.Disconnected, ws.state.value)
        assertEquals(0, fake.attempts.get())

        ws.start()
        runCurrent()

        assertEquals(WsState.Connected, ws.state.value)
        assertEquals(1, ws.connections.value)
        assertEquals(1, fake.links.size)
    }

    @Test
    fun ligarDeNovoComAConexaoDePeNaoAbreOutra() = runTest {
        val ws = client()
        ws.start()
        runCurrent()

        ws.start()
        runCurrent()

        assertEquals(1, fake.attempts.get())
        assertFalse(fake.link.closed)
    }

    @Test
    fun desligarFechaAConexaoELigarAbreOutra() = runTest {
        val ws = client()
        ws.start()
        runCurrent()

        ws.stop()
        runCurrent()
        assertEquals(WsState.Disconnected, ws.state.value)
        assertTrue(fake.links[0].closed)

        ws.start()
        runCurrent()
        assertEquals(WsState.Connected, ws.state.value)
        assertEquals(2, ws.connections.value)
        assertFalse(fake.links[1].closed)
    }

    /** O app foi ao segundo plano e voltou antes de o desligar terminar: o religar não pode ser desfeito por ele. */
    @Test
    fun desligarELigarEmSeguidaDeixaUmaSoConexaoDePe() = runTest {
        val ws = client()
        ws.start()
        runCurrent()

        ws.stop()
        ws.start()
        runCurrent()

        assertEquals(WsState.Connected, ws.state.value)
        assertEquals(2, fake.links.size)
        assertTrue(fake.links[0].closed)
        assertFalse(fake.links[1].closed)
        // E continua de pé: nada mais mexe nela.
        pass(5.seconds)
        assertEquals(WsState.Connected, ws.state.value)
        assertEquals(2, fake.attempts.get())
    }

    @Test
    fun ligarEDesligarEmSeguidaNaoDeixaConexaoAberta() = runTest {
        val ws = client()

        ws.start()
        ws.stop()
        runCurrent()
        pass(5.seconds)

        assertEquals(WsState.Disconnected, ws.state.value)
        assertTrue(fake.links.all { it.closed })
    }

    @Test
    fun desligarNoMeioDaTentativaNaoDeixaConexaoAberta() = runTest {
        val gate = CompletableDeferred<Unit>()
        fake.gate = gate
        val ws = client()
        ws.start()
        runCurrent()
        assertEquals(WsState.Connecting, ws.state.value)

        ws.stop()
        runCurrent()
        gate.complete(Unit)
        runCurrent()

        assertEquals(WsState.Disconnected, ws.state.value)
        assertTrue(fake.links.isEmpty())
    }

    @Test
    fun falhaTentaDeNovoComEsperaCrescente() = runTest {
        fake.failure = { IOException("sem rede") }
        val ws = client()
        ws.start()
        runCurrent()
        assertEquals(1, fake.attempts.get())
        assertEquals(WsState.Disconnected, ws.state.value)

        pass(1.seconds)
        assertEquals(2, fake.attempts.get())
        pass(1.seconds)
        assertEquals(2, fake.attempts.get())
        pass(1.seconds)
        assertEquals(3, fake.attempts.get())
        assertEquals(listOf(1, 2, 3), waitsAsked)

        fake.failure = null
        pass(3.seconds)
        assertEquals(WsState.Connected, ws.state.value)
        assertEquals(1, ws.connections.value)
    }

    /**
     * O defeito que deixava o app preso em "tentando reconectar": uma falha com a sessão ainda de pé (o handshake
     * recusado com 401 porque a renovação levou 429, por exemplo) nunca encerra o laço.
     */
    @Test
    fun falhaComASessaoDePeNuncaParaOLaco() = runTest {
        fake.failure = { IllegalStateException("Handshake exception, expected status code 101 but was 401") }
        val ws = client { 1.seconds }
        ws.start()
        runCurrent()

        pass(30.seconds)

        assertEquals(31, fake.attempts.get())
        assertEquals(WsState.Disconnected, ws.state.value)
        fake.failure = null
        pass(1.seconds)
        assertEquals(WsState.Connected, ws.state.value)
    }

    @Test
    fun semSessaoNaoTentaESoLigarDeNovoRecomeca() = runTest {
        fake.session = false
        val ws = client()
        ws.start()
        runCurrent()
        assertEquals(WsState.Unauthorized, ws.state.value)
        assertEquals(0, fake.attempts.get())

        // Quem resolve é entrar de novo: apressar não tenta nada.
        ws.reconnectNow()
        pass(60.seconds)
        assertEquals(0, fake.attempts.get())
        assertEquals(WsState.Unauthorized, ws.state.value)

        fake.session = true
        ws.start()
        runCurrent()
        assertEquals(WsState.Connected, ws.state.value)
    }

    /** A renovação disse que a sessão acabou durante a tentativa: o laço para sem esperar a vez seguinte. */
    @Test
    fun sessaoQueAcabaNaTentativaParaOLaco() = runTest {
        fake.failure = {
            fake.session = false
            IOException("401")
        }
        val ws = client()
        ws.start()
        runCurrent()

        assertEquals(WsState.Unauthorized, ws.state.value)
        pass(60.seconds)
        assertEquals(1, fake.attempts.get())
    }

    @Test
    fun reconectarAgoraNaoEsperaAVez() = runTest {
        fake.failure = { IOException("sem rede") }
        val ws = client { 60.seconds }
        ws.start()
        runCurrent()
        assertEquals(1, fake.attempts.get())

        ws.reconnectNow()
        runCurrent()
        assertEquals(2, fake.attempts.get())
    }

    @Test
    fun reconectarAgoraAbandonaATentativaSemResposta() = runTest {
        fake.gate = CompletableDeferred()
        val ws = client()
        ws.start()
        runCurrent()
        assertEquals(WsState.Connecting, ws.state.value)

        fake.gate = null
        ws.reconnectNow()
        runCurrent()

        assertEquals(2, fake.attempts.get())
        assertEquals(WsState.Connected, ws.state.value)
        assertEquals(1, fake.links.size)
    }

    @Test
    fun reconectarAgoraComAConexaoDePeOuDesligadoNaoFazNada() = runTest {
        val ws = client()
        ws.reconnectNow()
        runCurrent()
        assertEquals(0, fake.attempts.get())
        assertEquals(WsState.Disconnected, ws.state.value)

        ws.start()
        runCurrent()
        ws.reconnectNow()
        runCurrent()
        assertEquals(1, fake.attempts.get())
        assertFalse(fake.link.closed)
    }

    @Test
    fun tentativaSemRespostaEAbandonadaERefeita() = runTest {
        fake.gate = CompletableDeferred()
        val ws = client()
        ws.start()
        runCurrent()

        // O limite de uma tentativa é 30 s; depois dele vem a espera de uma falha (1 s) e a tentativa seguinte.
        pass(29.seconds)
        assertEquals(1, fake.attempts.get())
        fake.gate = null
        pass(2.seconds)

        assertEquals(2, fake.attempts.get())
        assertEquals(WsState.Connected, ws.state.value)
    }

    @Test
    fun aQuedaReconectaEAConexaoNovaEContada() = runTest {
        val ws = client { 1.seconds }
        ws.start()
        runCurrent()
        pass(20.seconds)

        fake.link.drop(IOException("Connection reset"))
        runCurrent()
        assertEquals(WsState.Disconnected, ws.state.value)
        assertTrue(fake.links[0].closed)

        // A conexão durou mais que o mínimo: a espera recomeça da primeira.
        assertEquals(listOf(0), waitsAsked)
        pass(1.seconds)
        assertEquals(WsState.Connected, ws.state.value)
        assertEquals(2, ws.connections.value)
    }

    /** O servidor que aceita e derruba em seguida não vira um laço apertado: cada queda rápida conta como falha. */
    @Test
    fun conexaoQueCaiLogoNaoZeraAEspera() = runTest {
        val ws = client()
        ws.start()
        runCurrent()

        fake.link.drop()
        runCurrent()
        pass(1.seconds)
        fake.link.drop()
        runCurrent()
        pass(2.seconds)
        fake.link.drop()
        runCurrent()

        assertEquals(listOf(1, 2, 3), waitsAsked)
        assertEquals(3, ws.connections.value)
    }

    @Test
    fun oSilencioDoServidorFechaAConexaoEReconecta() = runTest {
        val ws = client()
        ws.start()
        runCurrent()
        val first = fake.link

        // Heartbeat a cada 25 s; depois de 70 s sem receber nada a conexão é dada como morta.
        pass(50.seconds)
        assertEquals(2, first.sent.size)
        assertFalse(first.closed)
        pass(25.seconds)
        assertTrue(first.closed)

        pass(1.seconds)
        assertEquals(WsState.Connected, ws.state.value)
        assertEquals(2, ws.connections.value)
    }

    @Test
    fun oQueOServidorMandaAdiaOSilencio() = runTest {
        val ws = client()
        ws.start()
        runCurrent()
        val link = fake.link

        repeat(6) {
            pass(25.seconds)
            link.receive("""{"type":"heartbeat_ack"}""")
            runCurrent()
        }

        assertFalse(link.closed)
        assertEquals(WsState.Connected, ws.state.value)
        assertEquals(1, ws.connections.value)
    }

    @Test
    fun osEventosChegamEOEnvioUsaAConexaoAberta() = runTest {
        val ws = client()
        val seen = ArrayList<WsEvent>()
        backgroundScope.launch { ws.events.collect { seen += it } }
        assertFalse(ws.send(WsCommand.Heartbeat))

        ws.start()
        runCurrent()
        fake.link.receive("""{"type":"heartbeat_ack"}""")
        fake.link.receive("isto não é um evento")
        runCurrent()
        assertEquals(listOf<WsEvent>(WsEvent.HeartbeatAck), seen)

        assertTrue(ws.send(WsCommand.Heartbeat))
        assertEquals(listOf(WsCommand.encode(WsCommand.Heartbeat)), fake.link.sent)

        ws.stop()
        runCurrent()
        assertFalse(ws.send(WsCommand.Heartbeat))
    }
}
