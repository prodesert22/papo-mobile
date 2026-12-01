package chat.papo.mobile

import chat.papo.mobile.chat.AttachmentProblem
import chat.papo.mobile.chat.MAX_ATTACHMENT_BYTES
import chat.papo.mobile.chat.checkAddition
import chat.papo.mobile.chat.checkLimits
import chat.papo.mobile.data.api.OutgoingFile
import chat.papo.mobile.media.CompressedVideo
import chat.papo.mobile.media.CompressibleVideo
import chat.papo.mobile.media.CompressionTarget
import chat.papo.mobile.media.MP4_INDEX_RESERVE
import chat.papo.mobile.media.VideoInfo
import chat.papo.mobile.media.VideoPlan
import chat.papo.mobile.media.compressedTo
import chat.papo.mobile.media.compressible
import chat.papo.mobile.media.planCompression
import chat.papo.mobile.media.replanCompression
import chat.papo.mobile.media.shrinksTo
import chat.papo.mobile.media.source
import io.ktor.utils.io.ByteReadChannel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

private const val MIB = 1024L * 1024

private object NoVideo : CompressibleVideo {
    override suspend fun probe(): VideoInfo? = null

    override suspend fun compress(target: CompressionTarget, onProgress: (Float) -> Unit): CompressedVideo = error("não usado")
}

private fun video(size: Long?, name: String = "clipe.mov", unavailable: Boolean = false) =
    OutgoingFile(name, "video/quicktime", size, open = { ByteReadChannel(ByteArray(0)) }, unavailable = unavailable, video = NoVideo)

class PlanCompressionTest {
    private fun info(
        seconds: Int,
        width: Int = 1920,
        height: Int = 1080,
        frameRate: Float = 30f,
        hasAudio: Boolean = true,
        constantBitrate: Boolean = true,
    ) = VideoInfo(seconds * 1000L, width, height, frameRate, hasAudio, constantBitrate = constantBitrate)

    /** O tamanho que o arquivo teria se o codificador obedecesse às taxas, com o índice. */
    private fun VideoPlan.expectedBytes(info: VideoInfo) =
        (videoBitrate.toLong() + audioBitrate) * info.durationMs / 8000 + MP4_INDEX_RESERVE

    @Test
    fun osAlvosSaoOsCincoTamanhosPedidosEmMegabytesDoServidor() {
        assertEquals(listOf(8, 10, 20, 50, 100), CompressionTarget.entries.map { it.megabytes })
        assertEquals(8 * MIB, CompressionTarget.Mb8.bytes)
        assertEquals(MAX_ATTACHMENT_BYTES, CompressionTarget.Mb100.bytes) // a maior opção é o que o servidor aceita
    }

    @Test
    fun oBitrateEOQueSobraDoAlvoDepoisDoAudioEDoIndice() {
        val info = info(seconds = 30)
        val plan = assertNotNull(planCompression(info, CompressionTarget.Mb8))

        // (8 MiB × 0,97 − 400.008) × 8 ÷ 30 s − 96 kbps
        assertEquals(1_967_184, plan.videoBitrate)
        assertEquals(96_000, plan.audioBitrate)
        assertEquals(720, plan.shortSide)
        assertTrue(plan.indexAtStart)
        assertTrue(plan.expectedBytes(info) in (8 * MIB * 96 / 100)..(8 * MIB * 97 / 100))
    }

    @Test
    fun quantoMaisLongoOVideoMenorAImagemEATaxa() {
        val plans = listOf(15, 60, 180).map { assertNotNull(planCompression(info(it), CompressionTarget.Mb10)) }
        assertEquals(plans.map { it.shortSide }.sortedDescending(), plans.map { it.shortSide })
        assertTrue(plans.first().shortSide > plans.last().shortSide)
        assertTrue(plans.zipWithNext().all { (longer, shorter) -> longer.videoBitrate > shorter.videoBitrate })
    }

