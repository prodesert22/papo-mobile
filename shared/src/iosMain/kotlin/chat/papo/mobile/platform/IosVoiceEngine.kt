package chat.papo.mobile.platform

import chat.papo.mobile.voice.AudioOutput as CallAudioOutput
import chat.papo.mobile.voice.EngineConnection
import chat.papo.mobile.voice.IceServer
import chat.papo.mobile.voice.LocalCandidate
import chat.papo.mobile.voice.MediaPermission
import chat.papo.mobile.voice.VideoTrackHandle
import chat.papo.mobile.voice.VoiceEngine
import chat.papo.mobile.voice.VoiceEngineFactory
import chat.papo.mobile.voice.VoiceSlots
import chat.papo.mobile.voice.answerTrackIds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/*
 * O motor de chamadas do iOS. O libwebrtc e o AVAudioSession só se falam em Swift, e o Swift não implementa uma função
 * `suspend` do Kotlin (e uma exceção do Kotlin que chega nele derruba o processo). Por isso o [IosVoiceEngine] é o motor de
 * verdade, em Kotlin, e a [RtcBridge] é a camada fina em Swift por baixo: cada pedido termina por um [RtcDone] que o Kotlin
 * transforma em `suspend`, e o que o libwebrtc conta (candidatos, estado da conexão, vídeo, botão do fone, saídas) volta pelos
 * [RtcEvents]. O que decide algo (a ordem das m-lines, a fila de candidatos, o ganho por faixa, a política de saída) fica aqui,
 * onde os testes alcançam; o Swift só chama o libwebrtc.
 */

/**
 * O fim de um pedido ao Swift. [ok] diz se deu certo; [text] leva o resultado (o SDP) ou, quando falhou, o motivo. O Swift o
 * chama uma única vez, de qualquer thread.
 */
interface RtcDone {
    fun finished(ok: Boolean, text: String?)
}

/** O que o libwebrtc e o sistema contam ao [IosVoiceEngine]. O Swift chama de qualquer thread. */
interface RtcEvents {
    /** Um candidato ICE local novo. */
    fun localCandidate(candidate: String, sdpMid: String?, sdpMLineIndex: Int)

    /**
     * O estado da conexão, o `RTCPeerConnectionState` do libwebrtc em número: 0 novo, 1 conectando, 2 conectado, 3 desconectado,
     * 4 falhou, 5 fechado. Outro valor é ignorado.
     */
    fun connectionState(state: Int)

    /** A faixa de vídeo recebida no slot [slot] (a ordem das m-lines de vídeo): um `RTCVideoTrack`, ou null se o slot não tem. */
    fun remoteVideo(slot: Int, track: Any?)

    /** A câmera mudou: [track] é o `RTCVideoTrack` que sai, ou null se a câmera parou (outro app a tomou, erro). */
    fun localCamera(track: Any?, mirrored: Boolean)

    /**
     * A transmissão de tela mudou: [track] é o `RTCVideoTrack` que sai, ou null se ela acabou sem o app pedir (a pessoa parou a
     * transmissão pelo sistema, a extensão caiu, o aparelho bloqueou).
     */
    fun localScreen(track: Any?)

    /** Um aperto do botão do fone (gancho ou tocar/pausar). */
    fun headsetButton()

    /** Um aparelho de saída ligou ou desligou. */
    fun devicesChanged()

    /** O sistema trocou a saída em uso. */
    fun currentChanged()
}

/**
 * A camada em Swift sobre o libwebrtc e o AVAudioSession (`WebRtcBridge`). Todo pedido que leva um [RtcDone] termina nele, uma
 * vez; o resto é sem resposta ou responde na hora. Nenhum método lança. As chamadas vêm de qualquer thread, e o Swift as
 * serializa numa fila só. Cada [IosVoiceEngine] tem a sua ponte e é o dono dela: [shutdown] a fecha.
 */
interface RtcBridge {
    /** Pede a permissão do microfone ou da câmera (a pergunta do sistema só aparece uma vez); [RtcDone.ok] é "concedida". */
    fun requestPermission(camera: Boolean, done: RtcDone)

