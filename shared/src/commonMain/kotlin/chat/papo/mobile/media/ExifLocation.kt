package chat.papo.mobile.media

import chat.papo.mobile.data.api.OutgoingFile
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.cancel
import io.ktor.utils.io.copyTo
import io.ktor.utils.io.readBuffer
import io.ktor.utils.io.writeFully
import io.ktor.utils.io.writer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.io.readByteArray

/** Quantos bytes do começo de um JPEG bastam para achar o EXIF: ele fica num segmento de até 64 KiB, antes dos dados da imagem. */
const val EXIF_SCAN_BYTES = 256L * 1024

private const val GPS_INFO_POINTER = 0x8825
private const val GPS_LATITUDE = 2
private const val GPS_LONGITUDE = 4
private const val ORIENTATION = 0x0112
private const val TIFF_SHORT = 3
private const val TIFF_HEADER = 8
private const val TIFF_MAGIC = 42
private const val IFD_ENTRY = 12L

/** Um valor de até 4 bytes mora na própria entrada; maior que isso, a entrada guarda o endereço dele. */
private const val INLINE_VALUE = 4L

/** A etiqueta que toma o lugar do ponteiro do GPS (0x8825) depois de o bloco ser apagado: o padrão não a define, e o leitor a ignora. */
private const val GPS_POINTER_ERASED = 0x8826

/** Bytes de cada item pelo tipo do TIFF (1 a 12: byte, texto, curto, longo, racional, ...); o tipo 0 não existe. */
private val TIFF_TYPE_SIZE = longArrayOf(0, 1, 1, 2, 4, 8, 1, 1, 2, 4, 8, 4, 8)
private val EXIF_HEADER = byteArrayOf('E'.code.toByte(), 'x'.code.toByte(), 'i'.code.toByte(), 'f'.code.toByte(), 0, 0)

/**
 * O JPEG em [bytes] (o começo dele basta, ver [EXIF_SCAN_BYTES]) guarda a posição de quem o tirou? Procura, no
 * EXIF, um bloco de GPS com latitude e longitude; um bloco só com a versão, como alguns aparelhos deixam com a
 * localização desligada, não conta. Só olha JPEG: HEIC, PNG e WebP seguem sem a checagem. Dado ilegível ou
 * cortado dá false, nunca erro.
 */
fun exifHasGps(bytes: ByteArray): Boolean {
    val tiff = findExif(bytes) ?: return false
    return tiffHasGps(bytes, tiff.base, tiff.end)
}

/**
 * A orientação (1 a 8) que o EXIF do JPEG em [bytes] (o começo dele basta, ver [EXIF_SCAN_BYTES]) manda aplicar aos pixels
 * para a foto ficar em pé: 1 é a imagem como está, 6 é "girar 90 graus no sentido horário", como um celular grava uma foto
 * de retrato. Devolve 1 quando não é JPEG, não há EXIF ou orientação, o valor está fora de 1 a 8 ou o dado é ilegível ou
 * cortado: nunca lança, e só lê dentro dos bytes dados.
 */
fun exifOrientation(bytes: ByteArray): Int {
    val span = findExif(bytes) ?: return 1
    val tiff = tiffOf(bytes, span.base, span.end) ?: return 1
    return tiff.orientationIn(tiff.u32(4)) ?: 1
}

/**
 * Este arquivo é um JPEG com a localização de quem o tirou? Lê só o começo dele, fecha o fluxo e devolve false se não
 * consegue ler: o aviso é um auxílio, e um arquivo que nem abre é problema do envio, não da prévia. Faz leitura
 * bloqueante do provedor: chame fora da thread principal.
 */
suspend fun OutgoingFile.carriesLocation(): Boolean {
    if (unavailable || !mimeType.equals("image/jpeg", ignoreCase = true)) return false
    val channel = try {
        open()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        return false
    }
    return try {
        exifHasGps(channel.readBuffer(EXIF_SCAN_BYTES).readByteArray())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    } finally {
        channel.cancel()
    }
}

private fun ByteArray.u8(index: Int) = this[index].toInt() and 0xFF

/** Onde está o bloco TIFF do EXIF dentro do arquivo: de [base] até [end] (exclusivo). */
private class TiffSpan(val base: Int, val end: Int)

/** Um segmento de cabeçalho do JPEG: o marcador, onde acaba o que cabe nos bytes lidos e onde começa o segmento seguinte. */
private class Segment(val marker: Int, val dataStart: Int, val end: Int, val next: Int)

private fun hasJpegSignature(bytes: ByteArray) = bytes.size >= 4 && bytes.u8(0) == 0xFF && bytes.u8(1) == 0xD8