    @Test
    fun todoPlanoPossivelCabeNoAlvo() {
        for (target in CompressionTarget.entries) {
            for (seconds in listOf(1, 10, 45, 120, 600, 1800)) {
                for (audio in listOf(true, false)) {
                    val info = info(seconds, hasAudio = audio)
                    val plan = planCompression(info, target) ?: continue
                    val bytes = (plan.videoBitrate.toLong() + plan.audioBitrate) * info.durationMs / 8000
                    assertTrue(bytes < target.bytes, "$target em $seconds s: $bytes")
                    assertTrue(plan.videoBitrate > 0)
                }
            }
        }
    }

    @Test
    fun semAudioNaoHaTaxaDeAudioEAImagemFicaComOsBits() {
        val with = assertNotNull(planCompression(info(60), CompressionTarget.Mb8))
        val without = assertNotNull(planCompression(info(60, hasAudio = false), CompressionTarget.Mb8))
        assertEquals(0, without.audioBitrate)
        assertTrue(without.videoBitrate > with.videoBitrate)
    }

    @Test
    fun videoLongoDemaisNaoTemPlano() {
        assertNull(planCompression(info(3 * 3600), CompressionTarget.Mb8))
        assertNotNull(planCompression(info(600), CompressionTarget.Mb100))
    }

    @Test
    fun duracaoOuTamanhoInvalidosNaoTemPlano() {
        assertNull(planCompression(info(0), CompressionTarget.Mb8))
        assertNull(planCompression(info(10, width = 0), CompressionTarget.Mb8))
    }

    @Test
    fun aImagemNuncaCresceENemPassaDe1080() {
        assertEquals(1080, assertNotNull(planCompression(info(10, 3840, 2160), CompressionTarget.Mb100)).shortSide)
        assertEquals(480, assertNotNull(planCompression(info(10, 640, 480), CompressionTarget.Mb100)).shortSide)
        // Um lado fora da lista fica como está, se a taxa o sustenta.
        assertEquals(600, assertNotNull(planCompression(info(10, 800, 600), CompressionTarget.Mb100)).shortSide)
    }

    @Test
    fun emPeEDeitadoTemOMesmoPlano() {
        assertEquals(planCompression(info(60, 1920, 1080), CompressionTarget.Mb20), planCompression(info(60, 1080, 1920), CompressionTarget.Mb20))
    }

    @Test
    fun sessentaQuadrosSoFicamQuandoAImagemInteiraCabe() {
        val roomy = assertNotNull(planCompression(info(10, frameRate = 60f), CompressionTarget.Mb50))
        assertEquals(60f, roomy.frameRate)
        assertFalse(roomy.dropsFrames)

        val tight = assertNotNull(planCompression(info(60, frameRate = 60f), CompressionTarget.Mb20))
        assertEquals(30f, tight.frameRate)
        assertTrue(tight.dropsFrames)
    }

    @Test
    fun umaTaxaUmPoucoAcimaDeTrintaOuDesconhecidaNaoDescartaQuadros() {
        assertFalse(assertNotNull(planCompression(info(60, frameRate = 30.03f), CompressionTarget.Mb8)).dropsFrames)
        val unknown = assertNotNull(planCompression(info(60, frameRate = 0f), CompressionTarget.Mb8))
        assertFalse(unknown.dropsFrames)
        assertEquals(30f, unknown.frameRate)
    }

    @Test
    fun videoCurtoNaoPedeUmaTaxaAbsurdaParaEncherOAlvo() {
        val plan = assertNotNull(planCompression(info(2), CompressionTarget.Mb100))
        assertTrue(plan.videoBitrate < 20_000_000, "${plan.videoBitrate}")
    }

    @Test
    fun comTaxaVariavelOQuadroEMenorParaOPisoDoAndroidCaberNoAlvo() {
        val constant = assertNotNull(planCompression(info(30), CompressionTarget.Mb8))
        val variable = assertNotNull(planCompression(info(30, constantBitrate = false), CompressionTarget.Mb8))
        assertTrue(variable.shortSide < constant.shortSide)
        assertEquals(constant.videoBitrate, variable.videoBitrate)
    }

    @Test
    fun oIndiceDeUmVideoLongoVaiParaOFimSemReservarEspacoAToa() {
        val short = assertNotNull(planCompression(info(60), CompressionTarget.Mb100))
        val long = assertNotNull(planCompression(info(1200), CompressionTarget.Mb100))
        assertTrue(short.indexAtStart)
        assertFalse(long.indexAtStart)
    }

