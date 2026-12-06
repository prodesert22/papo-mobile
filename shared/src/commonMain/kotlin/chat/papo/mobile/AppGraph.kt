package chat.papo.mobile

import chat.papo.mobile.chat.KlipyKeyStore
import chat.papo.mobile.chat.DoubleTapSettings
import chat.papo.mobile.core.BuildInfo
import app.cash.sqldelight.db.SqlDriver
import chat.papo.mobile.account.asRows
import chat.papo.mobile.account.ChatBackgroundStore
import chat.papo.mobile.account.AccountManager
import chat.papo.mobile.account.AccountResources
import chat.papo.mobile.account.AccountStore
import chat.papo.mobile.chat.AccountNotificationActions
import chat.papo.mobile.chat.ActionAccounts
import chat.papo.mobile.chat.ActionEnvironment
import chat.papo.mobile.chat.AttachmentLabels
import chat.papo.mobile.chat.AvatarShrinker
import chat.papo.mobile.chat.BackgroundNotifications
import chat.papo.mobile.chat.BackgroundService
import chat.papo.mobile.chat.BackgroundSession
import chat.papo.mobile.chat.BatteryExemption
import chat.papo.mobile.chat.COUNT_MARK
import chat.papo.mobile.chat.CountedLabel
import chat.papo.mobile.chat.ExternalAvatarClient
import chat.papo.mobile.chat.KlipyClient
import chat.papo.mobile.chat.NAME_MARK
import chat.papo.mobile.chat.NotificationAction
import chat.papo.mobile.chat.NotificationAccountIndex
import chat.papo.mobile.chat.NotificationCacheStore
import chat.papo.mobile.chat.NotificationActionRunner
import chat.papo.mobile.chat.NotificationActionSink
import chat.papo.mobile.chat.NotificationOpenRequests
import chat.papo.mobile.chat.NotificationPermission
import chat.papo.mobile.chat.NotificationPermissionPrompt
import chat.papo.mobile.chat.NotificationTexts
import chat.papo.mobile.chat.ShareRequests
import chat.papo.mobile.chat.PermissionSnapshot
import chat.papo.mobile.chat.PushAuthorAvatars
import chat.papo.mobile.chat.PushWithoutSession
import chat.papo.mobile.chat.PushNotification
import chat.papo.mobile.chat.PushSenderAccount
import chat.papo.mobile.chat.PushSenderAccounts
import chat.papo.mobile.chat.PushSenderEnvironment
import chat.papo.mobile.chat.PushSenderResolver
import chat.papo.mobile.chat.SystemNotifications
import chat.papo.mobile.chat.SystemNotifier
import chat.papo.mobile.chat.actionVariant
import chat.papo.mobile.chat.hasOutgoing
import chat.papo.mobile.chat.pausesRealtimeInBackground
import chat.papo.mobile.core.AppDispatchers
import chat.papo.mobile.core.AppLanguage
import chat.papo.mobile.core.DiagnosticLog
import chat.papo.mobile.core.crypto.Crypto
import chat.papo.mobile.core.crypto.KeyRing
import chat.papo.mobile.data.db.DatabaseFactory
import chat.papo.mobile.data.db.account.AccountDb
import chat.papo.mobile.data.db.registry.RegistryDb
import chat.papo.mobile.data.ws.WsState
import chat.papo.mobile.media.AudioAccounts
import chat.papo.mobile.media.AudioEngineFactory
import chat.papo.mobile.media.AudioPlayback
import chat.papo.mobile.media.AutoDownloadSettings
import chat.papo.mobile.media.FixedNetwork
import chat.papo.mobile.media.MediaCache
import chat.papo.mobile.media.NetworkMonitor
import chat.papo.mobile.media.VideoPosterExtractor
import chat.papo.mobile.media.VoiceClipPlayerFactory
import chat.papo.mobile.media.VoiceRecorder
import chat.papo.mobile.media.VoiceRecording
import chat.papo.mobile.push.PushTokens
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.call_connecting
import chat.papo.mobile.resources.call_hangup
import chat.papo.mobile.resources.call_joining
import chat.papo.mobile.resources.call_notice_camera_on
import chat.papo.mobile.resources.call_notice_channel
import chat.papo.mobile.resources.call_notice_mic_off
import chat.papo.mobile.resources.call_notice_mic_on
import chat.papo.mobile.resources.call_notice_mute
import chat.papo.mobile.resources.call_notice_public
import chat.papo.mobile.resources.call_notice_sharing_screen
import chat.papo.mobile.resources.call_notice_title_default
import chat.papo.mobile.resources.call_notice_unmute
import chat.papo.mobile.resources.call_reconnecting
import chat.papo.mobile.resources.notif_reply_failed
import chat.papo.mobile.resources.notif_att_audio
import chat.papo.mobile.resources.notif_att_audios
import chat.papo.mobile.resources.notif_att_embed
import chat.papo.mobile.resources.notif_att_file
import chat.papo.mobile.resources.notif_att_file_named
import chat.papo.mobile.resources.notif_att_files
import chat.papo.mobile.resources.notif_att_gif
import chat.papo.mobile.resources.notif_att_gifs
import chat.papo.mobile.resources.notif_att_mixed
import chat.papo.mobile.resources.notif_att_photo
import chat.papo.mobile.resources.notif_att_photos
import chat.papo.mobile.resources.notif_att_video
import chat.papo.mobile.resources.notif_att_videos
import chat.papo.mobile.resources.notif_att_voice
import chat.papo.mobile.resources.notif_att_voices
import chat.papo.mobile.resources.notif_push_attachment
import chat.papo.mobile.resources.notif_system_attachment
import chat.papo.mobile.resources.notif_system_unknown_user
import chat.papo.mobile.resources.notif_you
import chat.papo.mobile.security.AppLock
import chat.papo.mobile.security.AppPrefs
import chat.papo.mobile.security.AuthPrompt
import chat.papo.mobile.security.LockState
import chat.papo.mobile.security.MasterKeyStore
import chat.papo.mobile.security.NotificationPrivacy
import chat.papo.mobile.security.UnlockedSession
import chat.papo.mobile.security.WebPlayerData
import chat.papo.mobile.update.AppUpdater
import chat.papo.mobile.update.UpdateCheck
import chat.papo.mobile.update.UpdateInstaller
import chat.papo.mobile.update.UpdateNotes
import chat.papo.mobile.ui.theme.AppThemeStore
import chat.papo.mobile.voice.CallManager
import chat.papo.mobile.voice.CallNoticeTexts
import chat.papo.mobile.voice.CallPresentation
import chat.papo.mobile.voice.VoiceEngineFactory
import io.ktor.client.engine.HttpClientEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import org.jetbrains.compose.resources.getString

