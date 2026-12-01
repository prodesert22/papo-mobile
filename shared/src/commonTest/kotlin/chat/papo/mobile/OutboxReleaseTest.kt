package chat.papo.mobile

import chat.papo.mobile.chat.Outbox
import chat.papo.mobile.chat.PendingStatus
import chat.papo.mobile.data.api.ApiException
import chat.papo.mobile.data.api.OutgoingFile
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A fila é a dona da memória dos arquivos das mensagens dela: solta quando a mensagem sai, e nunca com o envio lendo. */
@OptIn(ExperimentalCoroutinesApi::class)
class OutboxReleaseTest {
    private var released = 0
    private var result = CompletableDeferred<Unit>()

    private fun file() = OutgoingFile("a.mp4", "video/mp4", 3, open = { ByteReadChannel(byteArrayOf(1, 2, 3)) }, release = { released++ })

    private fun TestScope.outbox(scope: CoroutineScope = backgroundScope) = Outbox(scope) { _, onProgress ->
        onProgress(0, 3)
        result.await()
    }

    @Test
    fun mensagemEnviadaSoltaOArquivo() = runTest {
        val outbox = outbox()
        outbox.enqueue("c1", "", null, listOf(file()))
        runCurrent()
        assertEquals(0, released)

        result.complete(Unit)
        runCurrent()

        assertTrue(outbox.pending.value.isEmpty())
        assertTrue(released > 0)
    }

    @Test
    fun mensagemQueFalhouGuardaOArquivoParaOReenvioEDescartarOSolta() = runTest {
        val outbox = outbox()
        val id = outbox.enqueue("c1", "", null, listOf(file()))
        runCurrent()
        result.completeExceptionally(ApiException(403, "Proibido", null, null))
        runCurrent()
        assertIs<PendingStatus.Failed>(outbox.pending.value.single().status)
        assertEquals(0, released)

        outbox.withdraw(id)

        assertTrue(released > 0)
    }

    @Test
    fun mensagemNaFilaQueEDescartadaSoltaOArquivoSemMexerNoDaQueEstaSaindo() = runTest {
        val outbox = outbox()
        outbox.enqueue("c1", "", null, listOf(file()))
        var second = 0
        val waiting = OutgoingFile("b.mp4", "video/mp4", 1, open = { ByteReadChannel(byteArrayOf(1)) }, release = { second++ })
        val id = outbox.enqueue("c1", "", null, listOf(waiting))
        runCurrent()

        outbox.withdraw(id)

        assertEquals(1, second)
        assertEquals(0, released)
    }

    @Test
    fun confirmadaPeloTempoRealSoSoltaQuandoOEnvioTermina() = runTest {
        val outbox = outbox()
        outbox.enqueue("c1", "", null, listOf(file()))
        runCurrent()

        assertTrue(outbox.confirm("c1", "", null, 1))
        assertTrue(outbox.pending.value.isEmpty())
        assertEquals(0, released) // o envio ainda pode estar lendo

        result.complete(Unit)
        runCurrent()
        assertTrue(released > 0)
    }

    @Test
    fun cancelarOEnvioSoltaOArquivo() = runTest {
        val outbox = outbox()
        val id = outbox.enqueue("c1", "", null, listOf(file()))
        runCurrent()

        outbox.withdraw(id)
        runCurrent()

        assertTrue(outbox.pending.value.isEmpty())
        assertTrue(released > 0)
    }

    @Test
    fun oFimDaSessaoSoltaOQueFicouNaFila() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
        val outbox = outbox(scope)
        outbox.enqueue("c1", "", null, listOf(file()))
        outbox.enqueue("c1", "", null, listOf(file()))
        runCurrent()
        assertEquals(0, released)

        scope.cancel()
        runCurrent()

        assertTrue(released >= 2)
    }
}
