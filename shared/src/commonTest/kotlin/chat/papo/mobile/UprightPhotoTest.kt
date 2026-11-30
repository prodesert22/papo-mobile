package chat.papo.mobile

import chat.papo.mobile.data.api.OutgoingFile
import chat.papo.mobile.media.PhotoNormalizer
import chat.papo.mobile.media.UPRIGHT_MAX_BYTES
import chat.papo.mobile.media.uprightOrSame
import chat.papo.mobile.media.uprighted
import chat.papo.mobile.media.uprightPhoto
import chat.papo.mobile.ui.components.PlatformImage
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.close
import io.ktor.utils.io.readRemaining
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.io.readByteArray
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** O normalizador de mentira: devolve o que [result] manda e guarda o que recebeu. */
private class FakeNormalizer(private val result: (ByteArray) -> ByteArray?) : PhotoNormalizer {
    val received = mutableListOf<ByteArray>()

    override suspend fun upright(jpeg: ByteArray): ByteArray? {
        received += jpeg
        return result(jpeg)
    }
}

private val FIXED = byteArrayOf(9, 8, 7, 6, 5)

private fun jpegWith(orientation: Int, little: Boolean = true) = Jpeg.file(Jpeg.exif(Jpeg.orientationTiff(little, orientation)))

private val noPreview: suspend (ByteArray, Int) -> PlatformImage? = { _, _ -> null }

class UprightOrSameTest {
    @Test
    fun orientacaoUmOuSemExifSegueComOsMesmosBytesESemChamarOPlataforma() = runTest {
        val normalizer = FakeNormalizer { FIXED }
        val upright = jpegWith(1)
        val none = Jpeg.file(Jpeg.jfif())

        assertSame(upright, normalizer.uprightOrSame(upright))
        assertSame(none, normalizer.uprightOrSame(none))
        assertTrue(normalizer.received.isEmpty())
    }

    @Test
    fun fotoGiradaViraOQueAPlataformaDevolve() = runTest {
        val normalizer = FakeNormalizer { FIXED }
        val rotated = jpegWith(6)

        assertContentEquals(FIXED, normalizer.uprightOrSame(rotated))
        assertContentEquals(rotated, normalizer.received.single())
    }

    @Test
    fun seAPlataformaNaoConseguirOuDevolverAlgoInutilSegueOOriginal() = runTest {
        val rotated = jpegWith(8)

        assertSame(rotated, FakeNormalizer { null }.uprightOrSame(rotated))
        assertSame(rotated, FakeNormalizer { ByteArray(0) }.uprightOrSame(rotated))
        assertSame(rotated, FakeNormalizer { ByteArray(UPRIGHT_MAX_BYTES + 1) }.uprightOrSame(rotated))
        assertSame(rotated, FakeNormalizer { error("sem memória") }.uprightOrSame(rotated))
    }

    @Test
    fun ocancelamentoSobe() = runTest {
        val normalizer = FakeNormalizer { throw CancellationException("cancelado") }
        assertFailsWith<CancellationException> { normalizer.uprightOrSame(jpegWith(6)) }
    }

    @Test
    fun aFotoDaCameraViraAnexoComAMiniaturaDosBytesNovos() = runTest {
        var previewed: ByteArray? = null
        var asked = 0
        val file = FakeNormalizer { FIXED }.uprightPhoto("foto.jpg", jpegWith(6)) { bytes, maxPx ->
            previewed = bytes
            asked = maxPx
            null
        }

        assertEquals("foto.jpg", file.name)
        assertEquals("image/jpeg", file.mimeType)
        assertEquals(FIXED.size.toLong(), file.size)
        assertContentEquals(FIXED, file.open().readRemaining().readByteArray())
        file.preview(96)
        assertContentEquals(FIXED, previewed)
        assertEquals(96, asked)
    }

    @Test
    fun aFotoSemGiroSegueIgualComAMiniaturaDosBytesOriginais() = runTest {
        val original = jpegWith(1)
        var previewed: ByteArray? = null
        val file = FakeNormalizer { FIXED }.uprightPhoto("foto.jpg", original) { bytes, _ ->
            previewed = bytes
            null
        }

        assertEquals(original.size.toLong(), file.size)
        assertContentEquals(original, file.open().readRemaining().readByteArray())
        file.preview(64)
        assertSame(original, previewed)
    }
}

class UprightedFileTest {
    private fun file(bytes: ByteArray, type: String = "image/jpeg", size: Long? = bytes.size.toLong(), unavailable: Boolean = false): OutgoingFile =
        OutgoingFile("IMG_1.jpg", type, size, open = { ByteReadChannel(bytes) }, unavailable = unavailable)

    private suspend fun OutgoingFile.fixedBy(normalizer: PhotoNormalizer) = uprighted(normalizer, noPreview)