/** O que cada plataforma precisa fornecer ao código comum. */
class PlatformDeps(
    val crypto: Crypto,
    val keyStore: MasterKeyStore,
    val prefs: AppPrefs,
    val databases: DatabaseFactory,
    val httpEngine: HttpClientEngine,
    val dispatchers: AppDispatchers,
    /** Pasta do cache de mídia (apagável pelo sistema); cada conta usa uma subpasta. */
    val mediaDirectory: String,
    /** Motor de chamadas; null onde a plataforma ainda não tem um. */
    val voice: VoiceEngineFactory? = null,
    /** A janela flutuante e a notificação da chamada; null onde a plataforma não tem, e então a chamada só aparece dentro do app. */
    val callPresentation: CallPresentation? = null,
    /** Tira o quadro da capa dos vídeos; null onde a plataforma ainda não sabe, e então os cartões ficam sem capa. */
    val videoPosters: VideoPosterExtractor? = null,
    /** A compilação instalada: versão mostrada ao usuário, número da versão e se é de desenvolvimento. */
    val build: BuildInfo = BuildInfo(),
    /** Apaga o que o player web do YouTube deixou em claro; null onde a plataforma não tem um. Roda quando a sessão fecha. */
    val webPlayerData: WebPlayerData? = null,
    /** Motor do player de áudio; null onde a plataforma ainda não tem um, e então os áudios aparecem como arquivos. */
    val audio: AudioEngineFactory? = null,
    /** Mostra as notificações do sistema; null onde a plataforma ainda não tem, e então nada notifica fora do app. */
    val notifier: SystemNotifier? = null,
    /** A permissão de notificar, para a interface pedi-la; null junto com [notifier]. */
    val notificationPermission: NotificationPermission? = null,
    /** A escolha do idioma do app; null onde a plataforma não a tem, e então o item não aparece nas configurações. */
    val language: AppLanguage? = null,
    /** O token de push do aparelho; null onde a plataforma não tem push, e então nenhuma conta registra o aparelho. */
    val pushTokens: PushTokens? = null,
    /** O conteúdo que as notificações montadas pelo app mostram; o [notifier] lê o mesmo objeto que a tela de segurança muda. */
    val notificationPrivacy: NotificationPrivacy = NotificationPrivacy(prefs),
    /**
     * O JSON das bibliotecas de terceiros e das suas licenças (o que o plugin do AboutLibraries gerou na compilação); null
     * onde a plataforma não o tem ou não o conseguiu ler. Lê do recurso a cada chamada: bloqueia, por isso o código comum
     * só o chama por [AppGraph.readLibraryDefinitions].
     */
    val libraryDefinitions: () -> String? = { null },
    /**
     * As notas curtas da versão instalada (o arquivo dela em `update-notes/`, que a compilação põe no app); null se ela não tem.
     * Bloqueia, como [libraryDefinitions]: o código comum só o chama por [AppGraph.readInstalledNotes].
     */
    val installedNotes: () -> String? = { null },
    /** O gravador de mensagens de voz; null onde a plataforma não tem um, e então o clipe não oferece gravar. Vale junto com [voiceClipPlayers]. */
    val voiceRecorder: VoiceRecorder? = null,
    /** O player da revisão de uma gravação; null junto com [voiceRecorder]. */
    val voiceClipPlayers: VoiceClipPlayerFactory? = null,
    /** Onde o diagnóstico do tempo real escreve quando alguém o liga; null onde a plataforma não tem um. */
    val realtimeLog: DiagnosticLog? = null,
    /** O serviço em primeiro plano das "Notificações em segundo plano"; null onde a plataforma não tem, e então a opção não existe. Vale com [notifier]. */
    val background: BackgroundService? = null,
    /** A isenção da otimização de bateria, que a tela da opção oferece; null onde a plataforma não tem. */
    val batteryExemption: BatteryExemption? = null,
    /**
     * Onde o índice das contas para as notificações se guarda, cifrado com uma chave que não exige a digital (exceção às regras 7
     * e 8, ver [NotificationAccountIndex]); null onde a plataforma não tem, e então um push com o app bloqueado fica como chegou.
     * Vale junto com [avatarShrinker].
     */
    val notificationCacheStore: NotificationCacheStore? = null,
    /** Reduz o ícone que o índice guarda e as fotos de um push sem sessão; null junto com [notificationCacheStore]. */
    val avatarShrinker: AvatarShrinker? = null,
    /** Instala uma versão nova do app; null onde a plataforma não deixa, e então o aviso de versão nova não aparece. */
    val updateInstaller: UpdateInstaller? = null,
    /** A rede de agora, para o download automático de mídia; onde a plataforma não a acompanha, vale sempre o Wi‑Fi (tudo baixa). */
    val network: NetworkMonitor = FixedNetwork(),
)

