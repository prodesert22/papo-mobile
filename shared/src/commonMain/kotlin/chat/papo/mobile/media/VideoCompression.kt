package chat.papo.mobile.media

import chat.papo.mobile.chat.nameFor
import chat.papo.mobile.data.api.OutgoingFile
import io.ktor.utils.io.ByteReadChannel
import kotlin.math.roundToInt

/** Os tamanhos que o usuário pode pedir para um vídeo, em MB (de 1024 × 1024 bytes, como o limite do servidor e o `formatBytes`). */
enum class CompressionTarget(val megabytes: Int) {
    Mb8(8),
    Mb10(10),
    Mb20(20),
    Mb50(50),
    Mb100(100);

    val bytes: Long get() = megabytes * 1024L * 1024
}

/** O que a conta do bitrate precisa saber de um vídeo. [width] e [height] são os do quadro em pé, já girado. */
data class VideoInfo(
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val frameRate: Float,
    val hasAudio: Boolean,
    /** As cores são HDR: a saída, que é SDR, precisa convertê-las. */
    val hdr: Boolean = false,
    /**
     * O codificador do aparelho mantém a taxa constante (CBR). Sem isso sobra a variável (VBR), em que o Android 12 em diante
     * sobe a taxa pedida até um piso de qualidade: o plano usa quadros menores, para o piso caber no alvo.
     */
    val constantBitrate: Boolean = true,
)

/** Como codificar um vídeo para ele caber em [targetBytes]. As taxas são em bits por segundo. */
data class VideoPlan(
    val targetBytes: Long,
    val videoBitrate: Int,
    /** Zero sem áudio. */
    val audioBitrate: Int,
    /** O lado menor do quadro de saída. */
    val shortSide: Int,
    /** Quadros por segundo da saída. */
    val frameRate: Float,
    /** A saída tem menos quadros por segundo que o original. */
    val dropsFrames: Boolean,
    /** O índice do MP4 vai no começo do arquivo, num espaço reservado: o vídeo começa a tocar sem baixar o fim. */
    val indexAtStart: Boolean,
)

/** Por que um vídeo não foi comprimido. O original fica como estava. */
enum class CompressionFailure {
    /** O vídeo não abriu, ou o aparelho não sabe decodificá-lo ou codificá-lo. */
    Unsupported,

    /** Longo demais: nem com a menor imagem cabe no tamanho pedido. */
    DoesNotFit,

    /** Os vídeos comprimidos que ainda esperam o envio já ocupam a memória que podem. */
    NoMemory,
}

class VideoCompressionException(val failure: CompressionFailure, cause: Throwable? = null) :
    Exception("vídeo não comprimido: $failure", cause)

/**
 * Um vídeo comprimido, só na memória. [open] devolve o conteúdo do começo a cada chamada; [release] solta a memória, vale mais de
 * uma vez e de qualquer thread, e depois dela [open] e as leituras em curso falham.
 */
class CompressedVideo(val size: Long, val open: () -> ByteReadChannel, val release: () -> Unit)

/** Um vídeo escolhido que a plataforma sabe comprimir. Não guarda nada aberto entre as chamadas. */
interface CompressibleVideo {
    /** Lê a duração e o formato fora da thread principal; null se o vídeo não abre. */
    suspend fun probe(): VideoInfo?

    /**
     * Comprime o vídeo para no máximo [target], só na memória (regra 8: nada vai para o disco) e sem a localização do original.
     * Um vídeo por vez no app: [onProgress], de 0 a 1 e de qualquer thread, só é chamada quando chega a vez deste. Quem recebe
     * o resultado é o dono da memória dele, e a solta com [CompressedVideo.release]. Cancelar solta tudo. Se não dá, lança
     * [VideoCompressionException].
     */
    suspend fun compress(target: CompressionTarget, onProgress: (Float) -> Unit): CompressedVideo
}

/** Em que ponto está a compressão de um vídeo do compositor. */
sealed interface CompressionState {
    /** Espera outro vídeo terminar. */
    data object Waiting : CompressionState

    data class Running(val progress: Float) : CompressionState

    data class Failed(val failure: CompressionFailure) : CompressionState
}

/** O vídeo como foi escolhido: cada compressão parte dele, para a imagem não perder qualidade duas vezes. */
val OutgoingFile.source: OutgoingFile get() = original ?: this

/** Dá para oferecer a compressão: a plataforma sabe comprimir e o tamanho, com que as opções são comparadas, é conhecido. */
val OutgoingFile.compressible: Boolean get() = !unavailable && source.video != null && source.size != null

/** O vídeo escolhido é maior que [target]. A opção que ele já respeita fica desligada. */
fun OutgoingFile.shrinksTo(target: CompressionTarget): Boolean = compressible && (source.size ?: 0L) > target.bytes

/** O que o `InAppMp4Muxer` reserva no começo do arquivo para o índice (uma caixa `free` de 400.000 bytes e o cabeçalho dela). */
internal const val MP4_INDEX_RESERVE = 400_008L

/** Bytes do índice por quadro de vídeo ou de áudio, com folga (o medido foi perto de 13). */
private const val INDEX_BYTES_PER_SAMPLE = 20L

/** Quadros de áudio AAC por segundo, a 48 kHz. */
private const val AAC_FRAMES_PER_SECOND = 47L

/** A parte do alvo que a conta usa: o resto absorve a imprecisão do codificador. */
private const val TARGET_SHARE = 0.97

