package chat.papo.mobile.platform

import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.chat.Channel
import chat.papo.mobile.chat.ChannelNotificationSettings
import chat.papo.mobile.chat.ChannelType
import chat.papo.mobile.chat.Dm
import chat.papo.mobile.chat.DmNotificationSettings
import chat.papo.mobile.chat.MentionCounts
import chat.papo.mobile.chat.PermissionSnapshot
import chat.papo.mobile.chat.ServerNotificationSettings
import chat.papo.mobile.chat.User
import chat.papo.mobile.chat.badgeText
import chat.papo.mobile.chat.conversationAccess
import chat.papo.mobile.chat.effective
import chat.papo.mobile.chat.effectiveDm
import chat.papo.mobile.chat.readableChannels
import chat.papo.mobile.chat.rowStyle
import chat.papo.mobile.chat.searchByName
import chat.papo.mobile.chat.showsUnreadDot
import chat.papo.mobile.chat.voiceRoster
import chat.papo.mobile.data.ws.WsState
import chat.papo.mobile.ui.chat.tabBadges
import chat.papo.mobile.ui.components.UiError
import chat.papo.mobile.ui.components.showsOffline
import chat.papo.mobile.ui.components.toUiError
import chat.papo.mobile.ui.home.StartupInput
import chat.papo.mobile.ui.home.StartupOpening
import chat.papo.mobile.ui.home.step
import chat.papo.mobile.voice.CallManager
import chat.papo.mobile.voice.channelOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Como uma linha da lista de canais ou de conversas diretas aparece, com as regras do `ChannelListPane` do Android: o estilo
 * ([chat.papo.mobile.chat.rowStyle]), o que a linha de um canal de voz faz e quem está nele.
 */
data class HomeRow(
    val id: String,
    /** Nome e ícone em destaque (mensagem nova ou menção, sem silêncio). */
    val emphasized: Boolean,
    /** Esmaecida: canal ou conversa silenciada. */
    val dimmed: Boolean,
    /** O círculo de mensagem nova. */
    val showDot: Boolean,
    /** O número de menções (ou de mensagens não lidas numa conversa direta); nulo sem nada a contar. */
    val badge: String?,
    /** Canal de voz em que a conta pode entrar: tocar na linha entra na chamada. Falso nos outros canais. */
    val joinsCall: Boolean,
    /** Canal de voz em que o toque entra na chamada e a conta lê o chat: o botão que abre o chat no fim da linha. */
    val chatButton: Boolean,
    /** Quem está no canal de voz (ids de usuário, até o limite da lista), em ordem do nome. */
    val voiceShown: List<String>,
    /** Quantas pessoas a mais estão na chamada além das de [voiceShown]. */
    val voiceMore: Int,
)

/** As linhas de uma conta e o selo de menções de cada aba. */
data class HomeRows(
    val channels: Map<String, HomeRow>,
    val dms: Map<String, HomeRow>,
    val channelsTabBadge: String?,
    val directTabBadge: String?,
)

/** O aviso de conexão acima da lista: [show] sem tempo real (e sem a lista sendo lida), [canRetry] com o que tentar de novo. */
data class ConnectionNotice(val show: Boolean, val canRetry: Boolean)

/** A linha do próprio usuário no topo da lista: o perfil que o app conhece e a presença, ou nulos enquanto não chegam. */
data class OwnLine(val user: User?, val status: String?)

/**
 * As linhas de uma conta, calculadas como o Android as calcula. [now] decide se um silêncio ainda vale. Os canais de
 * categoria não têm linha.
 */
