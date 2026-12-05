package chat.papo.mobile.platform

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.res.Resources
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.camera_capture_notice
import org.jetbrains.compose.resources.getString
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.annotation.RawRes
import androidx.core.content.pm.PackageInfoCompat
import chat.papo.mobile.AppGraph
import chat.papo.mobile.PlatformDeps
import chat.papo.mobile.core.AppDispatchers
import chat.papo.mobile.core.BuildInfo
import chat.papo.mobile.core.DateTimeFormats
import chat.papo.mobile.security.LockState
import chat.papo.mobile.security.NotificationPrivacy
import io.ktor.client.engine.okhttp.OkHttp
import android.os.Process
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.Executors

/**
 * Duas threads com prioridade de segundo plano (o escalonador dá preferência à tela).
 * Vivem o processo inteiro, como os dispatchers do kotlinx; por isso são daemon.
 */
private val backgroundDispatcher by lazy {
    Executors.newFixedThreadPool(2) { task ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            task.run()
        }, "papo-background").apply { isDaemon = true }
    }.asCoroutineDispatcher()
}

/**
 * Monta o grafo do app com as implementações Android. [notificationIcon] é o ícone de uma cor das notificações, que mora
 * nos recursos do aplicativo, e [pushColor] a cor delas no push (a que o manifesto dá ao Android); [libraryDefinitionsRes] é o
 * JSON das licenças de terceiros que o plugin gera. [pushTokens] é
 * o mesmo objeto a que o serviço do FCM entrega as trocas de token. [callPresentation] é a janela flutuante e a notificação da
 * chamada, a que a `MainActivity` se liga.
 */
