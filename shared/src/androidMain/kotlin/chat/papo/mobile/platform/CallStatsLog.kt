package chat.papo.mobile.platform

import android.util.Log
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import org.webrtc.PeerConnection
import org.webrtc.RTCStats

/**
 * Diagnóstico de qualidade da chamada no logcat, desligado por padrão: só roda com
 * `adb shell setprop log.tag.PapoStats DEBUG` antes de entrar na chamada. A cada [PERIOD_SECONDS] lê o `getStats()` da
 * conexão e escreve as linhas de [CallStatsFormatter].
 *
 * O dono é o [WebRtcVoiceEngine]: [stop] vem antes de descartar a conexão.
 */
internal class CallStatsLog(private val connection: () -> PeerConnection?) {
    private var executor: ScheduledExecutorService? = null
    private val formatter = CallStatsFormatter()

    fun start() {
        if (!enabled() || executor != null) return
        executor = Executors.newSingleThreadScheduledExecutor { Thread(it, "papo-stats").apply { isDaemon = true } }.also {
            it.scheduleWithFixedDelay(::poll, PERIOD_SECONDS, PERIOD_SECONDS, TimeUnit.SECONDS)
        }
    }

    fun stop() {
        val running = executor ?: return
        executor = null
        running.shutdownNow()
        // Uma leitura em curso termina antes de a conexão ser descartada.
        runCatching { running.awaitTermination(1, TimeUnit.SECONDS) }
    }

    private fun poll() {
        val pc = connection() ?: return
        runCatching {
            pc.getStats { report ->
                runCatching { synchronized(formatter) { formatter.lines(report.statsMap) }.forEach { Log.d(TAG, it) } }
            }
        }
    }

    companion object {
        const val TAG = "PapoStats"
        private const val PERIOD_SECONDS = 2L

        fun enabled(): Boolean = Log.isLoggable(TAG, Log.DEBUG)
    }
}

/**
 * Uma linha por fluxo de vídeo e de áudio (resolução, quadros, taxa, o que limita a qualidade, o codificador,
 * congelamentos, NACK/PLI, perda, RTT) e uma da conexão escolhida (tipo e protocolo dos candidatos, banda estimada).
 * Nunca escreve endereços, portas, ids de usuário ou credenciais: só números e nomes de codec.
 *
 * Guarda a leitura anterior de cada fluxo para a taxa em kbps; uma instância por conexão.
 */
internal class CallStatsFormatter {
    /** Último (instante em µs, bytes) de cada fluxo, para a taxa entre duas leituras. */
    private val previous = HashMap<String, Pair<Double, Double>>()

    fun lines(stats: Map<String, RTCStats>): List<String> = stats.values.mapNotNull { entry ->
        when (entry.type) {
            "outbound-rtp" -> outbound(entry, stats)
            "inbound-rtp" -> if (entry.long("packetsReceived") > 0) inbound(entry, stats) else null
            "candidate-pair" -> if (entry.members["nominated"] == true && entry.members["state"] == "succeeded") pair(entry, stats) else null
            else -> null
        }
    }

    private fun outbound(s: RTCStats, all: Map<String, RTCStats>): String = buildString {
        val kind = s.string("kind")
        append("out ").append(kind).append(" mid=").append(s.string("mid")).append(' ').append(codec(s, all))
        append(' ').append(rate(s, "bytesSent")).append("kbps")
        if (kind == "video") {
            append(' ').append(s.long("frameWidth")).append('x').append(s.long("frameHeight"))
            append(' ').append(fmt(s.double("framesPerSecond"))).append("fps")
            append(" target=").append((s.double("targetBitrate") / 1000).toLong()).append("kbps")
            append(" qlim=").append(s.string("qualityLimitationReason"))
            append(" resChanges=").append(s.long("qualityLimitationResolutionChanges"))
            append(" enc=").append(s.string("encoderImplementation"))
            s.members["powerEfficientEncoder"]?.let { append(" hw=").append(it) }
            val encoded = s.long("framesEncoded")
            if (encoded > 0) append(" encMs=").append(fmt(s.double("totalEncodeTime") * 1000 / encoded))
            append(" keyframes=").append(s.long("keyFramesEncoded"))
            append(" huge=").append(s.long("hugeFramesSent"))
            append(" pli=").append(s.long("pliCount")).append(" fir=").append(s.long("firCount"))
        } else {
            // O nível (0 a 1) do que a fonte local grava, depois da mistura com o som do aparelho.
            all[s.string("mediaSourceId")]?.let { append(" level=").append(fmt3(it.double("audioLevel"))) }
        }
        append(" nack=").append(s.long("nackCount"))
        append(" retxKB=").append((s.double("retransmittedBytesSent") / 1024).toLong())
        val packets = s.long("packetsSent")
        if (packets > 0) append(" pacerMs=").append(fmt(s.double("totalPacketSendDelay") * 1000 / packets))
        // O que o outro lado (o servidor) disse ter recebido deste fluxo.
        all.values.firstOrNull { it.type == "remote-inbound-rtp" && it.string("localId") == s.id }?.let { remote ->
            append(" remoteLost=").append(remote.long("packetsLost"))
            append(" fractionLost=").append(fmt(remote.double("fractionLost")))
            append(" rttMs=").append(fmt(remote.double("roundTripTime") * 1000))
        }
    }

