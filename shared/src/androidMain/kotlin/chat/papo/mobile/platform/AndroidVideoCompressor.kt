package chat.papo.mobile.platform

import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.metrics.LogSessionId
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.FrameDropEffect
import androidx.media3.effect.Presentation
import androidx.media3.muxer.Muxer
import androidx.media3.muxer.MuxerException
import androidx.media3.transformer.AudioEncoderSettings
import androidx.media3.transformer.Codec
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.InAppMp4Muxer
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import chat.papo.mobile.chat.MAX_ATTACHMENTS_TOTAL_BYTES
import chat.papo.mobile.media.CompressedVideo
import chat.papo.mobile.media.CompressibleVideo
import chat.papo.mobile.media.CompressionFailure
import chat.papo.mobile.media.CompressionTarget
import chat.papo.mobile.media.MAX_COMPRESSION_ATTEMPTS
import chat.papo.mobile.media.VideoCompressionException
import chat.papo.mobile.media.VideoInfo
import chat.papo.mobile.media.VideoPlan
import chat.papo.mobile.media.planCompression
import chat.papo.mobile.media.replanCompression
import io.ktor.utils.io.jvm.javaio.toByteReadChannel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.time.Duration.Companion.milliseconds

/** O caminho que o `Transformer` exige e que nunca é aberto: quem escreve é a [MemoryMuxerFactory], num arquivo da memória. */
private const val UNUSED_PATH = "/dev/null"

private val PROGRESS_INTERVAL = 250.milliseconds

/** Um vídeo por vez no processo, seja de que conversa for: o codificador do aparelho é um recurso só. */
private val turn = Mutex()

/** A memória que os vídeos comprimidos à espera do envio podem ocupar, somados: o bastante para duas mensagens cheias. */
private val memory = MemoryBudget(2 * MAX_ATTACHMENTS_TOTAL_BYTES)

/** O vídeo de [uri], comprimido com o Media3 Transformer para H.264 e AAC em MP4. */
@OptIn(UnstableApi::class)
class AndroidCompressibleVideo(context: Context, private val uri: Uri) : CompressibleVideo {
    private val app = context.applicationContext

    override suspend fun probe(): VideoInfo? = withContext(Dispatchers.IO) {
        try {
            MediaMetadataRetriever().use { retriever ->
                retriever.setDataSource(app, uri)
                describe(retriever)
            }
        } catch (_: RuntimeException) {
            null // formato desconhecido, ou acesso negado (SecurityException)
        } catch (_: IOException) {
            null
        }
    }

