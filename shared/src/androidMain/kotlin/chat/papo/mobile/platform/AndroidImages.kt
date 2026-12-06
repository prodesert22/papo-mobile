package chat.papo.mobile.platform

import chat.papo.mobile.media.svgWithinLimits
import kotlinx.coroutines.asCoroutineDispatcher
import java.util.concurrent.Executors
import chat.papo.mobile.media.looksLikeSvg
import chat.papo.mobile.media.SVG_MAX_BYTES
import com.caverock.androidsvg.SVGParseException
import com.caverock.androidsvg.SVG
import com.caverock.androidsvg.RenderOptions
import android.graphics.Canvas
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.drawable.Animatable
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.provider.Settings
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import chat.papo.mobile.media.ImageKind
import chat.papo.mobile.media.PixelSize
import chat.papo.mobile.media.fitWithin
import chat.papo.mobile.media.sniffImage
import chat.papo.mobile.ui.components.PlatformImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.ByteBuffer

/** Decodifica imagens com o `ImageDecoder` do sistema (e o APNG animado com a APNG4Android), direto dos bytes em memória: nada vai para o disco. */
internal class AndroidImages(context: Context) {
    private val resolver = context.applicationContext.contentResolver

    /** "Remover animações" (e a escala de animação em zero, nas opções do desenvolvedor) zera esta configuração. */
    private fun animationsEnabled(): Boolean =
        Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f

    suspend fun decode(bytes: ByteArray, maxPx: Int, animate: Boolean, svg: Boolean = false): PlatformImage? {
        // O SVG é desenhado na thread dele: um documento pesado não prende o Dispatchers.Default do resto do app.
        if (svg && looksLikeSvg(bytes)) return withContext(svgDispatcher) { decodeSvg(bytes, maxPx) }
        return decodeRaster(bytes, maxPx, animate)
    }

    private suspend fun decodeRaster(bytes: ByteArray, maxPx: Int, animate: Boolean): PlatformImage? = withContext(Dispatchers.Default) {
        try {
            decodeNow(bytes, maxPx, animate && animationsEnabled())
        } catch (e: IOException) {
            // `ImageDecoder.DecodeException`: não é imagem, está cortada ou o formato não é suportado.
            null
        }
    }

    private fun decodeNow(bytes: ByteArray, maxPx: Int, animate: Boolean): PlatformImage? {
        // Só gasta o caminho de animação quem pode animar: o formato vem dos bytes, não do `format` do servidor.
        val kind = sniffImage(bytes)
        // O `ImageDecoder` não anima APNG (entrega o primeiro quadro), então ele tem decodificador próprio.
        if (animate && kind == ImageKind.Apng) decodeApng(bytes, maxPx, ::animationsEnabled)?.let { return it }
        // O ByteBuffer só embrulha o array, sem copiar: o AnimatedImageDrawable segue lendo dele depois
        // do retorno, e o array é o do cache em memória, compartilhado. Ninguém escreve nele.
        val source = ImageDecoder.createSource(ByteBuffer.wrap(bytes))
        var target = PixelSize(1, 1)
        val sizing = ImageDecoder.OnHeaderDecodedListener { decoder, info, _ ->
            target = fitWithin(info.size.width, info.size.height, maxPx)
            decoder.setTargetSize(target.width, target.height)
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        if (!animate || !kind.mayAnimate) return StillImage(ImageDecoder.decodeBitmap(source, sizing))
        return when (val drawable = ImageDecoder.decodeDrawable(source, sizing)) {
            is AnimatedImageDrawable -> {
                drawable.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                animatedImage(drawable, target, ::animationsEnabled)
            }
            // Um GIF de um quadro só, ou um APNG que não deu para animar (decodeApng devolveu null), chega como imagem comum.
            is BitmapDrawable -> StillImage(drawable.bitmap)
            // O `ImageDecoder` ainda devolve um NinePatchDrawable para um PNG com chunk `npTc`: não serve de emoji.
            else -> null
        }
    }
}

internal class StillImage(bitmap: Bitmap) : PlatformImage {
    override val painter: Painter = BitmapPainter(bitmap.asImageBitmap())
    override val width: Int = bitmap.width
    override val height: Int = bitmap.height
    override val animated: Boolean = false

