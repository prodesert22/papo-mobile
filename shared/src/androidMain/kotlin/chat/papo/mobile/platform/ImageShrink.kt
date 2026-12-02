package chat.papo.mobile.platform

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import chat.papo.mobile.media.fitWithin
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer

/**
 * [image] reduzida para caber em [sizePx] de lado, na orientação do EXIF e sem metadados, recodificada em WebP com [quality];
 * nulo se não é uma imagem que o aparelho lê. Só o primeiro quadro de uma animação. Bloqueia: quem chama escolhe a thread.
 */
internal fun shrinkImage(image: ByteArray, sizePx: Int, quality: Int): ByteArray? {
    val bitmap = try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(image))) { decoder, info, _ ->
            val target = fitWithin(info.size.width, info.size.height, sizePx)
            decoder.setTargetSize(target.width, target.height)
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    } catch (_: IOException) {
        // `ImageDecoder.DecodeException`: não é imagem, está cortada ou o formato não é suportado.
        return null
    }
    return try {
        ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, quality, it) }.toByteArray()
    } finally {
        bitmap.recycle()
    }
}