    private fun inbound(s: RTCStats, all: Map<String, RTCStats>): String = buildString {
        val kind = s.string("kind")
        append("in ").append(kind).append(" mid=").append(s.string("mid")).append(' ').append(codec(s, all))
        append(' ').append(rate(s, "bytesReceived")).append("kbps")
        append(" lost=").append(s.long("packetsLost")).append(" jitterMs=").append(fmt(s.double("jitter") * 1000))
        append(" nack=").append(s.long("nackCount"))
        val emitted = s.long("jitterBufferEmittedCount")
        if (emitted > 0) append(" jbMs=").append(fmt(s.double("jitterBufferDelay") * 1000 / emitted))
        if (kind == "video") {
            append(' ').append(s.long("frameWidth")).append('x').append(s.long("frameHeight"))
            append(' ').append(fmt(s.double("framesPerSecond"))).append("fps")
            append(" decoded=").append(s.long("framesDecoded")).append(" dropped=").append(s.long("framesDropped"))
            append(" freezes=").append(s.long("freezeCount")).append('/').append(fmt(s.double("totalFreezesDuration"))).append('s')
            append(" pauses=").append(s.long("pauseCount")).append('/').append(fmt(s.double("totalPausesDuration"))).append('s')
            append(" keyframes=").append(s.long("keyFramesDecoded"))
            append(" pli=").append(s.long("pliCount")).append(" fir=").append(s.long("firCount"))
            append(" dec=").append(s.string("decoderImplementation"))
        } else {
            append(" level=").append(fmt3(s.double("audioLevel")))
            val samples = s.double("totalSamplesReceived")
            if (samples > 0) append(" concealed=").append(fmt(s.double("concealedSamples") * 100 / samples)).append('%')
        }
    }

    private fun pair(s: RTCStats, all: Map<String, RTCStats>): String = buildString {
        // Só o tipo e o protocolo de cada candidato: endereço e porta ficam de fora.
        fun candidate(id: String): String {
            val c = all[id] ?: return "?"
            val relay = c.string("relayProtocol").takeIf { it.isNotEmpty() }?.let { "/$it" }.orEmpty()
            return c.string("candidateType") + "/" + c.string("protocol") + relay
        }
        append("pair local=").append(candidate(s.string("localCandidateId")))
        append(" remote=").append(candidate(s.string("remoteCandidateId")))
        append(" rttMs=").append(fmt(s.double("currentRoundTripTime") * 1000))
        append(" outKbps=").append((s.double("availableOutgoingBitrate") / 1000).toLong())
        append(" inKbps=").append((s.double("availableIncomingBitrate") / 1000).toLong())
    }

    private fun codec(s: RTCStats, all: Map<String, RTCStats>): String =
        all[s.string("codecId")]?.string("mimeType")?.substringAfter('/').orEmpty().ifEmpty { "?" }

    /** kbps entre esta leitura e a anterior do mesmo fluxo; 0 na primeira. */
    private fun rate(s: RTCStats, field: String): Long {
        val bytes = s.double(field)
        val before = previous.put(s.id, s.timestampUs to bytes) ?: return 0
        val seconds = (s.timestampUs - before.first) / 1_000_000
        return if (seconds <= 0) 0 else ((bytes - before.second) * 8 / 1000 / seconds).toLong()
    }

    private fun RTCStats.string(name: String): String = members[name]?.toString().orEmpty()

    private fun RTCStats.long(name: String): Long = (members[name] as? Number)?.toLong() ?: 0

    private fun RTCStats.double(name: String): Double = (members[name] as? Number)?.toDouble() ?: 0.0

    private fun fmt(value: Double): String = String.format(Locale.ROOT, "%.1f", value)

    private fun fmt3(value: Double): String = String.format(Locale.ROOT, "%.3f", value)
}
