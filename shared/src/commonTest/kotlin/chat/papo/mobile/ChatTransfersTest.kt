package chat.papo.mobile

import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.transfer_cancelled
import chat.papo.mobile.resources.video_download_failed
import chat.papo.mobile.resources.viewer_save_failed
import chat.papo.mobile.resources.viewer_saved
import chat.papo.mobile.ui.media.AttachmentDownload
import chat.papo.mobile.ui.media.ChatTransfers
import chat.papo.mobile.ui.media.TransferProgress
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.jetbrains.compose.resources.StringResource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Os downloads da conversa: o popup, o progresso, o cancelar e o aviso do fim. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatTransfersTest {
    private val notices = mutableListOf<StringResource>()

    @Test
    fun oDownloadApareceNoPopupComOProgressoESomeComOAvisoDoFim() = runTest {
        val transfers = ChatTransfers(this) { notices += it }
        val gate = CompletableDeferred<Unit>()
        var report: ((Long, Long?) -> Unit)? = null

        transfers.start("a1", "video.mp4", done = Res.string.viewer_saved, failed = Res.string.viewer_save_failed) { onProgress ->
            report = onProgress
            gate.await()
            true
        }
        runCurrent()

        val shown = transfers.shown!!
        assertEquals("video.mp4", shown.fileName)
        assertTrue(transfers.isRunning("a1"))
        assertNull(shown.progress, "sem tamanho ainda, a barra corre sem porcentagem")
        report!!(250, 1_000)
        assertEquals(TransferProgress(250, 1_000), shown.progress)

        gate.complete(Unit)
        runCurrent()
        assertNull(transfers.shown)
        assertFalse(transfers.isRunning("a1"))
        assertEquals(listOf(Res.string.viewer_saved), notices)
    }

    @Test
    fun falhaAvisaEContaParaQuemPediu() = runTest {
        val transfers = ChatTransfers(this) { notices += it }
        var finished: Boolean? = null

        transfers.start("a1", "f.pdf", done = null, failed = Res.string.viewer_save_failed, onFinished = { finished = it }) { error("sem rede") }
        runCurrent()

        assertEquals(false, finished)
        assertEquals(listOf(Res.string.viewer_save_failed), notices)
        assertNull(transfers.shown)
    }

    @Test
    fun cancelarInterrompeSemGravarEAvisa() = runTest {
        val transfers = ChatTransfers(this) { notices += it }
        var saved = false
        var finished: Boolean? = null
        val never = CompletableDeferred<Unit>()

        transfers.start("a1", "f.pdf", done = Res.string.viewer_saved, failed = Res.string.viewer_save_failed, onFinished = { finished = it }) {
            never.await()
            saved = true
            true
        }
        runCurrent()
        transfers.cancel(transfers.shown!!)
        runCurrent()

        assertFalse(saved)
        assertNull(finished, "cancelado não é falha")
        assertNull(transfers.shown)
        assertEquals(listOf(Res.string.transfer_cancelled), notices)
    }

    @Test
    fun oMesmoArquivoNaoComecaDuasVezesEOPopupMostraOMaisRecente() = runTest {
        val transfers = ChatTransfers(this) { notices += it }
        val gate = CompletableDeferred<Unit>()
        var runs = 0
        val run: suspend ((Long, Long?) -> Unit) -> Boolean = {
            runs++
            gate.await()
            true
        }

        transfers.start("a1", "um.pdf", done = null, failed = Res.string.viewer_save_failed, run = run)
        transfers.start("a1", "um.pdf", done = null, failed = Res.string.viewer_save_failed, run = run)
        transfers.start("a2", "dois.pdf", done = null, failed = Res.string.viewer_save_failed, run = run)
        runCurrent()

        assertEquals(2, runs)
        assertEquals("dois.pdf", transfers.shown?.fileName)
        gate.complete(Unit)
        runCurrent()
        assertNull(transfers.shown)
        assertTrue(notices.isEmpty(), "sem aviso de sucesso pedido")
    }

    @Test
    fun oBaixarDoCartaoNaConversaVaiParaOPopup() = runTest {
        val transfers = ChatTransfers(this) { notices += it }
        val gate = CompletableDeferred<Boolean>()
        val download = AttachmentDownload(this, transfers, "attachment:a1", "f.pdf") { gate.await() }

        download.start()
        runCurrent()
        assertTrue(download.downloading)
        assertEquals("f.pdf", transfers.shown?.fileName)

        gate.complete(false)
        runCurrent()
        assertFalse(download.downloading)
        assertTrue(download.failed)
        assertEquals(listOf(Res.string.video_download_failed), notices)
    }
}
