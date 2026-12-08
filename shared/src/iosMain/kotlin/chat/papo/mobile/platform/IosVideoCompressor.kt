package chat.papo.mobile.platform

import chat.papo.mobile.media.CompressedVideo
import chat.papo.mobile.media.CompressibleVideo
import chat.papo.mobile.media.CompressionFailure
import chat.papo.mobile.media.CompressionState
import chat.papo.mobile.media.CompressionTarget
import chat.papo.mobile.media.compressible
import chat.papo.mobile.media.shrinksTo
import chat.papo.mobile.media.source
import chat.papo.mobile.media.MAX_COMPRESSION_ATTEMPTS
import chat.papo.mobile.media.VideoCompressionException
import chat.papo.mobile.media.VideoInfo
import chat.papo.mobile.media.VideoPlan
import chat.papo.mobile.media.planCompression
import chat.papo.mobile.media.replanCompression
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import platform.Foundation.NSData
import kotlin.coroutines.resume

/** O que o AVFoundation diz do vídeo (para o plano de compressão comum). */
class TranscodeInfo(
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val frameRate: Float,
    val hasAudio: Boolean,
    val hdr: Boolean,
)

/** Uma compressão em curso, que a tela pode cancelar. */
interface TranscodeJob {
    fun cancel()
}

/**
 * A compressão de vídeo do iOS, em Swift (AVAssetReader e AVAssetWriter em H.264 e AAC). O AVFoundation só lê e escreve
 * arquivos: o vídeo vai para um arquivo temporário protegido, sai de outro e os dois são apagados logo, como diz a exceção
 * do iOS na regra 8. [transcode] termina com os bytes do MP4, ou com null e o motivo (`unsupported` ou `memory`).
 */
interface VideoTranscoder {
    fun probe(data: NSData, completion: (TranscodeInfo?) -> Unit)

    fun transcode(
        data: NSData,
        videoBitrate: Int,
        audioBitrate: Int,
        shortSide: Int,
        frameRate: Float,
        progress: (Float) -> Unit,
        completion: (NSData?, String?) -> Unit,
    ): TranscodeJob?
}

/**
 * Um vídeo escolhido que pode ser comprimido antes do envio, com o mesmo plano e as mesmas tentativas do Android
 * (`planCompression`, `replanCompression`, até [MAX_COMPRESSION_ATTEMPTS]). Uma compressão por vez no app.
 */
class IosCompressibleVideo(private val data: NSData, private val transcoder: VideoTranscoder) : CompressibleVideo {
    override suspend fun probe(): VideoInfo? = suspendCancellableCoroutine { continuation ->
        transcoder.probe(data) { info ->
            if (continuation.isActive) {
                continuation.resume(
                    info?.let {
                        VideoInfo(
                            durationMs = it.durationMs,
                            width = it.width,
                            height = it.height,
                            frameRate = it.frameRate,
                            hasAudio = it.hasAudio,
                            hdr = it.hdr,
                        )
                    },
                )
            }
        }
    }

    override suspend fun compress(target: CompressionTarget, onProgress: (Float) -> Unit): CompressedVideo = turn.withLock {
        onProgress(0f)
        val info = probe() ?: throw VideoCompressionException(CompressionFailure.Unsupported)
        var plan = planCompression(info, target) ?: throw VideoCompressionException(CompressionFailure.DoesNotFit)
        repeat(MAX_COMPRESSION_ATTEMPTS) {
            val bytes = encode(plan, onProgress)
            val size = bytes.size.toLong()
            if (size in 1..target.bytes) {
                return@withLock CompressedVideo(size, open = { ByteReadChannel(bytes) }, release = { bytes.fill(0) })
            }
            plan = replanCompression(info, plan, size) ?: throw VideoCompressionException(CompressionFailure.DoesNotFit)
        }
        throw VideoCompressionException(CompressionFailure.DoesNotFit)
    }

