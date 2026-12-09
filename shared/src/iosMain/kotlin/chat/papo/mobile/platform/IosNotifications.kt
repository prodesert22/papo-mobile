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
        /** O instante de [createdAt] é o da linha da caixa, um pouco depois da mensagem (ver [chat.papo.mobile.chat.NotificationTarget]). */
        approximate: Boolean,
        /** Toca e acende a tela; falso numa troca que só atualiza o que já está na lista, ou com o som da conta desligado. */
        sound: Boolean,
        /** A conta pode, com certeza, enviar nesta conversa: só então a notificação oferece "Responder". */
        canReply: Boolean,
        /** A conta escondeu a prévia das mensagens: a notificação diz só que chegou uma, como com "Ocultar sempre". */
        hideContent: Boolean,
    )

    /** Tira as notificações de um fio, ou de todos os que começam por [prefix]. */
    fun remove(prefix: String)

    /** Repõe, sem tocar, a última notificação do fio [threadId] se ela saiu da lista (uma ação que não agiu). */
    fun restore(threadId: String)

    /** O app bloqueou: as notificações que estão na lista passam a trazer o app para a frente nos botões, sem agir sozinhas. */
    fun moveActionsToUnlock()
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
            approximate = notification.target.approximate,
            sound = notification.alert && !notification.silent,
            canReply = notification.canReply,
            hideContent = notification.hideContent,
        )
    }

    override fun cancelConversation(accountId: String, conversationId: String) = center.remove(thread(accountId, conversationId))

    override fun cancelPushes(accountId: String, conversationId: String) = center.remove(thread(accountId, conversationId))

    // Sem push no iOS: nada chega por aqui.
    override suspend fun postPush(push: PushNotification, variant: ActionVariant) {}

    override suspend fun refinePush(push: PushNotification, detail: PushDetail) {}

    override fun moveActionsToUnlock() = center.moveActionsToUnlock()

    // Sem push no iOS: [failure] só vale para o texto de um push, que não existe aqui.
    override fun restoreConversation(accountId: String?, conversationId: String, failure: String?) {
        if (accountId != null) center.restore(thread(accountId, conversationId))
    }

    override fun cancelAccount(accountId: String) = center.remove("$accountId/")

    override fun removeAccount(accountId: String) = center.remove("$accountId/")

    private fun thread(accountId: String, conversationId: String) = "$accountId/$conversationId"

    private companion object {
        const val MAX_LINES = 6
    }
}