/** Os textos da notificação da chamada, de `strings.xml`: o serviço da plataforma não tem texto de interface (regra 10). */
private suspend fun callNoticeTexts() = CallNoticeTexts(
    channelLabel = getString(Res.string.call_notice_channel),
    defaultTitle = getString(Res.string.call_notice_title_default),
    publicText = getString(Res.string.call_notice_public),
    joining = getString(Res.string.call_joining),
    connecting = getString(Res.string.call_connecting),
    reconnecting = getString(Res.string.call_reconnecting),
    micOn = getString(Res.string.call_notice_mic_on),
    micOff = getString(Res.string.call_notice_mic_off),
    cameraOn = getString(Res.string.call_notice_camera_on),
    sharingScreen = getString(Res.string.call_notice_sharing_screen),
    mute = getString(Res.string.call_notice_mute),
    unmute = getString(Res.string.call_notice_unmute),
    hangup = getString(Res.string.call_hangup),
)

/** Os textos que a decisão de notificar escreve sozinha, de `strings.xml`: a plataforma e o push sem sessão não têm texto de interface (regra 10). */
private suspend fun notificationTexts() = NotificationTexts(
    attachment = getString(Res.string.notif_system_attachment),
    unknownUser = getString(Res.string.notif_system_unknown_user),
    you = getString(Res.string.notif_you),
    replyFailed = getString(Res.string.notif_reply_failed),
    labels = AttachmentLabels(
        photo = CountedLabel(getString(Res.string.notif_att_photo), getString(Res.string.notif_att_photos, COUNT_MARK)),
        gif = CountedLabel(getString(Res.string.notif_att_gif), getString(Res.string.notif_att_gifs, COUNT_MARK)),
        video = CountedLabel(getString(Res.string.notif_att_video), getString(Res.string.notif_att_videos, COUNT_MARK)),
        voice = CountedLabel(getString(Res.string.notif_att_voice), getString(Res.string.notif_att_voices, COUNT_MARK)),
        audio = CountedLabel(getString(Res.string.notif_att_audio), getString(Res.string.notif_att_audios, COUNT_MARK)),
        file = CountedLabel(getString(Res.string.notif_att_file), getString(Res.string.notif_att_files, COUNT_MARK)),
        fileNamed = getString(Res.string.notif_att_file_named, NAME_MARK),
        mixed = getString(Res.string.notif_att_mixed, COUNT_MARK),
        embed = getString(Res.string.notif_att_embed),
        unknownContent = getString(Res.string.notif_push_attachment),
    ),
)

private val NotInPip: StateFlow<Boolean> = MutableStateFlow(false)

/** Quanto uma resposta pela notificação espera a conta ler do banco a conversa e as permissões, numa sessão recém-aberta. */
private val ACTION_READY_LIMIT = 5.seconds

/** O registro de push nunca fica suspenso onde a plataforma não tem as notificações em segundo plano. */
private val NeverSuspended: StateFlow<Boolean> = MutableStateFlow(false)

