package chat.papo.mobile.media

/**
 * Como girar (e espelhar) a miniatura de um anexo para ela ficar em pé: [degrees] no sentido horário (90 ou 270) e, se
 * [mirror], espelhada na horizontal antes. [swapsSides] diz que largura e altura trocam de lugar.
 */
data class ImageTurn(val degrees: Int, val mirror: Boolean) {
    val swapsSides: Boolean get() = degrees % 180 != 0
}

/** O começo do original que se lê primeiro: o EXIF (até 64 KiB) e, na maioria das fotos, o quadro com as medidas. */
const val TURN_HEAD_BYTES = 64L * 1024

/** Até onde se lê quando a foto é de retrato e as medidas ficaram mais adiante (blocos grandes antes do quadro). */
const val TURN_MAX_BYTES = 512L * 1024

/** Onde a resposta de [thumbnailTurnFromHead] para [attachmentId] fica guardada: um byte, pedido uma vez só. */
fun attachmentTurnKey(attachmentId: String): String = "${MESSAGE_MEDIA_PREFIX}att-turn/$attachmentId"

/**
 * As medidas gravadas no cabeçalho do JPEG em [bytes] (o quadro SOF), sem a orientação do EXIF aplicada; null se não é
 * JPEG ou o quadro não está nos bytes dados. Nunca lê fora deles.
 */
fun jpegSize(bytes: ByteArray): PixelSize? {
    if (bytes.size < 4 || u8(bytes, 0) != 0xFF || u8(bytes, 1) != 0xD8) return null
    var i = 2
    while (i + 3 < bytes.size) {
        if (u8(bytes, i) != 0xFF) return null
        val marker = u8(bytes, i + 1)
        when {
            marker == 0xFF -> { i += 1; continue } // enchimento
            marker == 0xD8 || marker in 0xD0..0xD7 || marker == 0x01 -> { i += 2; continue } // sem tamanho
            marker == 0xD9 || marker == 0xDA -> return null // fim, ou os dados da imagem antes de achar o quadro
        }
        val length = (u8(bytes, i + 2) shl 8) or u8(bytes, i + 3)
        if (length < 2) return null
        // SOF0..SOF15, menos DHT (C4), JPG (C8) e DAC (CC), que dividem a faixa.
        if (marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
            if (i + 8 >= bytes.size) return null
            val height = (u8(bytes, i + 5) shl 8) or u8(bytes, i + 6)
            val width = (u8(bytes, i + 7) shl 8) or u8(bytes, i + 8)
            return if (width > 0 && height > 0) PixelSize(width, height) else null
        }
        i += 2 + length
    }
    return null
}

private fun u8(bytes: ByteArray, i: Int): Int = bytes[i].toInt() and 0xFF

/**
 * O giro que a miniatura de um JPEG precisa, pelo começo do original ([head]): a orientação do EXIF e as medidas brutas.
 *
 * Os servidores endireitam a miniatura desde papo-backend#55; as geradas antes (a miniatura é feita uma vez, no envio) saíram
 * com os pixels como estão gravados, de lado para uma foto de retrato de celular. Como a miniatura não traz o EXIF, a decisão
 * vem das proporções: com uma orientação que troca os lados (5 a 8), uma miniatura com as proporções do original bruto ainda
 * não foi endireitada e é girada aqui; com as proporções trocadas ela já está em pé e fica como veio. As orientações que não
 * trocam os lados (2 a 4: espelhada, de cabeça para baixo) não têm como ser distinguidas assim e ficam como vieram. Null
 * quando não há o que girar ou não dá para saber.
 */
fun thumbnailTurnFromHead(head: ByteArray, thumbWidth: Int?, thumbHeight: Int?): ImageTurn? =
    thumbnailTurn(exifOrientation(head), jpegSize(head), thumbWidth, thumbHeight)

/** A regra de [thumbnailTurnFromHead], com a orientação e as medidas já lidas. */
fun thumbnailTurn(orientation: Int, raw: PixelSize?, thumbWidth: Int?, thumbHeight: Int?): ImageTurn? {
    val turn = when (orientation) {
        // Pela especificação do EXIF: 5 é espelhar e girar 270, 7 é espelhar e girar 90 (o espelho vem antes do giro).
        5 -> ImageTurn(270, mirror = true)
        6 -> ImageTurn(90, mirror = false)
        7 -> ImageTurn(90, mirror = true)
        8 -> ImageTurn(270, mirror = false)
        else -> return null
    }
    raw ?: return null
    if (thumbWidth == null || thumbHeight == null || thumbWidth <= 0 || thumbHeight <= 0) return null
    if (raw.width == raw.height || thumbWidth == thumbHeight) return null
    val rawLandscape = raw.width > raw.height
    val thumbLandscape = thumbWidth > thumbHeight
    return if (rawLandscape == thumbLandscape) turn else null
}

/** O giro guardado num byte: 0 é "nada a girar", senão a orientação do EXIF (5 a 8). */
fun encodeTurn(turn: ImageTurn?): Byte = when (turn) {
    ImageTurn(270, true) -> 5
    ImageTurn(90, false) -> 6
    ImageTurn(90, true) -> 7
    ImageTurn(270, false) -> 8
    else -> 0
}

fun decodeTurn(code: Byte): ImageTurn? = thumbnailTurn(code.toInt(), PixelSize(2, 1), 2, 1)