/** Marcadores que não têm tamanho nem dados: reinício, TEM e o próprio início da imagem. */
private fun isStandalone(marker: Int) = marker == 0x01 || marker in 0xD0..0xD8

/** Começam os dados da imagem (SOS) ou ela acaba (EOI): o EXIF, se houvesse, teria vindo antes. */
private fun endsHeaders(marker: Int) = marker == 0xDA || marker == 0xD9

/** O primeiro APP1 que começa com `Exif`; o XMP, que também mora num APP1, não conta. Null se o JPEG não o tem ou está ilegível. */
private fun findExif(bytes: ByteArray): TiffSpan? {
    if (!hasJpegSignature(bytes)) return null
    var at = 2
    while (true) {
        val segment = segmentAt(bytes, at) ?: return null
        if (segment.marker == 0xE1 && startsWithExif(bytes, segment.dataStart, segment.end)) {
            return TiffSpan(segment.dataStart + EXIF_HEADER.size, segment.end)
        }
        at = segment.next
    }
}

/** O segmento que começa em [at]; null quando os cabeçalhos acabam, o tamanho é impossível ou os bytes lidos terminam. */
private fun segmentAt(bytes: ByteArray, at: Int): Segment? {
    if (at + 4 > bytes.size || bytes.u8(at) != 0xFF) return null
    val marker = bytes.u8(at + 1)
    return when {
        marker == 0xFF -> Segment(marker, at + 1, at + 1, at + 1) // byte de preenchimento antes do marcador
        isStandalone(marker) -> Segment(marker, at + 2, at + 2, at + 2)
        endsHeaders(marker) -> null
        else -> {
            val length = (bytes.u8(at + 2) shl 8) or bytes.u8(at + 3) // inclui os dois bytes do próprio tamanho
            if (length < 2) null else Segment(marker, at + 4, minOf(at + 2 + length, bytes.size), at + 2 + length)
        }
    }
}

private fun startsWithExif(bytes: ByteArray, from: Int, end: Int): Boolean =
    end - from >= EXIF_HEADER.size && EXIF_HEADER.indices.all { bytes[from + it] == EXIF_HEADER[it] }

/** O leitor do bloco TIFF em [base] a [end]; null se o cabeçalho não é de um TIFF. */
private fun tiffOf(bytes: ByteArray, base: Int, end: Int): Tiff? {
    if (end - base < TIFF_HEADER) return null
    val little = when {
        bytes[base] == 'I'.code.toByte() && bytes[base + 1] == 'I'.code.toByte() -> true
        bytes[base] == 'M'.code.toByte() && bytes[base + 1] == 'M'.code.toByte() -> false
        else -> return null
    }
    return Tiff(bytes, base, end, little).takeIf { it.u16(2) == TIFF_MAGIC }
}

private fun tiffHasGps(bytes: ByteArray, base: Int, end: Int): Boolean {
    val tiff = tiffOf(bytes, base, end) ?: return false
    val gpsIfd = tiff.tags(tiff.u32(4))[GPS_INFO_POINTER] ?: return false
    val gps = tiff.tags(gpsIfd)
    return GPS_LATITUDE in gps && GPS_LONGITUDE in gps
}

/**
 * Apaga a localização do JPEG cujo começo está em [bytes], no próprio lugar e sem mudar o tamanho: zera o diretório de GPS do
 * EXIF com os valores que ele guarda fora dele e troca a etiqueta do ponteiro para ele por uma que nenhum leitor conhece. O resto
 * do EXIF (a orientação, o fabricante, a data) e a imagem ficam como estavam, então nada é recodificado e o tamanho declarado do
 * arquivo continua valendo. Devolve true se havia um ponteiro de GPS. Só vê o EXIF dos bytes dados (ver [EXIF_SCAN_BYTES]); o XMP e as
 * notas do fabricante não são tocados. Dado ilegível ou cortado não lança: fica como está.
 */
fun scrubExifGps(bytes: ByteArray): Boolean {
    val span = findExif(bytes) ?: return false
    val tiff = tiffOf(bytes, span.base, span.end) ?: return false
    val pointers = tiff.entriesOf(tiff.u32(4), GPS_INFO_POINTER)
    for (pointer in pointers) {
        tiff.eraseIfd(tiff.u32(pointer + 8))
        tiff.put16(pointer, GPS_POINTER_ERASED)
    }
    return pointers.isNotEmpty()
}

