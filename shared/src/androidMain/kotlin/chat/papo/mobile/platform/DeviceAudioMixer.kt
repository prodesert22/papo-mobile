package chat.papo.mobile.platform

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.os.Process
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.webrtc.audio.JavaAudioDeviceModule

/**
 * O som que os outros apps tocam no aparelho, captado com a autorização da transmissão de tela (AudioPlaybackCapture) e
 * somado ao microfone no gancho do libwebrtc, antes do processamento e da codificação. O libwebrtc do Android só envia o
 * que o módulo de áudio grava, então o som do aparelho sai junto com a voz, na faixa do microfone.
 *
 * [voiceEnabled] falso zera a voz antes da soma: silenciar cala só a pessoa, e o som do aparelho continua.
 *
 * Uma thread própria lê a captura em blocos e guarda num [PcmRing] de até [MAX_LATENCY_MS]; o gancho tira de lá o que
 * cabe em cada bloco de 10 ms. O dono é o [WebRtcVoiceEngine]: [stop] antes de soltar a projeção e o módulo de áudio.
 */
internal class DeviceAudioMixer(private val context: Context) : JavaAudioDeviceModule.AudioBufferCallback {
    private val ring = PcmRing(SAMPLE_RATE * MAX_LATENCY_MS / 1000)
    private val lock = Any()
    private var capture: AudioRecord? = null
    private var reader: Thread? = null

    /** Lido pela thread de áudio do libwebrtc a cada bloco. */
    @Volatile
    var voiceEnabled = true

    @Volatile
    private var capturing = false

    /** Áudio do aparelho tirado do [ring] para o bloco atual; só a thread de áudio usa. */
    private var device = ShortArray(SAMPLE_RATE / 100)

    val active: Boolean get() = capturing

    /**
     * Começa a captar o som de mídia, jogos e apps sem uso declarado tocado no aparelho. Apps que proíbem a captura (e as
     * chamadas, inclusive esta) ficam de fora por regra do Android. False se a captura não abriu.
     */
    fun start(projection: MediaProjection): Boolean = synchronized(lock) {
        if (capture != null) return true
        // A permissão do microfone já foi dada para entrar na chamada; sem ela o Android não deixa captar nada.
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return false
        val record = try {
            val config = AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build()
            val minimum = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(maxOf(minimum, SAMPLE_RATE * 2 * MAX_LATENCY_MS / 1000))
                .setAudioPlaybackCaptureConfig(config)
                .build()
        } catch (e: Exception) {
            return false
        }
        try {
            record.startRecording()
        } catch (e: Exception) {
            record.release()
            return false
        }
        if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            record.release()
            return false
        }
        ring.clear()
        capture = record
        capturing = true
        reader = Thread({ readLoop(record) }, "papo-device-audio").also { it.start() }
        true
    }

    fun stop() {
        val (record, thread) = synchronized(lock) {
            capturing = false
            val pair = capture to reader
            capture = null
            reader = null
            pair
        }
        // O stop desbloqueia a leitura em curso; a thread termina antes de a captura ser solta.
        runCatching { record?.stop() }
        runCatching { thread?.join(500) }
        runCatching { record?.release() }
        ring.clear()
    }

    private fun readLoop(record: AudioRecord) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val chunk = ShortArray(SAMPLE_RATE / 100)
        while (capturing) {
            val read = record.read(chunk, 0, chunk.size)
            if (read <= 0) {
                if (read < 0) break
                continue
            }
            ring.write(chunk, read)
        }
    }

    override fun onBuffer(
        buffer: ByteBuffer,
        audioFormat: Int,
        channelCount: Int,
        sampleRate: Int,
        bytesRead: Int,
        captureTimeNs: Long,
    ): Long {
        val voice = voiceEnabled
        val mixing = capturing
        if (voice && !mixing) return captureTimeNs
        if (audioFormat != AudioFormat.ENCODING_PCM_16BIT) return captureTimeNs
        val samples = bytesRead / 2
        // Só se mistura no formato em que a captura foi aberta (o módulo de áudio é criado a 48 kHz, mono).
        val count = if (mixing && sampleRate == SAMPLE_RATE && channelCount == 1) {
            if (device.size < samples) device = ShortArray(samples)
            ring.read(device, samples)
        } else {
            0
        }
        mixPcm16(buffer.duplicate().order(ByteOrder.nativeOrder()), samples, voice, device, count)
        return captureTimeNs
    }

    companion object {
        /** A taxa do módulo de áudio e da captura do aparelho (veja `setInputSampleRate` no motor). */
        const val SAMPLE_RATE = 48_000

        /** O atraso máximo do som do aparelho em relação à voz; o excesso é descartado do mais antigo. */
        const val MAX_LATENCY_MS = 100

        /** O som do aparelho entra um pouco abaixo do volume cheio, para sobrar espaço para a voz antes de saturar. */
        const val DEVICE_GAIN = 0.8f
    }
}

/**
 * Soma [deviceCount] amostras de [device] às [samples] amostras PCM de 16 bits de [target] (na ordem de bytes nativa),
 * com [DeviceAudioMixer.DEVICE_GAIN] e saturação. Sem [voice], a voz é zerada antes da soma.
 */
internal fun mixPcm16(target: ByteBuffer, samples: Int, voice: Boolean, device: ShortArray, deviceCount: Int) {
    for (i in 0 until samples) {
        val mic = if (voice) target.getShort(i * 2).toInt() else 0
        val extra = if (i < deviceCount) (device[i] * DeviceAudioMixer.DEVICE_GAIN).toInt() else 0
        target.putShort(i * 2, (mic + extra).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort())
    }
}

/**
 * Fila circular de amostras com capacidade fixa: escrever além dela descarta as mais antigas, e o atraso nunca passa de
 * [capacity] amostras. Segura para uma thread que escreve e outra que lê.
 */
internal class PcmRing(private val capacity: Int) {
    private val data = ShortArray(capacity)
    private var start = 0
    private var size = 0

    val available: Int @Synchronized get() = size

    @Synchronized
    fun write(source: ShortArray, count: Int) {
        // Só as últimas [capacity] amostras de um bloco grande importam.
        val skip = (count - capacity).coerceAtLeast(0)
        for (i in skip until count) {
            if (size == capacity) {
                start = (start + 1) % capacity
                size--
            }
            data[(start + size) % capacity] = source[i]
            size++
        }
    }

    /** Copia até [count] amostras para [target] (do começo) e as tira da fila; devolve quantas copiou. */
    @Synchronized
    fun read(target: ShortArray, count: Int): Int {
        val n = minOf(count, size, target.size)
        for (i in 0 until n) target[i] = data[(start + i) % capacity]
        start = (start + n) % capacity
        size -= n
        return n
    }

    @Synchronized
    fun clear() {
        start = 0
        size = 0
    }
}
