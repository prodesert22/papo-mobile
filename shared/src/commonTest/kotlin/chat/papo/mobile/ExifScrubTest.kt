package chat.papo.mobile

import chat.papo.mobile.media.exifHasGps
import chat.papo.mobile.media.scrubExifGps
import chat.papo.mobile.media.withoutLocation
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.close
import io.ktor.utils.io.readRemaining
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlinx.io.readByteArray
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Um JPEG montado à mão com EXIF completo: fabricante, orientação e um diretório de GPS com versão, referências e latitude e
 * longitude guardadas fora do diretório (como os aparelhos fazem). Guarda onde está cada parte para os testes conferirem o que
 * mudou. Nada aqui lê o que o código de produção lê.
 */
internal class LocatedJpeg(val bytes: ByteArray, val gps: IntRange, val pointerTags: List<Int>, val orientation: Int)

internal object LocatedJpegs {
    private fun u16(value: Int, little: Boolean) =
        if (little) byteArrayOf(value.toByte(), (value shr 8).toByte()) else byteArrayOf((value shr 8).toByte(), value.toByte())

    private fun u32(value: Int, little: Boolean) =
        if (little) {
            byteArrayOf(value.toByte(), (value shr 8).toByte(), (value shr 16).toByte(), (value shr 24).toByte())
        } else {
            byteArrayOf((value shr 24).toByte(), (value shr 16).toByte(), (value shr 8).toByte(), value.toByte())
        }

    private fun entry(tag: Int, type: Int, count: Int, value: ByteArray, little: Boolean) =
        u16(tag, little) + u16(type, little) + u32(count, little) + value.copyOf(4)

    /** Três racionais (24 bytes) que não são zero, para provar que o apagamento os zerou. */
    private fun rationals(little: Boolean) = (1..6).fold(ByteArray(0)) { all, n -> all + u32(n * 7, little) }

    /**
     * [pointers] é quantas entradas apontam para o diretório de GPS no IFD0; [latitudeAt] muda onde a latitude diz que está
     * (por padrão, logo depois do diretório); [gpsAt] muda para onde o ponteiro aponta (null: o diretório de verdade).
     * Depois do EXIF vêm os dados da imagem, com [tail] bytes de enchimento: passam do que o app lê para achar o EXIF.
     */
    fun build(little: Boolean, orientation: Int = 6, pointers: Int = 1, latitudeAt: Int? = null, gpsAt: Int? = null, tail: Int = 0): LocatedJpeg {
        val ifd0Count = 2 + pointers
        val gpsStart = 8 + 2 + ifd0Count * 12 + 4
        val gpsSize = 2 + 5 * 12 + 4
        val latitude = latitudeAt ?: (gpsStart + gpsSize)
        val longitude = gpsStart + gpsSize + 24
        var ifd0 = u16(ifd0Count, little) + entry(0x010F, 2, 1, byteArrayOf(0), little) + entry(0x0112, 3, 1, u16(orientation, little), little)
        repeat(pointers) { ifd0 += entry(0x8825, 4, 1, u32(gpsAt ?: gpsStart, little), little) }
        ifd0 += u32(0, little)
        val gps = u16(5, little) +
            entry(0, 1, 4, byteArrayOf(2, 3, 0, 0), little) +
            entry(1, 2, 2, byteArrayOf('N'.code.toByte(), 0), little) +
            entry(2, 5, 3, u32(latitude, little), little) +
            entry(3, 2, 2, byteArrayOf('E'.code.toByte(), 0), little) +
            entry(4, 5, 3, u32(longitude, little), little) +
            u32(0, little)
        val tiff = (if (little) "II".encodeToByteArray() else "MM".encodeToByteArray()) + u16(42, little) + u32(8, little) +
            ifd0 + gps + rationals(little) + rationals(little)
        val exif = Jpeg.exif(tiff)
        val file = Jpeg.soi + Jpeg.jfif() + exif + Jpeg.scan + ByteArray(tail) { (it % 251).toByte() }
        // O bloco TIFF começa depois de SOI (2), do JFIF (marcador, tamanho e 14 bytes) e do marcador, do tamanho e de "Exif\0\0" (2 + 2 + 6) do EXIF.
        val tiffAt = 2 + (2 + 2 + 14) + 2 + 2 + 6
        val pointerTags = List(pointers) { tiffAt + 8 + 2 + (2 + it) * 12 }
        // A orientação é a segunda entrada do IFD0; o valor dela fica nos 4 últimos bytes da entrada.
        return LocatedJpeg(file, tiffAt + gpsStart until tiffAt + gpsStart + gpsSize + 48, pointerTags, tiffAt + 8 + 2 + 12 + 8)
    }
}