internal fun homeRows(
    channels: List<Channel>,
    dms: List<Dm>,
    permissions: PermissionSnapshot,
    userId: String,
    users: Map<String, User>,
    voice: Map<String, Set<String>>,
    server: ServerNotificationSettings,
    channelSettings: Map<String, ChannelNotificationSettings>,
    dmSettings: Map<String, DmNotificationSettings>,
    mentions: MentionCounts,
    now: Instant,
): HomeRows {
    val channelRows = HashMap<String, HomeRow>()
    for (channel in channels) {
        if (channel.type == ChannelType.Category) continue
        val isVoice = channel.type == ChannelType.Voice
        // Tocar no canal de voz entra na chamada, se a conta pode; senão abre o chat. O chat também abre pelo botão no
        // fim da linha, que só existe quando o toque entra na chamada e a conta lê o canal.
        val access = if (isVoice) conversationAccess(permissions, userId, channel.id, isDm = false) else null
        val joinsCall = access != null && access.joinVoice
        val muted = !showsUnreadDot(effective(server, channelSettings[channel.id] ?: ChannelNotificationSettings(), now))
        val style = rowStyle(channel.unread, mentions.perChannel[channel.id] ?: 0, mentions.capped, muted)
        val roster = if (isVoice) voiceRoster(voice[channel.id].orEmpty(), users) else null
        channelRows[channel.id] = HomeRow(
            id = channel.id,
            emphasized = style.emphasized,
            dimmed = style.dimmed,
            showDot = style.showDot,
            badge = style.badge,
            joinsCall = joinsCall,
            chatButton = access != null && access.joinVoice && access.read,
            voiceShown = roster?.shown.orEmpty(),
            voiceMore = roster?.more ?: 0,
        )
    }
    val dmRows = HashMap<String, HomeRow>()
    for (dm in dms) {
        val muted = !showsUnreadDot(effectiveDm(server, dmSettings[dm.id] ?: DmNotificationSettings(), now))
        // Na conversa direta o número é o das mensagens não lidas, e o círculo de mensagem nova não tem vez: ele já é o número.
        val style = rowStyle(dm.unreadCount > 0, mentions.perDm[dm.id] ?: 0, capped = false, muted = muted)
        dmRows[dm.id] = HomeRow(
            id = dm.id,
            emphasized = style.emphasized,
            dimmed = style.dimmed,
            showDot = style.showDot,
            badge = style.badge,
            joinsCall = false,
            chatButton = false,
            voiceShown = emptyList(),
            voiceMore = 0,
        )
    }
    val tabs = tabBadges(mentions)
    return HomeRows(channelRows, dmRows, tabs.channels, tabs.direct)
}

/** Quanto tempo sem conexão antes de o ícone de desconectado aparecer: abrir o app ou uma reconexão rápida não o fazem piscar. */
private val OfflineGrace = 2.seconds