    private suspend fun encode(plan: VideoPlan, onProgress: (Float) -> Unit): ByteArray =
        suspendCancellableCoroutine { continuation ->
            val job = transcoder.transcode(
                data,
                videoBitrate = plan.videoBitrate,
                audioBitrate = plan.audioBitrate,
                shortSide = plan.shortSide,
                frameRate = plan.frameRate,
                progress = onProgress,
            ) { output, problem ->
                if (!continuation.isActive) return@transcode
                if (output != null) {
                    continuation.resume(output.toByteArray())
                } else {
                    val failure = if (problem == "memory") CompressionFailure.NoMemory else CompressionFailure.Unsupported
                    continuation.resumeWith(Result.failure(VideoCompressionException(failure)))
                }
            }
            if (job == null) {
                continuation.resumeWith(Result.failure(VideoCompressionException(CompressionFailure.Unsupported)))
            } else {
                continuation.invokeOnCancellation { job.cancel() }
            }
        }

    private companion object {
        /** Uma compressão por vez: o codificador de vídeo do aparelho é um só. */
        val turn = Mutex()
    }
}

/** Os arquivos escolhidos do iOS, com a compressão nos vídeos que o app sabe ler. */
object IosOutgoingVideos {
    /** Um vídeo da galeria ou da câmera, na memória, que pode ser comprimido antes do envio. */
    fun video(data: NSData, name: String, mimeType: String, transcoder: VideoTranscoder): chat.papo.mobile.data.api.OutgoingFile {
        val bytes = data.toByteArray()
        return chat.papo.mobile.data.api.OutgoingFile(
            name = name,
            mimeType = mimeType,
            size = bytes.size.toLong(),
            open = { ByteReadChannel(bytes) },
            video = IosCompressibleVideo(data, transcoder),
        )
    }

    /** Os limites de compressão que o Android oferece (8, 10, 20, 50 e 100 MB). */
    fun targets(): List<CompressionTarget> = CompressionTarget.entries

    fun megabytes(target: CompressionTarget): Int = target.megabytes

    /** O arquivo é um vídeo que o app sabe comprimir (ou já é o resultado de uma compressão). */
    fun compressible(file: chat.papo.mobile.data.api.OutgoingFile): Boolean = file.compressible

    /** Comprimir [file] para [target] o deixaria menor (o original passa do limite). */
    fun shrinks(file: chat.papo.mobile.data.api.OutgoingFile, target: CompressionTarget): Boolean = file.shrinksTo(target)

    /** O arquivo é o resultado de uma compressão: o original pode voltar. */
    fun compressed(file: chat.papo.mobile.data.api.OutgoingFile): Boolean = file.original != null

    fun originalSize(file: chat.papo.mobile.data.api.OutgoingFile): Long = file.source.size ?: 0L

    /** O estado da compressão de [file] em [state]: -1 nenhum, -2 na fila, -3 falhou, ou o progresso de 0 a 100. */
    fun progress(state: chat.papo.mobile.ui.chat.ChatUiState, file: chat.papo.mobile.data.api.OutgoingFile): Int =
        when (val compression = state.compressions[file]) {
            null -> -1
            CompressionState.Waiting -> -2
            is CompressionState.Failed -> -3
            is CompressionState.Running -> (compression.progress * 100).toInt().coerceIn(0, 100)
        }

    /** A chave do texto da falha de compressão de [file], ou null. */
    fun failureKey(state: chat.papo.mobile.ui.chat.ChatUiState, file: chat.papo.mobile.data.api.OutgoingFile): String? =
        when ((state.compressions[file] as? CompressionState.Failed)?.failure) {
            null -> null
            CompressionFailure.DoesNotFit -> "attach_compress_failed_fit"
            CompressionFailure.NoMemory -> "attach_compress_failed_memory"
            CompressionFailure.Unsupported -> "attach_compress_failed"
        }
}
