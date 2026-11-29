package chat.papo.mobile.media

import chat.papo.mobile.data.api.OutgoingFile
import chat.papo.mobile.ui.components.PlatformImage
import io.ktor.utils.io.cancel
import io.ktor.utils.io.readBuffer
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.io.readByteArray

/**
 * O maior JPEG que o app relê e regrava para deixar a foto em pé: o mesmo teto da foto da câmera e da mídia que o teclado
 * entrega, as que o app já guarda inteiras na memória. Um arquivo maior segue como veio.
 */
const val UPRIGHT_MAX_BYTES = 20 * 1024 * 1024

/**
 * Regrava, na plataforma e só em memória (nada vai para o disco), uma foto JPEG que o EXIF manda girar. O servidor gera a
 * miniatura sem olhar o EXIF, então uma foto de retrato (pixels de paisagem mais a orientação 6) aparece deitada nela e em
 * quem a mostra: o app manda a foto já em pé.
 */
interface PhotoNormalizer {
    /**
     * O JPEG [jpeg] com a orientação do EXIF aplicada aos pixels, recodificado sem EXIF (a localização inclusive), ou null se
     * não foi possível (imagem grande demais para a memória, formato que o aparelho não decodifica): quem chama segue com o
     * original. Roda fora da thread principal; só o cancelamento sobe como exceção.
     */
    suspend fun upright(jpeg: ByteArray): ByteArray?
}

/**
 * Esta foto precisa ser regravada em pé? Só um JPEG com orientação de 2 a 8 (1 e a ausência dela já estão em pé) e que cabe
 * em [UPRIGHT_MAX_BYTES]; [size] nulo (o provedor não diz) deixa a decisão para a leitura, que também tem o teto.
 */
fun needsUpright(mimeType: String, orientation: Int, size: Long?): Boolean =
    mimeType.equals(PHOTO_TYPE, ignoreCase = true) && orientation in 2..8 && (size == null || size <= UPRIGHT_MAX_BYTES)

/** O resultado de [PhotoNormalizer.upright], ou null se não serve: falhou, veio vazio ou passou do teto. Só o cancelamento sobe. */
private suspend fun PhotoNormalizer.rewrite(jpeg: ByteArray): ByteArray? = try {
    upright(jpeg)?.takeIf { it.isNotEmpty() && it.size <= UPRIGHT_MAX_BYTES }
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    null // a foto original segue: este passo nunca impede o anexo
}

/**
 * [bytes], uma foto JPEG já em memória, em pé: os mesmos bytes quando a orientação é 1, falta, o tamanho passa do teto ou a
 * regravação não foi possível; senão a foto regravada.
 */
suspend fun PhotoNormalizer.uprightOrSame(bytes: ByteArray): ByteArray {
    if (!needsUpright(PHOTO_TYPE, exifOrientation(bytes), bytes.size.toLong())) return bytes
    return rewrite(bytes) ?: bytes
}

/**
 * A foto da câmera ou do teclado, em memória, como anexo e já em pé quando [uprightOrSame] consegue; [preview] decodifica a
 * miniatura dos bytes que vão no anexo.
 */
suspend fun PhotoNormalizer.uprightPhoto(
    name: String,
    bytes: ByteArray,
    preview: suspend (bytes: ByteArray, maxPx: Int) -> PlatformImage?,
): OutgoingFile {
    val kept = uprightOrSame(bytes)
    return capturedPhoto(name, kept) { maxPx -> preview(kept, maxPx) }
}

/**
 * Este arquivo escolhido, em pé: ele mesmo se não é um JPEG com orientação de 2 a 8, se passa de [UPRIGHT_MAX_BYTES], se não
 * abre ou não lê, ou se a regravação não foi possível; senão um anexo novo, em memória, com o mesmo nome, o tipo `image/jpeg`
 * e o tamanho da foto regravada. Só lê o começo (ver [EXIF_SCAN_BYTES]) para saber a orientação; o arquivo inteiro só vem
 * para a memória quando vai ser regravado. Faz leitura bloqueante do provedor: chame fora da thread principal.
 */
suspend fun OutgoingFile.uprighted(
    normalizer: PhotoNormalizer,
    preview: suspend (bytes: ByteArray, maxPx: Int) -> PlatformImage?,
): OutgoingFile {
    if (unavailable || !mimeType.equals(PHOTO_TYPE, ignoreCase = true) || (size ?: 0L) > UPRIGHT_MAX_BYTES) return this
    val jpeg = try {
        readIfRotated()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null // o arquivo que não lê aqui falha no envio, com o aviso de sempre
    } ?: return this
    val fixed = normalizer.rewrite(jpeg) ?: return this
    return capturedPhoto(name, fixed) { maxPx -> preview(fixed, maxPx) }
}

/** O arquivo inteiro se o EXIF pede para girá-lo e ele cabe em [UPRIGHT_MAX_BYTES]; null se não. Fecha o fluxo sempre. */
private suspend fun OutgoingFile.readIfRotated(): ByteArray? {
    val channel = open()
    try {
        val head = channel.readBuffer(EXIF_SCAN_BYTES).readByteArray()
        // Uma falha do provedor fecha o fluxo com a causa, e a leitura a vê como o fim do arquivo.
        channel.closedCause?.let { throw it }
        if (!needsUpright(mimeType, exifOrientation(head), size)) return null
        val rest = channel.readRemaining(UPRIGHT_MAX_BYTES - head.size + 1L).readByteArray()
        channel.closedCause?.let { throw it }
        return if (head.size + rest.size > UPRIGHT_MAX_BYTES) null else head + rest
    } finally {
        channel.cancel()
    }
}
