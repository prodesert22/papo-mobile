package chat.papo.mobile.platform

import chat.papo.mobile.AppGraph
import chat.papo.mobile.PlatformDeps
import chat.papo.mobile.core.AppDispatchers
import chat.papo.mobile.core.BuildInfo
import chat.papo.mobile.core.DateTimeFormats
import chat.papo.mobile.media.VoiceClipPlayerFactory
import io.ktor.client.engine.darwin.Darwin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask

/**
 * Monta o grafo do app com as implementações iOS, como `createAndroidGraph` no Android. O app em Swift chama uma vez, na
 * abertura, e guarda o grafo pela vida do processo.
 *
 * Ficam fora (null em [PlatformDeps], e a parte comum esconde o recurso): push e o serviço em segundo plano (um app de
 * sideload não tem APNs), a apresentação da chamada fora do app, a instalação de atualização pelo app (proibida pela Apple;
 * só o aviso fica) e o idioma escolhido no app (no iOS ele fica nos Ajustes do sistema).
 */
object IosPlatform {
    fun createGraph(
        aesGcm: AesGcm,
        vault: KeyVault,
        versionName: String,
        versionCode: Long,
        debuggable: Boolean,
        /** O JSON das licenças de terceiros que o build copiou para o pacote do app; null se não estiver lá. */
        libraryDefinitions: () -> String?,
        /** Uma saída de áudio nova (AVPlayer) para cada motor do player de áudio. */
        audioOutputs: () -> PlayerOutput,
        opusDecoder: OpusDecoder,
        /** A rede atual, que o Swift atualiza pelo `NWPathMonitor`. */
        network: IosNetworkMonitor,
        microphone: MicrophoneBridge,
        voiceClipPlayers: VoiceClipPlayerFactory,
        notifications: LocalNotifications,
        rtc: () -> RtcBridge,
    ): AppGraph {
        val notifier = IosSystemNotifier(notifications)
        // Datas e horas no idioma e no relógio (12 ou 24 h) do aparelho, em vez do formato fixo do código comum.
        DateTimeFormats.formatter = IosDateTimeFormatter
        SnapshotNotifications.start()
        IosEmojiCatalog.preload()
        val crypto = IosCrypto(aesGcm)
        val prefs = IosPrefs()
        return AppGraph(
            PlatformDeps(
                crypto = crypto,
                keyStore = IosMasterKeyStore(vault, crypto),
                prefs = prefs,
                databases = IosDatabaseFactory(),
                httpEngine = Darwin.create(),
                dispatchers = AppDispatchers(
                    main = Dispatchers.Main.immediate,
                    io = Dispatchers.IO,
                    default = Dispatchers.Default,
                    background = Dispatchers.Default.limitedParallelism(2),
                ),
                mediaDirectory = mediaDirectory(),
                build = BuildInfo(versionName = versionName, versionCode = versionCode, debuggable = debuggable),
                libraryDefinitions = libraryDefinitions,
                audio = IosAudioEngineFactory(audioOutputs, opusDecoder),
                network = network,
                notifier = notifier,
                voice = IosVoiceEngineFactory(rtc),
                notificationPermission = notifier,
                voiceRecorder = IosVoiceRecorder(microphone),
                voiceClipPlayers = voiceClipPlayers,
            ),
        )
    }

    /** O cache de mídia em `Caches/media`: o sistema pode apagá-lo, e o [chat.papo.mobile.media.MediaCache] só grava nele cifrado. */
    private fun mediaDirectory(): String {
        val caches = NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, true).first() as String
        return "$caches/media"
    }
}