/** Estado do app desbloqueado: registro de contas aberto e uma sessão por conta. */
class AppSession internal constructor(
    val accounts: AccountManager,
    val keys: KeyRing,
    val calls: CallManager,
    private val registry: SqlDriver,
    private val scope: CoroutineScope,
    /** O player de áudio de todas as contas (um áudio por vez); null sem motor na plataforma. */
    val audio: AudioPlayback? = null,
    /** A gravação de mensagens de voz (uma por vez no app); null sem gravador na plataforma. */
    val voiceRecording: VoiceRecording? = null,
    /** Onde o registro é lido e gravado; o padrão serve aos testes. */
    io: CoroutineDispatcher = Dispatchers.Default,
    /** O cliente da KLIPY do app, que recebe a chave da pessoa enquanto esta sessão está aberta; null nos testes. */
    klipy: KlipyClient? = null,
) : UnlockedSession {
    /**
     * O fundo das conversas do app inteiro, no registro cifrado (tabela `app_setting`): vale nas contas que não têm o seu (ver
     * [chat.papo.mobile.account.AccountSession.chatBackground]).
     */
    val chatBackground = ChatBackgroundStore(RegistryDb(registry).settingQueries.asRows(), scope, io)

    /** A chave da KLIPY da própria pessoa, no registro cifrado (ver [KlipyKeyStore]); null sem o cliente. */
    val klipyKey: KlipyKeyStore? = klipy?.let { KlipyKeyStore(RegistryDb(registry).settingQueries.asRows(), it, scope, io) }

    /** Em chamada o app não bloqueia sozinho nem desliga o tempo real. */
    override val busy: StateFlow<Boolean> get() = calls.active

    /**
     * A tela trancou e a sessão fica para o serviço do segundo plano: sai o que só existia para a tela. A chamada acaba (a
     * tela dela não está mais ao alcance), a gravação e o áudio param, e nenhuma conversa conta como "na tela", para as
     * notificações não a darem por vista. As contas, o tempo real e os bancos continuam.
     */
    override suspend fun onLocked() {
        calls.leave()
        voiceRecording?.discard()
        audio?.stop()
        accounts.sessionMap.value.values.forEach { it.chat.setViewing(null) }
        // A chave da KLIPY da pessoa só serve para a tela (o serviço não busca GIFs): sai da memória até o desbloqueio.
        klipyKey?.forget()
    }

    override suspend fun onUnlocked() {
        klipyKey?.reload()
    }

    override suspend fun close() {
        calls.leave()
        // A gravação que ficou na memória não sobrevive à sessão (nem ao bloqueio, que a fecha).
        voiceRecording?.release()
        audio?.release()
        // Um rótulo ou cor escolhido há instantes ainda pode esperar o escritor; falhar aqui não pode deixar o registro aberto.
        try {
            accounts.flushAppearance()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // perde só a última escolha
        }
        // Antes de fechar os bancos: uma mensagem mandada instantes antes do bloqueio ainda espera a gravação, e fechar a cancela.
        accounts.flushOutboxes()
        accounts.close()
        klipyKey?.close()
        scope.cancel()
        registry.close()
    }
}

/** Raiz de dependências do app, criada uma vez por processo. */
class AppGraph(private val platform: PlatformDeps) {
    val scope = CoroutineScope(SupervisorJob() + platform.dispatchers.main)

    val build: BuildInfo get() = platform.build

    val appVersion: String get() = platform.build.versionName

    /** O dispatcher de E/S da plataforma, para as telas (ver [chat.papo.mobile.ui.components.LocalIoDispatcher]). */
    val ioDispatcher: CoroutineDispatcher get() = platform.dispatchers.io

    /** O JSON das bibliotecas de terceiros, lido sob demanda fora da thread principal; o chamador não o guarda depois de usar. */
    suspend fun readLibraryDefinitions(): String? = withContext(platform.dispatchers.io) { platform.libraryDefinitions() }

    /** As notas da versão instalada, lidas do próprio app (sem rede) e fora da thread principal; null se ela não tem. */
    suspend fun readInstalledNotes(): UpdateNotes? =
        withContext(platform.dispatchers.io) { platform.installedNotes()?.let(UpdateNotes::parse) }

    /** A permissão de notificar do sistema; null onde a plataforma não tem notificações. */
    val notificationPermission: NotificationPermission? get() = platform.notificationPermission

    /** O idioma do app, escolhido nas configurações; null onde a plataforma não o tem. */
    val language: AppLanguage? get() = platform.language

    /** O que as notificações do app mostram de uma mensagem; a tela de segurança muda, o notificador lê. */
    val notificationPrivacy: NotificationPrivacy get() = platform.notificationPrivacy

    /** A explicação única que antecede o pedido da permissão; null onde não há permissão a pedir. */
    val notificationPrompt: NotificationPermissionPrompt? =
        platform.notificationPermission?.let { NotificationPermissionPrompt(it, platform.prefs) }

    /** O app está numa janela flutuante (a chamada em picture-in-picture); sempre falso sem [PlatformDeps.callPresentation]. */
    val inPip: StateFlow<Boolean> = platform.callPresentation?.inPip ?: NotInPip

    /** O que tocar numa notificação pede à tela: abrir uma conversa de uma conta. */
    val notificationOpens = NotificationOpenRequests()

    /** O que outros aplicativos compartilham com o Papo, à espera de a pessoa escolher a conversa. */
    val shares = ShareRequests()

    /**
     * O aviso de nova versão: um cliente HTTP próprio para o GitHub, fora das contas. Este grafo é o dono e o fecha em [close].
     * Não depende da sessão: a consulta roda também com o app bloqueado.
     */
    val updates = UpdateCheck(platform.httpEngine, platform.prefs, platform.build.versionName, scope, platform.dispatchers.io)

    /**
     * Baixa e instala a versão que [updates] acha; null onde a plataforma não instala. Também tem um cliente HTTP próprio, que
     * este grafo fecha em [close], e não depende da sessão: só olha se há uma aberta, para não abrir a confirmação do sistema
     * por cima da tela de bloqueio nem no meio de uma chamada.
     */
    val updater: AppUpdater? = platform.updateInstaller?.let { installer ->
        AppUpdater(
            engine = platform.httpEngine,
            installer = installer,
            installedCode = platform.build.versionCode,
            scope = scope,
            io = platform.dispatchers.io,
            enabled = { updates.state.value.enabled },
            inCall = { currentSession()?.busy?.value == true },
            onScreen = { visible && currentSession() != null },
        )
    }

