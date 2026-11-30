package chat.papo.mobile

import chat.papo.mobile.media.CameraItem
import chat.papo.mobile.media.RecordedVideo
import chat.papo.mobile.media.capturedPhoto
import chat.papo.mobile.media.decideVideo
import chat.papo.mobile.media.videoFileName
import chat.papo.mobile.media.cameraItem
import chat.papo.mobile.media.photoFileName
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import kotlinx.io.readByteArray
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.time.Instant

class CameraCaptureTest {
    @Test
    fun onomeDaFotoTemADataEAHoraLocaisComZeros() {
        val at = Instant.parse("2026-01-02T03:04:05Z")
        assertEquals("foto-20260102-030405.jpg", photoFileName(at, TimeZone.UTC))
        assertEquals("foto-20261129-235959.jpg", photoFileName(Instant.parse("2026-11-29T23:59:59Z"), TimeZone.UTC))
    }

    @Test
    fun onomeDaFotoSegueOFusoDoAparelho() {
        val at = Instant.parse("2026-11-29T02:30:00Z")
        assertEquals("foto-20261128-233000.jpg", photoFileName(at, TimeZone.of("America/Sao_Paulo")))
    }

    @Test
    fun aFotoVirouUmAnexoComNomeTipoETamanhoELeOsBytesDaMemoria() = runTest {
        val bytes = ByteArray(1234) { it.toByte() }

        val file = capturedPhoto("foto-20260102-030405.jpg", bytes) { null }

        assertEquals("foto-20260102-030405.jpg", file.name)
        assertEquals("image/jpeg", file.mimeType)
        assertEquals(1234L, file.size)
        assertFalse(file.unavailable)
        // Cada abertura é um fluxo novo (o envio repete o pedido depois de renovar a sessão).
        assertContentEquals(bytes, file.open().readRemaining().readByteArray())
        assertContentEquals(bytes, file.open().readRemaining().readByteArray())
    }

    @Test
    fun aMiniaturaVemDoQueAPlataformaDecodifica() = runTest {
        var asked: Int? = null
        val file = capturedPhoto("f.jpg", byteArrayOf(1)) { maxPx -> asked = maxPx; null }

        assertNull(file.preview(72))
        assertEquals(72, asked)
    }

    @Test
    fun onomeDoVideoTemADataEAHoraLocaisComZeros() {
        assertEquals("video-20260102-030405.mp4", videoFileName(Instant.parse("2026-01-02T03:04:05Z"), TimeZone.UTC))
        assertEquals("video-20261128-233000.mp4", videoFileName(Instant.parse("2026-11-29T02:30:00Z"), TimeZone.of("America/Sao_Paulo")))
    }

    @Test
    fun valeAEntradaDoAppSeTemBytesMesmoQueACameraDevolvaOutroEndereco() {
        assertEquals(RecordedVideo.Own("meu"), decideVideo(completed = true, own = "meu", ownHasBytes = true, returned = null))
        assertEquals(RecordedVideo.Own("meu"), decideVideo(completed = true, own = "meu", ownHasBytes = true, returned = "meu"))
        assertEquals(RecordedVideo.Own("meu"), decideVideo(completed = true, own = "meu", ownHasBytes = true, returned = "outro"))
    }

    @Test
    fun entradaVaziaDoAppUsaOEnderecoDevolvidoSeForOutro() {
        // A câmera ignorou o endereço de saída e gravou em outro lugar.
        assertEquals(RecordedVideo.Returned("outro"), decideVideo(completed = true, own = "meu", ownHasBytes = false, returned = "outro"))
        // O app nem conseguiu criar a entrada, mas a câmera devolveu um vídeo.
        assertEquals(RecordedVideo.Returned("outro"), decideVideo(completed = true, own = null, ownHasBytes = false, returned = "outro"))
    }

    @Test
    fun semBytesNemOutroEnderecoNaoHaVideo() {
        assertEquals(RecordedVideo.None, decideVideo(completed = true, own = "meu", ownHasBytes = false, returned = null))
        // O endereço devolvido é o da própria entrada vazia: não é "outro".
        assertEquals(RecordedVideo.None, decideVideo(completed = true, own = "meu", ownHasBytes = false, returned = "meu"))
        assertEquals(RecordedVideo.None, decideVideo<String>(completed = true, own = null, ownHasBytes = false, returned = null))
    }

    @Test
    fun desistirNuncaAnexaNada() {
        assertEquals(RecordedVideo.Cancelled, decideVideo(completed = false, own = "meu", ownHasBytes = true, returned = "outro"))
        assertEquals(RecordedVideo.Cancelled, decideVideo<String>(completed = false, own = null, ownHasBytes = false, returned = null))
    }

    @Test
    fun oItemDaCameraSoAparecePeloQueOAparelhoTemELigadoSemChamadaComCamera() {
        assertEquals(CameraItem.Hidden, cameraItem(available = false, cameraInCall = false))
        assertEquals(CameraItem.Hidden, cameraItem(available = false, cameraInCall = true))
        assertEquals(CameraItem.Disabled, cameraItem(available = true, cameraInCall = true))
        assertEquals(CameraItem.Enabled, cameraItem(available = true, cameraInCall = false))
    }
}
