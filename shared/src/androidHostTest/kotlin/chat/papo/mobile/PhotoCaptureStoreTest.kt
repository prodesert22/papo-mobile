package chat.papo.mobile

import chat.papo.mobile.data.api.OutgoingFile
import chat.papo.mobile.media.CameraProblem
import chat.papo.mobile.media.PhotoNormalizer
import chat.papo.mobile.media.photoFileName
import chat.papo.mobile.platform.PhotoBuffer
import chat.papo.mobile.platform.PhotoCaptureStore
import chat.papo.mobile.platform.PhotoFinish
import chat.papo.mobile.platform.PhotoWrite
import chat.papo.mobile.platform.deliverCapture
import chat.papo.mobile.platform.deliverUpright
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.io.readByteArray
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class PhotoBufferTest {
    private fun bytes(size: Int, seed: Int = 0) = ByteArray(size) { (it + seed).toByte() }

    @Test
    fun escritaEmSequenciaGuardaOQueFoiEscrito() {
        val buffer = PhotoBuffer(100)
        assertEquals(PhotoWrite.Done, buffer.write(0, bytes(10), 10))
        assertEquals(PhotoWrite.Done, buffer.write(10, bytes(5, seed = 100), 5))
        assertEquals(15, buffer.size)
        val target = ByteArray(20)
        assertEquals(15, buffer.read(0, target, 20))
        assertContentEquals(bytes(10) + bytes(5, seed = 100), target.copyOf(15))
    }

    @Test
    fun escritaForaDeOrdemPreencheOBuracoComZeroEAproveitaOComecoJaEscrito() {
        val buffer = PhotoBuffer(1_000_000)
        buffer.write(300_000, bytes(4, seed = 1), 4) // além do primeiro bloco de memória reservado
        buffer.write(0, bytes(2, seed = 9), 2)
        val all = ByteArray(300_004)
        assertEquals(300_004, buffer.read(0, all, all.size))
        assertEquals(9, all[0].toInt())
        assertEquals(0, all[2].toInt())
        assertEquals(0, all[299_999].toInt())
        assertContentEquals(bytes(4, seed = 1), all.copyOfRange(300_000, 300_004))
    }

    @Test
    fun ateOTetoPodeOPassarDoTetoNao() {
        val buffer = PhotoBuffer(10)
        assertEquals(PhotoWrite.Done, buffer.write(0, bytes(10), 10)) // exatamente no teto
        assertFalse(buffer.overflowed)
        assertEquals(PhotoWrite.TooBig, buffer.write(10, bytes(1), 1)) // um byte além
        assertTrue(buffer.overflowed)
        assertEquals(10, buffer.size) // o que passou não entrou
        assertEquals(PhotoWrite.TooBig, PhotoBuffer(10).write(5, bytes(6), 6))
    }

    @Test
    fun posicaoOuTamanhoNegativosSaoRecusados() {
        assertEquals(PhotoWrite.TooBig, PhotoBuffer(10).write(-1, bytes(1), 1))
        assertEquals(PhotoWrite.TooBig, PhotoBuffer(10).write(0, bytes(1), -1))
        assertEquals(PhotoWrite.TooBig, PhotoBuffer(10).write(Long.MAX_VALUE, bytes(1), 1))
    }

    @Test
    fun lerNoFimOuForaDoQueHaDevolveZero() {
        val buffer = PhotoBuffer(10)
        buffer.write(0, bytes(4), 4)
        assertEquals(0, buffer.read(4, ByteArray(4), 4))
        assertEquals(0, buffer.read(-1, ByteArray(4), 4))
        assertEquals(2, buffer.read(2, ByteArray(10), 10)) // só o que existe
    }

    @Test
    fun esvaziarDeixaOAplicativoEscreverDeNovoSemRestosDaFotoAnterior() {
        val buffer = PhotoBuffer(100)
        buffer.write(0, bytes(50, seed = 7), 50)
        buffer.truncate()
        assertEquals(0, buffer.size)
        buffer.write(10, bytes(1, seed = 3), 1)
        val all = ByteArray(11)
        buffer.read(0, all, 11)
        assertTrue(all.copyOfRange(0, 10).all { it == 0.toByte() }) // o buraco não mostra o que havia antes
    }

    @Test
    fun fecharApagaERecusaTudo() {
        val buffer = PhotoBuffer(100)
        buffer.write(0, bytes(10), 10)
        buffer.close()
        assertFalse(buffer.isOpen)
        assertEquals(PhotoWrite.Closed, buffer.write(0, bytes(1), 1))
        assertEquals(0, buffer.read(0, ByteArray(4), 4))
        assertEquals(0, buffer.size)
        buffer.truncate() // não lança
    }

    @Test
    fun levarOConteudoDevolveUmaCopiaEFecha() {
        val buffer = PhotoBuffer(100)
        buffer.write(0, bytes(8), 8)
        assertContentEquals(bytes(8), buffer.take())
        assertFalse(buffer.isOpen)
        assertEquals(PhotoWrite.Closed, buffer.write(0, bytes(1), 1))
    }
}

