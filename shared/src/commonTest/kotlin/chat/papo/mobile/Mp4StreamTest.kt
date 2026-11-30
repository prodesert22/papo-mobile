package chat.papo.mobile

import chat.papo.mobile.media.MP4_MOOV_MAX_BYTES
import chat.papo.mobile.media.carriesMp4Location
import chat.papo.mobile.media.scrubMp4Location
import chat.papo.mobile.media.withoutMp4Location
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.close
import io.ktor.utils.io.readRemaining
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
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

@OptIn(ExperimentalCoroutinesApi::class)
class WithoutMp4LocationTest {
    private val moovWithLocation = Mp4.box("moov", Mp4.box("mvhd", ByteArray(100)), Mp4.box("udta", Mp4.xyz(), Mp4.loci()))

    /** O que [scrubMp4Location] faz com o arquivo inteiro na memória: o filtro em fluxo tem de dar o mesmo. */
    private fun scrubbed(file: ByteArray) = file.copyOf().also(::scrubMp4Location)

    private suspend fun TestScope.filtered(file: ByteArray, onFailure: (Throwable) -> Unit = {}): ByteArray =
        backgroundScope.withoutMp4Location(ByteReadChannel(file), onFailure).readRemaining().readByteArray()

    @Test
    fun moovAntesDoMdatSaiSemAPosicaoComOsMesmosBytesDeResto() = runTest {
        val file = Mp4.ftyp() + moovWithLocation + Mp4.mdat(600 * 1024)

        val out = filtered(file)

        assertEquals(file.size, out.size)
        assertContentEquals(scrubbed(file), out)
        assertFalse(Mp4.contains(out, Mp4.POSITION))
        assertTrue(Mp4.contains(file, Mp4.POSITION)) // o original não foi tocado
    }

    @Test
    fun moovDepoisDoMdatComoGravamOsAparelhosSaiSemAPosicao() = runTest {
        val file = Mp4.ftyp() + Mp4.mdat(600 * 1024) + moovWithLocation

        val out = filtered(file)

        assertContentEquals(scrubbed(file), out)
        assertFalse(Mp4.contains(out, Mp4.POSITION))
    }

    @Test
    fun oMdatSemMoovENaoMp4SaemIguais() = runTest {
        val noMoov = Mp4.ftyp() + Mp4.mdat(5000) + Mp4.box("free", ByteArray(20))
        assertContentEquals(noMoov, filtered(noMoov))
        val text = "isto não é um MP4, é só texto comprido o bastante".encodeToByteArray()
        assertContentEquals(text, filtered(text))
        assertContentEquals(ByteArray(0), filtered(ByteArray(0)))
    }

    @Test
    fun arquivoMenorQueUmCabecalhoOuSoComUmCabecalhoSaiComoVeio() = runTest {
        for (size in 1..7) {
            val file = ByteArray(size) { (it + 1).toByte() }
            assertContentEquals(file, filtered(file), "tamanho $size")
        }
        // Um cabeçalho inteiro e nada depois.
        val bare = Mp4.ftyp() + Mp4.u32(8) + Mp4.type("moov")
        assertContentEquals(bare, filtered(bare))
    }

    @Test
    fun oQueParecePosicaoDentroDeUmMdatNaoETocado() = runTest {
        val file = Mp4.ftyp() + Mp4.box("mdat", moovWithLocation) + Mp4.box("free", ByteArray(4))

        assertContentEquals(file, filtered(file))
    }

    @Test
    fun mdatDeTamanhoZeroVaiAteOFimSemOlharDentro() = runTest {
        val file = Mp4.ftyp() + Mp4.boxToEnd("mdat", moovWithLocation, ByteArray(3000))

        assertContentEquals(file, filtered(file))
    }

    @Test
    fun moovDeTamanhoZeroVaiAteOFimEEApagada() = runTest {
        val file = Mp4.ftyp() + Mp4.mdat(2000) + Mp4.boxToEnd("moov", Mp4.box("udta", Mp4.xyz()))

        val out = filtered(file)

        assertContentEquals(scrubbed(file), out)
        assertFalse(Mp4.contains(out, Mp4.POSITION))
    }

    @Test
    fun largesizeNoMdatENoMoovFuncionaComoOTamanhoComum() = runTest {
        val file = Mp4.ftyp() + Mp4.largeBox("mdat", ByteArray(4000) { it.toByte() }) + Mp4.largeBox("moov", Mp4.box("udta", Mp4.xyz()))

        val out = filtered(file)

        assertContentEquals(scrubbed(file), out)
        assertFalse(Mp4.contains(out, Mp4.POSITION))
    }

    @Test
    fun largesizeNegativoOuMenorQueOCabecalhoEncerraAPassagemEORestoSaiComoVeio() = runTest {
        // Dali em diante não há como achar a caixa seguinte: a moov depois fica como está (política do JPEG: dado ilegível passa).
        val negative = Mp4.ftyp() + Mp4.u32(1) + Mp4.type("free") + Mp4.u64(-1L) + moovWithLocation
        assertContentEquals(negative, filtered(negative))
        val tiny = Mp4.ftyp() + Mp4.u32(1) + Mp4.type("free") + Mp4.u64(10) + moovWithLocation
        assertContentEquals(tiny, filtered(tiny))
        for (declared in listOf(2L, 7L)) {
            val file = Mp4.ftyp() + Mp4.u32(declared) + Mp4.type("free") + moovWithLocation
            assertContentEquals(file, filtered(file), "tamanho $declared")
        }
    }