class ScrubExifGpsTest {
    @Test
    fun apagaALocalizacaoSemMudarOTamanhoNemOResto() {
        for (little in listOf(true, false)) {
            val sample = LocatedJpegs.build(little)
            val jpeg = sample.bytes.copyOf()
            assertTrue(exifHasGps(jpeg), "o exemplo tem GPS (little=$little)")

            assertTrue(scrubExifGps(jpeg))

            assertFalse(exifHasGps(jpeg))
            assertEquals(sample.bytes.size, jpeg.size)
            val changed = jpeg.indices.filter { jpeg[it] != sample.bytes[it] }
            val allowed = sample.gps.toSet() + sample.pointerTags.flatMap { listOf(it, it + 1) }
            assertTrue(changed.isNotEmpty())
            assertTrue(changed.all { it in allowed }, "só o GPS muda (little=$little): $changed")
            // Os valores de latitude e longitude, guardados fora do diretório, foram zerados.
            assertTrue(jpeg.copyOfRange(sample.gps.last - 47, sample.gps.last + 1).all { it == 0.toByte() })
        }
    }

    @Test
    fun aOrientacaoEOFimDaImagemFicamComoEstavam() {
        for (little in listOf(true, false)) {
            val sample = LocatedJpegs.build(little, orientation = 6, tail = 1000)
            val jpeg = sample.bytes.copyOf()
            scrubExifGps(jpeg)
            val at = sample.orientation
            val value = if (little) (jpeg[at].toInt() and 0xFF) else (jpeg[at + 1].toInt() and 0xFF)
            assertEquals(6, value, "little=$little")
            assertContentEquals(sample.bytes.copyOfRange(sample.gps.last + 1, sample.bytes.size), jpeg.copyOfRange(sample.gps.last + 1, jpeg.size))
        }
    }

    @Test
    fun oPonteiroDeGpsViraUmaEtiquetaQueNinguemConhece() {
        val sample = LocatedJpegs.build(little = true)
        val jpeg = sample.bytes.copyOf()
        scrubExifGps(jpeg)
        val at = sample.pointerTags.single()
        assertEquals(0x26, jpeg[at].toInt() and 0xFF)
        assertEquals(0x88, jpeg[at + 1].toInt() and 0xFF)
    }

    @Test
    fun doisPonteirosParaOGpsSaemOsDois() {
        val sample = LocatedJpegs.build(little = false, pointers = 2)
        val jpeg = sample.bytes.copyOf()
        assertTrue(scrubExifGps(jpeg))
        assertFalse(exifHasGps(jpeg))
        for (at in sample.pointerTags) assertEquals(0x8826, ((jpeg[at].toInt() and 0xFF) shl 8) or (jpeg[at + 1].toInt() and 0xFF))
    }

    @Test
    fun jpegSemExifOuSemGpsPassaIgual() {
        val noExif = Jpeg.file(Jpeg.jfif())
        val noExifCopy = noExif.copyOf()
        assertFalse(scrubExifGps(noExifCopy))
        assertContentEquals(noExif, noExifCopy)
        for (little in listOf(true, false)) {
            val plain = Jpeg.file(Jpeg.exif(Jpeg.tiff(little, null)))
            val copy = plain.copyOf()
            assertFalse(scrubExifGps(copy))
            assertContentEquals(plain, copy)
        }
    }

