package chat.papo.mobile.platform

import chat.papo.mobile.media.MicrophoneAccess
import chat.papo.mobile.media.VoiceCapture
import chat.papo.mobile.media.VoiceFormat
import chat.papo.mobile.media.VoiceRecorder
import chat.papo.mobile.media.VoiceRecorderException
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.NSData
import kotlin.coroutines.resume

/**
 * O microfone do iOS, em Swift (AVAudioEngine e AVAudioConverter): grava AAC para a memória e o devolve em quadros ADTS,
 * sem disco (regra 8). O pedido de permissão termina pelo [completion]; o [IosVoiceRecorder] o transforma em `suspend`.
 */
interface MicrophoneBridge {
    fun requestAccess(completion: (MicrophoneAccess) -> Unit)

    fun openSettings()

    /** Abre o microfone e começa a gravar; null se ele não abriu. [onError] avisa de um erro depois de começar. */
    fun start(maxDurationMs: Long, onError: () -> Unit): MicrophoneRecording?
}

interface MicrophoneRecording {
    /** Para e devolve o AAC gravado (ADTS); null se não há gravação válida. */
    fun finish(): NSData?

    fun cancel()
}

/**
 * O gravador de voz do iOS. Grava AAC (o formato que o AVFoundation codifica), num `audio_*.aac` que o app, o Android e
 * o web reconhecem como gravação de voz e tocam; o Opus em WebM dos outros clientes Papo o iOS não codifica.
 */
class IosVoiceRecorder(private val bridge: MicrophoneBridge) : VoiceRecorder {
    override val format = VoiceFormat(mimeType = "audio/aac", extension = "aac", bitrate = BITRATE)

    override suspend fun requestAccess(): MicrophoneAccess = suspendCancellableCoroutine { continuation ->
        bridge.requestAccess { if (continuation.isActive) continuation.resume(it) }
    }

    override fun openSettings() = bridge.openSettings()

    override fun start(maxDurationMs: Long, onError: () -> Unit): VoiceCapture {
        val recording = bridge.start(maxDurationMs, onError) ?: throw VoiceRecorderException("o microfone não abriu")
        return object : VoiceCapture {
            override fun finish(): ByteArray =
                recording.finish()?.toByteArray()?.takeIf { it.isNotEmpty() } ?: throw VoiceRecorderException("gravação vazia")

            override fun cancel() = recording.cancel()
        }
    }

    companion object {
        /** 32 kbps em mono: voz nítida em cerca de 4 KB por segundo, como o Opus do Android. */
        const val BITRATE = 32_000
    }
}
