package chat.papo.mobile

import chat.papo.mobile.ui.media.TransferProgress
import chat.papo.mobile.ui.media.ViewerAction
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ViewerActionTest {
    @Test
    fun oProgressoAndaDeUmPontoPercentualEmUmEZeraNoFim() = runTest {
        val gate = CompletableDeferred<Unit>()
        var report: ((Long, Long?) -> Unit)? = null
        var result: Boolean? = null
        val action = ViewerAction(this, onDone = { result = it }) { onProgress ->
            report = onProgress
            gate.await()
            true
        }

        action.start()
        runCurrent()
        assertTrue(action.busy)
        assertNull(action.progress, "antes do primeiro aviso não se sabe quanto chegou")

        val send = report!!
        send(500, 1_000)
        assertEquals(TransferProgress(500, 1_000), action.progress)
        send(505, 1_000)
        assertEquals(TransferProgress(500, 1_000), action.progress, "menos de um ponto percentual não redesenha")
        send(510, 1_000)
        assertEquals(TransferProgress(510, 1_000), action.progress)
        send(1_000, 1_000)
        assertEquals(1f, action.progress?.fraction, "o fim sempre aparece")

        gate.complete(Unit)
        runCurrent()
        assertFalse(action.busy)
        assertNull(action.progress)
        assertEquals(true, result)
    }

    @Test
    fun semTotalConhecidoOAnelGiraSemPorcentagem() = runTest {
        val gate = CompletableDeferred<Unit>()
        var report: ((Long, Long?) -> Unit)? = null
        val action = ViewerAction(this, onDone = {}) { onProgress ->
            report = onProgress
            gate.await()
            true
        }
        action.start()
        runCurrent()

        val send = report!!
        send(4_096, null)
        assertNull(action.progress)
        send(4_096, 0)
        assertNull(action.progress)

        gate.complete(Unit)
        runCurrent()
    }

    @Test
    fun falhaContaComoNaoTerDadoCertoEZeraOProgresso() = runTest {
        var result: Boolean? = null
        val action = ViewerAction(this, onDone = { result = it }) { onProgress ->
            onProgress(10, 100)
            error("sem rede")
        }
        action.start()
        runCurrent()

        assertEquals(false, result)
        assertFalse(action.busy)
        assertNull(action.progress)
    }

    @Test
    fun aFracaoEOQueChegouSobreOTotal() {
        assertEquals(1f, TransferProgress(1_000, 1_000).fraction)
        assertEquals(0.25f, TransferProgress(250, 1_000).fraction)
    }
}