    /**
     * O cliente das imagens de avatar de CDNs fora do servidor, de uma lista fixa (ver [ExternalAvatarClient]): um só para todas as
     * contas, porque não guarda estado de nenhuma (sem cookies nem sessão); a imagem de cada conta fica no cache de mídia dela.
     * Este grafo é o dono e o fecha em [close].
     */
    private val externalAvatars = ExternalAvatarClient(platform.httpEngine)

    /**
     * A busca de GIFs e figurinhas na KLIPY, com a chave que a compilação trouxe (sem ela, [KlipyClient.enabled] é falso e as
     * abas não aparecem). Fala direto com a KLIPY, sem nada das contas (ver [KlipyClient]): um só para todas. Fechado em [close].
     */
    val klipy = KlipyClient(platform.httpEngine, platform.build.klipyApiKey)

    /**
     * A imagem pública de quem escreveu um push com o app bloqueado, sem sessão: pelo [externalAvatars], sem cookie, no ritmo de
     * cada servidor, sem repetir por um tempo a busca que não trouxe nada e só na memória (ver [PushAuthorAvatars]). Só existe
     * onde a plataforma reduz imagens.
     */
    private val pushAuthorAvatars: PushAuthorAvatars? = platform.avatarShrinker?.let { shrinker ->
        PushAuthorAvatars(fetch = externalAvatars::fetchPushAvatar, shrink = shrinker::shrink)
    }

    /** O tema global; nas preferências, para a tela de bloqueio já usá-lo. */
    val theme = AppThemeStore(platform.prefs)

    /**
     * O índice das contas para as notificações: a conta e o ícone do servidor de um push com o app bloqueado, sem sessão (exceção
     * às regras 7 e 8, ver [NotificationAccountIndex]). Só existe onde a plataforma o guarda, e só é enchido e lido com permissão de
     * notificar, push no aparelho e o conteúdo das notificações à mostra; esconder o conteúdo o apaga.
     */
    private val notificationCache: NotificationAccountIndex? = platform.notificationCacheStore?.let { store ->
        platform.avatarShrinker?.let { shrinker ->
            NotificationAccountIndex(
                store = store,
                shrinker = shrinker,
                io = platform.dispatchers.io,
                allowed = {
                    platform.notifier?.isPermissionGranted() == true && platform.pushTokens?.available == true &&
                        !platform.notificationPrivacy.content.value.genericAlways
                },
            )
        }
    }

    /** O push com o app bloqueado, sem sessão: refeito só com o que ele traz, o índice das contas e a foto pública de quem escreveu. */
    private val pushWithoutSession: PushWithoutSession? = notificationCache?.let { index ->
        pushAuthorAvatars?.let { avatars -> PushWithoutSession(index, avatars, ::notificationTexts) }
    }

    val lock = AppLock(
        keyStore = platform.keyStore,
        crypto = platform.crypto,
        prefs = platform.prefs,
        wiper = {
            platform.databases.deleteAll()
            MediaCache.deleteDirectory(platform.mediaDirectory)
            // Também a chave mestra invalidada: o índice das notificações não depende dela, mas tem as contas e os ícones dos servidores.
            notificationCache?.wipeNow() ?: platform.notificationCacheStore?.delete()
            // E os atalhos das conversas, que o sistema guarda fora do app.
            platform.notifier?.forgetConversations()
        },
        scope = scope,
        openSession = ::openSession,
        onSessionClosed = {
            try {
                platform.webPlayerData?.wipe()
            } finally {
                // Sem sessão os botões das notificações não agem sozinhos: passam a pedir a digital e só então agir. Com o
                // serviço do segundo plano de pé a sessão continua viva atrás da tela trancada e os botões seguem valendo
                // (ver [notificationActions]); eles mudam quando o serviço para e a sessão mantida fecha.
                if (background?.running?.value != true) platform.notifier?.moveActionsToUnlock()
            }
        },
        // Com o serviço do segundo plano de pé o bloqueio tranca só a tela (exceção à regra 7, ver `AppLock`).
        keepWhenLocked = { background?.running?.value == true },
    )

    /** O que o segundo plano precisa do bloqueio; só é lido depois que o grafo existe. */
    private val backgroundSession = object : BackgroundSession {
        override val lockEnabled: Boolean get() = lock.lockEnabled.value
        override val isOpen: Boolean get() = lock.liveSession.value != null

        override suspend fun openWithoutUser(): Boolean {
            lock.start()
            return lock.liveSession.value != null
        }
    }

