package chat.papo.mobile.platform

import chat.papo.mobile.AppGraph
import chat.papo.mobile.AppSession
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.chat.ActiveMute
import chat.papo.mobile.chat.ChannelNotificationSettings
import chat.papo.mobile.chat.DmNotificationSettings
import chat.papo.mobile.chat.LevelFailureReason
import chat.papo.mobile.chat.LevelSave
import chat.papo.mobile.chat.MuteDuration
import chat.papo.mobile.chat.MuteSource
import chat.papo.mobile.chat.NotificationAction
import chat.papo.mobile.chat.NotificationActionOutcome
import chat.papo.mobile.chat.NotificationLevel
import chat.papo.mobile.chat.NotificationOpen
import chat.papo.mobile.chat.ServerNotificationSettings
import chat.papo.mobile.security.LockState
import chat.papo.mobile.ui.notifications.NotificationEdits
import chat.papo.mobile.ui.notifications.channelNotificationsState
import chat.papo.mobile.ui.notifications.dmNotificationsState
import chat.papo.mobile.ui.notifications.muteEndText
import chat.papo.mobile.ui.notifications.serverNotificationsState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** Como o silêncio que vale agora aparece nas telas de notificação. */
enum class MuteKind {
    /** Sem silêncio. */
    Absent,

    /** Um silêncio do servidor visto de um canal: só se diz que o servidor silenciou. */
    ByServer,

    /** Silenciado até a pessoa reativar. */
    Forever,

    /** Silenciado até [NotifMute.until]. */
    Until,
}

/** O silêncio de agora: [until] é o fim já escrito (só a hora se é hoje, senão data e hora), e [canUnmute] oferece "Reativar". */
data class NotifMute(val kind: MuteKind, val until: String?, val canUnmute: Boolean)

/** Uma escolha que pode seguir o servidor: usar o padrão dele, ligar ou desligar. */
enum class TriChoice {
    Inherit,
    On,
    Off,
}

/** O que a tela de notificações do servidor mostra (o que vale em todo canal que não escolheu o próprio valor). */
data class ServerNotifState(
    /** O nível geral deste aparelho: vale para os canais sem sincronização. */
    val level: NotificationLevel,
    val suppressEveryone: Boolean,
    val suppressMentions: Boolean,
    val sync: Boolean,
    val mute: NotifMute,
)

/** O que a folha de um canal mostra; os campos `server*` são o que vale em "Usar padrão do servidor". */
data class ChannelNotifState(
    val mute: NotifMute,
    /** O nível do canal vai e vem do servidor. */
    val synced: Boolean,
    val serverLevel: NotificationLevel,
    /** A escolha deste aparelho quando não sincronizado; nulo é "Usar padrão do servidor". */
    val level: NotificationLevel?,
    val defaultLevel: NotificationLevel,
    val suppressEveryone: TriChoice,
    val serverSuppressEveryone: Boolean,
    val suppressMentions: TriChoice,
    val serverSuppressMentions: Boolean,
    val sync: TriChoice,
    val serverSync: Boolean,
    /** O nível está sendo gravado no servidor: as opções esperam. */
    val saving: Boolean,
    /** Por que a última gravação deste canal não valeu, se não valeu. */
    val failure: LevelFailureReason?,
)

/** O que a folha de uma conversa direta mostra: só o silêncio. */
data class DmNotifState(val mute: NotifMute)

internal fun triChoice(value: Boolean?): TriChoice = when (value) {
    null -> TriChoice.Inherit
    true -> TriChoice.On
    false -> TriChoice.Off
}

internal fun TriChoice.value(): Boolean? = when (this) {
    TriChoice.Inherit -> null
    TriChoice.On -> true
    TriChoice.Off -> false
}

/**
 * O silêncio como as telas o leem ([chat.papo.mobile.ui.notifications.muteStatusText] do Android): um silêncio do servidor visto
 * de um canal é só "Silenciado pelo servidor" ([inheritedFromServer]); o fim dele se vê na tela do servidor.
 */
