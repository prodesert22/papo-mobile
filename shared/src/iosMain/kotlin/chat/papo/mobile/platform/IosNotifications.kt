package chat.papo.mobile.platform

import chat.papo.mobile.chat.ActionVariant
import chat.papo.mobile.chat.ConversationKind
import chat.papo.mobile.chat.ConversationNotification
import chat.papo.mobile.chat.NotificationPermission
import chat.papo.mobile.chat.PushDetail
import chat.papo.mobile.chat.PushNotification
import chat.papo.mobile.chat.SystemNotifier
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * As notificações locais do iOS, em Swift (`UNUserNotificationCenter`). Cada conversa é um fio ([threadId]); o toque abre a
 * conta e a conversa que vão em [accountId] e [conversationId] (ids locais, nada de conteúdo além do que a notificação mostra).
 */
interface LocalNotifications {
    fun isAuthorized(): Boolean

    /** O sistema ainda pode perguntar (a pessoa não respondeu). */
    fun canRequest(): Boolean

    fun request(completion: (Boolean) -> Unit)

    fun openSettings()

    fun post(
        threadId: String,
        title: String,
        subtitle: String?,
        body: String,
        accountId: String,
        conversationId: String,
        messageId: String,
        createdAt: String,
        sound: Boolean,
    )

    /** Tira as notificações de um fio, ou de todos os que começam por [prefix]. */
    fun remove(prefix: String)
}

/**
 * O notificador do iOS. Sem push (o app instalado por sideload não recebe APNs) e sem conexão em segundo plano: notifica o
 * que a sessão aberta recebe enquanto o app está aberto ou nos segundos que o iOS dá a ele em segundo plano. O texto já vem
 * montado pelo `NotificationDispatcher`, com as regras de silenciar, de nível e de conteúdo do Android.
 */
class IosSystemNotifier(private val center: LocalNotifications) : SystemNotifier, NotificationPermission {
    private val _granted = MutableStateFlow(center.isAuthorized())
    override val granted: StateFlow<Boolean> = _granted.asStateFlow()

    override val canRequest: Boolean get() = center.canRequest()

    override suspend fun request(): Boolean = suspendCancellableCoroutine { continuation ->
        center.request { ok ->
            _granted.value = ok
            if (continuation.isActive) continuation.resume(ok)
        }
    }

    override fun openSettings() = center.openSettings()

    /** Relê a permissão (a pessoa pode tê-la mudado nos Ajustes do sistema). */
    override fun refresh() {
        _granted.value = center.isAuthorized()
    }

    override fun isPermissionGranted(): Boolean = center.isAuthorized().also { _granted.value = it }

    override suspend fun post(notification: ConversationNotification) {
        if (!isPermissionGranted()) return
        val lines = notification.messages.takeLast(MAX_LINES)
        if (lines.isEmpty()) return
        val body = lines.joinToString("\n") { line ->
            if (notification.messages.size > 1 || notification.kind != ConversationKind.Dm) "${line.author}: ${line.text}" else line.text
        }
        center.post(
            threadId = thread(notification.accountId, notification.conversationId),
            title = notification.title,
            subtitle = notification.subText,
            body = body,
            accountId = notification.accountId,
            conversationId = notification.conversationId,
            messageId = notification.target.messageId,
            createdAt = notification.target.createdAt,
            sound = notification.alert,
        )
    }

    override fun cancelConversation(accountId: String, conversationId: String) = center.remove(thread(accountId, conversationId))

    override fun cancelPushes(accountId: String, conversationId: String) = center.remove(thread(accountId, conversationId))

    // Sem push no iOS: nada chega por aqui.
    override suspend fun postPush(push: PushNotification, variant: ActionVariant) {}

    override suspend fun refinePush(push: PushNotification, detail: PushDetail) {}

    override fun moveActionsToUnlock() {}

    override fun restoreConversation(accountId: String?, conversationId: String, failure: String?) {}

    override fun cancelAccount(accountId: String) = center.remove("$accountId/")

    override fun removeAccount(accountId: String) = center.remove("$accountId/")

    private fun thread(accountId: String, conversationId: String) = "$accountId/$conversationId"

    private companion object {
        const val MAX_LINES = 6
    }
}