    /**
     * Prepara a sessão de áudio da chamada (quem a ativa é o CallKit, que a chamada reporta ao sistema; se ele não a ativa, o app) e
     * cria a conexão com todas as faixas receptoras na ordem do contrato com o SFU: [videoSlots] de vídeo, depois [audioSlots] de
     * áudio (microfones e áudio de transmissões), e o microfone (desligado) na primeira de áudio. Conta os vídeos recebidos por
     * [RtcEvents.remoteVideo] antes de terminar.
     */
    fun openConnection(iceServers: List<IceServer>, videoSlots: Int, audioSlots: Int, events: RtcEvents, done: RtcDone)

    /** Cria a oferta; [RtcDone.text] é o SDP. */
    fun createOffer(done: RtcDone)

    /** Aplica [sdp], o que [createOffer] devolveu, como descrição local. */
    fun setLocalOffer(sdp: String, done: RtcDone)

    fun setRemoteAnswer(sdp: String, done: RtcDone)

    fun addRemoteCandidate(candidate: String, sdpMid: String?, sdpMLineIndex: Int)

    fun setMicrophoneEnabled(enabled: Boolean)

    /** Liga a câmera e a põe na m-line de vídeo; [RtcEvents.localCamera] traz a faixa. Falta renegociar. */
    fun startCamera(done: RtcDone)

    /** Desliga a câmera; a m-line de vídeo fica inativa. Falta renegociar. */
    fun stopCamera(done: RtcDone)

    fun switchCamera()

    /**
     * Abre o seletor de transmissão do sistema (ReplayKit) e espera a extensão de transmissão começar a mandar a tela; [RtcDone.ok]
     * diz se começou (falso: a pessoa desistiu, o tempo acabou, o aparelho não tem o App Group). Com a faixa já na m-line de vídeo
     * e entregue por [RtcEvents.localScreen]; falta renegociar. Pode levar dezenas de segundos, e [stopScreen] a interrompe.
     */
    fun startScreen(done: RtcDone)

    /** Para a transmissão (ou a espera por ela) e solta a faixa; a m-line de vídeo só fica inativa se era a tela que saía por ela. */
    fun stopScreen(done: RtcDone)

    /** Ajusta o ganho (0 a 10) da faixa de áudio recebida na m-line de `mid` [mid]. */
    fun setAudioGain(mid: String, gain: Double)

    /** As saídas de áudio disponíveis agora. */
    fun routes(): List<RtcRoute>

    /** A saída em uso; null se o sistema não informa. */
    fun currentRoute(): RtcRoute?

    /** Fixa a saída [id] (um dos ids de [routes]); false se o sistema recusou. */
    fun applyRoute(id: String): Boolean

    /** Fecha a conexão, a câmera, a sessão de áudio e os ouvintes. Chamar de novo não faz nada. */
    fun shutdown()
}

class IosVoiceEngineFactory(private val bridges: () -> RtcBridge) : VoiceEngineFactory {
    override fun create(): VoiceEngine = IosVoiceEngine(bridges())
}

/**
 * O motor WebRTC do iOS: o mesmo contrato do `WebRtcVoiceEngine` do Android, sobre a [RtcBridge]. A tela compartilhada vem de uma
 * extensão de transmissão (ReplayKit) que manda os quadros ao app por um socket no App Group; a ponte os põe na mesma m-line de
 * vídeo da câmera. O som do aparelho não existe no iOS (a extensão só recebe o vídeo), e por isso [setDeviceAudio] segue o padrão
 * do contrato: ligar devolve falso.
 */
class IosVoiceEngine(private val rtc: RtcBridge) : VoiceEngine {
    private val _connection = MutableStateFlow(EngineConnection.New)
    override val connection: StateFlow<EngineConnection> = _connection.asStateFlow()

    private val _remoteVideo = MutableStateFlow<List<VideoTrackHandle?>>(emptyList())
    override val remoteVideo: StateFlow<List<VideoTrackHandle?>> = _remoteVideo.asStateFlow()

    private val _localCamera = MutableStateFlow<VideoTrackHandle?>(null)
    override val localCamera: StateFlow<VideoTrackHandle?> = _localCamera.asStateFlow()

    private val _localScreen = MutableStateFlow<VideoTrackHandle?>(null)
    override val localScreen: StateFlow<VideoTrackHandle?> = _localScreen.asStateFlow()