internal fun notifMute(mute: ActiveMute?, inheritedFromServer: Boolean, canUnmute: Boolean, now: Instant): NotifMute = when {
    mute == null -> NotifMute(MuteKind.Absent, null, false)
    inheritedFromServer && mute.source == MuteSource.Server -> NotifMute(MuteKind.ByServer, null, canUnmute)
    mute.until == null -> NotifMute(MuteKind.Forever, null, canUnmute)
    else -> NotifMute(MuteKind.Until, mute.until.muteEndText(now), canUnmute)
}

internal fun serverNotifState(server: ServerNotificationSettings, now: Instant): ServerNotifState {
    val state = serverNotificationsState(server, now)
    return ServerNotifState(
        level = state.level,
        suppressEveryone = state.suppressEveryone,
        suppressMentions = state.suppressMentions,
        sync = state.sync,
        mute = notifMute(state.mute, inheritedFromServer = false, canUnmute = state.canUnmute, now = now),
    )
}

internal fun channelNotifState(
    channelId: String,
    server: ServerNotificationSettings,
    channel: ChannelNotificationSettings,
    serverLevel: NotificationLevel,
    save: LevelSave,
    now: Instant,
): ChannelNotifState {
    val state = channelNotificationsState(channelId, server, channel, serverLevel, save, now)
    return ChannelNotifState(
        mute = notifMute(state.mute, inheritedFromServer = true, canUnmute = state.canUnmute, now = now),
        synced = state.synced,
        serverLevel = state.serverLevel,
        level = state.level,
        defaultLevel = state.defaultLevel,
        suppressEveryone = triChoice(state.suppressEveryone),
        serverSuppressEveryone = state.serverSuppressEveryone,
        suppressMentions = triChoice(state.suppressMentions),
        serverSuppressMentions = state.serverSuppressMentions,
        sync = triChoice(state.sync),
        serverSync = state.serverSync,
        saving = state.saving,
        failure = state.failure,
    )
}

/**
 * As configurações de notificação da conta (nível, silêncio, supressão e sincronização) para o Swift, sobre o mesmo
 * [chat.papo.mobile.chat.NotificationPrefs] da sessão que o Android usa: o que se muda aqui vale nas duas telas e no
 * despachante que decide se uma mensagem notifica. Cada mudança volta na hora e é gravada pelo escopo da sessão.
 */
object NotificationScreens {
    fun durations(): List<MuteDuration> = MuteDuration.entries

    // O servidor

    fun server(session: AccountSession): Flow<ServerNotifState> =
        session.notificationPrefs.server.map { serverNotifState(it, Clock.System.now()) }.distinctUntilChanged()

    fun serverNow(session: AccountSession): ServerNotifState = serverNotifState(session.notificationPrefs.server.value, Clock.System.now())

    fun setServerLevel(session: AccountSession, level: NotificationLevel) = edits(session).setServerLevel(level)

    fun setServerSuppressEveryone(session: AccountSession, value: Boolean) = edits(session).setServerSuppressEveryone(value)

    fun setServerSuppressMentions(session: AccountSession, value: Boolean) = edits(session).setServerSuppressMentions(value)

    fun setServerSync(session: AccountSession, value: Boolean) = edits(session).setServerSync(value)

    fun muteServer(session: AccountSession, duration: MuteDuration) = edits(session).muteServer(duration)

    fun unmuteServer(session: AccountSession) = edits(session).unmuteServer()

    // Um canal

    fun channel(session: AccountSession, channelId: String): Flow<ChannelNotifState> {
        val prefs = session.notificationPrefs
        return combine(prefs.server, prefs.channels, prefs.serverLevels, prefs.levelSave) { server, channels, levels, save ->
            channelNotifState(
                channelId,
                server,
                channels[channelId] ?: ChannelNotificationSettings(),
                levels[channelId] ?: NotificationLevel.OnlyMentions,
                save,
                Clock.System.now(),
            )
        }.distinctUntilChanged()
    }

    fun channelNow(session: AccountSession, channelId: String): ChannelNotifState {
        val prefs = session.notificationPrefs
        return channelNotifState(
            channelId,
            prefs.server.value,
            prefs.channels.value[channelId] ?: ChannelNotificationSettings(),
            prefs.serverLevels.value[channelId] ?: NotificationLevel.OnlyMentions,
            prefs.levelSave.value,
            Clock.System.now(),
        )
    }

