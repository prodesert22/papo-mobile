package chat.papo.mobile.media

import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.cancel
import io.ktor.utils.io.copyTo
import io.ktor.utils.io.readBuffer
import io.ktor.utils.io.writeFully
import io.ktor.utils.io.writer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.io.readByteArray

/** A maior `moov` que o filtro de envio ([withoutMp4Location]) guarda na memória; uma `moov` de vídeo de até 100 MiB tem poucas centenas de KiB. */
const val MP4_MOOV_MAX_BYTES = 16 * 1024 * 1024

/** O tipo [mimeType] é de um MP4 ou MOV, cuja localização o envio apaga ([withoutMp4Location])? */
fun carriesMp4Location(mimeType: String): Boolean =
    mimeType.equals("video/mp4", ignoreCase = true) || mimeType.equals("video/quicktime", ignoreCase = true)

/** Até quantos níveis de caixas dentro de caixas o percurso desce: um MP4 de verdade tem `moov/udta/meta/ilst/©xyz`, cinco. */
private const val MAX_DEPTH = 8

private const val HEADER = 8L
private const val LARGE_HEADER = 16L

/** Os quatro caracteres do tipo de uma caixa como um número (`©` é o byte 0xA9, como o QuickTime o grava). */
private fun boxType(name: String): Int = name.fold(0) { acc, c -> (acc shl 8) or (c.code and 0xFF) }

/** As caixas que só guardam outras e onde a localização pode morar; o resto (`mdat`, `stbl`, ...) é pulado pelo tamanho. */
private val CONTAINERS = setOf("moov", "trak", "udta", "meta", "ilst").map(::boxType).toSet()

/** `©xyz` (ISO 6709, o que os aplicativos de câmera do Android gravam) e `loci` (a localização do 3GPP). */
private val LOCATION = setOf("©xyz", "loci").map(::boxType).toSet()

private val META = boxType("meta")
private val HDLR = boxType("hdlr")
private val FREE = boxType("free")
private val MOOV = boxType("moov")

/**
 * Apaga a localização do MP4 (ou MOV) em [bytes], no próprio lugar e sem mudar o tamanho: toda caixa `©xyz` ou `loci` dentro de
 * `moov`, `trak`, `udta`, `meta` ou `ilst` vira uma caixa `free` (que os leitores pulam) e tem o conteúdo zerado. Nada se move,
 * então os endereços das amostras (`stco`/`co64`) e o tamanho do arquivo continuam valendo, e o que está fora dessas caixas
 * não é tocado. Devolve true se havia alguma.
 *
 * O arquivo é dado por quem não é confiável (um aplicativo de câmera qualquer), então o percurso só lê dentro de [bytes] e nunca
 * lança: tamanho que estoura ou passa do que há (a caixa vale até onde os bytes vão), `largesize` de 64 bits que não cabe,
 * tamanho 0 (até o fim da caixa de fora) e caixa cortada. Um tamanho menor que o próprio cabeçalho encerra o nível, porque dali
 * em diante não há como achar a caixa seguinte. A descida passa de [MAX_DEPTH] níveis? Para, e o que está mais fundo fica como está.
 * Cada nível anda sobre faixas que não se sobrepõem e cada caixa avança ao menos oito bytes, então o trabalho é linear no arquivo.
 * Só olha a localização gravada como caixa própria: a dos metadados com chaves (`keys`/`mdta`, dos aparelhos da Apple) não é tocada.
 */
fun scrubMp4Location(bytes: ByteArray): Boolean = Mp4Walk(bytes).scrub(0L, bytes.size.toLong(), depth = 0)

/**
 * O que sai de [source], um MP4 ou MOV, sem a localização: percorre as caixas de topo na ordem, repassa cada uma que não é a
 * `moov` (o `mdat`, que é quase o arquivo todo, passa sem ser guardado), guarda só a `moov` (de até [MP4_MOOV_MAX_BYTES]; vem
 * antes ou depois do `mdat`), a passa por [scrubMp4Location] e a emite. A localização é apagada no próprio lugar, sem mudar o
 * tamanho de nada, então o que sai tem exatamente os bytes de [source] e o tamanho declarado do arquivo continua valendo.
 *
 * Segue a política de [withoutLocation], a do JPEG: o que não dá para entender passa como está, sem lançar. Isso vale para um
 * cabeçalho impossível (tamanho menor que ele mesmo, `largesize` negativo), onde não há como achar a caixa seguinte e o resto
 * sai como veio; para uma `moov` acima do teto; e para um arquivo cortado, que sai tão cortado quanto entrou. Uma `moov` que
 * não é a de topo ou a localização gravada fora de `moov` não são vistas. A cópia roda em [this], que é dona dela: cancelá-lo a
 * interrompe, e [source] é fechado quando ela termina, por qualquer motivo. Uma falha de [source] fecha o canal devolvido com
 * ela e vai antes a [onFailure], pelo mesmo motivo de [withoutLocation]: quem só chega com o canal já fechado o tomaria por
 * terminado.
 */