    /**
     * O estado do tempo real de cada conta com sessão aberta, também com a tela trancada e a sessão mantida (o serviço precisa
     * saber das contas); nulo sem sessão aberta. Não vai para a interface.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val liveLinks: Flow<List<WsState>?> = lock.liveSession.flatMapLatest<UnlockedSession?, List<WsState>?> { live ->
        val manager = (live as? AppSession)?.accounts ?: return@flatMapLatest flowOf(null)
        manager.sessionMap.flatMapLatest { sessions ->
            if (sessions.isEmpty()) flowOf(emptyList()) else combine(sessions.values.map { it.chat.connection }) { it.toList() }
        }
    }

    /** As "Notificações em segundo plano"; null onde a plataforma não tem o serviço ou as notificações. */
    val background: BackgroundNotifications? = platform.background?.takeIf { platform.notifier != null }?.let { service ->
        BackgroundNotifications(
            prefs = platform.prefs,
            service = service,
            session = backgroundSession,
            links = liveLinks,
            permissionGranted = platform.notificationPermission?.granted ?: MutableStateFlow(true),
            scope = scope,
        )
    }

    /** A isenção da otimização de bateria que a tela da opção oferece; null onde a plataforma não tem. */
    val batteryExemption: BatteryExemption? get() = platform.batteryExemption

    /** O que a conversa baixa sozinha em cada rede, e a rede de agora; a tela de armazenamento muda, as conversas leem. */
    val autoDownload = AutoDownloadSettings(platform.prefs, platform.network)

    /** O que o toque duplo numa mensagem faz; a tela das configurações muda, as conversas leem. */
    val doubleTap = DoubleTapSettings(platform.prefs)

    /** A tela está visível; só serve para saber, quando o serviço para, se o tempo real ainda tem quem o veja. */
    private var visible = false

    init {
        // Esconder o conteúdo das notificações apaga o índice delas (e, enquanto estiver escondido, nada o enche): a escolha vale também para o que fica guardado.
        notificationCache?.let { cache ->
            scope.launch {
                platform.notificationPrivacy.content.collect { if (it.genericAlways) cache.wipe() }
            }
        }
        // Os atalhos das conversas também, e a cada abertura: um que tenha sido publicado no instante da troca não fica.
        platform.notifier?.let { notifier ->
            scope.launch {
                platform.notificationPrivacy.content.collect { if (it.genericAlways) notifier.forgetConversations() }
            }
        }
        background?.let { notifications ->
            notifications.start()
            scope.launch {
                notifications.running.collect { running ->
                    if (running) return@collect
                    // O serviço parou: a sessão que ficou com a tela trancada fecha como num bloqueio comum, e o tempo real,
                    // sem tela nem serviço, desliga (menos numa chamada).
                    lock.releaseKeptSession()
                    if (!visible) currentSession()?.takeIf { pausesRealtimeInBackground(it.busy.value, serviceRunning = false) }?.accounts?.setForeground(false)
                }
            }
        }
    }

    private fun mediaDir(accountId: String) = "${platform.mediaDirectory}/$accountId"

    /** O app já esteve na tela neste processo; falso até a primeira vez, que é o app aberto do zero. */
    private var opened = false

    /** App voltou para a tela: confere o bloqueio e religa o tempo real das contas. */
    fun onForeground() {
        visible = true
        // A pessoa pode ter mudado a permissão nas configurações do Android enquanto o app estava fora da tela.
        platform.notificationPermission?.refresh()
        platform.batteryExemption?.refresh()
        // A primeira vez do processo é o app aberto do zero: quem escolheu ser lembrado a cada abertura volta a ver o aviso de
        // versão nova. A consulta segue a mesma janela nos dois casos.
        if (opened) {
            updates.onForeground()
        } else {
            opened = true
            updates.onOpened()
        }
        lock.onForeground()
        currentSession()?.accounts?.setForeground(true)
        background?.onForeground()
    }

    /** App saiu da tela: agenda o bloqueio e desliga o tempo real, a não ser que o serviço do segundo plano o mantenha. */
    fun onBackground() {
        visible = false
        // Tocar em segundo plano exigiria um serviço de mídia, que o app não tem: o áudio pausa, mesmo com uma chamada aberta.
        currentSession()?.audio?.pause()
        // O Android não deixa capturar o microfone em segundo plano sem um serviço, que o app não tem: a gravação para e fica para a revisão.
        currentSession()?.voiceRecording?.onBackground()
        currentSession()
            ?.takeIf { pausesRealtimeInBackground(it.busy.value, serviceRunning = background?.running?.value == true) }
            ?.accounts?.setForeground(false)
        // Uma ação de notificação que a digital abriu ainda termina o que faz (a resposta na fila): o bloqueio conta quando ela soltar.
        if (lockHolds == 0) lock.onBackground()
    }

    /** Encerra o que este grafo abriu fora das sessões: a consulta de versão, o atualizador, o cliente das imagens externas e o escopo. O app Android o deixa viver até o processo acabar. */
    fun close() {
        updates.close()
        updater?.close()
        externalAvatars.close()
        klipy.close()
        platform.background?.close()
        scope.cancel()
    }

    /** Sessão atual, se o app está desbloqueado. */
    fun currentSession(): AppSession? = (lock.state.value as? LockState.Unlocked)?.session as? AppSession

    /** Quantas ações de notificação seguram o bloqueio automático agora ([ActionEnvironment.holdLock]); só a thread do grafo mexe. */
    private var lockHolds = 0

