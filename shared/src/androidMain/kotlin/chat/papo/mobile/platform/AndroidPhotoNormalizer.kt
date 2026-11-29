package chat.papo.mobile.platform

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import chat.papo.mobile.media.PhotoNormalizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer

/** A qualidade do JPEG regravado: alta o bastante para não se notar a segunda compressão, sem inflar o arquivo. */
private const val UPRIGHT_JPEG_QUALITY = 92

/**
 * Mais pixels que isto (50 megapixels, 200 MB como ARGB_8888) o aparelho não decodifica com segurança: a foto segue como veio,
 * e o servidor trata a miniatura. Uma câmera de 48 ou 50 MP em modo de resolução cheia ainda passa.
 */
private const val UPRIGHT_MAX_PIXELS = 50_000_000L

/**
 * Deixa a foto em pé com o `ImageDecoder` e o `Bitmap.compress` do sistema, só em memória. O decodificador aplica a orientação
 * do EXIF aos pixels (o tamanho que ele informa já é o da foto em pé) e o codificador não grava metadado nenhum, então a
 * foto regravada não leva orientação nem localização. Guarda um só bitmap por vez, solto assim que o JPEG sai.
 */
internal class AndroidPhotoNormalizer : PhotoNormalizer {
    override suspend fun upright(jpeg: ByteArray): ByteArray? = withContext(Dispatchers.Default) {
        try {
            uprightNow(jpeg)
        } catch (e: IOException) {
            // `ImageDecoder.DecodeException`: cortada, formato não suportado, ou grande demais (ver o limite acima).
            null
        } catch (e: OutOfMemoryError) {
            // A foto não coube na memória do aparelho: segue o original, o anexo não falha por causa deste passo.
            null
        }
    }

    private suspend fun uprightNow(jpeg: ByteArray): ByteArray? {
        // O ByteBuffer só embrulha o array, sem copiar.
        val source = ImageDecoder.createSource(ByteBuffer.wrap(jpeg))
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            // Antes de alocar: o tamanho já vem na orientação certa, e uma foto absurda não chega a ocupar a memória.
            if (info.size.width.toLong() * info.size.height > UPRIGHT_MAX_PIXELS) throw IOException("foto grande demais para regravar")
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        try {
            currentCoroutineContext().ensureActive()
            // O resultado tem tamanho parecido com o da foto: começar com o dela evita as cópias de crescimento do buffer.
            val out = ByteArrayOutputStream(jpeg.size)
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, UPRIGHT_JPEG_QUALITY, out)) return null
            return out.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }
}

/**
 * Entrega o que [rewrite] devolve. Se quem o espera sai no meio (a tela foi desmontada, a atividade recriada), entrega
 * [original] em vez de perder o anexo, e repassa o cancelamento: a foto da câmera já saiu da memória do provedor, e o
 * seletor deu só um acesso temporário ao arquivo.
 */
internal suspend fun <T> deliverUpright(original: T, deliver: (T) -> Unit, rewrite: suspend () -> T) {
    val result = try {
        rewrite()
    } catch (e: CancellationException) {
        deliver(original)
        throw e
    }
    deliver(result)
}
