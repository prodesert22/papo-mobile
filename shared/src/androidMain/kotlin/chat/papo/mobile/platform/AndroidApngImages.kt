package chat.papo.mobile.platform

import chat.papo.mobile.media.apngPlan
import chat.papo.mobile.media.fitWithin
import chat.papo.mobile.ui.components.PlatformImage
import com.github.penfeizhou.animation.apng.APNGDrawable
import com.github.penfeizhou.animation.apng.decode.APNGDecoder
import com.github.penfeizhou.animation.loader.ByteBufferLoader
import com.github.penfeizhou.animation.loader.Loader
import java.nio.ByteBuffer

/**
 * Anima um APNG com a APNG4Android, porque o `ImageDecoder` o entrega parado. Devolve null quando não dá para animá-lo
 * (tela fora do limite de [apngPlan], arquivo que a biblioteca não lê, um quadro só): quem chamou cai na imagem parada.
 *
 * Memória: a biblioteca guarda só os chunks de cada quadro (posições nos [bytes], que são os do cache em memória) e
 * decodifica um quadro por vez, então o custo não cresce com o número de quadros. O que ela mantém vivo é uma tela
 * e um instantâneo, ambos com as medidas divididas pelo fator de [apngPlan] (o lado maior fica entre `maxPx` e o dobro),
 * mais dois bitmaps de trabalho no tamanho de um quadro inteiro, que a biblioteca não reduz: no máximo 4 MB cada
 * (tela de até [chat.papo.mobile.media.MAX_APNG_CANVAS_PIXELS]). Parar a animação solta tudo isso.
 */
internal fun decodeApng(bytes: ByteArray, maxPx: Int, animationsEnabled: () -> Boolean): PlatformImage? {
    val plan = apngPlan(bytes, maxPx) ?: return null
    val target = fitWithin(plan.canvas.width, plan.canvas.height, maxPx)
    return try {
        val decoder = BoundedApngDecoder(MemoryLoader(bytes), plan.sampleSize)
        // A primeira leitura dos chunks roda na thread do decodificador e quem pede as medidas espera por ela: fazê-la
        // aqui, fora da interface, também confere se o arquivo é mesmo um APNG que a biblioteca lê.
        val canvas = decoder.bounds
        if (canvas.width() <= 0 || canvas.height() <= 0 || decoder.frameCount < MIN_ANIMATED_FRAMES) return null
        // Sem fim, como o GIF (o acTL pode pedir um número de repetições; o app não o respeita).
        animatedImage(SizedApngDrawable(decoder, target.width, target.height).apply { setLoopLimit(0) }, target, animationsEnabled)
    } catch (e: RuntimeException) {
        // Qualquer falha da biblioteca (ela também lança de dentro dos próprios chunks) cai na imagem parada.
        null
    }
}

private const val MIN_ANIMATED_FRAMES = 2

/** Lê os bytes em memória, sem arquivo: cada decodificador tem o seu [ByteBuffer], que só embrulha o array compartilhado. */
private class MemoryLoader(bytes: ByteArray) : ByteBufferLoader() {
    private val buffer: ByteBuffer = ByteBuffer.wrap(bytes)

    override fun getByteBuffer(): ByteBuffer = buffer
}

/**
 * O decodificador que nunca usa uma amostragem menor que [minSampleSize]. A biblioteca escolhe o fator pelo tamanho com
 * que a imagem é desenhada, e uma imagem desenhada maior que o pedido a deixaria decodificar a tela inteira.
 */
private class BoundedApngDecoder(loader: Loader, private val minSampleSize: Int) : APNGDecoder(loader, null) {
    init {
        // A primeira leitura (a das medidas) já aloca os buffers de tela com este fator.
        sampleSize = minSampleSize
    }

    override fun getDesiredSample(desiredWidth: Int, desiredHeight: Int): Int =
        maxOf(minSampleSize, super.getDesiredSample(desiredWidth, desiredHeight))
}

/** O APNG com o tamanho pedido, não o da tela do arquivo: o painter diz ter o mesmo `width` x `height` que o [PlatformImage]. */
private class SizedApngDrawable(decoder: APNGDecoder, private val width: Int, private val height: Int) : APNGDrawable(decoder) {
    override fun getIntrinsicWidth(): Int = width

    override fun getIntrinsicHeight(): Int = height
}