    /** Nulo é "Usar padrão do servidor". Sincronizado, o nível vai ao servidor; uma falha aparece em [ChannelNotifState.failure]. */
    fun setChannelLevel(session: AccountSession, channelId: String, level: NotificationLevel?) = edits(session).setChannelLevel(channelId, level)

    fun setChannelSuppressEveryone(session: AccountSession, channelId: String, choice: TriChoice) =
        edits(session).setChannelSuppressEveryone(channelId, choice.value())

    fun setChannelSuppressMentions(session: AccountSession, channelId: String, choice: TriChoice) =
        edits(session).setChannelSuppressMentions(channelId, choice.value())

    fun setChannelSync(session: AccountSession, channelId: String, choice: TriChoice) = edits(session).setChannelSync(channelId, choice.value())

    fun muteChannel(session: AccountSession, channelId: String, duration: MuteDuration) = edits(session).muteChannel(channelId, duration)

    fun unmuteChannel(session: AccountSession, channelId: String) = edits(session).unmuteChannel(channelId)

    /** A falha de gravação é da folha que a mostrou: a próxima abertura começa limpa. */
    fun clearLevelFailure(session: AccountSession) = session.notificationPrefs.clearLevelFailure()

    // Uma conversa direta

    fun dm(session: AccountSession, dmId: String): Flow<DmNotifState> =
        session.notificationPrefs.dms
            .combine(session.notificationPrefs.server) { dms, server ->
                val state = dmNotificationsState(server, dms[dmId] ?: DmNotificationSettings(), Clock.System.now())
                DmNotifState(notifMute(state.mute, inheritedFromServer = false, canUnmute = state.canUnmute, now = Clock.System.now()))
            }
            .distinctUntilChanged()

    fun dmNow(session: AccountSession, dmId: String): DmNotifState {
        val now = Clock.System.now()
        val prefs = session.notificationPrefs
        val state = dmNotificationsState(prefs.server.value, prefs.dms.value[dmId] ?: DmNotificationSettings(), now)
        return DmNotifState(notifMute(state.mute, inheritedFromServer = false, canUnmute = state.canUnmute, now = now))
    }

    fun muteDm(session: AccountSession, dmId: String, duration: MuteDuration) = edits(session).muteDm(dmId, duration)

    fun unmuteDm(session: AccountSession, dmId: String) = edits(session).unmuteDm(dmId)

    private fun edits(session: AccountSession) = NotificationEdits(session.notificationPrefs)
}

/** O tempo que uma ação de notificação tem antes de se desistir dela e abrir o app. O iOS dá cerca de 30 s a quem a atende em segundo plano. */
private val ActionBudget = 20.seconds

/**
 * A ponte entre o `LocalNotificationCenter` (Swift) e o grafo: o toque numa notificação, as ações "Marcar como lido" e "Responder"
 * e o selo do ícone do app. Tudo roda no escopo do grafo, que é o dono, e nada daqui guarda texto de mensagem fora da memória.
 *
 * Com o bloqueio do app ligado as ações da notificação trazem o app para a frente ([hold]): o app não age em nome de um app
 * bloqueado, como a activity de ações do Android ([chat.papo.mobile.chat.ActionVariant.Activity]); a ação espera, só na memória, até a
 * sessão abrir, e então o grafo a faz. Com o bloqueio desligado ela roda na hora, sem tela ([markRead], [reply]).
 */
object IosNotificationBridge {
    /** A ação à espera da sessão (a última; uma nova toma o lugar). Só a thread principal mexe nela. */
    private var held: NotificationAction? = null
    private var attached = false

