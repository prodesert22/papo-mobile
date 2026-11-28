package chat.papo.mobile.platform

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import chat.papo.mobile.voice.AudioOutput
import chat.papo.mobile.voice.EngineConnection
import chat.papo.mobile.voice.IceServer
import chat.papo.mobile.voice.LocalCandidate
import chat.papo.mobile.voice.MediaPermission
import chat.papo.mobile.voice.VideoTrackHandle
import chat.papo.mobile.voice.VoiceEngine
import chat.papo.mobile.voice.VoiceEngineFactory
import chat.papo.mobile.voice.VoiceSlots
import chat.papo.mobile.voice.answerTrackIds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpParameters
import org.webrtc.RtpReceiver
import org.webrtc.RtpSender
import org.webrtc.RtpTransceiver
import org.webrtc.ScreenCapturerAndroid
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoCapturer
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Recursos do libwebrtc que vivem enquanto o processo existir. */
object WebRtcRuntime {
    val egl: EglBase by lazy { EglBase.create() }

    @Volatile
    private var initialized = false

    fun initialize(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(context.applicationContext).createInitializationOptions(),
            )
            initialized = true
        }
    }
}

class WebRtcVoiceEngineFactory(private val context: Context, private val requests: ActivityRequests) : VoiceEngineFactory {
    override fun create(): VoiceEngine = WebRtcVoiceEngine(context.applicationContext, requests)
}

class WebRtcVoiceEngine(private val context: Context, private val requests: ActivityRequests) : VoiceEngine {
    private val _connection = MutableStateFlow(EngineConnection.New)
    override val connection: StateFlow<EngineConnection> = _connection

    private val _remoteVideo = MutableStateFlow<List<VideoTrackHandle?>>(emptyList())
    override val remoteVideo: StateFlow<List<VideoTrackHandle?>> = _remoteVideo

    private val _localCamera = MutableStateFlow<VideoTrackHandle?>(null)
    override val localCamera: StateFlow<VideoTrackHandle?> = _localCamera

    private val _localScreen = MutableStateFlow<VideoTrackHandle?>(null)
    override val localScreen: StateFlow<VideoTrackHandle?> = _localScreen

    // Dono dos ouvintes de saída de áudio: começam em startAudioSession e saem em stopAudioSession.
    private val audioOutputs = AndroidAudioOutputs(context)
    override val outputs: StateFlow<List<AudioOutput>> get() = audioOutputs.outputs
    override val currentOutput: StateFlow<AudioOutput?> get() = audioOutputs.current

    private val audioManager = context.getSystemService(AudioManager::class.java)
    private var previousAudioMode = AudioManager.MODE_NORMAL
    private var focusRequest: AudioFocusRequest? = null

    private var factory: PeerConnectionFactory? = null
    private var audioDevice: JavaAudioDeviceModule? = null
    // Lida também pela thread do diagnóstico ([CallStatsLog]).
    @Volatile
    private var pc: PeerConnection? = null
    private var audioSource: AudioSource? = null
    private var micTrack: AudioTrack? = null

    /**
     * A faixa que sai pelo transmissor do microfone enquanto o som do aparelho é misturado: a mesma gravação, mas de uma
     * fonte sem supressão de ruído nem controle automático de ganho, que tratariam música e jogo como ruído e fariam o
     * volume oscilar. O cancelamento de eco continua (o alto-falante ainda toca a chamada).
     */
    private var mixSource: AudioSource? = null
    private var mixTrack: AudioTrack? = null
    private var micSender: RtpSender? = null

    /** O que a pessoa quer do microfone ([setMicrophoneEnabled]); com o som do aparelho a faixa segue ligada mesmo sem a voz. */
    private var voiceWanted = false
    private val mixer = DeviceAudioMixer(context)

    private var cameraCapturer: CameraVideoCapturer? = null
    private var cameraHelper: SurfaceTextureHelper? = null
    private var cameraSource: VideoSource? = null
    private var cameraTrack: VideoTrack? = null
    private var frontCamera = true

    private var screenCapturer: VideoCapturer? = null
    private var screenHelper: SurfaceTextureHelper? = null
    private var screenSource: VideoSource? = null
    private var screenTrack: VideoTrack? = null

    /**
     * A m-line de vídeo que câmera e tela dividem (veja [VoiceEngine.startCamera]), criada na primeira publicação e
     * reaproveitada pela vida da conexão; [videoOwner] diz qual das duas sai por ela agora.
     */
    private var videoTransceiver: RtpTransceiver? = null
    private var videoOwner: VideoOwner? = null

