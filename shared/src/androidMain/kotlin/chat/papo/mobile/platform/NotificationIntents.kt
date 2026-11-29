package chat.papo.mobile.platform

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.RemoteInput
import chat.papo.mobile.chat.ConversationNotification
import chat.papo.mobile.chat.NotificationAction
import chat.papo.mobile.chat.NotificationOpen

/**
 * O toque numa notificação: o `PendingIntent` que a notificação leva e a leitura dele na activity. O que chega por um
 * `Intent` é de fora do app (a activity é exportada, como todo lançador): [parse] só aceita ids no formato dos do
 * servidor e ignora o resto; quem confere se a conta existe é a tela, depois do bloqueio. Os botões da notificação ("Marcar
 * como lida" e "Responder") seguem outro caminho, o do [NotificationActionReceiver], e passam por [parseAction].
 */
object NotificationIntents {
    private const val ACTION_OPEN = "chat.papo.mobile.action.OPEN_CONVERSATION"
    private const val ACTION_MARK_READ = "chat.papo.mobile.action.MARK_READ"
    private const val ACTION_REPLY = "chat.papo.mobile.action.REPLY"
    private const val EXTRA_ACCOUNT = "chat.papo.mobile.extra.ACCOUNT_ID"
    private const val EXTRA_CONVERSATION = "chat.papo.mobile.extra.CONVERSATION_ID"
    private const val EXTRA_MESSAGE = "chat.papo.mobile.extra.MESSAGE_ID"
    private const val EXTRA_CREATED_AT = "chat.papo.mobile.extra.CREATED_AT"
    private const val EXTRA_APPROXIMATE = "chat.papo.mobile.extra.APPROXIMATE"

    /** A chave do dado do push com o id do canal ou da conversa direta (`Data.channel_id` do papo-push). */
    private const val PUSH_CHANNEL = "channel_id"

    /** O id da mensagem, no mesmo dado do push. */
    private const val PUSH_MESSAGE = "message_id"

    /** A hora em que o FCM enviou o push, em milissegundos; o próprio FCM a põe nos extras do intent. */
    private const val PUSH_SENT_TIME = "google.sent_time"