    private fun describe(retriever: MediaMetadataRetriever): VideoInfo? {
        fun number(key: Int) = retriever.extractMetadata(key)?.toLongOrNull()
        val duration = number(MediaMetadataRetriever.METADATA_KEY_DURATION)?.takeIf { it > 0 } ?: return null
        val width = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toInt() ?: return null
        val height = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toInt() ?: return null
        val sideways = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION).let { it == 90L || it == 270L }
        val frames = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT) ?: 0
        val transfer = number(MediaMetadataRetriever.METADATA_KEY_COLOR_TRANSFER)?.toInt()
        return VideoInfo(
            durationMs = duration,
            width = if (sideways) height else width,
            height = if (sideways) width else height,
            frameRate = frames * 1000f / duration,
            hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) != null,
            hdr = transfer == MediaFormat.COLOR_TRANSFER_ST2084 || transfer == MediaFormat.COLOR_TRANSFER_HLG,
            constantBitrate = encodesConstantBitrate,
        )
    }

    override suspend fun compress(target: CompressionTarget, onProgress: (Float) -> Unit): CompressedVideo = turn.withLock {
        onProgress(0f)
        val info = probe() ?: throw VideoCompressionException(CompressionFailure.Unsupported)
        val plan = planCompression(info, target) ?: throw VideoCompressionException(CompressionFailure.DoesNotFit)
        val output = openOutput(target)
        // Dona do arquivo até devolvê-lo: uma falha ou um cancelamento, mesmo no último instante, o fecha aqui.
        try {
            encodeUntilItFits(info, plan, target, output, onProgress)
            output.settle()
            CompressedVideo(output.size(), open = { output.stream().toByteReadChannel() }, release = output::close)
        } catch (e: Throwable) {
            output.close()
            throw e
        }
    }

    private fun openOutput(target: CompressionTarget): MemoryVideo {
        if (!memory.reserve(target.bytes)) throw VideoCompressionException(CompressionFailure.NoMemory)
        return try {
            MemoryVideo.create(memory, target.bytes)
        } catch (e: Exception) {
            memory.free(target.bytes)
            throw VideoCompressionException(CompressionFailure.NoMemory, e)
        }
    }

    private suspend fun encodeUntilItFits(
        source: VideoInfo,
        first: VideoPlan,
        target: CompressionTarget,
        output: MemoryVideo,
        onProgress: (Float) -> Unit,
    ) {
        // O Transformer vive numa thread só, dele: cancelar espera o codificador soltar tudo, e isso não pode parar a tela.
        val thread = HandlerThread("papo-video").apply { start() }
        try {
            withContext(Handler(thread.looper).asCoroutineDispatcher()) {
                var info = source
                var plan = first
                repeat(MAX_COMPRESSION_ATTEMPTS) {
                    output.clear()
                    val error = export(info, plan, output, thread.looper, onProgress)
                    if (error == null) {
                        val size = output.size()
                        if (size in 1..target.bytes) return@withContext
                        plan = replanCompression(info, plan, size) ?: throw VideoCompressionException(CompressionFailure.DoesNotFit)
                    } else if (info.constantBitrate && error.refusedEncoder()) {
                        // O codificador diz que sabe a taxa constante, mas não com este quadro: sobra a variável.
                        info = info.copy(constantBitrate = false)
                        plan = planCompression(info, target) ?: throw VideoCompressionException(CompressionFailure.DoesNotFit)
                    } else {
                        throw VideoCompressionException(error.failure(), error)
                    }
                }
                throw VideoCompressionException(CompressionFailure.DoesNotFit)
            }
        } catch (e: ErrnoException) {
            throw VideoCompressionException(CompressionFailure.NoMemory, e)
        } finally {
            thread.quitSafely()
        }
    }

    /** Codifica uma vez, para [output]; devolve o erro, ou null se terminou. Roda na thread de [looper], a do `Transformer`. */
    private suspend fun export(
        info: VideoInfo,
        plan: VideoPlan,
        output: MemoryVideo,
        looper: Looper,
        onProgress: (Float) -> Unit,
    ): ExportException? {
        val done = CompletableDeferred<ExportException?>()
        val transformer = Transformer.Builder(app)
            .setLooper(looper)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .setEncoderFactory(PlannedEncoderFactory(encoders(info, plan), plan.frameRate))
            .setMuxerFactory(MemoryMuxerFactory(output, plan.indexAtStart))
            // Sem isto o Android 15 em diante recebe um relatório de cada vídeo convertido.
            .setUsePlatformDiagnostics(false)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    done.complete(null)
                }

                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    done.complete(exportException)
                }
            })
            .build()
        try {
            transformer.start(composition(info, plan), UNUSED_PATH)
            return coroutineScope {
                val progress = launch {
                    val holder = ProgressHolder()
                    while (true) {
                        if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress / 100f)
                        delay(PROGRESS_INTERVAL)
                    }
                }
                try {
                    done.await()
                } finally {
                    progress.cancel()
                }
            }
        } finally {
            if (!done.isCompleted) {
                try {
                    transformer.cancel()
                } catch (_: RuntimeException) {
                    // O codificador falhou ao ser solto: não há o que fazer, e o cancelamento é o que importa.
                }
            }
        }
    }

    private fun encoders(info: VideoInfo, plan: VideoPlan): DefaultEncoderFactory {
        val mode = if (info.constantBitrate) {
            MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR
        } else {
            MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR
        }
        val builder = DefaultEncoderFactory.Builder(app)
            .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(plan.videoBitrate).setBitrateMode(mode).build())
        if (plan.audioBitrate > 0) {
            builder.setRequestedAudioEncoderSettings(AudioEncoderSettings.Builder().setBitrate(plan.audioBitrate).build())
        }
        return builder.build()
    }

    private fun composition(info: VideoInfo, plan: VideoPlan): Composition {
        val effects = buildList<Effect> {
            // Primeiro os quadros que saem, para não reduzir o que seria descartado.
            if (plan.dropsFrames) add(FrameDropEffect.createDefaultFrameDropEffect(plan.frameRate))
            if (plan.shortSide < minOf(info.width, info.height)) add(Presentation.createForShortSide(plan.shortSide))
        }
        val items = listOf(EditedMediaItem.Builder(MediaItem.fromUri(uri)).setEffects(Effects(emptyList(), effects)).build())
        // Sem áudio, pedir a faixa dele criaria uma de silêncio.
        val sequence = if (info.hasAudio) EditedMediaItemSequence.withAudioAndVideoFrom(items) else EditedMediaItemSequence.withVideoFrom(items)
        val builder = Composition.Builder(sequence)
        if (info.hdr) builder.setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
        return builder.build()
    }

    private companion object {
        /**
         * O codificador H.264 que o Transformer tende a usar (o do hardware, se há) mantém a taxa constante. Vale para o
         * processo todo, e a consulta é lenta: só na primeira vez, fora da thread principal.
         */
        val encodesConstantBitrate: Boolean by lazy {
            val encoders = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                .filter { codec -> codec.isEncoder && codec.supportedTypes.any { it.equals(MimeTypes.VIDEO_H264, ignoreCase = true) } }
            encoders.filter { it.isHardwareAccelerated }.ifEmpty { encoders }.any {
                it.getCapabilitiesForType(MimeTypes.VIDEO_H264).encoderCapabilities
                    ?.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR) == true
            }
        }

        fun ExportException.refusedEncoder() = errorCode == ExportException.ERROR_CODE_ENCODER_INIT_FAILED ||
            errorCode == ExportException.ERROR_CODE_ENCODING_FORMAT_UNSUPPORTED

        fun ExportException.failure(): CompressionFailure {
            val noMemory = generateSequence<Throwable>(this) { it.cause }.take(MAX_CAUSE_DEPTH).any { it is ErrnoException }
            return if (noMemory) CompressionFailure.NoMemory else CompressionFailure.Unsupported
        }

        const val MAX_CAUSE_DEPTH = 10
    }
}