    /** Quantas vezes a estimativa de banda foi semeada de novo ([reseedBandwidth]). */
    private var reseeds = 0

    private var serviceTypes = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
    private var remoteDescriptionSet = false
    private val queuedCandidates = ArrayList<IceCandidate>()
    private val remoteAudio = RemoteAudio()
    private val _headsetButton = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val headsetButton: Flow<Unit> = _headsetButton
    private val headset = HeadsetButtons(context) { _headsetButton.tryEmit(Unit) }
    private val statsLog = CallStatsLog { pc }
    private var closed = false

    override suspend fun ensurePermission(permission: MediaPermission): Boolean {
        val name = when (permission) {
            MediaPermission.Microphone -> Manifest.permission.RECORD_AUDIO
            MediaPermission.Camera -> Manifest.permission.CAMERA
        }
        val wanted = buildList {
            add(name)
            // A notificação da chamada é o caminho para desligar com o app fora da tela.
            if (permission == MediaPermission.Microphone && Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        return requests.request(wanted)[name] == true
    }

    override suspend fun open(iceServers: List<IceServer>, slots: VoiceSlots, onCandidate: (LocalCandidate) -> Unit) {
        withContext(Dispatchers.Default) {
            WebRtcRuntime.initialize(context)
            CallService.ensure(context, serviceTypes)
            startAudioSession()
            headset.start()

            val adm = JavaAudioDeviceModule.builder(context)
                .setUseHardwareAcousticEchoCanceler(true)
                .setUseHardwareNoiseSuppressor(true)
                // A gravação na mesma taxa da captura do som do aparelho, para a soma ser amostra a amostra.
                .setInputSampleRate(DeviceAudioMixer.SAMPLE_RATE)
                .setAudioBufferCallback(mixer)
                .createAudioDeviceModule()
            audioDevice = adm
            val egl = WebRtcRuntime.egl.eglBaseContext
            val created = PeerConnectionFactory.builder()
                .setAudioDeviceModule(adm)
                .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl, true, true))
                .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl))
                .createPeerConnectionFactory()
            factory = created

            val config = PeerConnection.RTCConfiguration(
                iceServers.map { server ->
                    PeerConnection.IceServer.builder(server.urls)
                        .setUsername(server.username.orEmpty())
                        .setPassword(server.credential.orEmpty())
                        .createIceServer()
                },
            ).apply {
                sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
                bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
                continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            }
            val connection = created.createPeerConnection(config, Observer(onCandidate))
                ?: error("não foi possível criar a conexão WebRTC")
            pc = connection
            statsLog.start()
            // O libwebrtc começa estimando ~300 kbps e sobe aos poucos: a câmera saía em 270x480 e levava uns 20 s para
            // chegar a 720p (visto num Galaxy S23). Começar mais alto encurta isso; o servidor manda o retorno de
            // congestionamento (TWCC), então numa rede que não aguenta a estimativa cai logo.
            connection.setBitrate(MIN_BITRATE_BPS, START_BITRATE_BPS, null)

