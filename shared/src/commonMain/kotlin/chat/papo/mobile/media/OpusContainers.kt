package chat.papo.mobile.media

/**
 * Os pacotes Opus de uma gravação, tirados do contêiner, para uma plataforma que decodifica Opus mas não lê o contêiner (o
 * AVFoundation do iOS não abre WebM nem Ogg). [channels] é 1 ou 2; [preSkip] são as amostras a 48 kHz que o decodificador
 * descarta no começo (`OpusHead`).
 */
class OpusStream(val channels: Int, val preSkip: Int, val packets: List<ByteArray>)

/**
 * Lê as gravações de voz que os outros clientes Papo mandam: Opus em WebM (o web e o Android) e Opus em Ogg (`.ogg`, `.opus`).
 * Só o que uma gravação de voz usa: uma faixa de áudio Opus, mono ou estéreo. Devolve null para qualquer outra coisa (vídeo,
 * outro codec, mais de dois canais, arquivo cortado), e quem chama trata como formato sem suporte.
 */
object OpusContainers {
    /** O arquivo é um WebM ou um Ogg, pelos primeiros bytes: o contêiner que o player precisa abrir por aqui. */
    fun isWebmOrOgg(bytes: ByteArray): Boolean = bytes.startsWith(EBML_MAGIC) || bytes.startsWith(OGG_MAGIC)

    fun parse(bytes: ByteArray): OpusStream? = when {
        bytes.startsWith(EBML_MAGIC) -> Webm(bytes).parse()
        bytes.startsWith(OGG_MAGIC) -> parseOgg(bytes)
        else -> null
    }

    // MARK: - OpusHead

    /** (canais, pre-skip) do cabeçalho `OpusHead`; null se não é um ou usa um mapeamento de canais além do mono e estéreo. */
    internal fun opusHead(head: ByteArray): Pair<Int, Int>? {
        if (head.size < 19 || !head.startsWith(OPUS_HEAD)) return null
        val channels = head[9].toInt() and 0xFF
        val preSkip = (head[10].toInt() and 0xFF) or ((head[11].toInt() and 0xFF) shl 8)
        val mapping = head[18].toInt() and 0xFF
        if (channels !in 1..2 || mapping != 0) return null
        return channels to preSkip
    }

    // MARK: - Ogg

    private fun parseOgg(bytes: ByteArray): OpusStream? {
        val packets = ArrayList<ByteArray>()
        var pending = ByteArrayBuilder()
        var offset = 0
        while (offset + 27 <= bytes.size) {
            if (!bytes.startsWith(OGG_MAGIC, offset)) return null
            val segments = bytes[offset + 26].toInt() and 0xFF
            val tableEnd = offset + 27 + segments
            if (tableEnd > bytes.size) return null
            var data = tableEnd
            for (i in 0 until segments) {
                val lacing = bytes[offset + 27 + i].toInt() and 0xFF
                if (data + lacing > bytes.size) return null
                pending.append(bytes, data, lacing)
                data += lacing
                // Um valor menor que 255 fecha o pacote; 255 diz que ele continua no segmento seguinte (talvez na outra página).
                if (lacing < 255) {
                    packets += pending.toByteArray()
                    pending = ByteArrayBuilder()
                }
            }
            offset = data
        }
        if (packets.size < 2) return null
        val (channels, preSkip) = opusHead(packets[0]) ?: return null
        if (!packets[1].startsWith(OPUS_TAGS)) return null
        return OpusStream(channels, preSkip, packets.drop(2).filter { it.isNotEmpty() })
    }

    // MARK: - WebM (Matroska)

    /**
     * Um leitor linear de EBML: entra nos elementos que contêm o que interessa (Segment, Tracks, TrackEntry, Cluster,
     * BlockGroup) sem depender do tamanho deles, porque o MediaRecorder do navegador grava o Segment e os Clusters com
     * tamanho desconhecido; pula o resto. Uma faixa só: a primeira faixa `A_OPUS`.
     */
    private class Webm(private val bytes: ByteArray) {
        private var pos = 0
        private var opusTrack: Long? = null
        private var head: ByteArray? = null
        private var entryTrack: Long? = null
        private var entryCodec: String? = null
        private var entryPrivate: ByteArray? = null
        private val packets = ArrayList<ByteArray>()

        fun parse(): OpusStream? {
            while (pos < bytes.size) {
                val id = readId() ?: return null
                val size = readSize() ?: return null
                val start = pos
                when (id) {
                    SEGMENT, TRACKS, CLUSTER, BLOCK_GROUP -> continue // entra: os filhos vêm em seguida
                    TRACK_ENTRY -> {
                        finishEntry()
                        entryTrack = null
                        entryCodec = null
                        entryPrivate = null
                        continue
                    }
                }
                if (size == UNKNOWN || start + size > bytes.size) {
                    // Tamanho desconhecido num elemento que não é contêiner, ou cortado no fim do arquivo: o que chegou até
                    // aqui é o que vale, se já houver áudio.
                    break
                }
                val length = size.toInt()
                when (id) {
                    TRACK_NUMBER -> entryTrack = readUInt(start, length)
                    CODEC_ID -> entryCodec = bytes.decodeToString(start, start + length).trimEnd('\u0000')
                    CODEC_PRIVATE -> entryPrivate = bytes.copyOfRange(start, start + length)
                    SIMPLE_BLOCK, BLOCK -> {
                        finishEntry()
                        block(start, length)
                    }
                }
                pos = start + length
            }
            finishEntry()
            val (channels, preSkip) = head?.let(::opusHead) ?: return null
            if (packets.isEmpty()) return null
            return OpusStream(channels, preSkip, packets)
        }