/** Bits por pixel abaixo dos quais o codificador não obedece ou a imagem se desfaz: aí o quadro diminui. */
private const val MIN_BITS_PER_PIXEL = 0.07

/** O mesmo com taxa variável: acima do piso de qualidade do Android (medido: 0,075 em 720p e 0,1 em 480p). */
private const val MIN_BITS_PER_PIXEL_VARIABLE = 0.12

/** Mais que isto não melhora a imagem: um vídeo curto fica menor que o alvo em vez de pedir uma taxa que o codificador recusa. */
private const val MAX_BITS_PER_PIXEL = 0.3

private const val REDUCED_FRAME_RATE = 30f

/** Uma taxa um pouco acima de 30 (30,03) ainda é 30. */
private const val FRAME_RATE_SLACK = 2f

/** Os lados menores possíveis, do maior para o menor. */
private val SHORT_SIDES = listOf(1080, 720, 540, 480, 360, 240, 144)

/** Quantas vezes um vídeo é codificado, no máximo, até caber. */
internal const val MAX_COMPRESSION_ATTEMPTS = 4

/**
 * O plano para [info] caber em [target] com a maior imagem que a taxa sustenta, ou null se nem a menor sustenta: o bitrate do
 * vídeo é o que sobra do alvo, dividido pela duração, depois de tirar o índice do MP4 e o áudio.
 */
fun planCompression(info: VideoInfo, target: CompressionTarget): VideoPlan? = plan(info, target.bytes, maxShortSide = Int.MAX_VALUE, share = 1.0)

/**
 * O plano da próxima tentativa, depois de [previous] ter saído com [actualBytes], acima do alvo; null se não há imagem menor.
 * A taxa cai na proporção do que passou e a imagem desce um degrau: abaixo do piso do codificador só pedir menos bits produz o
 * mesmo arquivo.
 */
fun replanCompression(info: VideoInfo, previous: VideoPlan, actualBytes: Long): VideoPlan? {
    val share = previous.targetBytes.toDouble() / actualBytes.coerceAtLeast(previous.targetBytes + 1)
    return plan(info, previous.targetBytes, maxShortSide = previous.shortSide - 1, share = share, maxBitrate = (previous.videoBitrate * share).toInt())
}

private fun plan(info: VideoInfo, targetBytes: Long, maxShortSide: Int, share: Double, maxBitrate: Int = Int.MAX_VALUE): VideoPlan? {
    if (info.durationMs <= 0 || info.width <= 0 || info.height <= 0) return null
    val seconds = info.durationMs / 1000.0
    val sourceRate = info.frameRate.takeIf { it > 0f } ?: REDUCED_FRAME_RATE
    val reducible = sourceRate > REDUCED_FRAME_RATE + FRAME_RATE_SLACK
    val minBits = if (info.constantBitrate) MIN_BITS_PER_PIXEL else MIN_BITS_PER_PIXEL_VARIABLE

    val samples = (seconds * (sourceRate + if (info.hasAudio) AAC_FRAMES_PER_SECOND else 0L)).toLong() + 1
    val index = samples * INDEX_BYTES_PER_SAMPLE
    val indexAtStart = index < MP4_INDEX_RESERVE
    val overhead = if (indexAtStart) MP4_INDEX_RESERVE else index
    val total = (targetBytes * TARGET_SHARE * share - overhead) * 8 / seconds
    val audio = when {
        !info.hasAudio -> 0
        total >= 600_000 -> 96_000
        total >= 300_000 -> 64_000
        else -> 32_000
    }
    val available = minOf(total - audio, maxBitrate.toDouble())

    val sourceShort = minOf(info.width, info.height)
    val aspect = maxOf(info.width, info.height).toDouble() / sourceShort
    val largest = minOf(sourceShort, SHORT_SIDES.first())
    val sides = (listOf(largest) + SHORT_SIDES.filter { it < largest }).filter { it <= maxShortSide }
    fun fits(side: Int, rate: Float) = available >= side * side * aspect * rate * minBits
    // O movimento do original só fica quando a imagem dele também cabe; senão vale mais gastar os bits em menos quadros.
    val keepsRate = !reducible || (sides.firstOrNull() == largest && fits(largest, sourceRate))
    val rate = if (keepsRate) sourceRate else REDUCED_FRAME_RATE
    val side = sides.firstOrNull { fits(it, rate) } ?: return null
    val ceiling = side * side * aspect * rate * MAX_BITS_PER_PIXEL
    return VideoPlan(
        targetBytes = targetBytes,
        videoBitrate = minOf(available, ceiling, Int.MAX_VALUE.toDouble()).toInt(),
        audioBitrate = audio,
        shortSide = side,
        frameRate = rate,
        dropsFrames = !keepsRate,
        indexAtStart = indexAtStart,
    )
}

/** O anexo de [video], o resultado de comprimir [this] (como foi escolhido): mesma prévia e mesmo nome, com a extensão do MP4. */
fun OutgoingFile.compressedTo(video: CompressedVideo): OutgoingFile {
    val dot = name.lastIndexOf('.')
    return OutgoingFile(
        name = nameFor((if (dot > 0) name.substring(0, dot) else name) + ".mp4", COMPRESSED_TYPE),
        mimeType = COMPRESSED_TYPE,
        size = video.size,
        open = video.open,
        preview = preview,
        original = this,
        release = video.release,
    )
}

private const val COMPRESSED_TYPE = "video/mp4"

/** A porcentagem de uma compressão, para a tela. */
fun CompressionState.Running.percent(): Int = (progress * 100).roundToInt().coerceIn(0, 100)