            // A ordem das m-lines é o contrato com o SFU: vídeo, microfones, áudio de transmissões.
            val recvOnly = RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY)
            val video = List(slots.video) { connection.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO, recvOnly) }
            val audio = List(slots.audio + slots.screenAudio) {
                connection.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO, recvOnly)
            }
            _remoteVideo.value = video.map { transceiver -> (transceiver.receiver.track() as? VideoTrack)?.let(::VideoTrackHandle) }
            synchronized(remoteAudio) { remoteAudio.transceivers = audio }

            // O microfone ocupa a primeira m-line de áudio (vira sendrecv), como no cliente web.
            val constraints = MediaConstraints().apply {
                mandatory.add(MediaConstraints.KeyValuePair("googEchoCancellation", "true"))
                mandatory.add(MediaConstraints.KeyValuePair("googNoiseSuppression", "true"))
                mandatory.add(MediaConstraints.KeyValuePair("googAutoGainControl", "true"))
            }
            val source = created.createAudioSource(constraints)
            val track = created.createAudioTrack("papo-mic", source).apply { setEnabled(false) }
            audioSource = source
            micTrack = track
            val mixConstraints = MediaConstraints().apply {
                mandatory.add(MediaConstraints.KeyValuePair("googEchoCancellation", "true"))
                mandatory.add(MediaConstraints.KeyValuePair("googNoiseSuppression", "false"))
                mandatory.add(MediaConstraints.KeyValuePair("googAutoGainControl", "false"))
                mandatory.add(MediaConstraints.KeyValuePair("googHighpassFilter", "false"))
            }
            val mix = created.createAudioSource(mixConstraints)
            mixSource = mix
            mixTrack = created.createAudioTrack("papo-mic-mix", mix).apply { setEnabled(false) }
            audio.first().apply {
                direction = RtpTransceiver.RtpTransceiverDirection.SEND_RECV
                sender.setTrack(track, false)
                sender.streams = listOf("papo-mic")
                micSender = sender
            }
        }
    }

    override suspend fun createOffer(): String {
        val connection = pc ?: error("conexão fechada")
        val offer = awaitSdp { connection.createOffer(it, MediaConstraints()) }
        awaitSet { connection.setLocalDescription(it, offer) }
        return offer.description
    }

    override suspend fun applyAnswer(sdp: String) {
        val connection = pc ?: error("conexão fechada")
        awaitSet { connection.setRemoteDescription(it, SessionDescription(SessionDescription.Type.ANSWER, sdp)) }
        // O servidor diz em cada m-line de áudio qual faixa (papo-audio-N) ele pôs nela; é por aí que o ganho acha o receptor.
        synchronized(remoteAudio) {
            remoteAudio.trackIdsByMid = answerTrackIds(sdp)
            remoteAudio.applyAll()
        }
        val queued = synchronized(queuedCandidates) {
            remoteDescriptionSet = true
            queuedCandidates.toList().also { queuedCandidates.clear() }
        }
        queued.forEach { connection.addIceCandidate(it) }
    }

    override fun addRemoteCandidate(candidate: String, sdpMid: String?, sdpMLineIndex: Int?) {
        val ice = IceCandidate(sdpMid, sdpMLineIndex ?: 0, candidate)
        val ready = synchronized(queuedCandidates) {
            if (!remoteDescriptionSet) queuedCandidates.add(ice)
            remoteDescriptionSet
        }
        if (ready) pc?.addIceCandidate(ice)
    }

    override fun setMicrophoneEnabled(enabled: Boolean) {
        synchronized(mixer) {
            voiceWanted = enabled
            applyAudioSend()
        }
    }

    override suspend fun setDeviceAudio(enabled: Boolean): Boolean = withContext(Dispatchers.Default) {
        synchronized(mixer) {
            if (!enabled) {
                mixer.stop()
                applyAudioSend()
                return@withContext true
            }
            // A captura usa a autorização da transmissão de tela: sem tela no ar, não há o que captar.
            val projection = (screenCapturer as? ScreenCapturerAndroid)?.mediaProjection ?: return@withContext false
            val started = mixer.start(projection)
            applyAudioSend()
            started
        }
    }

    /**
     * Põe no transmissor do microfone a faixa certa: a de mistura enquanto o som do aparelho é captado, a do microfone no
     * resto. A faixa enviada fica ligada se a voz foi pedida ou se o som do aparelho sai; a voz, sem pedido, é zerada pelo
     * [mixer] antes da soma. Chamado com o lock do [mixer].
     */
    private fun applyAudioSend() {
        val mixing = mixer.active
        mixer.voiceEnabled = voiceWanted
        val sending = (if (mixing) mixTrack else micTrack) ?: return
        val idle = if (mixing) micTrack else mixTrack
        idle?.setEnabled(false)
        sending.setEnabled(voiceWanted || mixing)
        micSender?.let { if (it.track() !== sending) it.setTrack(sending, false) }
    }

    override suspend fun startCamera(): Boolean = withContext(Dispatchers.Default) {
        val connection = pc ?: return@withContext false
        val created = factory ?: return@withContext false
        try {
            if (!promoteService(ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)) return@withContext false
            val enumerator = Camera2Enumerator(context)
            val name = enumerator.deviceNames.firstOrNull { enumerator.isFrontFacing(it) == frontCamera }
                ?: enumerator.deviceNames.firstOrNull()
                ?: return@withContext false
            frontCamera = enumerator.isFrontFacing(name)
            // Câmera tomada por outro app ou que falhou: o controlador vê a faixa sumir e desfaz a publicação.
            val capturer = enumerator.createCapturer(
                name,
                object : CameraVideoCapturer.CameraEventsHandler {
                    override fun onCameraError(errorDescription: String?) {
                        _localCamera.value = null
                    }

                    override fun onCameraDisconnected() {
                        _localCamera.value = null
                    }

                    override fun onCameraFreezed(errorDescription: String?) = Unit
                    override fun onCameraOpening(cameraName: String?) = Unit
                    override fun onFirstFrameAvailable() = Unit
                    override fun onCameraClosed() = Unit
                },
            )
            val helper = SurfaceTextureHelper.create("papo-camera", WebRtcRuntime.egl.eglBaseContext)
            val source = created.createVideoSource(false)
            capturer.initialize(helper, context, source.capturerObserver)
            capturer.startCapture(1280, 720, 30)
            val track = created.createVideoTrack("papo-camera", source)
            cameraCapturer = capturer
            cameraHelper = helper
            cameraSource = source
            cameraTrack = track
            publish(connection, VideoOwner.Camera, track, maxBitrate = 1_800_000, maxFps = 30)
            _localCamera.value = VideoTrackHandle(track, mirrored = frontCamera)
            true
        } catch (e: Exception) {
            releaseCamera()
            false
        }
    }

    override suspend fun stopCamera() = withContext(Dispatchers.Default) {
        unpublish(VideoOwner.Camera)
        releaseCamera()
    }

    override fun switchCamera() {
        cameraCapturer?.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
            override fun onCameraSwitchDone(isFront: Boolean) {
                frontCamera = isFront
                cameraTrack?.let { _localCamera.value = VideoTrackHandle(it, mirrored = isFront) }
            }

            override fun onCameraSwitchError(error: String?) = Unit
        })
    }

    override suspend fun startScreen(): Boolean {
        val connection = pc ?: return false
        val created = factory ?: return false
        val manager = context.getSystemService(MediaProjectionManager::class.java)
        val result = requests.startForResult(manager.createScreenCaptureIntent()) ?: return false
        val data: Intent = result.data?.takeIf { result.resultCode == android.app.Activity.RESULT_OK } ?: return false
        return withContext(Dispatchers.Default) {
            try {
                // O sistema exige o serviço com o tipo de captura de tela ANTES de abrir a projeção.
                if (!promoteService(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)) return@withContext false
                val capturer = ScreenCapturerAndroid(
                    data,
                    object : MediaProjection.Callback() {
                        override fun onStop() {
                            // O usuário encerrou a captura pelo sistema; a faixa para de produzir quadros.
                            _localScreen.value = null
                        }
                    },
                )
                val helper = SurfaceTextureHelper.create("papo-screen", WebRtcRuntime.egl.eglBaseContext)
                // Screencast: começa na resolução cheia (conteúdo de câmera começa minúsculo e leva dezenas de segundos para
                // subir). A preferência de degradação, em [publish], é que evita a imagem aos trancos.
                val source = created.createVideoSource(true)
                capturer.initialize(helper, context, source.capturerObserver)
                val metrics = context.resources.displayMetrics
                val scale = 1280f / maxOf(metrics.widthPixels, metrics.heightPixels).coerceAtLeast(1280)
                val width = (metrics.widthPixels * scale).toInt()
                val height = (metrics.heightPixels * scale).toInt()
                // A tela virtual entrega um quadro a cada atualização do display (até 120 Hz): corta na fonte, com
                // intervalos regulares, em vez de converter todos e deixar o codificador descartar os que sobram.
                source.adaptOutputFormat(width, height, SCREEN_FPS)
                capturer.startCapture(width, height, SCREEN_FPS)
                val track = created.createVideoTrack("papo-screen", source)
                screenCapturer = capturer
                screenHelper = helper
                screenSource = source
                screenTrack = track
                publish(connection, VideoOwner.Screen, track, maxBitrate = 2_500_000, maxFps = SCREEN_FPS)
                _localScreen.value = VideoTrackHandle(track)
                true
            } catch (e: Exception) {
                releaseScreen()
                false
            }
        }
    }

    override suspend fun stopScreen() = withContext(Dispatchers.Default) {
        unpublish(VideoOwner.Screen)
        releaseScreen()
        serviceTypes = serviceTypes and ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION.inv()
        CallService.ensure(context, serviceTypes)
        Unit
    }

    override fun selectOutput(id: String) = audioOutputs.select(id)

    override fun setRemoteAudioGain(trackId: String, gain: Double) {
        synchronized(remoteAudio) { remoteAudio.setGain(trackId, gain) }
    }

    override fun close() {
        if (closed) return
        closed = true
        _connection.value = EngineConnection.Closed
        headset.stop()
        statsLog.stop()
        releaseCamera()
        releaseScreen()
        // Os receptores morrem com a conexão: nenhum ganho pode tocar neles depois daqui.
        synchronized(remoteAudio) { remoteAudio.clear() }
        runCatching { pc?.dispose() }
        pc = null
        micSender = null
        // Os transmissores não são donos das faixas de áudio (setTrack sem posse): elas saem depois da conexão.
        runCatching { micTrack?.dispose() }
        runCatching { mixTrack?.dispose() }
        micTrack = null
        mixTrack = null
        runCatching { audioSource?.dispose() }
        runCatching { mixSource?.dispose() }
        runCatching { factory?.dispose() }
        runCatching { audioDevice?.release() }
        factory = null
        _remoteVideo.value = emptyList()
        stopAudioSession()
        CallService.stop(context)
    }

    /**
     * Põe [track] de [owner] na m-line de vídeo: cria na primeira vez; depois só troca a faixa (no lugar da outra fonte, se
     * ela estiver no ar) e volta a enviar. O SSRC e a linha do tempo RTP seguem os mesmos, e a troca de resolução gera um
     * quadro-chave sozinha.
     */
    private fun publish(connection: PeerConnection, owner: VideoOwner, track: VideoTrack, maxBitrate: Int, maxFps: Int) {
        val transceiver = videoTransceiver?.also {
            it.sender.setTrack(track, false)
            it.direction = RtpTransceiver.RtpTransceiverDirection.SEND_ONLY
        } ?: connection.addTransceiver(
            track,
            RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_ONLY, listOf(VIDEO_STREAM_ID)),
        ).also { videoTransceiver = it }
        videoOwner = owner
        val parameters = transceiver.sender.parameters
        parameters.encodings.firstOrNull()?.let {
            it.maxBitrateBps = maxBitrate
            it.maxFramerate = maxFps
        }
        parameters.degradationPreference = when (owner) {
            // Rosto em movimento: com pouca banda vale perder um pouco de cada (o padrão do libwebrtc).
            VideoOwner.Camera -> RtpParameters.DegradationPreference.BALANCED
            // A tela de um celular transmitida é quase sempre movimento (rolagem, vídeo, jogo). Num screencast o libwebrtc
            // trata BALANCED como MAINTAIN_RESOLUTION e só se adapta derrubando quadros por segundo: era a imagem aos
            // trancos. Aqui ele mantém os quadros e, se faltar banda ou processamento, reduz a resolução.
            VideoOwner.Screen -> RtpParameters.DegradationPreference.MAINTAIN_FRAMERATE
        }
        transceiver.sender.parameters = parameters
        reseedBandwidth(connection)
    }

    /**
     * Recomeça a estimativa de banda de envio no valor inicial quando um vídeo passa a sair. Enquanto a chamada só leva
     * áudio, o libwebrtc encolhe a estimativa até perto do que o áudio usa (~600 kbps num teste entre emuladores) e não
     * sonda de novo quando o vídeo chega: a tela começava abaixo de 1 Mbps, com segundos de fila de envio. O libwebrtc só
     * reinicia a estimativa (e sonda a partir dela) quando o valor inicial muda, por isso ele alterna em 1 bps a cada vez.
     */
    private fun reseedBandwidth(connection: PeerConnection) {
        reseeds++
        connection.setBitrate(MIN_BITRATE_BPS, START_BITRATE_BPS + reseeds % 2, null)
    }

    /** Para de enviar vídeo se quem sai pela m-line é [owner]; se a outra fonte já tomou o lugar, não mexe. */
    private fun unpublish(owner: VideoOwner) {
        val transceiver = videoTransceiver ?: return
        if (videoOwner != owner) return
        videoOwner = null
        runCatching {
            transceiver.sender.setTrack(null, false)
            transceiver.direction = RtpTransceiver.RtpTransceiverDirection.INACTIVE
        }
    }

    private suspend fun promoteService(type: Int): Boolean {
        serviceTypes = serviceTypes or type
        return CallService.ensure(context, serviceTypes)
    }

    private fun releaseCamera() {
        _localCamera.value = null
        runCatching { cameraCapturer?.stopCapture() }
        runCatching { cameraCapturer?.dispose() }
        runCatching { cameraTrack?.dispose() }
        runCatching { cameraSource?.dispose() }
        runCatching { cameraHelper?.dispose() }
        cameraCapturer = null
        cameraTrack = null
        cameraSource = null
        cameraHelper = null
    }

    private fun releaseScreen() {
        _localScreen.value = null
        // O som do aparelho depende da projeção da tela: para antes dela.
        synchronized(mixer) {
            mixer.stop()
            applyAudioSend()
        }
        runCatching { screenCapturer?.stopCapture() }
        runCatching { screenCapturer?.dispose() }
        runCatching { screenTrack?.dispose() }
        runCatching { screenSource?.dispose() }
        runCatching { screenHelper?.dispose() }
        screenCapturer = null
        screenTrack = null
        screenSource = null
        screenHelper = null
    }

    private fun startAudioSession() {
        previousAudioMode = audioManager.mode
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .build()
        focusRequest = request
        audioManager.requestAudioFocus(request)
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        audioOutputs.start()
    }

    private fun stopAudioSession() {
        runCatching { audioOutputs.stop() }
        runCatching {
            audioManager.mode = previousAudioMode
            focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        }
    }

    private suspend fun awaitSdp(block: (SdpObserver) -> Unit): SessionDescription = suspendCancellableCoroutine { continuation ->
        block(object : SdpObserver {
            override fun onCreateSuccess(description: SessionDescription) {
                if (continuation.isActive) continuation.resume(description)
            }

            override fun onCreateFailure(error: String?) {
                if (continuation.isActive) continuation.resumeWithException(IllegalStateException(error ?: "falha ao criar a oferta"))
            }

            override fun onSetSuccess() = Unit
            override fun onSetFailure(error: String?) = Unit
        })
    }

    private suspend fun awaitSet(block: (SdpObserver) -> Unit): Unit = suspendCancellableCoroutine { continuation ->
        block(object : SdpObserver {
            override fun onSetSuccess() {
                if (continuation.isActive) continuation.resume(Unit)
            }

            override fun onSetFailure(error: String?) {
                if (continuation.isActive) continuation.resumeWithException(IllegalStateException(error ?: "descrição de sessão recusada"))
            }

            override fun onCreateSuccess(description: SessionDescription?) = Unit
            override fun onCreateFailure(error: String?) = Unit
        })
    }

    private inner class Observer(private val onCandidate: (LocalCandidate) -> Unit) : PeerConnection.Observer {
        override fun onIceCandidate(candidate: IceCandidate) {
            onCandidate(LocalCandidate(candidate.sdp, candidate.sdpMid, candidate.sdpMLineIndex))
        }

        override fun onConnectionChange(state: PeerConnection.PeerConnectionState) {
            if (closed) return
            _connection.value = when (state) {
                PeerConnection.PeerConnectionState.NEW -> EngineConnection.New
                PeerConnection.PeerConnectionState.CONNECTING -> EngineConnection.Connecting
                PeerConnection.PeerConnectionState.CONNECTED -> EngineConnection.Connected
                PeerConnection.PeerConnectionState.DISCONNECTED -> EngineConnection.Disconnected
                PeerConnection.PeerConnectionState.FAILED -> EngineConnection.Failed
                PeerConnection.PeerConnectionState.CLOSED -> EngineConnection.Closed
            }
        }

        override fun onSignalingChange(state: PeerConnection.SignalingState?) = Unit
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) = Unit
        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) = Unit
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) = Unit
        override fun onAddStream(stream: MediaStream?) = Unit
        override fun onRemoveStream(stream: MediaStream?) = Unit
        override fun onDataChannel(channel: DataChannel?) = Unit
        override fun onRenegotiationNeeded() = Unit
        override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) = Unit
    }
}

/** Piso e início da estimativa de banda de envio (o teto fica com o libwebrtc e os limites de cada faixa). */
private const val MIN_BITRATE_BPS = 150_000
private const val START_BITRATE_BPS = 1_200_000

/** Quadros por segundo da tela transmitida: o mesmo da câmera, para a rolagem e os vídeos não saírem aos trancos. */
private const val SCREEN_FPS = 30

/** O stream da m-line de vídeo, que câmera e tela dividem. */
private const val VIDEO_STREAM_ID = "papo-video"

/** Quem sai pela m-line de vídeo. */
private enum class VideoOwner { Camera, Screen }