    @Test
    fun seOVideoPassouDoAlvoAProximaTentativaTemMenosTaxaEUmaImagemMenor() {
        val info = info(30)
        val first = assertNotNull(planCompression(info, CompressionTarget.Mb8))
        val second = assertNotNull(replanCompression(info, first, actualBytes = 8 * MIB * 120 / 100))
        assertTrue(second.shortSide < first.shortSide)
        assertTrue(second.videoBitrate <= first.videoBitrate * 100 / 120 + 1)
        assertEquals(first.targetBytes, second.targetBytes)
    }

    @Test
    fun asTentativasAcabamQuandoNaoHaImagemMenor() {
        val info = info(30)
        var plan = assertNotNull(planCompression(info, CompressionTarget.Mb8))
        var count = 0
        while (true) {
            plan = replanCompression(info, plan, plan.targetBytes + 1) ?: break
            count++
            assertTrue(count < 10)
        }
        assertTrue(count > 0)
    }
}

class CompressibleFilesTest {
    @Test
    fun soUmVideoDisponivelDeTamanhoConhecidoPodeSerComprimido() {
        assertTrue(video(10 * MIB).compressible)
        assertFalse(video(null).compressible)
        assertFalse(video(10 * MIB, unavailable = true).compressible)
        assertFalse(sizedFile("a.mp4", 10 * MIB, "video/mp4").compressible) // a plataforma não sabe comprimi-lo
    }

    @Test
    fun aOpcaoSoValeParaUmVideoMaiorQueEla() {
        val file = video(20 * MIB)
        val enabled = CompressionTarget.entries.filter { file.shrinksTo(it) }
        assertEquals(listOf(CompressionTarget.Mb8, CompressionTarget.Mb10), enabled) // 20 MB exatos já cabem em 20 MB
        assertTrue(CompressionTarget.entries.none { video(5 * MIB).shrinksTo(it) })
        assertTrue(CompressionTarget.entries.all { video(101 * MIB).shrinksTo(it) })
    }

    @Test
    fun oComprimidoVoltaAoOriginalNasOpcoesNaPreviaENoNome() {
        var released = 0
        val original = video(60 * MIB, "férias.MOV")
        val result = original.compressedTo(CompressedVideo(9 * MIB, open = { ByteReadChannel(byteArrayOf(1)) }, release = { released++ }))

        assertEquals("férias.mp4", result.name)
        assertEquals("video/mp4", result.mimeType)
        assertEquals(9 * MIB, result.size)
        assertSame(original, result.source)
        assertSame(original.preview, result.preview)
        assertTrue(result.compressible)
        assertTrue(result.shrinksTo(CompressionTarget.Mb50)) // conta o original, para dar para trocar 8 MB por 50 MB
        result.release()
        assertEquals(1, released)
        assertEquals("sem-extensao.mp4", video(1, "sem-extensao").compressedTo(CompressedVideo(1, { error("") }, {})).name)
    }

    @Test
    fun umVideoAcimaDoLimiteEntraNoCompositorMasNaoSai() {
        val big = listOf(video(300 * MIB, "grande.mov"))
        assertNull(checkAddition(big))
        assertEquals(AttachmentProblem.FileTooLarge("grande.mov"), checkLimits(big))

        val several = List(3) { video(60 * MIB) }
        assertNull(checkAddition(several))
        assertEquals(AttachmentProblem.TotalTooLarge, checkLimits(several))
    }

    @Test
    fun oQueNaoDaParaComprimirContinuaRecusadoNaEntrada() {
        assertEquals(AttachmentProblem.FileTooLarge("a.zip"), checkAddition(listOf(sizedFile("a.zip", 101 * MIB))))
        // Mesmo comprimido, o vídeo não caberia ao lado do arquivo.
        assertEquals(AttachmentProblem.TotalTooLarge, checkAddition(listOf(sizedFile("a.zip", 100 * MIB), video(200 * MIB))))
        assertEquals(AttachmentProblem.TooMany, checkAddition(List(11) { video(MIB) }))
    }
}
