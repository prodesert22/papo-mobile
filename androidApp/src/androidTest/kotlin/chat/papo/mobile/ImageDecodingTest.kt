package chat.papo.mobile

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.os.ParcelFileDescriptor
import android.provider.Settings
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateObserver
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import chat.papo.mobile.platform.AndroidPlatformUi
import chat.papo.mobile.platform.AnimatedImagePainter
import chat.papo.mobile.ui.components.PlatformImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A decodificação de imagens no Android de verdade: o `ImageDecoder` do sistema não roda nos testes da JVM.
 * Usa as imagens de [ImageSamples] e nunca toca no app instalado.
 */
@RunWith(AndroidJUnit4::class)
class ImageDecodingTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val ui = AndroidPlatformUi(context)
    private val opened = mutableListOf<PlatformImage>()

    // A escala de animação do sistema como estava antes do teste (os emuladores costumam deixá-la em 0).
    private var savedScale: String? = null
    private var scaleChanged = false

    /** Cada teste começa com as animações ligadas, seja qual for a configuração do aparelho. */
    @Before
    fun animationsOn() = setAnimationScale("1")

    @After
    fun cleanUp() {
        opened.forEach(PlatformImage::close)
        if (scaleChanged) {
            shell(savedScale?.let { "settings put global animator_duration_scale $it" } ?: "settings delete global animator_duration_scale")
        }
    }

    private fun decode(bytes: ByteArray, maxPx: Int = 128, animate: Boolean = true): PlatformImage? = runBlocking {
        ui.decodeImage(bytes, maxPx, animate)
    }?.also { opened += it }

    private fun decoded(bytes: ByteArray, maxPx: Int = 128, animate: Boolean = true): PlatformImage =
        assertNotNull(decode(bytes, maxPx, animate), "a imagem deveria decodificar")

    private fun shell(command: String) {
        val output = instrumentation.uiAutomation.executeShellCommand(command)
        ParcelFileDescriptor.AutoCloseInputStream(output).use { it.readBytes() } // espera o comando terminar
    }

    private fun setAnimationScale(value: String) {
        if (!scaleChanged) {
            savedScale = Settings.Global.getString(context.contentResolver, "animator_duration_scale")
            scaleChanged = true
        }
        shell("settings put global animator_duration_scale $value")
    }

    private fun isRunning(image: PlatformImage): Boolean = (image.painter as AnimatedImagePainter).isRunning

    /**
     * O APNG muda de estado na thread do decodificador: logo depois de um `start` seguido de um `stop` (ou o contrário) o
     * estado pode passar por um valor antigo. O que conta é o estado a que se chega, então espera por ele.
     */
    private fun assertRunning(image: PlatformImage, expected: Boolean, message: String = "") {
        val reached = runBlocking {
            withTimeoutOrNull(5_000) {
                while (isRunning(image) != expected) delay(20)
                true
            }
        }
        assertNotNull(reached, "esperava isRunning=$expected. $message")
    }

    /** Uma cópia da imagem entrando na composição (um `remember` do painter), como o Compose a anuncia. */
    private fun show(image: PlatformImage): RememberObserver = (image.painter as RememberObserver).also { it.onRemembered() }

    /** Põe uma cópia à vista e espera ver os três discos, na ordem em que o quadro muda; devolve o que viu (pode incluir "transparente" antes do primeiro quadro). */
    private fun awaitAllFrames(image: PlatformImage, px: Int = 64): Set<String> {
        show(image)
        return awaitFrames(image, px)
    }

    /** Espera ver os três discos numa imagem que já está à vista. */
    private fun awaitFrames(image: PlatformImage, px: Int = 64): Set<String> = runBlocking {
        val seen = mutableSetOf<String>()
        withTimeout(10_000) {
            while (!seen.containsAll(listOf("vermelho", "amarelo", "verde"))) {
                seen += discColor(render(image, px))
                delay(40)
            }
        }
        seen
    }

    /**
     * Os arquivos de uma pasta e dos que há dentro dela, com o tamanho: o que o app guarda no disco. Ficam de fora dois arquivos
     * que bibliotecas gravam sozinhas, em segundo plano, e que podem cair no meio de um teste sem ter nada a ver com imagens:
     * - `files/profileInstalled`, a marca do `androidx.profileinstaller` (vem com o Compose), gravada de 5 a 6 s depois do
     *   primeiro quadro do processo. Num emulador novo, como o do CI, ela nasce durante os testes: foi o que derrubou o
     *   lançamento da v0.12.0 e o PR da 0.13.3;
     * - o registro de uso do Firebase, em `files/datastore/FirebaseHeartBeat…`, quando o app tem a configuração do Firebase
     *   (o CI de lançamento tem).
     */
    private fun filesOnDisk(): Map<String, Long> = listOfNotNull(
        context.filesDir, context.cacheDir, context.codeCacheDir, context.noBackupFilesDir,
        context.getExternalFilesDir(null), context.externalCacheDir,
    ).flatMap { root -> root.walkTopDown().filter(File::isFile).toList() }
        .filterNot { it.parentFile == context.filesDir && it.name == "profileInstalled" }
        .filterNot { it.parentFile?.name == "datastore" && it.name.startsWith("FirebaseHeartBeat") }
        .associate { it.path to it.length() }

    /** Os chunks de um PNG, na ordem, cada um com o comprimento, o tipo, os dados e o CRC. */
    private fun chunksOf(png: ByteArray): List<ByteArray> {
        val chunks = mutableListOf<ByteArray>()
        var offset = 8 // depois da assinatura
        while (offset < png.size) {
            val end = offset + 12 + ByteBuffer.wrap(png, offset, 4).int
            chunks += png.copyOfRange(offset, end)
            offset = end
        }
        return chunks
    }

    private fun typeOf(chunk: ByteArray) = String(chunk, 4, 4, Charsets.US_ASCII)

    /** Pinta o [PlatformImage.painter] como o Compose faria, num bitmap de [px] x [px]. */
    private fun render(image: PlatformImage, px: Int = 64): Bitmap {
        val target = ImageBitmap(px, px)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(target), Size(px.toFloat(), px.toFloat())) {
            with(image.painter) { draw(size) }
        }
        return target.asAndroidBitmap()
    }

    /** O disco colorido das amostras cobre este ponto em todos os quadros (e em qualquer tamanho). */
    private fun discColor(bitmap: Bitmap): String {
        val pixel = bitmap.getPixel(bitmap.width * 30 / 64, bitmap.height * 30 / 64)
        val colors = mapOf("vermelho" to Color.rgb(255, 70, 70), "amarelo" to Color.rgb(255, 200, 40), "verde" to Color.rgb(60, 200, 120))
        if (Color.alpha(pixel) < 128) return "transparente"
        return colors.minBy { (_, c) ->
            listOf(Color.red(pixel) - Color.red(c), Color.green(pixel) - Color.green(c), Color.blue(pixel) - Color.blue(c)).sumOf { it * it }
        }.key
    }

    // O que anima e o que não anima

    @Test
    fun gifDeTresQuadrosAnimaNoTamanhoDaImagem() {
        val image = decoded(ImageSamples.animatedGif)
        assertTrue(image.animated)
        assertEquals(64 to 64, image.width to image.height)
    }

    @Test
    fun webpAnimadoAnima() {
        assertTrue(decoded(ImageSamples.animatedWebp).animated)
    }

    @Test
    fun gifDeUmQuadroSoVemParado() {
        val image = decoded(ImageSamples.singleFrameGif)
        assertFalse(image.animated)
        assertEquals("vermelho", discColor(render(image)))
    }

    @Test
    fun webpPngEJpegSemAnimacaoVemParados() {
        for (bytes in listOf(ImageSamples.stillWebp, ImageSamples.png, ImageSamples.jpeg)) {
            val image = decoded(bytes)
            assertFalse(image.animated)
            assertEquals(64 to 64, image.width to image.height)
            assertEquals("vermelho", discColor(render(image)))
        }
    }

    @Test
    fun apngDeTresQuadrosAnimaNoTamanhoDaImagem() {
        val image = decoded(ImageSamples.apng)
        assertTrue(image.animated)
        assertEquals(64 to 64, image.width to image.height)
    }

    @Test
    fun apngDeUmQuadroSoVemParado() {
        // O acTL ainda promete três quadros, mas só o primeiro fcTL fica: a biblioteca vê um quadro e o ImageDecoder decodifica a imagem.
        val chunks = chunksOf(ImageSamples.apng)
        val secondFrame = chunks.indices.filter { typeOf(chunks[it]) == "fcTL" }[1]
        val oneFrame = ImageSamples.apng.copyOf(8) + chunks.take(secondFrame).fold(ByteArray(0), ByteArray::plus) + chunks.last()
        val image = decoded(oneFrame)
        assertFalse(image.animated)
        assertEquals(64 to 64, image.width to image.height)
        assertEquals("vermelho", discColor(render(image)))
    }

    @Test
    fun apngCortadoNuncaAnimaNemTrava() {
        val image = decode(ImageSamples.apng.copyOf(ImageSamples.apng.size - 60))
        assertTrue(image == null || !image.animated)
    }

    @Test
    fun comAnimateFalsoQualquerFormatoVemNoPrimeiroQuadro() {
        for (bytes in listOf(ImageSamples.animatedGif, ImageSamples.animatedWebp, ImageSamples.apng)) {
            val image = decoded(bytes, animate = false)
            assertFalse(image.animated)
            assertEquals("vermelho", discColor(render(image)))
            // Parado de verdade: nada a iniciar.
            image.start()
            assertEquals("vermelho", discColor(render(image)))
        }
    }

    // O que não é imagem

    @Test
    fun bytesQueNaoSaoImagemViramNull() {
        assertNull(decode(ByteArray(0)))
        assertNull(decode("isto não é uma imagem".encodeToByteArray()))
        assertNull(decode(ImageSamples.png.copyOf(24))) // só o começo do PNG
        assertNull(decode(ImageSamples.animatedGif.copyOf(10), animate = false))
    }

    // Tamanho

    @Test
    fun oLadoMaiorSeReduzAoLimiteSemAmpliarNuncaNosDoisCaminhos() {
        for (bytes in listOf(ImageSamples.animatedGif, ImageSamples.animatedWebp, ImageSamples.apng, ImageSamples.png, ImageSamples.stillWebp, ImageSamples.jpeg)) {
            val reduced = decoded(bytes, maxPx = 32)
            assertEquals(32 to 32, reduced.width to reduced.height)
            val kept = decoded(bytes, maxPx = 256)
            assertEquals(64 to 64, kept.width to kept.height)
        }
    }

    @Test
    fun oPainterTemOTamanhoPedido() {
        for (bytes in listOf(ImageSamples.animatedGif, ImageSamples.apng, ImageSamples.png)) {
            val image = decoded(bytes, maxPx = 32)
            assertEquals(Size(32f, 32f), image.painter.intrinsicSize)
        }
    }

    // A animação em si

    @Test
    fun aAnimacaoAvancaOsQuadrosDepoisDeStart() = runBlocking {
        val image = decoded(ImageSamples.animatedGif)
        assertEquals("vermelho", discColor(render(image)))
        show(image)
        val seen = mutableSetOf<String>()
        withTimeout(10_000) {
            while (seen.size < 3) {
                seen += discColor(render(image))
                delay(40)
            }
        }
        assertEquals(setOf("vermelho", "amarelo", "verde"), seen)
    }

    @Test
    fun apngAvancaOsQuadrosDepoisDeStart() {
        assertTrue(awaitAllFrames(decoded(ImageSamples.apng)).containsAll(listOf("vermelho", "amarelo", "verde")))
    }

    @Test
    fun apngReduzidoPelaAmostragemAindaPintaOsTresQuadros() {
        // maxPx 16 sobre 64: os quadros são decodificados com a amostragem 4, e os de região parcial caem na posição certa.
        val image = decoded(ImageSamples.apng, maxPx = 16)
        assertEquals(16 to 16, image.width to image.height)
        assertTrue(awaitAllFrames(image, px = 16).containsAll(listOf("vermelho", "amarelo", "verde")))
    }

    @Test
    fun apngDesenhadoMaiorQueOPedidoContinuaNaAmostragemDoPedido() {
        // O Compose pode desenhar a imagem maior que o `maxPx`; a biblioteca, sozinha, passaria à tela inteira. O resultado tem de ser o mesmo.
        val image = decoded(ImageSamples.apng, maxPx = 16)
        assertTrue(awaitAllFrames(image, px = 256).containsAll(listOf("vermelho", "amarelo", "verde")))
    }

    @Test
    fun apngNaoGravaNadaNoDisco() {
        val before = filesOnDisk()
        val image = decoded(ImageSamples.apng)
        awaitAllFrames(image)
        image.stop()
        image.start()
        image.close()
        assertEquals(before, filesOnDisk())
    }

    @Test
    fun startPararEFecharControlamAAnimacao() {
        for (bytes in listOf(ImageSamples.animatedGif, ImageSamples.animatedWebp, ImageSamples.apng)) {
            val image = decoded(bytes)
            assertRunning(image, false, "decodificada, sem nenhuma cópia à vista, não anima")
            val copy = show(image)
            assertRunning(image, true, "com uma cópia à vista anima")
            image.stop()
            assertRunning(image, false)
            image.start()
            assertRunning(image, true, "start depois de stop retoma")
            copy.onForgotten()
            assertRunning(image, false, "sem cópia à vista para")
            image.start()
            assertRunning(image, false, "start sem cópia à vista não anima")
            show(image)
            assertRunning(image, true)
            image.close()
            assertRunning(image, false, "fechar para")
            image.start()
            show(image)
            assertRunning(image, false, "depois de fechada não volta a animar")
        }
    }

    @Test
    fun cadaCopiaDaMesmaImagemMudaDeQuadroSemDecodificarDeNovo() {
        for (bytes in listOf(ImageSamples.animatedGif, ImageSamples.apng)) {
            val image = decoded(bytes)
            // Duas cópias do mesmo painter, em tamanhos diferentes (um emoji no texto e outro numa reação).
            show(image)
            show(image)
            runBlocking {
                val seenSmall = mutableSetOf<String>()
                val seenLarge = mutableSetOf<String>()
                withTimeout(10_000) {
                    while (!seenSmall.containsAll(listOf("vermelho", "amarelo", "verde")) || !seenLarge.containsAll(listOf("vermelho", "amarelo", "verde"))) {
                        seenSmall += discColor(render(image, 32))
                        seenLarge += discColor(render(image, 128))
                        delay(40)
                    }
                }
            }
        }
    }

    @Test
    fun cadaCopiaDaMesmaImagemERedesenhadaACadaQuadro() {
        // O Compose redesenha quem leu o estado do painter: as duas cópias, não só a última, têm de ser avisadas de cada quadro novo.
        for (bytes in listOf(ImageSamples.animatedGif, ImageSamples.apng)) {
            val image = decoded(bytes)
            val redraws = IntArray(2)
            val observer = SnapshotStateObserver { it() }
            observer.start()
            try {
                // Lê o painter como uma cópia faria ao desenhar, e lê de novo a cada aviso.
                fun watch(index: Int) {
                    observer.observeReads(index, { scope -> redraws[scope]++; watch(scope) }) { render(image) }
                }
                repeat(2) { show(image); watch(it) }
                runBlocking {
                    withTimeout(10_000) {
                        while (redraws.any { it < 6 }) {
                            Snapshot.sendApplyNotifications()
                            delay(40)
                        }
                    }
                }
            } finally {
                observer.stop()
            }
        }
    }

    @Test
    fun pararUmaCopiaNaoParaAOutraEAUltimaAPararParaAAnimacao() {
        for (bytes in listOf(ImageSamples.animatedGif, ImageSamples.apng)) {
            val image = decoded(bytes)
            val first = show(image)
            val second = show(image)
            assertRunning(image, true)
            first.onForgotten()
            assertRunning(image, true, "a outra cópia ainda está à vista")
            assertTrue(awaitFrames(image).containsAll(listOf("vermelho", "amarelo", "verde")), "e continua mudando de quadro")
            second.onForgotten()
            assertRunning(image, false, "a última cópia saiu")
            val third = show(image)
            assertRunning(image, true, "uma cópia nova a faz andar de novo")
            third.onForgotten()
            assertRunning(image, false)
        }
    }

    @Test
    fun copiaAbandonadaAntesDeEntrarNaoContaComoAVista() {
        for (bytes in listOf(ImageSamples.animatedGif, ImageSamples.apng)) {
            val image = decoded(bytes)
            (image.painter as RememberObserver).onAbandoned()
            assertRunning(image, false)
            val copy = show(image)
            (image.painter as RememberObserver).onAbandoned()
            assertRunning(image, true, "abandonar outra não tira a que está à vista")
            copy.onForgotten()
            copy.onForgotten() // um a mais não deixa a conta negativa
            assertRunning(image, false)
            show(image)
            assertRunning(image, true)
        }
    }

    @Test
    fun pausarAImagemParaTodasAsCopiasERetomarAsFazAnimarDeNovo() {
        for (bytes in listOf(ImageSamples.animatedGif, ImageSamples.apng)) {
            val image = decoded(bytes)
            show(image)
            show(image)
            assertRunning(image, true)
            image.stop()
            assertRunning(image, false, "pausar para todas as cópias")
            image.start()
            assertRunning(image, true)
        }
    }

    @Test
    fun startESopareEmImagemParadaNaoFazemNada() {
        val image = decoded(ImageSamples.png)
        image.start()
        image.stop()
        image.close()
        assertFalse(image.animated)
    }

    // "Remover animações" do sistema

    @Test
    fun comAsAnimacoesDoSistemaDesligadasTudoVemParado() {
        setAnimationScale("0")
        for (bytes in listOf(ImageSamples.animatedGif, ImageSamples.animatedWebp, ImageSamples.apng)) {
            val image = decoded(bytes)
            assertFalse(image.animated)
            assertEquals("vermelho", discColor(render(image)))
        }
        setAnimationScale("1")
        assertTrue(decoded(ImageSamples.animatedGif).animated, "ligadas de novo, volta a animar")
    }

    @Test
    fun desligarAsAnimacoesDepoisDeDecodificarImpedeOStart() {
        val image = decoded(ImageSamples.animatedGif)
        setAnimationScale("0")
        show(image)
        assertRunning(image, false, "uma cópia que entra depois de desligar as animações não anima")
        image.start()
        assertRunning(image, false)
        setAnimationScale("1")
        image.start()
        assertRunning(image, true)
    }

    // Quem chama

    @Test
    fun osBytesDeOrigemNaoMudam() {
        for (bytes in listOf(ImageSamples.animatedGif, ImageSamples.apng)) {
            val copy = bytes.copyOf()
            val image = decoded(bytes)
            awaitAllFrames(image) // anima por todos os quadros
            image.close()
            assertContentEquals(copy, bytes)
        }
    }

    @Test
    fun variasCopiasDecodificadasAoMesmoTempoAnimamTodas() {
        // Uma mensagem com o mesmo emoji várias vezes decodifica uma cópia por vez de composição, em paralelo.
        for (bytes in listOf(ImageSamples.animatedGif, ImageSamples.apng)) {
            repeat(5) {
                val copies = runBlocking {
                    (1..8).map { async(Dispatchers.Default) { ui.decodeImage(bytes, 128, true) } }.awaitAll()
                }.filterNotNull().also { opened += it }
                assertEquals(8, copies.size)
                assertEquals(List(8) { true }, copies.map { it.animated })
                // E todas andam de verdade (cada uma com o seu decodificador, sobre os mesmos bytes).
                copies.forEach(::show)
                copies.forEach { assertTrue(awaitFrames(it).containsAll(listOf("vermelho", "amarelo", "verde"))) }
            }
        }
    }

    @Test
    fun cancelarNaoEngoleOCancelamento() {
        val cancelled = Job().apply { cancel() }
        assertFailsWith<CancellationException> {
            runBlocking { withContext(cancelled + Dispatchers.Default) { ui.decodeImage(ImageSamples.animatedGif, 128, true) } }
        }
    }
}
