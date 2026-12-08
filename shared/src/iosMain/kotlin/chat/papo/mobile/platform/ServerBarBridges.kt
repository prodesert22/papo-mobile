package chat.papo.mobile.platform

import chat.papo.mobile.account.Account
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.chat.Channel
import chat.papo.mobile.chat.ChannelNotificationSettings
import chat.papo.mobile.chat.Dm
import chat.papo.mobile.chat.DmNotificationSettings
import chat.papo.mobile.chat.MentionCounts
import chat.papo.mobile.chat.MuteDuration
import chat.papo.mobile.chat.PermissionSnapshot
import chat.papo.mobile.chat.ServerNotificationSettings
import chat.papo.mobile.chat.badgeText
import chat.papo.mobile.chat.hasUnreadDot
import chat.papo.mobile.chat.readableChannels
import chat.papo.mobile.chat.unreadConversations
import chat.papo.mobile.ui.components.UiError
import chat.papo.mobile.ui.components.toUiError
import chat.papo.mobile.ui.notifications.NotificationEdits
import chat.papo.mobile.ui.notifications.serverNotificationsState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import platform.Foundation.NSData
import kotlin.time.Clock

/** O que o ícone de um servidor mostra: o ponto de não lida, o número de menções e o que "marcar como lido" marca. */
class ServerBadge(val unread: Boolean, val mentions: String?, val toMarkRead: List<String>, val muted: Boolean) {
    override fun equals(other: Any?): Boolean =
        other is ServerBadge && unread == other.unread && mentions == other.mentions && toMarkRead == other.toMarkRead &&
            muted == other.muted

    override fun hashCode(): Int = listOf(unread, mentions, toMarkRead, muted).hashCode()
}

/** A barra de servidores do Android (o trilho e a folha ao segurar) para o iOS, com as mesmas regras de ponto e de menção. */
object ServerBar {
    /** O selo da conta, como o `railBadge` do Android. */
    @Suppress("UNCHECKED_CAST")
    fun badge(session: AccountSession): Flow<ServerBadge> {
        val prefs = session.notificationPrefs
        val flows: List<Flow<Any?>> = listOf(
            session.chat.channels,
            session.chat.access,
            session.chat.dms,
            prefs.server,
            prefs.channels,
            prefs.dms,
            session.mentions.mentions,
        )
        return combine(flows) { values ->
            val channels = values[0] as List<Channel>
            val permissions = values[1] as PermissionSnapshot
            val dms = values[2] as List<Dm>
            val server = values[3] as ServerNotificationSettings
            val channelSettings = values[4] as Map<String, ChannelNotificationSettings>
            val dmSettings = values[5] as Map<String, DmNotificationSettings>
            val counts = values[6] as MentionCounts
            val now = Clock.System.now()
            val readable = readableChannels(channels, permissions, session.userId)
            ServerBadge(
                unread = hasUnreadDot(readable, dms, server, channelSettings, dmSettings, now),
                mentions = badgeText(counts.total, counts.capped),
                toMarkRead = unreadConversations(readable, dms, counts),
                muted = serverNotificationsState(server, now).canUnmute,
            )
        }.distinctUntilChanged()
    }

    /** O ícone do servidor guardado no registro cifrado, ou null. */
    fun icon(account: Account): NSData? = account.serverIcon?.toNSData()

    /** Marca como lidas as conversas de [ids] no escopo da sessão; uma falha chega por [onError] e nada se repete sozinho. */
    fun markRead(session: AccountSession, ids: List<String>, onError: (UiError) -> Unit) {
        session.chat.markAllReadInBackground(ids) { onError(it.toUiError()) }
    }

    fun durations(): List<MuteDuration> = MuteDuration.entries

    /** Sem sessão (a conta saiu ou expirou) não há selo: o ícone mostra só o estado da conta. */
    fun noBadge(): Flow<ServerBadge?> = kotlinx.coroutines.flow.flowOf(null)

    fun mute(session: AccountSession, duration: MuteDuration) = NotificationEdits(session.notificationPrefs).muteServer(duration)

    fun unmute(session: AccountSession) = NotificationEdits(session.notificationPrefs).unmuteServer()

    /** A conta está silenciada agora (para o menu oferecer "Reativar"). */
    fun muted(session: AccountSession): Flow<Boolean> =
        session.notificationPrefs.server.map { serverNotificationsState(it, Clock.System.now()).canUnmute }
}