        /** Guarda a faixa lida até aqui, se é a primeira de áudio Opus. */
        private fun finishEntry() {
            if (opusTrack == null && entryCodec == "A_OPUS" && entryTrack != null && entryPrivate != null) {
                opusTrack = entryTrack
                head = entryPrivate
            }
        }

        /** Um SimpleBlock ou Block: número da faixa (vint), tempo (2 bytes), flags e o quadro, sem lacing ou com lacing fixo. */
        private fun block(start: Int, length: Int) {
            val end = start + length
            var at = start
            val first = bytes[at].toInt() and 0xFF
            val width = vintWidth(first) ?: return
            if (at + width + 3 > end) return
            var track = (first and (0xFF shr width)).toLong()
            for (i in 1 until width) track = (track shl 8) or (bytes[at + i].toLong() and 0xFF)
            at += width
            if (track != opusTrack) return
            val flags = bytes[at + 2].toInt() and 0xFF
            at += 3
            when ((flags shr 1) and 0x03) {
                0 -> packets += bytes.copyOfRange(at, end)
                2 -> {
                    // Lacing fixo: o primeiro byte diz quantos quadros a mais; todos do mesmo tamanho.
                    val count = (bytes[at].toInt() and 0xFF) + 1
                    at += 1
                    val frame = (end - at) / count
                    if (frame <= 0) return
                    repeat(count) { i -> packets += bytes.copyOfRange(at + i * frame, at + (i + 1) * frame) }
                }
                // Lacing Xiph e EBML não aparecem em gravações de voz: o bloco fica de fora.
                else -> Unit
            }
        }

        private fun readId(): Long? {
            if (pos >= bytes.size) return null
            val first = bytes[pos].toInt() and 0xFF
            val width = vintWidth(first)?.takeIf { it <= 4 } ?: return null
            if (pos + width > bytes.size) return null
            var id = 0L
            for (i in 0 until width) id = (id shl 8) or (bytes[pos + i].toLong() and 0xFF)
            pos += width
            return id
        }

        private fun readSize(): Long? {
            if (pos >= bytes.size) return null
            val first = bytes[pos].toInt() and 0xFF
            val width = vintWidth(first) ?: return null
            if (pos + width > bytes.size) return null
            var value = (first and (0xFF shr width)).toLong()
            var allOnes = value == (0xFF shr width).toLong()
            for (i in 1 until width) {
                val b = bytes[pos + i].toLong() and 0xFF
                if (b != 0xFFL) allOnes = false
                value = (value shl 8) or b
            }
            pos += width
            return if (allOnes) UNKNOWN else value
        }

        private fun readUInt(start: Int, length: Int): Long {
            var value = 0L
            for (i in 0 until minOf(length, 8)) value = (value shl 8) or (bytes[start + i].toLong() and 0xFF)
            return value
        }

        companion object {
            const val SEGMENT = 0x18538067L
            const val TRACKS = 0x1654AE6BL
            const val TRACK_ENTRY = 0xAEL
            const val TRACK_NUMBER = 0xD7L
            const val CODEC_ID = 0x86L
            const val CODEC_PRIVATE = 0x63A2L
            const val CLUSTER = 0x1F43B675L
            const val SIMPLE_BLOCK = 0xA3L
            const val BLOCK_GROUP = 0xA0L
            const val BLOCK = 0xA1L
            const val UNKNOWN = -1L
        }
    }

    /** Quantos bytes tem o inteiro de tamanho variável do EBML que começa com [first] (1 a 8); null se o byte é zero. */
    private fun vintWidth(first: Int): Int? {
        for (width in 1..8) if (first and (0x80 shr (width - 1)) != 0) return width
        return null
    }

    private fun ByteArray.startsWith(prefix: ByteArray, at: Int = 0): Boolean {
        if (at + prefix.size > size) return false
        for (i in prefix.indices) if (this[at + i] != prefix[i]) return false
        return true
    }

    private class ByteArrayBuilder {
        private var data = ByteArray(256)
        private var length = 0

        fun append(source: ByteArray, from: Int, count: Int) {
            if (length + count > data.size) data = data.copyOf(maxOf(data.size * 2, length + count))
            source.copyInto(data, length, from, from + count)
            length += count
        }

        fun toByteArray(): ByteArray = data.copyOf(length)
    }

    private val EBML_MAGIC = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte())
    private val OGG_MAGIC = "OggS".encodeToByteArray()
    private val OPUS_HEAD = "OpusHead".encodeToByteArray()
    private val OPUS_TAGS = "OpusTags".encodeToByteArray()
}
