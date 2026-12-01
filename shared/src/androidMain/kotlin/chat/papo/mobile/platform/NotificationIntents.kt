package chat.papo.mobile.platform

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.core.app.RemoteInput
import chat.papo.mobile.chat.ActionVariant
import chat.papo.mobile.chat.ConversationNotification
import chat.papo.mobile.chat.NotificationAction
import chat.papo.mobile.chat.NotificationActionSpec
import chat.papo.mobile.chat.NotificationOpen
import chat.papo.mobile.chat.NotificationTarget
import chat.papo.mobile.chat.PUSH_DATA_CHANNEL
import chat.papo.mobile.chat.PUSH_DATA_MESSAGE
import chat.papo.mobile.chat.PushNotification
import chat.papo.mobile.core.parseInstant

/**
 * O toque numa notificação: o `PendingIntent` que a notificação leva e a leitura dele na activity. O que chega por um
 * `Intent` é de fora do app (a activity é exportada, como todo lançador): [parse] só aceita ids no formato dos do
 * servidor e ignora o resto; quem confere se a conta existe é a tela, depois do bloqueio. Os botões da notificação ("Marcar
 * como lida" e "Responder") seguem outro caminho, o [ActionVariant]: o [NotificationActionReceiver], sem tela, ou a
 * [NotificationActionActivity], que pede a digital; os dois passam por [parseAction].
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

    /** O esquema do endereço dos intents de uma notificação que o app montou para uma conta. */
    private const val SCHEME_ACCOUNT = "papo-notification"

    /** O esquema do endereço dos intents de uma notificação de push, que não tem conta: o canal vai no lugar dela. */
    private const val SCHEME_PUSH = "papo-push"

    /** As chaves do que a notificação guarda para as ações serem montadas de novo ([specExtras]); ficam nos extras dela, nunca em disco. */
    private const val SPEC_ACCOUNT = "chat.papo.mobile.spec.ACCOUNT_ID"
    private const val SPEC_CONVERSATION = "chat.papo.mobile.spec.CONVERSATION_ID"
    private const val SPEC_MESSAGE = "chat.papo.mobile.spec.MESSAGE_ID"
    private const val SPEC_CREATED_AT = "chat.papo.mobile.spec.CREATED_AT"
    private const val SPEC_APPROXIMATE = "chat.papo.mobile.spec.APPROXIMATE"
    private const val SPEC_REPLY = "chat.papo.mobile.spec.CAN_REPLY"
    private const val SPEC_VARIANT = "chat.papo.mobile.spec.VARIANT"

    /** A chave do dado do push com o id do canal ou da conversa direta (`Data.channel_id` do papo-push). */
    private const val PUSH_CHANNEL = PUSH_DATA_CHANNEL

    /** O id da mensagem, no mesmo dado do push. */
    private const val PUSH_MESSAGE = PUSH_DATA_MESSAGE

    /** A hora em que o FCM enviou o push, em milissegundos; o próprio FCM a põe nos extras do intent. */
    private const val PUSH_SENT_TIME = "google.sent_time"

    /**
     * Abre a activity do lançador na conversa de [notification]. O intent é explícito (o componente do lançador do
     * próprio app) e o `PendingIntent` imutável. O endereço dele tem a conta e a conversa: o sistema compara os
     * intents sem olhar os extras, e sem isso duas conversas dividiriam um `PendingIntent` e a segunda levaria à primeira.
     * A ação própria faz o sistema entregar o intent à activity que já está aberta, em vez de só trazer a tarefa à frente.
     */
    fun open(context: Context, notification: ConversationNotification): PendingIntent? =
        open(context, notification.accountId, notification.conversationId, notification.target)

    /** O mesmo toque, para a conversa [conversationId] da conta [accountId] com [target] como a mensagem a abrir (o endereço não depende dele). */
    fun open(context: Context, accountId: String, conversationId: String, target: NotificationTarget): PendingIntent? {
        val launcher = context.packageManager.getLaunchIntentForPackage(context.packageName)?.component ?: return null
        val address = Uri.Builder().scheme(SCHEME_ACCOUNT).authority(accountId).appendPath(conversationId).build()
        val intent = Intent(ACTION_OPEN)
            .setComponent(launcher)
            .setData(address)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(EXTRA_ACCOUNT, accountId)
            .putExtra(EXTRA_CONVERSATION, conversationId)
            .putExtra(EXTRA_MESSAGE, target.messageId)
            .putExtra(EXTRA_CREATED_AT, target.createdAt)
            .putExtra(EXTRA_APPROXIMATE, target.approximate)
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /**
     * O toque na notificação de [push]: o mesmo que o Android fazia com o push que mostrava sozinho, o lançador do app com o
     * canal, a mensagem e a hora de envio como extras, que [parsePush] lê (a conta se escolhe depois do desbloqueio). Leva as
     * mesmas marcas do Firebase (`NEW_TASK` e `CLEAR_TOP`); o endereço é por mensagem, para duas notificações não dividirem
     * um `PendingIntent`. Imutável.
     */
    fun openPush(context: Context, push: PushNotification): PendingIntent? {
        val launcher = context.packageManager.getLaunchIntentForPackage(context.packageName)?.component ?: return null
        val address = Uri.Builder().scheme(SCHEME_PUSH).authority(push.channelId).appendPath(push.messageId).appendPath("OPEN").build()
        val intent = pushLauncher(launcher, push.channelId, push.messageId, push.sentAtMillis).setData(address)
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun pushLauncher(launcher: ComponentName, channelId: String, messageId: String?, sentAtMillis: Long?): Intent =
        Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(launcher)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(PUSH_CHANNEL, channelId)
            .apply {
                messageId?.let { putExtra(PUSH_MESSAGE, it) }
                sentAtMillis?.let { putExtra(PUSH_SENT_TIME, it) }
            }

    /**
     * "Marcar como lida": um intent explícito ao [NotificationActionReceiver] ou à [NotificationActionActivity] (os dois
     * não são exportados), conforme [variant], e um `PendingIntent` imutável. Leva a conta (se há), a conversa e a
     * mensagem mais nova da notificação (só vale se o app não a conhece mais). O endereço tem a ação, a conta (ou o canal e a
     * mensagem, num push) e a conversa, então cada notificação tem o seu e nenhuma se confunde com outra conta.
     */
    fun markRead(context: Context, spec: NotificationActionSpec, variant: ActionVariant): PendingIntent =
        pending(context, markReadIntent(context, spec, variant), variant, PendingIntent.FLAG_IMMUTABLE)

    /**
     * "Responder": o `RemoteInput` escreve o texto no próprio intent, e por isso este `PendingIntent` tem de ser mutável
     * (a única exceção às imutáveis). Fica seguro por ser explícito (o componente é do app e não é exportado) e por ter um
     * endereço só da notificação; o que chega nele é conferido por [parseAction].
     */
    fun reply(context: Context, spec: NotificationActionSpec, variant: ActionVariant): PendingIntent =
        pending(context, replyIntent(context, spec, variant), variant, PendingIntent.FLAG_MUTABLE)

    /** O intent de [markRead], antes de virar `PendingIntent` (que não se lê de volta): o que os testes de aparelho conferem. */
    fun markReadIntent(context: Context, spec: NotificationActionSpec, variant: ActionVariant): Intent =
        actionIntent(context, ACTION_MARK_READ, spec, variant)

    /** O intent de [reply], antes de virar `PendingIntent`. */
    fun replyIntent(context: Context, spec: NotificationActionSpec, variant: ActionVariant): Intent =
        actionIntent(context, ACTION_REPLY, spec, variant)

    private fun pending(context: Context, intent: Intent, variant: ActionVariant, mutability: Int): PendingIntent {
        val flags = mutability or PendingIntent.FLAG_UPDATE_CURRENT
        return when (variant) {
            ActionVariant.Receiver -> PendingIntent.getBroadcast(context, 0, intent, flags)
            ActionVariant.Activity -> PendingIntent.getActivity(context, 0, intent, flags)
        }
    }

    private fun actionIntent(context: Context, action: String, spec: NotificationActionSpec, variant: ActionVariant): Intent {
        val suffix = action.substringAfterLast('.')
        val account = spec.accountId
        val address = Uri.Builder().apply {
            if (account != null) {
                scheme(SCHEME_ACCOUNT).authority(account).appendPath(spec.conversationId)
            } else {
                scheme(SCHEME_PUSH).authority(spec.conversationId).appendPath(spec.target?.messageId ?: NO_MESSAGE)
            }
        }.appendPath(suffix).build()
        val intent = Intent(action)
            .setComponent(
                when (variant) {
                    ActionVariant.Receiver -> ComponentName(context, NotificationActionReceiver::class.java)
                    ActionVariant.Activity -> ComponentName(context, NotificationActionActivity::class.java)
                },
            )
            .setData(address)
            .putExtra(EXTRA_CONVERSATION, spec.conversationId)
        if (variant == ActionVariant.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        account?.let { intent.putExtra(EXTRA_ACCOUNT, it) }
        if (action == ACTION_MARK_READ || account == null) {
            spec.target?.let {
                intent.putExtra(EXTRA_MESSAGE, it.messageId).putExtra(EXTRA_CREATED_AT, it.createdAt).putExtra(EXTRA_APPROXIMATE, it.approximate)
            }
        }
        return intent
    }

    /** Na falta de mensagem o endereço de uma ação de push leva este id, que passa pela conferência dos ids do servidor. */
    private const val NO_MESSAGE = "-"

    /** O que a chave do `RemoteInput` da resposta guarda; é o que o campo de texto da notificação preenche. */
    const val REPLY_KEY = "chat.papo.mobile.extra.REPLY_TEXT"

    /**
     * O que a notificação guarda de si para as ações serem montadas de novo quando o app bloqueia ([moveActionsToUnlock][chat.papo.mobile.chat.SystemNotifier.moveActionsToUnlock]):
     * a conta (se há), a conversa, a mensagem, se tem "Responder" e por onde os botões chegam ao app. Só ids e marcas; nada
     * do conteúdo da mensagem.
     */
    fun specExtras(spec: NotificationActionSpec, variant: ActionVariant): Bundle = Bundle().apply {
        spec.accountId?.let { putString(SPEC_ACCOUNT, it) }
        putString(SPEC_CONVERSATION, spec.conversationId)
        spec.target?.let {
            putString(SPEC_MESSAGE, it.messageId)
            putString(SPEC_CREATED_AT, it.createdAt)
            putBoolean(SPEC_APPROXIMATE, it.approximate)
        }
        putBoolean(SPEC_REPLY, spec.canReply)
        putString(SPEC_VARIANT, variant.name)
    }

    /** O que [specExtras] guardou nos extras de uma notificação; nulo se ela não é uma das que o app monta. */
    fun specOf(extras: Bundle?): NotificationActionSpec? {
        extras ?: return null
        val conversation = extras.getString(SPEC_CONVERSATION) ?: return null
        val message = extras.getString(SPEC_MESSAGE)
        val createdAt = extras.getString(SPEC_CREATED_AT)
        val target = if (message != null && createdAt != null) NotificationTarget(message, createdAt, extras.getBoolean(SPEC_APPROXIMATE)) else null
        return NotificationActionSpec(extras.getString(SPEC_ACCOUNT), conversation, target, extras.getBoolean(SPEC_REPLY))
    }

    /** Por onde os botões da notificação chegam ao app, pelo que [specExtras] guardou; nulo se ela não guardou. */
    fun variantOf(extras: Bundle?): ActionVariant? =
        extras?.getString(SPEC_VARIANT)?.let { name -> ActionVariant.entries.firstOrNull { it.name == name } }

    /**
     * A ação que [intent] leva, ou null se não é de um botão da notificação ou não passa pela conferência (ids, texto vazio).
     * Como o da resposta é mutável, quem o recebe pode ter trocado extras: a conta (se há), a conversa e a mensagem dos
     * extras têm de ser as do endereço do intent, que quem preenche não troca.
     */
    fun parseAction(intent: Intent?): NotificationAction? {
        val action = intent?.action ?: return null
        if (action != ACTION_MARK_READ && action != ACTION_REPLY) return null
        val account = intent.getStringExtra(EXTRA_ACCOUNT)
        val conversation = intent.getStringExtra(EXTRA_CONVERSATION)
        val message = intent.getStringExtra(EXTRA_MESSAGE)
        val data = intent.data ?: return null
        val segments = data.pathSegments
        val suffix = action.substringAfterLast('.')
        if (account != null) {
            if (data.scheme != SCHEME_ACCOUNT || data.authority != account || segments.size != 2 || segments[0] != conversation || segments[1] != suffix) return null
            if (action == ACTION_MARK_READ) {
                return NotificationAction.markRead(account, conversation, message, intent.getStringExtra(EXTRA_CREATED_AT), intent.getBooleanExtra(EXTRA_APPROXIMATE, false))
            }
            return NotificationAction.reply(account, conversation, RemoteInput.getResultsFromIntent(intent)?.getCharSequence(REPLY_KEY))
        }
        // Um push: sem conta, e o endereço leva o canal (no lugar da conta) e a mensagem.
        if (data.scheme != SCHEME_PUSH || data.authority != conversation || segments.size != 2 || segments[1] != suffix) return null
        if (message != null && segments[0] != message) return null
        if (action == ACTION_MARK_READ) {
            return NotificationAction.markReadOfPush(conversation, message, intent.getStringExtra(EXTRA_CREATED_AT), intent.getBooleanExtra(EXTRA_APPROXIMATE, false))
        }
        return NotificationAction.replyOfPush(conversation, RemoteInput.getResultsFromIntent(intent)?.getCharSequence(REPLY_KEY))
    }

    /**
     * Abre o app na conversa de [action], para a pessoa desbloquear (a ação não age com o app bloqueado) ou escolher a conta (o
     * push não diz de que conta é). De uma notificação com conta, é o toque dela; de um push, o toque no push
     * ([parsePush]). Sem o lançador, null.
     */
    fun openApp(context: Context, action: NotificationAction): Intent? {
        val launcher = context.packageManager.getLaunchIntentForPackage(context.packageName)?.component ?: return null
        val account = action.accountId
            ?: return pushLauncher(launcher, action.conversationId, (action as? NotificationAction.MarkRead)?.target?.messageId, sentAt(action))
        return openConversation(context, account, action.conversationId)
    }

    /**
     * Abre o app na conversa [conversationId] da conta [accountId], sem apontar mensagem: o intent do atalho da conversa, que o
     * sistema guarda. Só leva os ids; como os outros, passa pelo bloqueio e por [parse]. Sem o lançador, null.
     */
    fun openConversation(context: Context, accountId: String, conversationId: String): Intent? {
        val launcher = context.packageManager.getLaunchIntentForPackage(context.packageName)?.component ?: return null
        val address = Uri.Builder().scheme(SCHEME_ACCOUNT).authority(accountId).appendPath(conversationId).build()
        return Intent(ACTION_OPEN)
            .setComponent(launcher)
            .setData(address)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(EXTRA_ACCOUNT, accountId)
            .putExtra(EXTRA_CONVERSATION, conversationId)
    }

    /** A hora de envio do FCM, de volta do instante aproximado que a ação de um push guarda (que a soma de uma folga, ver [NotificationOpen.fromPush]). */
    private fun sentAt(action: NotificationAction): Long? {
        val target = (action as? NotificationAction.MarkRead)?.target ?: return null
        val instant = parseInstant(target.createdAt) ?: return null
        return instant.toEpochMilliseconds() - NotificationOpen.SKEW_MILLIS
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
     * O toque numa notificação de push (a que o app monta com [openPush], ou a que o Android mostrava sozinho): o lançador
     * do app com os dados da mensagem como extras, sem a nossa ação. Lê o `channel_id`, o `message_id` e a hora de envio do
     * FCM (ver [NotificationOpen.fromPush]); a conta é escolhida depois do desbloqueio ([chat.papo.mobile.push.accountForPush]).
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