    /**
     * Liga o que depende da vida do grafo: faz a ação à espera quando a sessão abre e leva a [onBadge] o número de menções que o
     * ícone do app mostra (o do Android: a soma das menções não lidas de todas as contas). Com o app bloqueado o número fica como
     * estava. Uma vez só; chame na thread principal.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun attach(graph: AppGraph, onBadge: (Int) -> Unit) {
        if (attached) return
        attached = true
        graph.scope.launch {
            graph.lock.state.collect { state -> if (state is LockState.Unlocked) drain(graph) }
        }
        graph.scope.launch {
            graph.lock.state
                .flatMapLatest { state ->
                    val session = (state as? LockState.Unlocked)?.session as? AppSession
                    session?.accounts?.mentionTotal?.map { it.count } ?: emptyFlow()
                }
                .distinctUntilChanged()
                .collect { onBadge(it) }
        }
    }

    /**
     * O toque numa notificação: o pedido espera na fila do grafo até a tela principal poder atendê-lo (o app destravado, as
     * contas carregadas), então um toque com o app bloqueado passa pelo bloqueio antes. Falso se o que veio não vale: o que vem
     * de fora do app não é confiável, e ids fora do formato dos do servidor derrubam o pedido.
     */
    fun open(
        graph: AppGraph,
        accountId: String?,
        conversationId: String?,
        messageId: String?,
        createdAt: String?,
        approximate: Boolean,
    ): Boolean {
        val request = NotificationOpen.parse(accountId, conversationId, messageId, createdAt, approximate) ?: return false
        graph.notificationOpens.submit(request)
        return true
    }

    /** "Marcar como lido" sem tela. [onDone] diz o que aconteceu; sem sessão que a atenda o app é aberto na conversa (o próximo toque no ícone). */
    fun markRead(
        graph: AppGraph,
        accountId: String?,
        conversationId: String?,
        messageId: String?,
        createdAt: String?,
        approximate: Boolean,
        onDone: (NotificationActionOutcome) -> Unit,
    ) {
        val action = NotificationAction.markRead(accountId, conversationId, messageId, createdAt, approximate)
        if (action == null) onDone(NotificationActionOutcome.Ignored) else perform(graph, action, onDone)
    }

    /** "Responder" sem tela: [text] entra na fila de envio da conta como uma mensagem comum. */
    fun reply(graph: AppGraph, accountId: String?, conversationId: String?, text: String?, onDone: (NotificationActionOutcome) -> Unit) {
        val action = NotificationAction.reply(accountId, conversationId, text)
        if (action == null) onDone(NotificationActionOutcome.Ignored) else perform(graph, action, onDone)
    }

    /** "Marcar como lido" com o app bloqueado ou com bloqueio ligado: espera a sessão e abre a conversa. Falso se o pedido não vale. */
    fun holdMarkRead(
        graph: AppGraph,
        accountId: String?,
        conversationId: String?,
        messageId: String?,
        createdAt: String?,
        approximate: Boolean,
    ): Boolean {
        val action = NotificationAction.markRead(accountId, conversationId, messageId, createdAt, approximate) ?: return false
        hold(graph, action)
        return true
    }

    /** "Responder" com o bloqueio ligado: o texto espera, só na memória, a sessão abrir. Falso se o pedido não vale. */
    fun holdReply(graph: AppGraph, accountId: String?, conversationId: String?, text: String?): Boolean {
        val action = NotificationAction.reply(accountId, conversationId, text) ?: return false
        hold(graph, action)
        return true
    }

    private fun hold(graph: AppGraph, action: NotificationAction) {
        held = action
        // O app abre na conversa depois de desbloquear, como o toque na notificação: o pedido espera na fila do grafo.
        action.accountId?.let { graph.notificationOpens.submit(NotificationOpen(it, action.conversationId, null)) }
        // Já destravado (a notificação é de antes e o app está na tela): não há o que esperar.
        if (graph.lock.state.value is LockState.Unlocked) drain(graph)
    }

    private fun drain(graph: AppGraph) {
        val action = held ?: return
        held = null
        perform(graph, action) {}
    }

    private fun perform(graph: AppGraph, action: NotificationAction, onDone: (NotificationActionOutcome) -> Unit) {
        graph.scope.launch {
            val outcome = try {
                withTimeoutOrNull(ActionBudget) { graph.notificationActions.handle(action) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Nada daqui sobe para o app: a ação falha sem conteúdo no registro (regra 5) e a notificação segue como está.
                null
            } ?: NotificationActionOutcome.OpenApp
            // A ação não agiu (app bloqueado, sessão que não abriu a tempo): o que se pode é deixar o app abrir na conversa.
            if (outcome == NotificationActionOutcome.OpenApp) {
                action.accountId?.let { graph.notificationOpens.submit(NotificationOpen(it, action.conversationId, null)) }
            }
            onDone(outcome)
        }
    }
}