/** O que o início de uma conta lê do Kotlin: as linhas da lista, a conexão, a própria pessoa, o sino e a conversa de abertura. */
object HomeLists {
    @Suppress("UNCHECKED_CAST")
    private fun sources(session: AccountSession): List<StateFlow<Any?>> {
        val chat = session.chat
        val prefs = session.notificationPrefs
        return listOf(
            chat.visibleChannels,
            chat.dms,
            chat.access,
            chat.users,
            chat.voiceMembers,
            prefs.server,
            prefs.channels,
            prefs.dms,
            session.mentions.mentions,
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun rowsFrom(session: AccountSession, values: List<Any?>): HomeRows = homeRows(
        channels = values[0] as List<Channel>,
        dms = values[1] as List<Dm>,
        permissions = values[2] as PermissionSnapshot,
        userId = session.userId,
        users = values[3] as Map<String, User>,
        voice = values[4] as Map<String, Set<String>>,
        server = values[5] as ServerNotificationSettings,
        channelSettings = values[6] as Map<String, ChannelNotificationSettings>,
        dmSettings = values[7] as Map<String, DmNotificationSettings>,
        mentions = values[8] as MentionCounts,
        now = Clock.System.now(),
    )

    /** As linhas da conta a cada mudança de canais, conversas, permissões, pessoas, chamada, configurações ou menções. */
    fun rows(session: AccountSession): Flow<HomeRows> =
        combine(sources(session)) { rowsFrom(session, it.asList()) }.distinctUntilChanged()

    /** As linhas de agora, para a tela ter o que mostrar antes do primeiro valor do fluxo. */
    fun rowsNow(session: AccountSession): HomeRows = rowsFrom(session, sources(session).map { it.value })

    /** O aviso de conexão da lista, como o do Android: sem tempo real, fora da leitura da lista e com canais já conhecidos. */
    fun connection(session: AccountSession): Flow<ConnectionNotice> =
        combine(session.chat.connection, session.chat.syncing, session.chat.channels) { state, syncing, channels ->
            ConnectionNotice(show = state != WsState.Connected && !syncing && channels.isNotEmpty(), canRetry = state != WsState.Unauthorized)
        }.distinctUntilChanged()

    fun connectionNow(session: AccountSession): ConnectionNotice {
        val state = session.chat.connection.value
        return ConnectionNotice(
            show = state != WsState.Connected && !session.chat.syncing.value && session.chat.channels.value.isNotEmpty(),
            canRetry = state != WsState.Unauthorized,
        )
    }

    /**
     * A conta está sem conexão com o servidor há mais de [OfflineGrace]; é o que mostra o ícone de desconectado. A sessão que
     * acabou não conta: ela tem o próprio aviso.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun offline(session: AccountSession): Flow<Boolean> = session.chat.connection
        .map(::showsOffline)
        .distinctUntilChanged()
        .transformLatest { offline ->
            emit(false)
            if (offline) {
                delay(OfflineGrace)
                emit(true)
            }
        }
        .distinctUntilChanged()

    /** O perfil da própria pessoa, só quando ele muda (não a cada usuário que o servidor atualiza). */
    fun ownUser(session: AccountSession): Flow<User?> = session.chat.users.map { it[session.userId] }.distinctUntilChanged()

    fun ownUserNow(session: AccountSession): User? = session.chat.users.value[session.userId]

    /** O status da própria pessoa pela presença (`online`, `away`, `busy`); nulo sem presença. */
    fun ownStatus(session: AccountSession): Flow<String?> = session.chat.presence.map { it[session.userId]?.status }.distinctUntilChanged()

    fun ownStatusNow(session: AccountSession): String? = session.chat.presence.value[session.userId]?.status

    /** O número de menções do sino da caixa de notificações; nulo sem menções. */
    fun bell(session: AccountSession): Flow<String?> =
        session.mentions.mentions.map { badgeText(it.total, it.capped) }.distinctUntilChanged()

    fun bellNow(session: AccountSession): String? = session.mentions.mentions.value.let { badgeText(it.total, it.capped) }

    /** O canal de voz da chamada em curso desta conta, ou nulo (a linha dele fica verde). */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun callChannel(calls: CallManager, accountId: String): Flow<String?> = calls.current
        .flatMapLatest { controller -> controller?.state?.map { it.channelOf(accountId) } ?: flowOf(null) }
        .distinctUntilChanged()

    /**
     * A conversa que a abertura do app mostra, como a do Android ([StartupOpening]): a última que a conta abriu, se ela ainda a
     * abre (na hora, pela lista do banco), senão o canal de texto mais ao topo, quando a lista do servidor chega. Nulo se não
     * há onde abrir. Espera o que ainda está chegando; quem chama cancela a tarefa se a tela sair.
     */
    @Throws(CancellationException::class)
    suspend fun startupConversation(session: AccountSession): String? {
        val chat = session.chat
        return combine(chat.visibleChannels, chat.dms, chat.access, chat.channelsSynced, session.lastConversation.state) { channels, dms, access, synced, last ->
            StartupInput(
                accountId = session.accountId,
                sessionExpired = false,
                hasParkedChat = false,
                onHome = true,
                synced = synced,
                channels = channels,
                last = last,
                openableIds = readableChannels(channels, access, session.userId).mapTo(HashSet()) { it.id } + dms.map { it.id },
            )
        }
            .map { StartupOpening.Fresh.step(it) }
            .first { it.next == StartupOpening.Done }
            .open
    }

    /**
     * As pessoas que se pode chamar para uma conversa direta, filtradas por [query] (nome ou `@usuário`, sem diferenciar
     * acento nem maiúsculas): sem a própria conta, sem quem foi banido e sem quem a conta bloqueou.
     */
    fun dmCandidates(session: AccountSession, query: String): List<User> {
        val blocked = session.blocks.blocked.value
        val people = session.chat.users.value.values
            .filter { it.id != session.userId && !it.banned && it.id !in blocked }
            .sortedBy { it.displayName.lowercase() }
        return searchByName(query, people) { listOf(it.username, it.displayName) }
    }
}

/** As ações curtas da lista de uma conta, cada uma com o escopo da tela (que as cancela ao sair, regra 7). */
class HomeActions(private val session: AccountSession) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** Apressa a volta do tempo real; ele já tenta sozinho, com espera crescente. */
    fun reconnect() = session.chat.reconnectNow()

    /** A lista é relida por REST; se o tempo real estiver esperando a vez de tentar, ele tenta junto. */
    fun retrySync() {
        session.chat.reconnectNow()
        scope.launch {
            try {
                session.chat.runSync()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A falha aparece no aviso da lista (syncError); nada se repete sozinho.
            }
        }
    }

    /** Abre (ou cria) a conversa direta com [userId]. [onOpened] recebe o id dela; uma recusa (bloqueio, por exemplo) vai a [onError]. */
    fun openDm(userId: String, onOpened: (String) -> Unit, onError: (UiError) -> Unit) {
        scope.launch {
            val channelId = try {
                session.chat.openDm(userId)
            } catch (e: Throwable) {
                onError(e.toUiError()) // relança o cancelamento
                return@launch
            }
            onOpened(channelId)
        }
    }

    fun close() = scope.cancel()
}