    @Test
    fun quemNaoEJpegNaoEAlterado() {
        val samples = listOf(
            ByteArray(0),
            byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()),
            "GIF89a".encodeToByteArray() + ByteArray(80) { it.toByte() },
            byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(80) { 1 },
        )
        for (sample in samples) {
            val copy = sample.copyOf()
            assertFalse(scrubExifGps(copy))
            assertContentEquals(sample, copy)
        }
    }

    @Test
    fun diretorioDeGpsForaDoSegmentoFicaInalcancavelSemLancar() {
        val jpeg = LocatedJpegs.build(little = true, gpsAt = 100_000).bytes
        assertTrue(scrubExifGps(jpeg))
        assertFalse(exifHasGps(jpeg))
    }

    @Test
    fun valorForaDoSegmentoNaoImpedeApagarOResto() {
        val sample = LocatedJpegs.build(little = true, latitudeAt = 100_000)
        val jpeg = sample.bytes.copyOf()
        assertTrue(scrubExifGps(jpeg))
        assertFalse(exifHasGps(jpeg))
        // A longitude, que cabia, foi zerada mesmo assim.
        assertTrue(jpeg.copyOfRange(sample.gps.last - 23, sample.gps.last + 1).all { it == 0.toByte() })
    }

    @Test
    fun cortarOArquivoEmQualquerPontoNuncaLanca() {
        val whole = LocatedJpegs.build(little = true).bytes
        for (size in 0..whole.size) scrubExifGps(whole.copyOf(size))
        val complete = whole.copyOf()
        scrubExifGps(complete)
        assertFalse(exifHasGps(complete))
    }

    @Test
    fun lixoDepoisDoCabecalhoDeJpegNuncaLanca() {
        val random = Random(11)
        repeat(300) {
            scrubExifGps(Jpeg.soi + byteArrayOf(0xFF.toByte(), 0xE1.toByte()) + random.nextBytes(random.nextInt(0, 200)))
        }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class WithoutLocationTest {
    private val sample = LocatedJpegs.build(little = true, tail = 600 * 1024) // passa dos 256 KiB que o app lê para achar o EXIF

    private fun scrubbed(original: ByteArray) = original.copyOf().also(::scrubExifGps)

    @Test
    fun jpegSaiSemLocalizacaoComOMesmoTamanhoEOResto() = runTest {
        val out = backgroundScope.withoutLocation(ByteReadChannel(sample.bytes))

        val received = out.readRemaining().readByteArray()

        assertContentEquals(scrubbed(sample.bytes), received)
        assertFalse(exifHasGps(received))
        assertTrue(exifHasGps(sample.bytes)) // o original não foi tocado
    }

    @Test
    fun oQueNaoTemGpsSaiIgual() = runTest {
        val plain = Jpeg.file(Jpeg.exif(Jpeg.tiff(true, null))) + ByteArray(1000) { it.toByte() }
        assertContentEquals(plain, backgroundScope.withoutLocation(ByteReadChannel(plain)).readRemaining().readByteArray())
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47) + ByteArray(5000) { 3 }
        assertContentEquals(png, backgroundScope.withoutLocation(ByteReadChannel(png)).readRemaining().readByteArray())
        assertContentEquals(ByteArray(0), backgroundScope.withoutLocation(ByteReadChannel(ByteArray(0))).readRemaining().readByteArray())
    }

    @Test
    fun falhaDaOrigemChegaAQuemLe() = runTest {
        val source = ByteChannel()
        source.writeFully(sample.bytes, 0, 5000)
        source.close(IOException("o provedor caiu"))
        val out = backgroundScope.withoutLocation(source)

        assertFailsWith<IOException> { out.readRemaining() }
    }

    @Test
    fun cancelarADonaDaCopiaFechaAOrigem() = runTest {
        val source = ByteChannel() // nunca fecha sozinho: a cópia espera mais bytes
        val owner = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
        owner.withoutLocation(source)
        runCurrent()
        assertNull(source.closedCause) // a cópia está esperando o começo do arquivo

        owner.cancel()
        runCurrent()

        assertNotNull(source.closedCause)
    }
}