/**
 * O que sai de [source], um JPEG, sem a localização: lê o começo (ver [EXIF_SCAN_BYTES]), passa-o por [scrubExifGps] e repassa o
 * resto como veio. Quem não é JPEG, ou não tem GPS, sai igual. A cópia roda em [this], que é dona dela: cancelar [this] a
 * interrompe (quem abandona o canal devolvido sem cancelar [this] a deixa esperando [source]), e [source] é fechado quando ela
 * termina, por qualquer motivo.
 *
 * Uma falha de [source] fecha o canal devolvido com ela, mas isso não basta para quem o lê: quem só chega depois de o
 * canal já estar fechado o encontra como se tivesse acabado, e um arquivo cortado passaria por inteiro. Por isso a falha
 * vai antes a [onFailure], e é por ele que quem envia sabe que o arquivo não saiu todo.
 */
fun CoroutineScope.withoutLocation(source: ByteReadChannel, onFailure: (Throwable) -> Unit = {}): ByteReadChannel = writer {
    try {
        val head = source.readBuffer(EXIF_SCAN_BYTES).readByteArray()
        // Um canal que falhou pode devolver o que já tinha como se tivesse acabado: a falha vale mais.
        source.closedCause?.let { throw it }
        scrubExifGps(head)
        channel.writeFully(head)
        source.copyTo(channel)
        source.closedCause?.let { throw it }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        onFailure(e)
        throw e
    } finally {
        source.cancel()
    }
}.channel

/** Leitor do bloco TIFF do EXIF, que mede cada leitura contra o fim do segmento. Fora dele, as leituras dão -1. */
private class Tiff(private val bytes: ByteArray, private val base: Int, private val end: Int, private val little: Boolean) {
    fun u16(offset: Long): Int {
        val at = at(offset, 2) ?: return -1
        val first = bytes.u8(at)
        val second = bytes.u8(at + 1)
        return if (little) (second shl 8) or first else (first shl 8) or second
    }

    fun u32(offset: Long): Long {
        val at = at(offset, 4) ?: return -1
        var value = 0L
        for (i in 0 until 4) {
            val byte = bytes.u8(if (little) at + 3 - i else at + i).toLong()
            value = (value shl 8) or byte
        }
        return value
    }

    /** As etiquetas de um diretório (IFD) com o campo de valor de cada uma; vazio se o diretório não cabe no segmento. */
    fun tags(ifd: Long): Map<Int, Long> {
        val count = u16(ifd)
        val found = HashMap<Int, Long>()
        for (index in 0 until maxOf(count, 0)) {
            val entry = ifd + 2 + index * IFD_ENTRY
            val tag = u16(entry)
            val value = u32(entry + 8)
            if (tag < 0 || value < 0) break
            found[tag] = value
        }
        return found
    }

    /** Onde começa cada entrada de [tag] no diretório [ifd] (relativo ao TIFF); vazio se o diretório não cabe no segmento. */
    fun entriesOf(ifd: Long, tag: Int): List<Long> {
        val found = ArrayList<Long>()
        for (index in 0 until maxOf(u16(ifd), 0)) {
            val entry = ifd + 2 + index * IFD_ENTRY
            if (u16(entry) < 0 || u32(entry + 8) < 0) break
            if (u16(entry) == tag) found += entry
        }
        return found
    }

    /** A orientação do diretório [ifd]: uma etiqueta 0x0112 de um valor curto, de 1 a 8; null se não há ou está malformada. */
    fun orientationIn(ifd: Long): Int? {
        val entry = entriesOf(ifd, ORIENTATION).firstOrNull() ?: return null
        if (u16(entry + 2) != TIFF_SHORT || u32(entry + 4) != 1L) return null
        return u16(entry + 8).takeIf { it in 1..8 }
    }

    /** Zera o diretório [ifd] e o que as entradas dele guardam fora dele; o que não cabe no segmento fica como está. */
    fun eraseIfd(ifd: Long) {
        val count = u16(ifd)
        if (count <= 0) return
        for (index in 0 until count) {
            val entry = ifd + 2 + index * IFD_ENTRY
            val items = u32(entry + 4)
            val value = u32(entry + 8)
            if (value < 0) break
            val size = TIFF_TYPE_SIZE.getOrElse(u16(entry + 2)) { 0 } * items
            if (size > INLINE_VALUE) clear(value, size)
        }
        clear(ifd, 2 + count * IFD_ENTRY)
        clear(ifd + 2 + count * IFD_ENTRY, 4)
    }

    fun put16(offset: Long, value: Int) {
        val at = at(offset, 2) ?: return
        bytes[at] = (if (little) value else value shr 8).toByte()
        bytes[at + 1] = (if (little) value shr 8 else value).toByte()
    }

    private fun clear(offset: Long, size: Long) {
        if (offset < 0 || size <= 0 || base + offset + size > end) return
        bytes.fill(0, (base + offset).toInt(), (base + offset + size).toInt())
    }

    private fun at(offset: Long, size: Int): Int? =
        if (offset < 0 || base + offset + size > end) null else (base + offset).toInt()
}