    /** A sessão que atende as ações de notificação: a da tela, ou a que ficou viva atrás da tela trancada com o serviço do segundo plano (exceção à regra 7, ver `AppLock`). */
    private fun servingSession(): AppSession? =
        currentSession() ?: (lock.liveSession.value as? AppSession).takeIf { background?.running?.value == true }

    private fun AppSession.asActionAccounts(): ActionAccounts = object : ActionAccounts {
        override suspend fun accountsWith(conversationId: String): List<String> = accounts.conversationHolders(conversationId)

        override fun actionsOf(accountId: String): AccountNotificationActions? = accounts.session(accountId)?.notificationActions

        override suspend fun awaitSent(accountId: String, conversationId: String) {
            accounts.session(accountId)?.chat?.outbox?.first { !hasOutgoing(it, conversationId) }
        }

        override suspend fun awaitReady(accountId: String, conversationId: String) = awaitConversationReady(accountId, conversationId)
    }

    /**
     * Espera a conta [accountId] ter lido do banco dela a conversa, as permissões e os usuários; com teto
     * ([ACTION_READY_LIMIT]), sem rede. Os usuários entram porque é por eles que a foto de quem escreveu é achada: sem a
     * lista, a notificação de um push sairia com a inicial no lugar da foto.
     */
    private suspend fun AppSession.awaitConversationReady(accountId: String, conversationId: String) {
        val chat = accounts.session(accountId)?.chat ?: return
        // Os canais, as diretas, as permissões e os usuários guardados saem do banco da conta logo depois de a sessão abrir.
        withTimeoutOrNull(ACTION_READY_LIMIT) {
            combine(chat.channels, chat.dms, chat.access, chat.users) { channels, dms, access, users ->
                access != PermissionSnapshot.EMPTY && users.isNotEmpty() &&
                    (channels.any { it.id == conversationId } || dms.any { it.id == conversationId })
            }.first { it }
        }
    }

    /**
     * Abre a sessão sem a pessoa, só com o bloqueio desligado, e a devolve; nulo se não abriu. É o caminho do receptor de boot, sem
     * biometria. Sem tela nem serviço, ninguém precisa do tempo real desta sessão: ele ligou ao abrir, e sem desligar duplicaria, no
     * app, o aviso que o push já deu. Os pedidos de quem a abriu seguem pelo cliente da conta, que não usa o tempo real.
     */
    private suspend fun openSessionWithoutUser(): AppSession? {
        if (!backgroundSession.openWithoutUser()) return null
        val session = servingSession() ?: return null
        if (!visible && background?.running?.value != true) session.accounts.setForeground(false)
        return session
    }

    private fun AppSession.asPushSenderAccounts(): PushSenderAccounts = object : PushSenderAccounts {
        override suspend fun accountsWith(conversationId: String): List<String> = accounts.conversationHolders(conversationId)

        override fun account(accountId: String): PushSenderAccount? = accounts.session(accountId)?.pushSender

        override suspend fun awaitReady(accountId: String, conversationId: String) = awaitConversationReady(accountId, conversationId)
    }

    private val actionEnvironment = object : ActionEnvironment {
        override val lockEnabled: Boolean get() = lock.lockEnabled.value

        override fun serving(): ActionAccounts? = servingSession()?.asActionAccounts()

        override suspend fun openWithoutUser(): ActionAccounts? = openSessionWithoutUser()?.asActionAccounts()

        override suspend fun unlock(prompt: AuthPrompt): ActionAccounts? {
            lock.start()
            lock.unlock(prompt)
            return currentSession()?.asActionAccounts()
        }

        override fun holdLock(): () -> Unit {
            lockHolds++
            var released = false
            return {
                if (!released) {
                    released = true
                    lockHolds--
                    // O app saiu da tela enquanto a ação rodava e o bloqueio não contou: conta agora, como se tivesse saído agora.
                    if (lockHolds == 0 && !visible) lock.onBackground()
                }
            }
        }

        override fun abandoned(action: NotificationAction) {
            platform.notifier?.restoreConversation(action.accountId, action.conversationId)
        }
    }

    /**
     * Faz "Marcar como lida" e "Responder" das notificações, escolhendo como chegar a uma sessão: aberta, ou aberta sem a pessoa
     * (bloqueio desligado), ou, onde há tela para pedir a digital, desbloqueando. Nunca abre uma sessão com o bloqueio ligado
     * sem a digital. O receptor usa [notificationActions] (sem tela); a activity das ações passa o pedido de digital.
     */
    val notificationActionRunner = NotificationActionRunner(actionEnvironment, scope)

    /**
     * Quem recebe "Marcar como lida" e "Responder" das notificações, quando não há tela para a digital (o receptor): leva a
     * ação à conta dela, abrindo a sessão sem a pessoa se o bloqueio está desligado, ou, com o app bloqueado, não faz nada e
     * pede para abrir o app ([chat.papo.mobile.chat.NotificationActionOutcome.OpenApp]). Com o serviço do segundo plano de pé a sessão
     * continua viva atrás da tela trancada (exceção à regra 7, ver `AppLock`), e é ela que atende: as ações já exigem o
     * aparelho desbloqueado.
     */
    val notificationActions = NotificationActionSink { action -> notificationActionRunner.run(action) }