    private val routes = IosAudioRoutes(rtc)
    override val outputs: StateFlow<List<CallAudioOutput>> get() = routes.outputs
    override val currentOutput: StateFlow<CallAudioOutput?> get() = routes.current

    private val _headsetButton = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val headsetButton: Flow<Unit> = _headsetButton

    /** Protege o que os eventos do Swift e os pedidos da chamada mexem juntos: [closed], os candidatos e os ganhos. */
    private val lock = RtcLock()
    private var closed = false
    private var candidateSink: ((LocalCandidate) -> Unit)? = null
    private var remoteDescriptionSet = false
    private val queuedCandidates = ArrayList<QueuedCandidate>()
    private val remoteAudio = RtcRemoteAudio { mid, gain -> rtc.setAudioGain(mid, gain) }

    private val events = object : RtcEvents {
        override fun localCandidate(candidate: String, sdpMid: String?, sdpMLineIndex: Int) {
            val sink = lock.withLock { if (closed) null else candidateSink } ?: return
            sink(LocalCandidate(candidate, sdpMid, sdpMLineIndex))
        }

        override fun connectionState(state: Int) {
            val mapped = when (state) {
                0 -> EngineConnection.New
                1 -> EngineConnection.Connecting
                2 -> EngineConnection.Connected
                3 -> EngineConnection.Disconnected
                4 -> EngineConnection.Failed
                5 -> EngineConnection.Closed
                else -> return
            }
            // Um estado tardio não sobrescreve o Closed que o close() pôs.
            _connection.update { current -> if (current == EngineConnection.Closed) current else mapped }
        }

        override fun remoteVideo(slot: Int, track: Any?) {
            if (isClosed()) return
            val handle = track?.let { VideoTrackHandle(it) }
            _remoteVideo.update { slots -> if (slot !in slots.indices) slots else slots.toMutableList().also { it[slot] = handle } }
            // Fechada entre a conferência e a escrita: não deixa uma faixa solta para trás.
            if (isClosed()) _remoteVideo.value = emptyList()
        }

        override fun localCamera(track: Any?, mirrored: Boolean) {
            if (isClosed()) return
            _localCamera.value = track?.let { VideoTrackHandle(it, mirrored) }
            if (isClosed()) _localCamera.value = null
        }

        override fun localScreen(track: Any?) {
            if (isClosed()) return
            _localScreen.value = track?.let { VideoTrackHandle(it) }
            if (isClosed()) _localScreen.value = null
        }

        override fun headsetButton() {
            if (!isClosed()) _headsetButton.tryEmit(Unit)
        }

        override fun devicesChanged() {
            if (!isClosed()) routes.refresh()
        }

        override fun currentChanged() {
            if (!isClosed()) routes.mirror()
        }
    }

    override suspend fun ensurePermission(permission: MediaPermission): Boolean {
        val camera = when (permission) {
            MediaPermission.Microphone -> false
            MediaPermission.Camera -> true
        }
        return call { rtc.requestPermission(camera, it) }.ok
    }

    override suspend fun open(iceServers: List<IceServer>, slots: VoiceSlots, onCandidate: (LocalCandidate) -> Unit) {
        lock.withLock {
            check(!closed) { CLOSED }
            candidateSink = onCandidate
        }
        _remoteVideo.value = List(slots.video) { null }
        // A ordem das m-lines é o contrato com o SFU: vídeo, microfones, áudio de transmissões.
        succeed("não foi possível criar a conexão WebRTC") {
            rtc.openConnection(iceServers, slots.video, slots.audio + slots.screenAudio, events, it)
        }
        // Fechada no meio da abertura, o close() já parou as saídas, e elas não começam mais.
        routes.start()
    }

    override suspend fun createOffer(): String {
        check(!isClosed()) { CLOSED }
        val sdp = succeed("falha ao criar a oferta") { rtc.createOffer(it) } ?: error("falha ao criar a oferta")
        succeed("descrição de sessão recusada") { rtc.setLocalOffer(sdp, it) }
        return sdp
    }

