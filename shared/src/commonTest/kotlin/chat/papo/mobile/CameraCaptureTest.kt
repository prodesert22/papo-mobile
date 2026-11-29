package chat.papo.mobile

import chat.papo.mobile.media.CameraItem
import chat.papo.mobile.media.capturedPhoto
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
    fun oItemDaCameraSoAparecePeloQueOAparelhoTemELigadoSemChamadaComCamera() {
        assertEquals(CameraItem.Hidden, cameraItem(available = false, cameraInCall = false))
        assertEquals(CameraItem.Hidden, cameraItem(available = false, cameraInCall = true))
        assertEquals(CameraItem.Disabled, cameraItem(available = true, cameraInCall = true))
        assertEquals(CameraItem.Enabled, cameraItem(available = true, cameraInCall = false))
    }
}