fun CoroutineScope.withoutMp4Location(source: ByteReadChannel, onFailure: (Throwable) -> Unit = {}): ByteReadChannel = writer {
    try {
        Mp4Stream(source, channel).copyScrubbed()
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

private class Mp4Stream(private val source: ByteReadChannel, private val out: ByteWriteChannel) {
    suspend fun copyScrubbed() {
        while (true) {
            val first = read(HEADER.toInt())
            if (first.size < HEADER) return out.writeFully(first)
            var header = first
            var size = first.u32(0)
            if (size == 1L) { // o tamanho de verdade vem em 64 bits depois do tipo
                val large = read(HEADER.toInt())
                header += large
                if (large.size < HEADER) return out.writeFully(header)
                size = large.u32(0).shl(32) or large.u32(4)
            }
            val toEnd = first.u32(0) == 0L // vai até o fim do arquivo
            // `size` negativo é um `largesize` acima de 2^63; abaixo do cabeçalho a caixa não avançaria: não há como achar a seguinte.
            if (!toEnd && size < header.size) return copyRest(header)
            val body = size - header.size
            if (first.u32(4).toInt() == MOOV) {
                if (!toEnd && body > MP4_MOOV_MAX_BYTES) return copyRest(header)
                val data = read(if (toEnd) MP4_MOOV_MAX_BYTES + 1 else body.toInt())
                if (data.size > MP4_MOOV_MAX_BYTES) { // uma `moov` até o fim do arquivo que passa do teto
                    out.writeFully(header + data)
                    return copyRest(ByteArray(0))
                }
                val moov = header + data
                scrubMp4Location(moov)
                out.writeFully(moov)
                if (toEnd) return
            } else {
                out.writeFully(header)
                if (toEnd) return copyRest(ByteArray(0))
                // Menos que `body` é um arquivo cortado: o que havia já foi repassado e a próxima leitura volta vazia.
                source.copyTo(out, body)
            }
        }
    }

    /** Escreve [head] e repassa o resto de [source] como veio. */
    private suspend fun copyRest(head: ByteArray) {
        out.writeFully(head)
        source.copyTo(out)
    }

    /** Até [count] bytes (menos só no fim de [source]). Um canal que falhou pode devolver o que já tinha como se tivesse acabado: a falha vale mais. */
    private suspend fun read(count: Int): ByteArray {
        val bytes = source.readBuffer(count).readByteArray()
        source.closedCause?.let { throw it }
        return bytes
    }

    private fun ByteArray.u32(at: Int): Long =
        ((this[at].toLong() and 0xFF) shl 24) or ((this[at + 1].toLong() and 0xFF) shl 16) or
            ((this[at + 2].toLong() and 0xFF) shl 8) or (this[at + 3].toLong() and 0xFF)
}

/** Uma caixa: o tipo, o tamanho do cabeçalho e até onde ela vai (já limitado ao fim da faixa que a contém). */
private class Box(val type: Int, val header: Long, val length: Long)

private class Mp4Walk(private val bytes: ByteArray) {
    /** Percorre as caixas de [start] a [end] (exclusivo); true se apagou alguma localização. */
    fun scrub(start: Long, end: Long, depth: Int): Boolean {
        if (depth > MAX_DEPTH) return false
        var found = false
        var at = start
        while (true) {
            val box = boxAt(at, end) ?: break
            when {
                box.type in LOCATION -> {
                    erase(at, box)
                    found = true
                }
                box.type in CONTAINERS -> {
                    val inner = if (box.type == META) metaPayload(at + box.header, at + box.length) else at + box.header
                    if (scrub(inner, at + box.length, depth + 1)) found = true
                }
            }
            at += box.length
        }
        return found
    }

    /** A caixa que começa em [at], dentro de [end]; null se não cabe um cabeçalho ou o tamanho é impossível. */
    private fun boxAt(at: Long, end: Long): Box? {
        val room = end - at
        if (room < HEADER) return null
        val type = u32(at + 4).toInt()
        val declared = u32(at)
        val header: Long
        val size: Long
        when (declared) {
            0L -> { // vai até o fim de quem a contém
                header = HEADER
                size = room
            }
            1L -> { // o tamanho de verdade vem em 64 bits depois do tipo
                if (room < LARGE_HEADER) return null
                header = LARGE_HEADER
                size = u64(at + HEADER)
            }
            else -> {
                header = HEADER
                size = declared
            }
        }
        // `size < 0` é um `largesize` acima de 2^63; `size < header` não deixaria a caixa avançar.
        if (size < header) return null
        return Box(type, header, minOf(size, room))
    }

    /**
     * Onde começam as caixas de dentro de uma `meta`. A do ISO é uma caixa "completa", com quatro bytes de versão e flags antes das
     * filhas; a do QuickTime não tem. As duas começam por `hdlr`, que é como se distinguem: com `hdlr` logo no começo não há o prefixo.
     */
    private fun metaPayload(from: Long, end: Long): Long = when {
        end - from >= HEADER && u32(from + 4).toInt() == HDLR -> from
        end - from >= 4 -> from + 4
        else -> end
    }

    /** Troca o tipo por `free` e zera o conteúdo: sem isso a posição ficaria no arquivo, só sem o nome. */
    private fun erase(at: Long, box: Box) {
        put32(at + 4, FREE)
        val from = (at + box.header).toInt()
        bytes.fill(0, from, (at + box.length).toInt())
    }

    private fun u32(at: Long): Long {
        val i = at.toInt()
        return ((bytes[i].toLong() and 0xFF) shl 24) or ((bytes[i + 1].toLong() and 0xFF) shl 16) or
            ((bytes[i + 2].toLong() and 0xFF) shl 8) or (bytes[i + 3].toLong() and 0xFF)
    }

    private fun u64(at: Long): Long = (u32(at) shl 32) or u32(at + 4)

    private fun put32(at: Long, value: Int) {
        val i = at.toInt()
        bytes[i] = (value ushr 24).toByte()
        bytes[i + 1] = (value ushr 16).toByte()
        bytes[i + 2] = (value ushr 8).toByte()
        bytes[i + 3] = value.toByte()
    }
}