class PhotoCaptureStoreTest {
    private var next = 0
    private val store = PhotoCaptureStore(maxBytes = 100, newToken = { "token${next++}" })

    @Test
    fun soOTokenDaCapturaEmCursoDaAcessoAoBuffer() {
        assertNull(store.bufferOf("token0")) // ainda não começou
        val token = store.begin()
        assertEquals("token0", store.activeToken)
        assertNotNull(store.bufferOf(token))
        assertNull(store.bufferOf("outro"))
        assertNull(store.bufferOf(""))
    }

    @Test
    fun comecarOutraCapturaApagaAAnteriorEInvalidaOEnderecoDela() {
        val first = store.begin()
        val old = store.bufferOf(first)!!
        old.write(0, byteArrayOf(1, 2, 3), 3)

        val second = store.begin()

        assertNotEquals(first, second)
        assertFalse(old.isOpen)
        assertEquals(0, old.size)
        assertNull(store.bufferOf(first))
        assertNotNull(store.bufferOf(second))
    }

    @Test
    fun terminarComAFotoEntregaOsBytesEFechaOEndereco() {
        val token = store.begin()
        val buffer = store.bufferOf(token)!!
        buffer.write(0, byteArrayOf(5, 6, 7), 3)

        val finished = store.finish(completed = true)

        assertContentEquals(byteArrayOf(5, 6, 7), assertIs<PhotoFinish.Taken>(finished).bytes)
        assertNull(store.bufferOf(token))
        assertNull(store.activeToken)
        assertEquals(PhotoWrite.Closed, buffer.write(0, byteArrayOf(9), 1)) // o aplicativo que ainda escreve é recusado
    }

    @Test
    fun desistirApagaOQueFoiEscritoENaoEntregaNada() {
        val token = store.begin()
        val buffer = store.bufferOf(token)!!
        buffer.write(0, byteArrayOf(1), 1)

        assertEquals(PhotoFinish.Cancelled, store.finish(completed = false))

        assertFalse(buffer.isOpen)
        assertEquals(0, buffer.size)
        assertNull(store.bufferOf(token))
    }

    @Test
    fun passarDoTetoValeComoFotoGrandeMesmoQueOAplicativoDigaQueDeuCerto() {
        val token = store.begin()
        val buffer = store.bufferOf(token)!!
        buffer.write(0, ByteArray(100), 100)
        assertEquals(PhotoWrite.TooBig, buffer.write(100, ByteArray(1), 1))

        assertEquals(PhotoFinish.TooLarge, store.finish(completed = true))
        assertFalse(buffer.isOpen)
        // Desistir também apaga, mas o motivo que vale é o do que aconteceu antes.
        store.begin().let { store.bufferOf(it)!!.write(0, ByteArray(101), 101) }
        assertEquals(PhotoFinish.TooLarge, store.finish(completed = false))
    }

    @Test
    fun deuCertoSemNenhumByteEFotoPerdida() {
        store.begin()
        assertEquals(PhotoFinish.Lost, store.finish(completed = true))
        assertNull(store.activeToken)
    }

    @Test
    fun semCapturaEmCursoDeuCertoEPerdidaEDesistirNaoEAvisa() {
        // O app foi recriado e a memória se foi, ou o bloqueio apagou a captura.
        assertEquals(PhotoFinish.Lost, store.finish(completed = true))
        assertEquals(PhotoFinish.Cancelled, store.finish(completed = false))
    }

    @Test
    fun cancelarApagaAFotoEmCursoERecusaAEscritaQueChegarDepois() {
        val token = store.begin()
        val buffer = store.bufferOf(token)!!
        buffer.write(0, byteArrayOf(1, 2), 2)

        store.cancel() // o app travou

        assertFalse(buffer.isOpen)
        assertEquals(0, buffer.size)
        assertNull(store.bufferOf(token))
        assertEquals(PhotoWrite.Closed, buffer.write(0, byteArrayOf(1), 1))
        // O resultado que chega depois do bloqueio não anexa nada.
        assertEquals(PhotoFinish.Lost, store.finish(completed = true))
        store.cancel() // sem captura, não lança
    }

    @Test
    fun gravarUmVideoSegueOServicoEAEsperaDoBloqueioSemGuardarBytes() {
        assertFalse(store.inFlight.value)

        store.beginVideo()

        assertTrue(store.inFlight.value)
        assertNull(store.activeToken) // nada fica na memória do app: o vídeo é da galeria
        store.cancel() // o resultado voltou (ou o app travou)
        assertFalse(store.inFlight.value)
    }

    @Test
    fun comecarUmVideoApagaAFotoQueFicouAberta() {
        val token = store.begin()
        val old = store.bufferOf(token)!!
        old.write(0, byteArrayOf(1, 2, 3), 3)

        store.beginVideo()

        assertFalse(old.isOpen)
        assertNull(store.bufferOf(token))
        assertTrue(store.inFlight.value)
        // Sem foto em curso, um "tirou" que chegar agora não anexa nada; só quem encerra a espera do vídeo a encerra.
        assertEquals(PhotoFinish.Lost, store.finish(completed = true))
        store.cancel()
        assertFalse(store.inFlight.value)
    }
}