    @Test
    fun caixaCortadaNoFimSaiTaoCortadaQuantoEntrou() = runTest {
        val mdatCut = Mp4.ftyp() + Mp4.u32(99_999) + Mp4.type("mdat") + ByteArray(300) { 7 }
        assertContentEquals(mdatCut, filtered(mdatCut))

        // Uma moov que diz ser maior do que o arquivo: o que há dela é apagado, e nada é acrescentado.
        val whole = Mp4.ftyp() + moovWithLocation
        val moovCut = whole.copyOf(whole.size - 6)
        val out = filtered(moovCut)
        assertEquals(moovCut.size, out.size)
        assertContentEquals(scrubbed(moovCut), out)
        assertFalse(Mp4.contains(out, Mp4.POSITION))

        // Cabeçalhos cortados em qualquer ponto.
        for (size in Mp4.ftyp().size until Mp4.ftyp().size + 16) {
            val header = (Mp4.ftyp() + Mp4.largeBox("moov", ByteArray(0))).copyOf(size)
            assertContentEquals(header, filtered(header), "cortado em $size")
        }
    }

    @Test
    fun moovNoTetoEApagadaEUmByteAcimaSaiComoVeio() = runTest {
        val udta = Mp4.box("udta", Mp4.xyz())
        val atLimit = Mp4.ftyp() + Mp4.box("moov", udta, ByteArray(MP4_MOOV_MAX_BYTES - udta.size))
        val outAtLimit = filtered(atLimit)
        assertEquals(atLimit.size, outAtLimit.size)
        assertFalse(Mp4.contains(outAtLimit.copyOf(1024), Mp4.POSITION)) // a posição está no começo da moov

        // A moov acima do teto não é guardada: sai como veio, com a posição (política do JPEG: o que não dá para tratar passa).
        val past = Mp4.ftyp() + Mp4.box("moov", udta, ByteArray(MP4_MOOV_MAX_BYTES - udta.size + 1))
        assertContentEquals(past, filtered(past))
    }

    @Test
    fun moovDeTamanhoZeroAcimaDoTetoSaiComoVeio() = runTest {
        val udta = Mp4.box("udta", Mp4.xyz())
        val file = Mp4.ftyp() + Mp4.boxToEnd("moov", udta, ByteArray(MP4_MOOV_MAX_BYTES))

        assertContentEquals(file, filtered(file))
    }

    @Test
    fun todaMoovDeTopoEApagadaEAsOutrasCaixasPassamInteiras() = runTest {
        val file = Mp4.ftyp() + Mp4.mdat(500) + moovWithLocation + Mp4.box("uuid", ByteArray(50)) + Mp4.mdat(300) + moovWithLocation

        val out = filtered(file)

        assertContentEquals(scrubbed(file), out)
        assertFalse(Mp4.contains(out, Mp4.POSITION))
    }

    @Test
    fun entregaEmPedacosPequenosDaOMesmoResultado() = runTest {
        val file = Mp4.ftyp() + Mp4.mdat(3000) + moovWithLocation
        val source = ByteChannel()
        val producer = backgroundScope.launch {
            var at = 0
            while (at < file.size) {
                val end = minOf(at + 7, file.size) // pedaços menores que um cabeçalho: ele chega em partes
                source.writeFully(file, at, end)
                source.flush()
                at = end
                yield()
            }
            source.close()
        }

        val out = backgroundScope.withoutMp4Location(source).readRemaining().readByteArray()

        producer.join()
        assertContentEquals(scrubbed(file), out)
    }

    @Test
    fun falhaDaOrigemNoCabecalhoNoMdatOuNaMoovChegaAQuemLeEAoAviso() = runTest {
        val file = Mp4.ftyp() + moovWithLocation + Mp4.mdat(5000)
        val moovAt = Mp4.startOf(file, "moov")
        val mdatAt = Mp4.startOf(file, "mdat")
        for ((label, cut) in listOf("cabeçalho" to 3, "moov" to moovAt + 40, "mdat" to mdatAt + 2000)) {
            val source = ByteChannel()
            source.writeFully(file, 0, cut)
            source.close(IOException("o provedor caiu em $label"))
            var reported: Throwable? = null

            val out = backgroundScope.withoutMp4Location(source) { reported = it }

            assertFailsWith<IOException>(label) { out.readRemaining() }
            assertNotNull(reported, label)
        }
    }

    @Test
    fun quemCancelaADonaDaCopiaFechaAOrigem() = runTest {
        val source = ByteChannel() // nunca fecha sozinho: a cópia espera mais bytes
        val owner = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
        owner.withoutMp4Location(source)
        runCurrent()
        assertNull(source.closedCause) // a cópia está esperando o começo do arquivo

        owner.cancel()
        runCurrent()

        assertNotNull(source.closedCause)
    }

    @Test
    fun oFiltroConfereOTipoDoArquivo() {
        assertTrue(carriesMp4Location("video/mp4"))
        assertTrue(carriesMp4Location("VIDEO/MP4"))
        assertTrue(carriesMp4Location("video/quicktime"))
        assertFalse(carriesMp4Location("video/webm"))
        assertFalse(carriesMp4Location("image/jpeg"))
        assertFalse(carriesMp4Location("application/octet-stream"))
        assertFalse(carriesMp4Location(""))
    }

    @Test
    fun bytesAlteradosAoAcasoSaemSempreComOMesmoTamanhoESemLancar() = runTest {
        val valid = Mp4.ftyp() + Mp4.mdat(200) + moovWithLocation + Mp4.box("free", ByteArray(10)) + Mp4.mdat(100)
        val random = Random(20261201)
        repeat(300) {
            val file = valid.copyOf(if (random.nextInt(4) == 0) random.nextInt(valid.size + 1) else valid.size)
            repeat(random.nextInt(1, 9)) { if (file.isNotEmpty()) file[random.nextInt(file.size)] = random.nextInt().toByte() }

            val out = filtered(file)

            assertEquals(file.size, out.size)
        }
    }
}
