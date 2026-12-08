package chat.papo.mobile.platform

import chat.papo.mobile.data.api.PapoClient
import chat.papo.mobile.media.AudioEngine
import chat.papo.mobile.media.AudioEngineFactory
import chat.papo.mobile.media.AudioEngineListener
import chat.papo.mobile.media.OpusContainers
import chat.papo.mobile.media.PlayableMedia
import chat.papo.mobile.media.PlaybackErrorKind
import chat.papo.mobile.media.PlaybackFailure
import chat.papo.mobile.media.classifyPlayback
import io.ktor.client.request.get
import io.ktor.client.statement.readRawBytes
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.NSData
import kotlin.coroutines.resume

/**
 * A saída de áudio, em Swift (AVPlayer): toca da memória o arquivo que o [IosAudioEngine] baixou. Todas as chamadas vêm da
 * thread principal; os eventos podem voltar de qualquer uma.
 */
interface PlayerOutput {
    fun load(data: NSData, mimeType: String, fileName: String, startAtMs: Long, speed: Float, events: PlayerOutputEvents)

    fun play()

    fun pause()

    fun seekTo(positionMs: Long)

    fun setSpeed(speed: Float)

    fun positionMs(): Long

    /** Para e solta o arquivo; a saída serve para o próximo [load]. */
    fun stop()
}

interface PlayerOutputEvents {
    fun playingChanged(playing: Boolean)

    fun duration(durationMs: Long)

    fun ended()

    /** O AVFoundation não abriu o arquivo: formato sem suporte. */
    fun failed()
}

/**
 * O decodificador de Opus do iOS (AudioToolbox, em Swift): transforma os pacotes que o [OpusContainers] tirou do WebM ou do Ogg
 * em WAV na memória, que o AVPlayer toca. Devolve null se não decodificou.
 */
interface OpusDecoder {
    fun decodeToWav(channels: Int, preSkip: Int, packets: List<NSData>, completion: (NSData?) -> Unit)
}

/** A fábrica do [AudioPlayback][chat.papo.mobile.media.AudioPlayback] no iOS. */
class IosAudioEngineFactory(
    private val outputs: () -> PlayerOutput,
    private val decoder: OpusDecoder,
) : AudioEngineFactory {
    override fun create(listener: AudioEngineListener): AudioEngine = IosAudioEngine(outputs(), decoder, listener)
}

/**
 * O motor de áudio do iOS. Baixa o arquivo inteiro pelo `http` do [PapoClient] da conta (cookie e renovação da sessão vêm
 * dele) e o entrega à [PlayerOutput] na memória, sem passar pelo disco (regra 8). As gravações de voz em Opus que os outros
 * clientes Papo mandam (WebM, Ogg) viram WAV antes, porque o AVFoundation não abre esses contêineres.
 */
class IosAudioEngine(
    private val output: PlayerOutput,
    private val decoder: OpusDecoder,
    private val listener: AudioEngineListener,
) : AudioEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var released = false

    private val events = object : PlayerOutputEvents {
        override fun playingChanged(playing: Boolean) = onMain { listener.onPlayingChanged(playing) }

        override fun duration(durationMs: Long) = onMain { listener.onDuration(durationMs) }

        override fun ended() = onMain { listener.onEnded() }

        override fun failed() = onMain { listener.onFailure(PlaybackFailure.Unsupported) }
    }

    override fun open(client: PapoClient, media: PlayableMedia, startAtMs: Long, speed: Float) {
        if (released) return
        job?.cancel()
        output.stop()
        listener.onBufferingChanged(true)
        job = scope.launch {
            val failure = try {
                val response = client.http.get(media.url)
                if (!response.status.isSuccess()) {
                    classifyPlayback(response.status.value, PlaybackErrorKind.Io)
                } else {
                    val bytes = response.readRawBytes()
                    val playable = playableBytes(bytes, media)
                    if (playable == null) {
                        PlaybackFailure.Unsupported
                    } else {
                        listener.onBufferingChanged(false)
                        output.load(playable.first.toNSData(), playable.second, media.title, startAtMs, speed, events)
                        null
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                classifyPlayback(null, PlaybackErrorKind.Io)
            }
            if (failure != null) {
                listener.onBufferingChanged(false)
                listener.onFailure(failure)
            }
        }
    }

    /** O que a saída toca, com o MIME: o próprio arquivo, ou o WAV decodificado de uma gravação Opus. */
    private suspend fun playableBytes(bytes: ByteArray, media: PlayableMedia): Pair<ByteArray, String>? {
        if (!OpusContainers.isWebmOrOgg(bytes)) return bytes to media.mimeType
        val stream = OpusContainers.parse(bytes) ?: return null
        val wav = suspendCancellableCoroutine<NSData?> { continuation ->
            decoder.decodeToWav(stream.channels, stream.preSkip, stream.packets.map { it.toNSData() }) {
                if (continuation.isActive) continuation.resume(it)
            }
        } ?: return null
        return wav.toByteArray() to "audio/wav"
    }

    override fun play() = output.play()

    override fun pause() = output.pause()

    override fun seekTo(positionMs: Long) = output.seekTo(positionMs)

    override fun setSpeed(speed: Float) = output.setSpeed(speed)

    override fun positionMs(): Long = output.positionMs()

    override fun stop() {
        job?.cancel()
        output.stop()
    }

    override fun release() {
        released = true
        stop()
        scope.cancel()
    }

    private fun onMain(block: () -> Unit) {
        scope.launch { block() }
    }
}