    /** Acha quem escreveu cada push, para a notificação ganhar a imagem dele; só com uma sessão sem a pessoa (ver [PushSenderResolver]). */
    private val pushSenders = PushSenderResolver(
        env = object : PushSenderEnvironment {
            override val lockEnabled: Boolean get() = lock.lockEnabled.value

            override fun serving(): PushSenderAccounts? = servingSession()?.asPushSenderAccounts()

            override suspend fun openWithoutUser(): PushSenderAccounts? = openSessionWithoutUser()?.asPushSenderAccounts()
        },
        scope = scope,
        // A escolha de privacidade e a permissão são lidas a cada push: a notificação escondida não ganha nome nem foto de ninguém.
        enabled = { platform.notifier?.isPermissionGranted() == true && !platform.notificationPrivacy.content.value.genericAlways },
        // Sem nenhuma sessão ao alcance (o app bloqueado), o push se refaz com o que ele traz.
        withoutSession = pushWithoutSession?.let { it::detailOf },
        images = { platform.notifier?.imagesAllowed() == true },
    )

    /**
     * Mostra o push de uma mensagem como notificação do app, com "Marcar como lida" e "Responder". Roda sem sessão: os botões
     * vão para o receptor se uma sessão (ou o app sem bloqueio) os atende sem tela, e para a activity que pede a digital se
     * só ela abre a sessão. Falso se a plataforma não notifica, e então o Android mostra o push sozinho.
     *
     * O push sai primeiro, como veio (uma notificação por conversa, com as mensagens em linhas). Só depois, e só se uma sessão
     * atende sem a pessoa (aberta, ou o app sem bloqueio), a notificação é refeita sem tocar de novo com o que a conta sabe da
     * conversa (título "Servidor #canal", foto do servidor, nome e foto de quem escreveu); isso espera, no máximo,
     * [PushSenderResolver.LIMIT]. Nenhuma falha da busca muda o resultado: o push já está na barra.
     */
    suspend fun showPush(push: PushNotification): Boolean {
        val notifier = platform.notifier ?: return false
        notifier.postPush(push, actionVariant(sessionOpen = servingSession() != null, lockEnabled = lock.lockEnabled.value))
        try {
            pushSenders.detailOf(push)?.let { notifier.refinePush(push, it) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // O push já saiu como chegou; nada do que a busca viu vai para registro (regra 5).
        }
        return true
    }

    private suspend fun openSession(keys: KeyRing): UnlockedSession = withContext(platform.dispatchers.io) {
        val key = keys.registryDbKey()
        val driver = try {
            platform.databases.open(DatabaseFactory.REGISTRY, key, RegistryDb.Schema)
        } finally {
            key.fill(0)
        }
        val sessionScope = CoroutineScope(SupervisorJob() + platform.dispatchers.main)
        val notifications = platform.notifier?.let { SystemNotifications(it, notificationTexts()) }
        val accounts = AccountManager(
            store = AccountStore(RegistryDb(driver), platform.dispatchers.io),
            engine = platform.httpEngine,
            prefs = platform.prefs,
            dispatchers = platform.dispatchers,
            scope = sessionScope,
            openResources = { id ->
                val dbKey = keys.accountDbKey(id)
                try {
                    AccountResources(
                        driver = platform.databases.open(DatabaseFactory.accountDbName(id), dbKey, AccountDb.Schema),
                        media = MediaCache(mediaDir(id), keys.mediaKey(id), platform.crypto, platform.dispatchers.io),
                    )
                } finally {
                    dbKey.fill(0)
                }
            },
            deleteLocalData = { id ->
                platform.databases.delete(DatabaseFactory.accountDbName(id))
                MediaCache.deleteDirectory(mediaDir(id))
            },
            posterExtractor = platform.videoPosters,
            notifications = notifications,
            pushTokens = platform.pushTokens?.takeIf { it.available },
            // Com as notificações em segundo plano o app avisa sozinho: o push do servidor dobraria cada aviso.
            pushSuspended = background?.enabled ?: NeverSuspended,
            realtimeLog = platform.realtimeLog,
            index = notificationCache,
            externalAvatarClient = externalAvatars,
        )
        accounts.load()
        val audio = platform.audio?.let { engines ->
            // O áudio é da conta selecionada e da sessão que o abriu: o player confere os dois a cada mudança.
            val live = combine(accounts.activeId, accounts.sessionMap) { active, sessions ->
                AudioAccounts(active, sessions.values.map { it.client })
            }
            AudioPlayback(engines, sessionScope, live)
        }
        val calls = CallManager(platform.voice, sessionScope, platform.callPresentation, platform.callPresentation?.let { callNoticeTexts() })
        val recorder = platform.voiceRecorder
        val clipPlayers = platform.voiceClipPlayers
        val voiceRecording = if (recorder != null && clipPlayers != null) {
            VoiceRecording(
                recorder = recorder,
                players = clipPlayers,
                scope = sessionScope,
                io = platform.dispatchers.io,
                callActive = calls.active,
                pauseOtherAudio = { audio?.pause() },
                wallClockMs = { Clock.System.now().toEpochMilliseconds() },
            )
        } else {
            null
        }
        AppSession(accounts, keys, calls, driver, sessionScope, audio, voiceRecording, platform.dispatchers.io, klipy)
    }
}