fun createAndroidGraph(
    context: Context,
    activities: ActivityHolder,
    @DrawableRes notificationIcon: Int,
    @ColorRes pushColor: Int,
    @RawRes libraryDefinitionsRes: Int,
    pushTokens: AndroidPushTokens,
    callPresentation: AndroidCallPresentation,
    klipyApiKey: String = "",
): AppGraph {
    val app = context.applicationContext
    val crypto = JcaCrypto()
    val requests = ActivityRequests(app, activities)
    val prefs = AndroidPrefs(app)
    val notificationPrivacy = NotificationPrivacy(prefs)
    // O idioma escolhido nas configurações vale já, antes de qualquer texto, data ou nome de canal ser montado.
    val language = AndroidAppLanguage(prefs, activities)
    language.apply()
    val notifier = AndroidSystemNotifier(app, notificationIcon, pushColor) { notificationPrivacy.content.value }
    // Datas e horas no idioma do app e no relógio (12 ou 24 h) do aparelho, em vez do formato fixo do código comum.
    DateTimeFormats.formatter = AndroidDateTimeFormatter(app)
    // O app ainda não criou nenhum WebView: o que um processo encerrado com o player do YouTube aberto deixou sai agora.
    YouTubeWebData.sweepLeftovers(app)
    val graph = AppGraph(
        PlatformDeps(
            crypto = crypto,
            keyStore = AndroidMasterKeyStore(app, crypto, activities),
            prefs = prefs,
            databases = AndroidDatabaseFactory(app),
            httpEngine = OkHttp.create(),
            dispatchers = AppDispatchers(Dispatchers.Main.immediate, Dispatchers.IO, Dispatchers.Default, backgroundDispatcher),
            mediaDirectory = java.io.File(app.cacheDir, "media").absolutePath,
            voice = WebRtcVoiceEngineFactory(app, requests),
            callPresentation = callPresentation,
            videoPosters = AndroidVideoPosterExtractor(),
            build = buildInfo(app, klipyApiKey),
            webPlayerData = YouTubeWebData,
            audio = androidAudioEngineFactory(app),
            notifier = notifier,
            notificationPermission = AndroidNotificationPermission(app, requests),
            language = language,
            pushTokens = pushTokens,
            notificationPrivacy = notificationPrivacy,
            libraryDefinitions = { readRawText(app, libraryDefinitionsRes) },
            installedNotes = { readAssetText(app, INSTALLED_NOTES_ASSET) },
            voiceRecorder = AndroidVoiceRecorder(app, requests, activities),
            voiceClipPlayers = androidVoiceClipPlayerFactory(app),
            realtimeLog = LogcatDiagnosticLog(REALTIME_LOG_TAG),
            background = AndroidBackgroundService(app, notificationIcon),
            batteryExemption = AndroidBatteryExemption(app, activities),
            notificationCacheStore = AndroidNotificationCacheStore(app),
            avatarShrinker = AndroidAvatarShrinker(),
            updateInstaller = AndroidUpdateInstaller(app, prefs, activities),
            network = AndroidNetworkMonitor(app),
        ),
    )
    // O que ficou para outros aplicativos lerem (Compartilhar) e a foto que a câmera ainda escrevia não sobrevivem ao bloqueio
    // nem ao apagamento dos dados locais.
    graph.scope.launch {
        graph.lock.state.collect {
            if (it !is LockState.Unlocked) {
                SharedMedia.store.clear()
                PhotoCapture.store.cancel()
            }
        }
    }
    // As miniaturas das notificações vivem só na memória e só se servem com o app desbloqueado (ou sem bloqueio): ao bloquear, o
    // depósito fecha e esquece tudo, e as notificações montadas com o app bloqueado (o serviço do segundo plano mantém a sessão)
    // saem só com o texto.
    graph.scope.launch {
        combine(graph.lock.state, graph.lock.lockEnabled) { state, lockEnabled -> !lockEnabled || state is LockState.Unlocked }
            .distinctUntilChanged()
            .collect(NotificationImages::setServing)
    }
    // A câmera do sistema tira o app da frente; enquanto a foto que ele pediu não volta, o bloqueio automático espera (com teto)
    // e um serviço curto em primeiro plano impede o sistema de matar o processo, que levaria a foto junto.
    PhotoCaptureService.smallIcon = notificationIcon
    graph.scope.launch { PhotoCaptureService.text = getString(Res.string.camera_capture_notice) }
    graph.scope.launch {
        PhotoCapture.store.inFlight.collect { inFlight ->
            if (inFlight) {
                graph.lock.holdForCapture()
                PhotoCaptureService.start(app)
            } else {
                graph.lock.releaseCapture()
                PhotoCaptureService.stop(app)
            }
        }
    }
    // O Android mostra os pushes sozinho, no canal que o manifesto aponta: ele precisa existir antes da primeira mensagem.
    if (pushTokens.available) graph.scope.launch { notifier.ensurePushChannel() }
    // O processo acabou de nascer, sem sessão: com o bloqueio ligado, os botões que ficaram nas notificações de antes (de um
    // processo que o sistema matou) pelo receptor não teriam como agir, e passam a pedir a digital.
    if (graph.lock.lockEnabled.value) graph.scope.launch { withContext(Dispatchers.Default) { notifier.moveActionsToUnlock() } }
    return graph
}

/** A tag do diagnóstico do tempo real no logcat: `adb shell setprop log.tag.PapoWs DEBUG` o liga. */
private const val REALTIME_LOG_TAG = "PapoWs"

/** O texto do recurso `raw` [id]; null se o recurso não existe ou não pôde ser lido. */
private fun readRawText(app: Context, @RawRes id: Int): String? = try {
    app.resources.openRawResource(id).use { it.readBytes().decodeToString() }
} catch (_: Resources.NotFoundException) {
    null
} catch (_: IOException) {
    null
}

/** As notas da versão instalada, que o `androidApp/build.gradle.kts` (BundleUpdateNotes) copia de `update-notes/`. */
private const val INSTALLED_NOTES_ASSET = "update-notes.json"

/** O texto do asset [name]; null se ele não existe (a versão não tem notas) ou não pôde ser lido. */
private fun readAssetText(app: Context, name: String): String? = try {
    app.assets.open(name).use { it.readBytes().decodeToString() }
} catch (_: IOException) {
    null
}

/** A compilação instalada, lida do pacote; sem o pacote (não acontece no aparelho), uma vazia. */
private fun buildInfo(app: Context, klipyApiKey: String): BuildInfo {
    val info = runCatching { app.packageManager.getPackageInfo(app.packageName, 0) }.getOrNull() ?: return BuildInfo(klipyApiKey = klipyApiKey)
    return BuildInfo(
        versionName = info.versionName.orEmpty(),
        versionCode = PackageInfoCompat.getLongVersionCode(info),
        debuggable = app.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0,
        klipyApiKey = klipyApiKey,
    )
}