/**
 * Diz ao codificador quantos quadros por segundo a saída tem: ele divide a taxa de bits por eles, e o Transformer não conta os
 * que o [FrameDropEffect] tira. Todos os métodos vão à mão para [delegate]: a delegação do Kotlin não repassa os métodos padrão
 * de uma interface Java, e sem [videoNeedsEncoding] o vídeo seria só copiado.
 */
@OptIn(UnstableApi::class)
private class PlannedEncoderFactory(private val delegate: Codec.EncoderFactory, private val frameRate: Float) : Codec.EncoderFactory {
    override fun createForAudioEncoding(format: Format, logSessionId: LogSessionId?): Codec =
        delegate.createForAudioEncoding(format, logSessionId)

    override fun createForVideoEncoding(format: Format, logSessionId: LogSessionId?): Codec =
        delegate.createForVideoEncoding(format.buildUpon().setFrameRate(frameRate).build(), logSessionId)

    override fun audioNeedsEncoding(): Boolean = delegate.audioNeedsEncoding()

    override fun videoNeedsEncoding(): Boolean = delegate.videoNeedsEncoding()
}

/**
 * Escreve o MP4 em [output] em vez do caminho que recebe: o `Transformer` só aceita um caminho ou a galeria, e o disco não pode
 * ver o vídeo (regra 8). Tira também os metadados que ele copiaria do original, entre eles a localização.
 */
@OptIn(UnstableApi::class)
private class MemoryMuxerFactory(private val output: MemoryVideo, indexAtStart: Boolean) : Muxer.Factory {
    private val delegate = InAppMp4Muxer.Factory { entries -> entries.clear() }.setAttemptStreamableOutputEnabled(indexAtStart)

    override fun create(path: String): Muxer = create(
        try {
            output.writer()
        } catch (e: IOException) {
            throw MuxerException("o arquivo em memória não abriu", e)
        },
    )

    // O muxer fica dono do descritor e o fecha.
    override fun create(pfd: ParcelFileDescriptor): Muxer = delegate.create(pfd)

    override fun getSupportedSampleMimeTypes(trackType: Int) = delegate.getSupportedSampleMimeTypes(trackType)

    override fun supportsWritingNegativeTimestampsInEditList() = delegate.supportsWritingNegativeTimestampsInEditList()
}