    @Test
    fun fotoGiradaViraUmAnexoNovoEmMemoriaComONomeETipoEOTamanhoDaRegravada() = runTest {
        val rotated = jpegWith(6, little = false)
        val normalizer = FakeNormalizer { FIXED }
        var previewed: ByteArray? = null

        val fixed = file(rotated).uprighted(normalizer) { bytes, _ ->
            previewed = bytes
            null
        }

        assertEquals("IMG_1.jpg", fixed.name)
        assertEquals("image/jpeg", fixed.mimeType)
        assertEquals(FIXED.size.toLong(), fixed.size)
        assertFalse(fixed.unavailable)
        assertContentEquals(rotated, normalizer.received.single(), "a plataforma recebe o arquivo inteiro")
        assertContentEquals(FIXED, fixed.open().readRemaining().readByteArray())
        assertContentEquals(FIXED, fixed.open().readRemaining().readByteArray(), "cada open devolve um fluxo novo")
        fixed.preview(64)
        assertContentEquals(FIXED, previewed)
    }

    @Test
    fun orientacaoUmSegueOMesmoArquivoSemLerAlemDoComecoNemChamarAPlataforma() = runTest {
        val bytes = jpegWith(1) + ByteArray(1_000_000)
        val channel = ByteReadChannel(bytes)
        val source = OutgoingFile("a.jpg", "image/jpeg", bytes.size.toLong(), open = { channel })
        val normalizer = FakeNormalizer { FIXED }

        assertSame(source, source.fixedBy(normalizer))
        assertTrue(normalizer.received.isEmpty())
        assertNotNull(channel.closedCause, "o fluxo foi cancelado sem ser lido até o fim")
    }

    @Test
    fun quemNaoEJpegNaoEhLidoNemChamaAPlataforma() = runTest {
        var opened = 0
        val png = OutgoingFile("a.png", "image/png", 100, open = { opened++; ByteReadChannel(jpegWith(6)) })
        val normalizer = FakeNormalizer { FIXED }

        assertSame(png, png.fixedBy(normalizer))
        assertEquals(0, opened)
        assertTrue(normalizer.received.isEmpty())
    }

    @Test
    fun arquivoIndisponivelOuMaiorQueOTetoNaoEAberto() = runTest {
        var opened = 0
        val gone = OutgoingFile("a.jpg", "image/jpeg", null, open = { opened++; ByteReadChannel(jpegWith(6)) }, unavailable = true)
        val huge = OutgoingFile("b.jpg", "image/jpeg", UPRIGHT_MAX_BYTES + 1L, open = { opened++; ByteReadChannel(jpegWith(6)) })
        val normalizer = FakeNormalizer { FIXED }

        assertSame(gone, gone.fixedBy(normalizer))
        assertSame(huge, huge.fixedBy(normalizer))
        assertEquals(0, opened)
        assertTrue(normalizer.received.isEmpty())
    }

    @Test
    fun tamanhoDesconhecidoMasPassandoDoTetoNaoEhRegravado() = runTest {
        val bytes = jpegWith(6) + ByteArray(UPRIGHT_MAX_BYTES)
        val source = file(bytes, size = null)
        val normalizer = FakeNormalizer { FIXED }

        assertSame(source, source.fixedBy(normalizer))
        assertTrue(normalizer.received.isEmpty())
    }

    @Test
    fun tamanhoDesconhecidoDentroDoTetoEhRegravado() = runTest {
        val rotated = jpegWith(6)
        val fixed = file(rotated, size = null).fixedBy(FakeNormalizer { FIXED })

        assertEquals(FIXED.size.toLong(), fixed.size)
    }

    @Test
    fun seAPlataformaFalharOArquivoSegueComoEstava() = runTest {
        val rotated = file(jpegWith(6))

        assertSame(rotated, rotated.fixedBy(FakeNormalizer { null }))
        assertSame(rotated, rotated.fixedBy(FakeNormalizer { error("falhou") }))
    }

    @Test
    fun seOArquivoNaoAbreOuNaoLeSegueComoEstavaENuncaFalha() = runTest {
        val cannotOpen = OutgoingFile("a.jpg", "image/jpeg", 100, open = { throw IllegalStateException("sumiu") })
        val failing = OutgoingFile("b.jpg", "image/jpeg", null, open = { ByteChannel().also { it.close(IllegalStateException("leitura falhou")) } })
        val normalizer = FakeNormalizer { FIXED }

        assertSame(cannotOpen, cannotOpen.fixedBy(normalizer))
        assertSame(failing, failing.fixedBy(normalizer))
        assertTrue(normalizer.received.isEmpty())
    }

    @Test
    fun falhaDeLeituraDepoisDoComecoTambemSegueComoEstava() = runTest {
        val head = jpegWith(6)
        val channel = ByteChannel()
        val source = OutgoingFile("a.jpg", "image/jpeg", null, open = { channel })
        channel.writeFully(head)
        channel.close(IllegalStateException("o provedor parou"))
        val normalizer = FakeNormalizer { FIXED }

        assertSame(source, source.fixedBy(normalizer))
        assertTrue(normalizer.received.isEmpty())
    }

    @Test
    fun ocancelamentoDaPlataformaSobe() = runTest {
        val source = file(jpegWith(6))
        assertFailsWith<CancellationException> { source.fixedBy(FakeNormalizer { throw CancellationException("cancelado") }) }
    }

    @Test
    fun oTipoNaoDependeDeMaiusculas() = runTest {
        val fixed = file(jpegWith(3), type = "IMAGE/JPEG").fixedBy(FakeNormalizer { FIXED })
        assertEquals("image/jpeg", fixed.mimeType)
        assertEquals(FIXED.size.toLong(), fixed.size)
    }
}