    /**
     * Abre a activity do lançador na conversa de [notification]. O intent é explícito (o componente do lançador do
     * próprio app) e o `PendingIntent` imutável. O endereço dele tem a conta e a conversa: o sistema compara os
     * intents sem olhar os extras, e sem isso duas conversas dividiriam um `PendingIntent` e a segunda levaria à primeira.
     * A ação própria faz o sistema entregar o intent à activity que já está aberta, em vez de só trazer a tarefa à frente.
     */
    fun open(context: Context, notification: ConversationNotification): PendingIntent? {
        val launcher = context.packageManager.getLaunchIntentForPackage(context.packageName)?.component ?: return null
        val address = Uri.Builder().scheme("papo-notification").authority(notification.accountId).appendPath(notification.conversationId).build()
        val intent = Intent(ACTION_OPEN)
            .setComponent(launcher)
            .setData(address)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(EXTRA_ACCOUNT, notification.accountId)
            .putExtra(EXTRA_CONVERSATION, notification.conversationId)
            .putExtra(EXTRA_MESSAGE, notification.target.messageId)
            .putExtra(EXTRA_CREATED_AT, notification.target.createdAt)
            .putExtra(EXTRA_APPROXIMATE, notification.target.approximate)
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /**
     * "Marcar como lida": um broadcast explícito ao [NotificationActionReceiver], que não é exportado, e um `PendingIntent`
     * imutável. Leva a conta, a conversa e a mensagem mais nova da notificação (só vale se o app não a conhece mais). O
     * endereço tem a ação, a conta e a conversa, então cada notificação tem o seu e nenhuma se confunde com outra conta.
     */
    fun markRead(context: Context, notification: ConversationNotification): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            0,
            actionIntent(context, ACTION_MARK_READ, notification)
                .putExtra(EXTRA_MESSAGE, notification.target.messageId)
                .putExtra(EXTRA_CREATED_AT, notification.target.createdAt)
                .putExtra(EXTRA_APPROXIMATE, notification.target.approximate),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    /**
     * "Responder": o `RemoteInput` escreve o texto no próprio intent, e por isso este `PendingIntent` tem de ser mutável
     * (a única exceção às imutáveis). Fica seguro por ser explícito (o componente é o receptor do app, que não é exportado)
     * e por ter um endereço só da conta e da conversa; o que chega nele é conferido por [parseAction].
     */
    fun reply(context: Context, notification: ConversationNotification): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            0,
            actionIntent(context, ACTION_REPLY, notification),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun actionIntent(context: Context, action: String, notification: ConversationNotification): Intent {
        val address = Uri.Builder().scheme("papo-notification").authority(notification.accountId)
            .appendPath(notification.conversationId).appendPath(action.substringAfterLast('.')).build()
        return Intent(action)
            .setComponent(ComponentName(context, NotificationActionReceiver::class.java))
            .setData(address)
            .putExtra(EXTRA_ACCOUNT, notification.accountId)
            .putExtra(EXTRA_CONVERSATION, notification.conversationId)
    }

    /** O que a chave do `RemoteInput` da resposta guarda; é o que o campo de texto da notificação preenche. */
    const val REPLY_KEY = "chat.papo.mobile.extra.REPLY_TEXT"

    /**
     * A ação que [intent] leva, ou null se não é de um botão da notificação ou não passa pela conferência (ids, texto vazio).
     * Como o da resposta é mutável, quem o recebe pode ter trocado extras: a conta e a conversa dos extras têm de ser as do
     * endereço do intent, que quem preenche não troca.
     */
    fun parseAction(intent: Intent?): NotificationAction? {
        val action = intent?.action ?: return null
        if (action != ACTION_MARK_READ && action != ACTION_REPLY) return null
        val account = intent.getStringExtra(EXTRA_ACCOUNT)
        val conversation = intent.getStringExtra(EXTRA_CONVERSATION)
        val segments = intent.data?.pathSegments.orEmpty()
        if (intent.data?.authority != account || segments.size != 2 || segments[0] != conversation) return null
        if (action == ACTION_MARK_READ) {
            return NotificationAction.markRead(
                accountId = account,
                conversationId = conversation,
                messageId = intent.getStringExtra(EXTRA_MESSAGE),
                createdAt = intent.getStringExtra(EXTRA_CREATED_AT),
                approximate = intent.getBooleanExtra(EXTRA_APPROXIMATE, false),
            )
        }
        return NotificationAction.reply(account, conversation, RemoteInput.getResultsFromIntent(intent)?.getCharSequence(REPLY_KEY))
    }

    /** Abre o app na conversa de [action], para a pessoa desbloquear (a ação não age com o app bloqueado). Sem o lançador, null. */
    fun openApp(context: Context, action: NotificationAction): Intent? {
        val launcher = context.packageManager.getLaunchIntentForPackage(context.packageName)?.component ?: return null
        val address = Uri.Builder().scheme("papo-notification").authority(action.accountId).appendPath(action.conversationId).build()
        return Intent(ACTION_OPEN)
            .setComponent(launcher)
            .setData(address)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(EXTRA_ACCOUNT, action.accountId)
            .putExtra(EXTRA_CONVERSATION, action.conversationId)
    }

    /** O pedido que [intent] leva, ou null se ele não é de uma notificação ou não passa pela conferência. */
    fun parse(intent: Intent?): NotificationOpen? {
        if (intent?.action != ACTION_OPEN) return null
        return NotificationOpen.parse(
            accountId = intent.getStringExtra(EXTRA_ACCOUNT),
            conversationId = intent.getStringExtra(EXTRA_CONVERSATION),
            messageId = intent.getStringExtra(EXTRA_MESSAGE),
            createdAt = intent.getStringExtra(EXTRA_CREATED_AT),
            approximate = intent.getBooleanExtra(EXTRA_APPROXIMATE, false),
        )
    }

    /**
     * O toque numa notificação de push que o Android mostrou sozinho: ele abre o lançador do app com os dados da mensagem
     * como extras do intent, sem a nossa ação. Lê o `channel_id`, o `message_id` e a hora de envio do FCM (ver
     * [NotificationOpen.fromPush]); a conta é escolhida depois do desbloqueio ([chat.papo.mobile.push.accountForPush]).
     * Um intent de notificação nossa (com a ação própria) não é este.
     */
    fun parsePush(intent: Intent?): NotificationOpen? {
        if (intent == null || intent.action == ACTION_OPEN) return null
        return NotificationOpen.fromPush(
            channelId = intent.getStringExtra(PUSH_CHANNEL),
            messageId = intent.getStringExtra(PUSH_MESSAGE),
            sentAtMillis = sentTime(intent),
        )
    }

    /** A hora de envio do FCM: o intent a leva como número ou, vinda de outro caminho, como texto. Ausente é null. */
    private fun sentTime(intent: Intent): Long? =
        intent.getLongExtra(PUSH_SENT_TIME, 0L).takeIf { it != 0L } ?: intent.getStringExtra(PUSH_SENT_TIME)?.toLongOrNull()
}
