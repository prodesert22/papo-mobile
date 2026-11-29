package chat.papo.mobile

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.ExifInterface
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import chat.papo.mobile.data.api.OutgoingFile
import chat.papo.mobile.media.exifHasGps
import chat.papo.mobile.media.exifOrientation
import chat.papo.mobile.media.uprightOrSame
import chat.papo.mobile.media.uprighted
import chat.papo.mobile.platform.AndroidPlatformUi
import chat.papo.mobile.ui.components.PlatformImage
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.runBlocking
import kotlinx.io.readByteArray
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.system.measureTimeMillis
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * A foto que o EXIF manda girar, regravada em pé, no Android de verdade: o `ImageDecoder` e o codificador do sistema não
 * rodam nos testes da JVM. Usa só imagens geradas aqui e a pasta de cache do APK de teste; nunca toca no app instalado.
 */
@RunWith(AndroidJUnit4::class)
class PhotoNormalizerTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val ui = AndroidPlatformUi(instrumentation.targetContext)
    private val normalizer = ui.photoNormalizer
    private val scratch = mutableListOf<File>()

    @After
    fun cleanUp() = scratch.forEach(File::delete)

    /** Cima à esquerda vermelho, cima à direita verde, baixo à esquerda azul, baixo à direita amarelo: a paisagem que o sensor grava. */
    private fun quadrants(width: Int, height: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val halfX = width / 2f
        val halfY = height / 2f
        Canvas(bitmap).apply {
            drawRect(0f, 0f, halfX, halfY, Paint().apply { color = Color.RED })
            drawRect(halfX, 0f, width.toFloat(), halfY, Paint().apply { color = Color.GREEN })
            drawRect(0f, halfY, halfX, height.toFloat(), Paint().apply { color = Color.BLUE })
            drawRect(halfX, halfY, width.toFloat(), height.toFloat(), Paint().apply { color = Color.YELLOW })
        }
        return bitmap
    }

    /** O JPEG de [bitmap] com a orientação [orientation] no EXIF, como o celular o grava, e a localização se [withGps]. */
    private fun exifJpeg(bitmap: Bitmap, orientation: Int, withGps: Boolean = false): ByteArray {
        val file = File.createTempFile("papo-teste-foto", ".jpg").also { scratch += it }
        file.writeBytes(ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray())
        ExifInterface(file.absolutePath).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
            if (withGps) {
                setAttribute(ExifInterface.TAG_GPS_LATITUDE, "12/1,58/1,17/1")
                setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "S")
                setAttribute(ExifInterface.TAG_GPS_LONGITUDE, "38/1,30/1,5/1")
                setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, "W")
            }
            saveAttributes()
        }
        return file.readBytes()
    }

    private fun upright(jpeg: ByteArray): ByteArray? = runBlocking { normalizer.upright(jpeg) }

    /** Os pixels como estão no arquivo: o `BitmapFactory` não aplica o EXIF, então o que se vê aqui é o que um cliente que o ignora mostraria. */
    private fun rawPixels(bytes: ByteArray): Bitmap = assertNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))

    /** O pixel perto do canto pedido, longe das bordas entre as cores. */
    private fun Bitmap.corner(right: Boolean, bottom: Boolean): Int =
        getPixel(if (right) width - 1 - width / 10 else width / 10, if (bottom) height - 1 - height / 10 else height / 10)

    private fun assertColor(expected: Int, actual: Int, where: String) {
        val near = listOf(Color.red(expected) to Color.red(actual), Color.green(expected) to Color.green(actual), Color.blue(expected) to Color.blue(actual))
            .all { (e, a) -> kotlin.math.abs(e - a) <= 48 }
        assertTrue(near, "$where: esperado #${Integer.toHexString(expected)}, veio #${Integer.toHexString(actual)}")
    }

    private fun assertNoOrientation(bytes: ByteArray) {
        assertEquals(1, exifOrientation(bytes))
        assertFalse(String(bytes, Charsets.ISO_8859_1).contains("Exif"), "a foto regravada não leva EXIF")
        val file = File.createTempFile("papo-teste-saida", ".jpg").also { scratch += it }
        file.writeBytes(bytes)
        // Sem a etiqueta o `ExifInterface` pode responder "indefinida" (0) em vez do padrão pedido: as duas querem dizer "não gire".
        val tag = ExifInterface(file.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, -1)
        val upright = setOf(-1, ExifInterface.ORIENTATION_UNDEFINED, ExifInterface.ORIENTATION_NORMAL)
        assertTrue(tag in upright, "orientação na saída: $tag")
    }

    @Test
    fun orientacaoSeisViraRetratoComOsCantosNoLugarCerto() {
        val fixed = assertNotNull(upright(exifJpeg(quadrants(160, 80), ExifInterface.ORIENTATION_ROTATE_90)))

        val pixels = rawPixels(fixed)
        assertEquals(80 to 160, pixels.width to pixels.height)
        // Girar 90 graus no sentido horário: o vermelho (cima à esquerda) vai para cima à direita.
        assertColor(Color.BLUE, pixels.corner(right = false, bottom = false), "cima à esquerda")
        assertColor(Color.RED, pixels.corner(right = true, bottom = false), "cima à direita")
        assertColor(Color.YELLOW, pixels.corner(right = false, bottom = true), "baixo à esquerda")
        assertColor(Color.GREEN, pixels.corner(right = true, bottom = true), "baixo à direita")
        assertNoOrientation(fixed)
    }

    @Test
    fun orientacaoOitoGiraNoSentidoContrario() {
        val fixed = assertNotNull(upright(exifJpeg(quadrants(160, 80), ExifInterface.ORIENTATION_ROTATE_270)))

        val pixels = rawPixels(fixed)
        assertEquals(80 to 160, pixels.width to pixels.height)
        assertColor(Color.GREEN, pixels.corner(right = false, bottom = false), "cima à esquerda")
        assertColor(Color.YELLOW, pixels.corner(right = true, bottom = false), "cima à direita")
        assertColor(Color.RED, pixels.corner(right = false, bottom = true), "baixo à esquerda")
        assertColor(Color.BLUE, pixels.corner(right = true, bottom = true), "baixo à direita")
        assertNoOrientation(fixed)
    }

    @Test
    fun orientacaoTresGiraMeiaVoltaEMantemAPaisagem() {
        val fixed = assertNotNull(upright(exifJpeg(quadrants(160, 80), ExifInterface.ORIENTATION_ROTATE_180)))

        val pixels = rawPixels(fixed)
        assertEquals(160 to 80, pixels.width to pixels.height)
        assertColor(Color.YELLOW, pixels.corner(right = false, bottom = false), "cima à esquerda")
        assertColor(Color.BLUE, pixels.corner(right = true, bottom = false), "cima à direita")
        assertColor(Color.GREEN, pixels.corner(right = false, bottom = true), "baixo à esquerda")
        assertColor(Color.RED, pixels.corner(right = true, bottom = true), "baixo à direita")
        assertNoOrientation(fixed)
    }

    @Test
    fun orientacaoDoisEspelhaNaHorizontal() {
        val fixed = assertNotNull(upright(exifJpeg(quadrants(160, 80), ExifInterface.ORIENTATION_FLIP_HORIZONTAL)))

        val pixels = rawPixels(fixed)
        assertEquals(160 to 80, pixels.width to pixels.height)
        assertColor(Color.GREEN, pixels.corner(right = false, bottom = false), "cima à esquerda")
        assertColor(Color.RED, pixels.corner(right = true, bottom = false), "cima à direita")
    }

    @Test
    fun alocalizacaoDaFotoNaoSai() {
        val source = exifJpeg(quadrants(160, 80), ExifInterface.ORIENTATION_ROTATE_90, withGps = true)
        assertTrue(exifHasGps(source), "a amostra precisa ter localização para o teste valer")

        val fixed = assertNotNull(upright(source))

        assertFalse(exifHasGps(fixed))
        assertNoOrientation(fixed)
    }

    @Test
    fun bytesQueNaoSaoUmaImagemDaoNuloSemLancar() {
        val garbage = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(200) { it.toByte() }

        assertNull(upright(garbage))
        assertNull(upright(ByteArray(0)))
    }

    @Test
    fun fotoCortadaNoMeioDaOuONuloOuUmaImagemNuncaLanca() {
        val whole = exifJpeg(quadrants(160, 80), ExifInterface.ORIENTATION_ROTATE_90)

        // O decodificador do sistema pode aceitar um JPEG cortado (mostra o que leu); o que importa é nunca falhar.
        val fixed = upright(whole.copyOf(whole.size / 2))
        assertTrue(fixed == null || fixed.isNotEmpty())
    }

    @Test
    fun fotoComPixelsDemaisSegueComoVeioPeloTeto() {
        // Uma foto pequena cujo cabeçalho diz 8000 x 7000 (56 megapixels): o limite pega antes de o decodificador alocar a imagem.
        val source = exifJpeg(quadrants(160, 80), ExifInterface.ORIENTATION_ROTATE_90)
        val sof = (0 until source.size - 9).first { source[it] == 0xFF.toByte() && (source[it + 1] == 0xC0.toByte() || source[it + 1] == 0xC2.toByte()) }
        val huge = source.copyOf()
        huge[sof + 5] = (7000 shr 8).toByte()
        huge[sof + 6] = (7000 and 0xFF).toByte()
        huge[sof + 7] = (8000 shr 8).toByte()
        huge[sof + 8] = (8000 and 0xFF).toByte()

        assertNull(upright(huge))
    }

    @Test
    fun oArquivoEmPeSaiComAMiniaturaEmPeEOOriginalSemOrientacaoNaoETocado() = runBlocking<Unit> {
        val rotated = exifJpeg(quadrants(160, 80), ExifInterface.ORIENTATION_ROTATE_90)
        val plain = exifJpeg(quadrants(160, 80), ExifInterface.ORIENTATION_NORMAL)
        val decode: suspend (ByteArray, Int) -> PlatformImage? ={ bytes, maxPx -> ui.decodeImage(bytes, maxPx, animate = false) }

        val untouched = OutgoingFile("sem-giro.jpg", "image/jpeg", plain.size.toLong(), open = { ByteReadChannel(plain) })
        assertSame(untouched, untouched.uprighted(normalizer, decode))

        val source = OutgoingFile("retrato.jpg", "image/jpeg", rotated.size.toLong(), open = { ByteReadChannel(rotated) })
        val fixed = source.uprighted(normalizer, decode)
        assertEquals("retrato.jpg", fixed.name)
        assertEquals("image/jpeg", fixed.mimeType)
        val sent = fixed.open().readRemaining().readByteArray()
        assertEquals(sent.size.toLong(), fixed.size)
        assertNoOrientation(sent)
        val pixels = rawPixels(sent)
        assertTrue(pixels.height > pixels.width, "a foto enviada é de retrato")
        val preview = assertNotNull(fixed.preview(64))
        try {
            assertTrue(preview.height > preview.width, "a miniatura do compositor é de retrato")
        } finally {
            preview.close()
        }
    }

    @Test
    fun fotoSemOrientacaoNaoPassaPelaRegravacaoNemPerdeQualidade() {
        val plain = exifJpeg(quadrants(160, 80), ExifInterface.ORIENTATION_NORMAL)

        assertSame(plain, runBlocking { normalizer.uprightOrSame(plain) })
    }

    @Test
    fun fotoDeDozeMegapixelsFicaEmPeEOTempoVaiParaOLog() {
        val source = exifJpeg(quadrants(4000, 3000), ExifInterface.ORIENTATION_ROTATE_90)
        var fixed: ByteArray? = null

        val millis = measureTimeMillis { fixed = upright(source) }

        // O tempo é só para quem mede no aparelho; nenhum dado da foto vai para o log.
        Log.i("PhotoNormalizerTest", "foto de 12 MP regravada em $millis ms: ${source.size} -> ${fixed?.size} bytes")
        val pixels = rawPixels(assertNotNull(fixed))
        assertEquals(3000 to 4000, pixels.width to pixels.height)
        assertColor(Color.RED, pixels.corner(right = true, bottom = false), "cima à direita")
    }
}
