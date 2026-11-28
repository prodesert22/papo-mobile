package chat.papo.mobile

import chat.papo.mobile.account.ServerUrl
import chat.papo.mobile.data.api.MemoryCookieStore
import chat.papo.mobile.data.api.PapoClient
import chat.papo.mobile.data.ws.WsClient
import chat.papo.mobile.data.ws.WsState
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondOk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * "Tentar reconectar" na conversa sem nada guardado: o tempo real recomeça na hora em vez de esperar a vez. O motor falso
 * não abre WebSocket, então cada tentativa falha e passa pela conferência da sessão, que o teste conta.
 */
class WsClientReconnectTest {
    private val client = PapoClient(MockEngine { respondOk() }, ServerUrl("https://papo.test"), MemoryCookieStore("jwt"))
    private val checks = AtomicInteger()

    @AfterTest
    fun tearDown() = client.close()

    /** Tempo real que, depois de cada falha, conta a conferência e espera [answer] (que nunca vem por padrão). */
    private fun TestScope.socket(answer: CompletableDeferred<Boolean> = CompletableDeferred()) =
        WsClient(client, backgroundScope, sessionStillValid = {
            checks.incrementAndGet()
            answer.await()
        })

    @Test
    fun reconectarAgoraRecomecaATentativaPresa() = runTest {
        val ws = socket()
        ws.start()
        TestResources.waitUntil { checks.get() == 1 }
        assertEquals(WsState.Disconnected, ws.state.value)

        // A primeira tentativa segue presa na conferência: o pedido a abandona e tenta de novo.
        ws.reconnectNow()
        TestResources.waitUntil { checks.get() == 2 }
    }

    @Test
    fun comOTempoRealDesligadoNaoFazNada() = runTest {
        val ws = socket()
        ws.reconnectNow()
        withContext(Dispatchers.Default) { delay(200) }
        assertEquals(0, checks.get())
        assertEquals(WsState.Disconnected, ws.state.value)
    }

    @Test
    fun comASessaoVencidaNaoReconecta() = runTest {
        val ws = socket(CompletableDeferred(false))
        ws.start()
        TestResources.waitUntil { ws.state.value == WsState.Unauthorized }

        // Quem resolve é entrar de novo; reconectar com o cookie vencido só gastaria o limite de /auth (regra 15).
        ws.reconnectNow()
        withContext(Dispatchers.Default) { delay(200) }
        assertEquals(1, checks.get())
        assertEquals(WsState.Unauthorized, ws.state.value)
    }
}
