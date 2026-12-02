package chat.papo.mobile

import chat.papo.mobile.chat.IncomingShare
import chat.papo.mobile.chat.ShareRequests
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

/** A fila dos compartilhamentos: um à espera de destino por vez, e a entrega só à conversa escolhida. */
class ShareRequestsTest {
    private fun share(text: String) = IncomingShare(text, fileCount = 0) { emptyList() }

    @Test
    fun umNovoTomaOLugarDoQueEspera() {
        val requests = ShareRequests()
        val first = share("um")
        val second = share("dois")

        requests.submit(first)
        requests.submit(second)

        assertSame(second, requests.pending.value)
    }

    @Test
    fun desistirDeUmAntigoNaoTiraONovo() {
        val requests = ShareRequests()
        val first = share("um")
        val second = share("dois")
        requests.submit(first)
        requests.submit(second)

        requests.discard(first)
        assertSame(second, requests.pending.value)

        requests.discard(second)
        assertNull(requests.pending.value)
    }

    @Test
    fun entregaSoParaAConversaEscolhidaEUmaVez() {
        val requests = ShareRequests()
        val shared = share("link")
        requests.submit(shared)

        requests.deliver(shared, "conta-a", "canal-1")

        assertNull(requests.pending.value)
        // O mesmo id de canal em outra conta é outra conversa (regra 4).
        assertNull(requests.take("conta-b", "canal-1"))
        assertNull(requests.take("conta-a", "canal-2"))
        assertSame(shared, requests.take("conta-a", "canal-1"))
        assertNull(requests.take("conta-a", "canal-1"))
        assertNull(requests.delivered.value)
    }

    @Test
    fun entregarOQueJaNaoEsperaNaoFazNada() {
        val requests = ShareRequests()
        val old = share("velho")
        val current = share("novo")
        requests.submit(old)
        requests.submit(current)

        requests.deliver(old, "conta-a", "canal-1")

        assertSame(current, requests.pending.value)
        assertNull(requests.delivered.value)
    }

    @Test
    fun compartilhamentoSabeSeTemArquivos() {
        assertEquals(false, share("só texto").hasFiles)
        assertEquals(true, IncomingShare(null, fileCount = 2) { emptyList() }.hasFiles)
    }
}