    override suspend fun applyAnswer(sdp: String) {
        check(!isClosed()) { CLOSED }
        succeed("descrição de sessão recusada") { rtc.setRemoteAnswer(sdp, it) }
        val queued = lock.withLock {
            if (closed) return
            // O servidor diz em cada m-line de áudio qual faixa (papo-audio-N) ele pôs nela; é por aí que o ganho acha o receptor.
            remoteAudio.setAnswer(answerTrackIds(sdp))
            remoteDescriptionSet = true
            queuedCandidates.toList().also { queuedCandidates.clear() }
        }
        queued.forEach { rtc.addRemoteCandidate(it.candidate, it.sdpMid, it.sdpMLineIndex) }
    }

    override fun addRemoteCandidate(candidate: String, sdpMid: String?, sdpMLineIndex: Int?) {
        val index = sdpMLineIndex ?: 0
        val ready = lock.withLock {
            if (closed) return
            if (!remoteDescriptionSet) queuedCandidates.add(QueuedCandidate(candidate, sdpMid, index))
            remoteDescriptionSet
        }
        if (ready) rtc.addRemoteCandidate(candidate, sdpMid, index)
    }

    override fun setMicrophoneEnabled(enabled: Boolean) {
        if (!isClosed()) rtc.setMicrophoneEnabled(enabled)
    }

    override suspend fun startCamera(): Boolean = !isClosed() && call { rtc.startCamera(it) }.ok

    override suspend fun stopCamera() {
        if (!isClosed()) call { rtc.stopCamera(it) }
        _localCamera.value = null
    }

    override fun switchCamera() {
        if (!isClosed()) rtc.switchCamera()
    }

    /**
     * Espera a pessoa iniciar a transmissão no seletor do sistema. Se a espera é cancelada (a chamada acabou, a ação foi
     * desfeita), a ponte é avisada: sem isso o seletor e o socket ficariam esperando até o tempo acabar.
     */
    override suspend fun startScreen(): Boolean {
        if (isClosed()) return false
        return try {
            call { rtc.startScreen(it) }.ok
        } catch (e: CancellationException) {
            rtc.stopScreen(IGNORED)
            throw e
        }
    }

    override suspend fun stopScreen() {
        if (!isClosed()) call { rtc.stopScreen(it) }
        _localScreen.value = null
    }

    override fun selectOutput(id: String) {
        if (!isClosed()) routes.select(id)
    }

    override fun setRemoteAudioGain(trackId: String, gain: Double) {
        lock.withLock { if (!closed) remoteAudio.setGain(trackId, gain) }
    }

    override fun close() {
        lock.withLock {
            if (closed) return
            closed = true
            candidateSink = null
            queuedCandidates.clear()
            // Os receptores morrem com a conexão: nenhum ganho pode tocar neles depois daqui.
            remoteAudio.clear()
        }
        _connection.value = EngineConnection.Closed
        routes.stop()
        rtc.shutdown()
        _localCamera.value = null
        _localScreen.value = null
        _remoteVideo.value = emptyList()
    }

    private fun isClosed(): Boolean = lock.withLock { closed }

    /** Espera o fim de um pedido à ponte; [RtcDone.finished] pode vir de qualquer thread, e depois de o pedido ser cancelado. */
    private suspend fun call(request: (RtcDone) -> Unit): RtcOutcome = suspendCancellableCoroutine { continuation ->
        request(object : RtcDone {
            override fun finished(ok: Boolean, text: String?) {
                if (continuation.isActive) continuation.resume(RtcOutcome(ok, text))
            }
        })
    }

    /** Um pedido que precisa dar certo: devolve o texto do resultado, ou lança com o motivo que a ponte deu. */
    private suspend fun succeed(failure: String, request: (RtcDone) -> Unit): String? {
        val outcome = call(request)
        if (!outcome.ok) throw IllegalStateException(outcome.text ?: failure)
        return outcome.text
    }

    private class RtcOutcome(val ok: Boolean, val text: String?)

    private class QueuedCandidate(val candidate: String, val sdpMid: String?, val sdpMLineIndex: Int)

    private companion object {
        const val CLOSED = "conexão fechada"

        /** O fim de um pedido que ninguém espera mais. */
        val IGNORED = object : RtcDone {
            override fun finished(ok: Boolean, text: String?) = Unit
        }
    }
}