class DeliverCaptureTest {
    private val now = Instant.parse("2026-01-02T03:04:05Z")
    private var next = 0
    private val store = PhotoCaptureStore(maxBytes = 100, newToken = { "token${next++}" })
    private val photos = mutableListOf<OutgoingFile>()
    private val problems = mutableListOf<CameraProblem>()

    private val uprightCalls = mutableListOf<ByteArray>()
    private var uprighted: ByteArray? = null
    private var uprightFailure: Throwable? = null

    private val normalizer = object : PhotoNormalizer {
        override suspend fun upright(jpeg: ByteArray): ByteArray? {
            uprightCalls += jpeg
            uprightFailure?.let { throw it }
            return uprighted
        }
    }

    private suspend fun deliver(completed: Boolean) = deliverCapture(
        finished = store.finish(completed),
        now = now,
        decode = { _, _ -> null },
        normalizer = normalizer,
        onPhoto = { photos += it },
        onProblem = { problems += it },
    )

    private fun takeRotatedPhoto(): ByteArray {
        val rotated = Jpeg.file(Jpeg.exif(Jpeg.orientationTiff(little = true, value = 6)))
        store.bufferOf(store.begin())!!.write(0, rotated, rotated.size)
        return rotated
    }

    @Test
    fun aFotoTiradaViraAnexoComNomeTipoETamanho() = runTest {
        store.bufferOf(store.begin())!!.write(0, byteArrayOf(1, 2, 3, 4), 4)

        deliver(completed = true)

        val file = photos.single()
        assertEquals(photoFileName(now), file.name)
        assertEquals("image/jpeg", file.mimeType)
        assertEquals(4L, file.size)
        assertContentEquals(byteArrayOf(1, 2, 3, 4), file.open().readRemaining().readByteArray())
        assertTrue(problems.isEmpty())
        assertTrue(uprightCalls.isEmpty(), "sem orientação a plataforma nem é chamada")
    }

    @Test
    fun desistirNaoAnexaNemAvisa() = runTest {
        store.begin()
        deliver(completed = false)
        assertTrue(photos.isEmpty())
        assertTrue(problems.isEmpty())
    }

    @Test
    fun fotoGrandeDemaisERecusadaComOAviso() = runTest {
        store.bufferOf(store.begin())!!.write(0, ByteArray(101), 101)
        deliver(completed = true)
        assertTrue(photos.isEmpty())
        assertEquals(listOf(CameraProblem.TooLarge), problems)
    }

    @Test
    fun fotoPerdidaAvisaSemAnexarNada() = runTest {
        deliver(completed = true) // nenhuma captura em curso: o app foi recriado
        assertTrue(photos.isEmpty())
        assertEquals(listOf(CameraProblem.Failed), problems)
    }

    @Test
    fun fotoDeRetratoChegaRegravadaEmPeComONomeOTipoEOTamanhoNovos() = runTest {
        val rotated = takeRotatedPhoto()
        uprighted = byteArrayOf(7, 7, 7)

        deliver(completed = true)

        assertContentEquals(rotated, uprightCalls.single())
        val file = photos.single()
        assertEquals(photoFileName(now), file.name)
        assertEquals("image/jpeg", file.mimeType)
        assertEquals(3L, file.size)
        assertContentEquals(byteArrayOf(7, 7, 7), file.open().readRemaining().readByteArray())
        assertTrue(problems.isEmpty())
    }

    @Test
    fun seARegravacaoNaoSaiAFotoChegaComoVeio() = runTest {
        val rotated = takeRotatedPhoto()
        uprighted = null

        deliver(completed = true)

        val file = photos.single()
        assertEquals(rotated.size.toLong(), file.size)
        assertContentEquals(rotated, file.open().readRemaining().readByteArray())
    }

    @Test
    fun seQuemEsperaSaiNoMeioAFotoChegaComoVeioEOCancelamentoSobe() = runTest {
        val rotated = takeRotatedPhoto()
        uprightFailure = CancellationException("a tela saiu")

        assertFailsWith<CancellationException> { deliver(completed = true) }

        val file = photos.single()
        assertContentEquals(rotated, file.open().readRemaining().readByteArray())
    }
}

class DeliverUprightTest {
    @Test
    fun entregaOQueARegravacaoDevolve() = runTest {
        val delivered = mutableListOf<String>()
        deliverUpright("original", { delivered += it }) { "em pé" }
        assertEquals(listOf("em pé"), delivered)
    }

    @Test
    fun cancelarNoMeioEntregaOOriginalERepassaOCancelamento() = runTest {
        val delivered = mutableListOf<String>()
        assertFailsWith<CancellationException> {
            deliverUpright("original", { delivered += it }) { throw CancellationException("saiu") }
        }
        assertEquals(listOf("original"), delivered)
    }
}
