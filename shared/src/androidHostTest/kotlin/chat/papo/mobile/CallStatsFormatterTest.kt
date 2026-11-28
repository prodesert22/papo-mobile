package chat.papo.mobile

import chat.papo.mobile.platform.CallStatsFormatter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.webrtc.RTCStats

/** As linhas do diagnóstico de chamada (`PapoStats`): os números que importam e nada que identifique a rede ou a pessoa. */
class CallStatsFormatterTest {
    private fun stats(timestampUs: Long, type: String, id: String, vararg members: Pair<String, Any>) =
        RTCStats(timestampUs, type, id, mapOf(*members))

    private fun report(vararg entries: RTCStats): Map<String, RTCStats> = entries.associateBy { it.id }

    private val codec = stats(0, "codec", "C1", "mimeType" to "video/VP8")

    private fun outbound(timestampUs: Long, bytes: Long) = stats(
        timestampUs, "outbound-rtp", "OUT",
        "kind" to "video", "mid" to "16", "codecId" to "C1", "bytesSent" to bytes,
        "frameWidth" to 576L, "frameHeight" to 1280L, "framesPerSecond" to 29.0,
        "targetBitrate" to 2_500_000.0, "qualityLimitationReason" to "none", "encoderImplementation" to "libvpx",
        "framesEncoded" to 100L, "totalEncodeTime" to 1.5, "keyFramesEncoded" to 2L, "pliCount" to 3L,
        "packetsSent" to 50L, "totalPacketSendDelay" to 0.5,
    )

    @Test
    fun oFluxoDeVideoEnviadoTrazResolucaoQuadrosLimiteECodificador() {
        val line = CallStatsFormatter().lines(report(codec, outbound(1_000_000, 0))).single()
        assertTrue(line.startsWith("out video mid=16 VP8 0kbps 576x1280 29.0fps"), line)
        assertTrue("target=2500kbps qlim=none" in line, line)
        assertTrue("enc=libvpx" in line, line)
        assertTrue("encMs=15.0" in line, line)
        assertTrue("pacerMs=10.0" in line, line)
        assertTrue("pli=3" in line, line)
    }

    @Test
    fun aTaxaEhADiferencaEntreDuasLeiturasDoMesmoFluxo() {
        val formatter = CallStatsFormatter()
        formatter.lines(report(codec, outbound(1_000_000, 0)))
        // 250 000 bytes em 2 s: 1000 kbps.
        val line = formatter.lines(report(codec, outbound(3_000_000, 250_000))).single()
        assertTrue(" 1000kbps " in line, line)
    }

    @Test
    fun oFluxoRecebidoTrazCongelamentosEDecodificador() {
        val inbound = stats(
            1_000_000, "inbound-rtp", "IN",
            "kind" to "video", "mid" to "0", "codecId" to "C1", "packetsReceived" to 10L, "bytesReceived" to 0L,
            "packetsLost" to 5L, "jitter" to 0.012, "freezeCount" to 2L, "totalFreezesDuration" to 1.5,
            "framesDecoded" to 300L, "decoderImplementation" to "c2.goldfish.vp8.decoder",
            "jitterBufferDelay" to 5.0, "jitterBufferEmittedCount" to 100L,
        )
        val line = CallStatsFormatter().lines(report(codec, inbound)).single()
        assertTrue(line.startsWith("in video mid=0 VP8"), line)
        assertTrue("lost=5 jitterMs=12.0" in line, line)
        assertTrue("jbMs=50.0" in line, line)
        assertTrue("freezes=2/1.5s" in line, line)
        assertTrue("dec=c2.goldfish.vp8.decoder" in line, line)
    }

    @Test
    fun oAudioTrazONivelDaFonteNoEnvioEDoFluxoNoRecebimento() {
        val opus = stats(0, "codec", "C2", "mimeType" to "audio/opus")
        val source = stats(0, "media-source", "S1", "kind" to "audio", "audioLevel" to 0.25)
        val out = stats(1_000_000, "outbound-rtp", "OUT-A", "kind" to "audio", "mid" to "6", "codecId" to "C2", "mediaSourceId" to "S1")
        val received = stats(
            1_000_000, "inbound-rtp", "IN-A",
            "kind" to "audio", "mid" to "7", "codecId" to "C2", "packetsReceived" to 50L, "audioLevel" to 0.125,
        )
        val lines = CallStatsFormatter().lines(report(opus, source, out, received))
        assertTrue(lines.any { it.startsWith("out audio mid=6 opus") && " level=0.250 " in it }, lines.toString())
        assertTrue(lines.any { it.startsWith("in audio mid=7 opus") && " level=0.125" in it }, lines.toString())
    }

    @Test
    fun fluxoRecebidoSemNenhumPacoteNaoGeraLinha() {
        val idle = stats(1_000_000, "inbound-rtp", "IN", "kind" to "video", "mid" to "3", "packetsReceived" to 0L)
        assertEquals(emptyList(), CallStatsFormatter().lines(report(idle)))
    }

    @Test
    fun aConexaoDizOTipoDosCandidatosSemEnderecoNemPorta() {
        val local = stats(
            0, "local-candidate", "L1",
            "candidateType" to "srflx", "protocol" to "udp", "address" to "203.0.113.7", "port" to 51234L,
        )
        val remote = stats(
            0, "remote-candidate", "R1",
            "candidateType" to "relay", "protocol" to "udp", "relayProtocol" to "tcp", "address" to "198.51.100.9", "port" to 3478L,
        )
        val pair = stats(
            0, "candidate-pair", "P1",
            "nominated" to true, "state" to "succeeded", "localCandidateId" to "L1", "remoteCandidateId" to "R1",
            "currentRoundTripTime" to 0.034, "availableOutgoingBitrate" to 2_900_000.0,
        )
        val line = CallStatsFormatter().lines(report(local, remote, pair)).single()
        assertEquals("pair local=srflx/udp remote=relay/udp/tcp rttMs=34.0 outKbps=2900 inKbps=0", line)
        assertFalse("203.0.113.7" in line || "198.51.100.9" in line || "51234" in line || "3478" in line, line)
    }

    @Test
    fun parQueNaoFoiEscolhidoNaoGeraLinha() {
        val pair = stats(0, "candidate-pair", "P1", "nominated" to false, "state" to "in-progress")
        assertEquals(emptyList(), CallStatsFormatter().lines(report(pair)))
    }
}