    override fun start() = Unit

    override fun stop() = Unit

    override fun close() = Unit
}

/**
 * Uma imagem animada por um [Drawable] que sabe começar e parar: o `AnimatedImageDrawable` do sistema ou o APNG da
 * biblioteca. Quem anima, e quando, é o [AnimatedImagePainter]: aqui só se repassa o que a tela permite.
 */
internal fun <D> animatedImage(drawable: D, size: PixelSize, animationsEnabled: () -> Boolean): PlatformImage
    where D : Drawable, D : Animatable = AnimatedImage(AnimatedImagePainter(drawable, drawable, size, animationsEnabled), size)

private class AnimatedImage(private val animation: AnimatedImagePainter, size: PixelSize) : PlatformImage {
    override val painter: Painter = animation
    override val width: Int = size.width
    override val height: Int = size.height
    override val animated: Boolean = true

    override fun start() = animation.resume()

    override fun stop() = animation.pause()

    /** Parar solta os quadros e os bitmaps do APNG; o que sobra (o array de bytes, que é do cache) tem outro dono. */
    override fun close() = animation.close()
}

/**
 * Desenha o SVG de [bytes] num bitmap cujo lado maior é [maxPx] (até [SVG_MAX_SIDE]), parado. A AndroidSVG não busca nada fora
 * do documento: nenhum `SVGExternalFileResolver` é registrado, então imagens e fontes externas ficam de fora, e as entidades
 * XML vão desligadas. Um arquivo maior que [SVG_MAX_BYTES] ou que não se lê como SVG devolve null.
 */
internal fun decodeSvg(bytes: ByteArray, maxPx: Int): PlatformImage? {
    if (bytes.size > SVG_MAX_BYTES) return null
    val text = bytes.decodeToString()
    if (!svgWithinLimits(text)) return null
    SVG.setInternalEntitiesEnabled(false)
    val svg = try {
        SVG.getFromString(text)
    } catch (e: SVGParseException) {
        return null
    }
    val box = svg.documentViewBox
    var width = svg.documentWidth.takeIf { it > 0f } ?: box?.width() ?: DEFAULT_SVG_SIDE
    var height = svg.documentHeight.takeIf { it > 0f } ?: box?.height() ?: DEFAULT_SVG_SIDE
    if (width <= 0f || height <= 0f) {
        width = DEFAULT_SVG_SIDE
        height = DEFAULT_SVG_SIDE
    }
    if (box == null) svg.setDocumentViewBox(0f, 0f, width, height)
    // Vetor: a imagem sai no tamanho pedido, maior ou menor que o do documento, sem perder nitidez.
    val side = minOf(maxPx, SVG_MAX_SIDE).toFloat()
    val scale = side / maxOf(width, height)
    val outWidth = (width * scale).toInt().coerceAtLeast(1)
    val outHeight = (height * scale).toInt().coerceAtLeast(1)
    val bitmap = Bitmap.createBitmap(outWidth, outHeight, Bitmap.Config.ARGB_8888)
    return try {
        svg.renderToCanvas(Canvas(bitmap), RenderOptions().viewPort(0f, 0f, outWidth.toFloat(), outHeight.toFloat()))
        StillImage(bitmap)
    } catch (e: RuntimeException) {
        bitmap.recycle()
        null
    }
}

/** O maior lado em que um SVG é desenhado, qualquer que seja o pedido: 2048² em ARGB são 16 MiB. */
private const val SVG_MAX_SIDE = 2048

/** O lado de um SVG que não diz o próprio tamanho. */
private const val DEFAULT_SVG_SIDE = 512f

/** Uma thread só para desenhar SVG: o desenho não pode ser interrompido, então ele não ocupa a do resto das imagens. */
private val svgDispatcher = Executors.newSingleThreadExecutor { runnable ->
    Thread(runnable, "papo-svg").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
}.asCoroutineDispatcher()
